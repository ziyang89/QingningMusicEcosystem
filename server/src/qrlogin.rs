//! 0.3.12 扫码登录：未登录端（网页 / TV / 桌面端等）展示一次性登录二维码，手机端已登录后扫码确认授权。
//!
//! 流程：
//! 1. 未登录端 `POST /api/v1/auth/qr` → `{ code, qr, expiresAt, expiresIn, device, kind }`，页面展示 `qr`（`qingning://login?code=<code>`）
//! 2. 手机端（已登录）扫到后 `POST /api/v1/auth/qr/{code}/scan` → 返回发起端设备信息（设备名、IP、有效期）供用户确认
//! 3. 手机端确认 `POST .../approve`（或拒绝 `.../deny`）→ 服务端给发起端签发会话 token（与密码登录同一账号、同一套 sessions 表）
//! 4. 未登录端轮询 `GET /api/v1/auth/qr/{code}`：`pending` → `scanned` → `approved`（一次性返回 token 与用户信息）；过期 / 不存在 → `expired`
//!
//! 安全：登录码 128 bit 随机、默认 120 秒有效、用一次即废；approve 后 token 只在发起端下一次轮询返回一次并随即销毁；
//! 二维码内容只含登录码，不包含任何账号、密码或令牌。发起码按来源 IP 限流（10 次/分钟），未确认的码总量有上限。

use std::collections::HashMap;

use axum::extract::{Path, State};
use axum::http::{header, HeaderMap};
use axum::routing::{get, post};
use axum::{Json, Router};
use rusqlite::{params, OptionalExtension};
use serde::Deserialize;
use serde_json::{json, Value as JsonValue};

use crate::api::effective_display_name;
use crate::auth::{client_ip, new_token, prune_sessions, AuthUser};
use crate::error::{AppError, AppResult};
use crate::models::now_secs;
use crate::state::AppState;

fn ok(data: JsonValue) -> Json<JsonValue> {
    Json(json!({ "code": 0, "msg": "ok", "data": data }))
}

/// 登录码默认有效期（秒）；测试可用环境变量 QN_QR_TTL_SECS 调短（限制在 3–600 之间）
const QR_TTL_DEFAULT: i64 = 120;
const QR_TTL_MIN: i64 = 3;
const QR_TTL_MAX: i64 = 600;
/// 同一来源 IP 每分钟最多生成的登录码数量
const CREATE_MAX_PER_MIN: u32 = 10;
const CREATE_WINDOW_SECS: i64 = 60;
/// 内存里同时保留的登录码上限（防止被刷爆内存）
const MAX_ACTIVE: usize = 256;

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/v1/auth/qr", post(qr_create))
        .route("/api/v1/auth/qr/{code}", get(qr_poll))
        .route("/api/v1/auth/qr/{code}/scan", post(qr_scan))
        .route("/api/v1/auth/qr/{code}/approve", post(qr_approve))
        .route("/api/v1/auth/qr/{code}/deny", post(qr_deny))
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum QrStatus {
    /// 已生成，等手机扫码
    Pending,
    /// 手机已扫到，等用户在手机上点确认
    Scanned,
    /// 已确认：token 已签发，等待发起端下一次轮询取走
    Approved,
    /// 手机端点了拒绝
    Denied,
}

impl QrStatus {
    fn as_str(self) -> &'static str {
        match self {
            QrStatus::Pending => "pending",
            QrStatus::Scanned => "scanned",
            QrStatus::Approved => "approved",
            QrStatus::Denied => "denied",
        }
    }
}

#[derive(Clone, Debug)]
pub struct QrSession {
    pub expires_at: i64,
    pub status: QrStatus,
    /// 发起端类型：web / tv / windows / tablet / car …（展示用）
    pub kind: String,
    /// 发起端设备描述（User-Agent 解析或调用方自报，如 Chrome · Windows）
    pub device: String,
    /// 发起端来源 IP（手机确认时展示，帮助判断是不是自己在另一台设备上发起的）
    pub ip: String,
    /// 扫码 / 确认的用户
    pub approver_id: Option<String>,
    pub approver_name: Option<String>,
    /// 被授权的账号（= approver）
    pub user_id: Option<String>,
    /// 确认后签发的会话 token（只交给发起端一次）
    pub token: Option<String>,
}

#[derive(Default)]
pub struct QrState {
    pub sessions: HashMap<String, QrSession>,
    /// 生成登录码限流：IP → (窗口内次数, 窗口起始时间戳)
    pub create_rate: HashMap<String, (u32, i64)>,
}

fn ttl_secs() -> i64 {
    match std::env::var("QN_QR_TTL_SECS").ok().and_then(|v| v.trim().parse::<i64>().ok()) {
        Some(v) => v.clamp(QR_TTL_MIN, QR_TTL_MAX),
        None => QR_TTL_DEFAULT,
    }
}

fn sweep(sessions: &mut HashMap<String, QrSession>, now: i64) {
    sessions.retain(|_, s| now < s.expires_at);
}

/// 展示用短码（日志里不打完整登录码）
fn short(code: &str) -> &str {
    code.get(..8).unwrap_or(code)
}

/// 清理调用方自报的字段：去控制字符、限长
fn clean(s: &str, max: usize) -> String {
    s.trim().chars().filter(|c| !c.is_control()).take(max).collect()
}

/// 从 User-Agent 识别「浏览器 · 系统」，让手机确认页能看清是哪台设备在请求登录
fn describe_ua(ua: &str) -> String {
    let u = ua.trim();
    if u.is_empty() {
        return "未知设备".to_string();
    }
    let browser = if u.contains("Edg/") || u.contains("EdgA/") || u.contains("EdgiOS/") {
        "Edge"
    } else if u.contains("OPR/") || u.contains("Opera") {
        "Opera"
    } else if u.contains("Firefox/") || u.contains("FxiOS/") {
        "Firefox"
    } else if u.contains("Chrome/") || u.contains("CriOS/") {
        "Chrome"
    } else if u.contains("Safari/") {
        "Safari"
    } else {
        ""
    };
    let os = if u.contains("Android") {
        "Android"
    } else if u.contains("Windows") {
        "Windows"
    } else if u.contains("iPhone") || u.contains("iPad") {
        "iOS"
    } else if u.contains("Mac OS X") || u.contains("Macintosh") {
        "macOS"
    } else if u.contains("Linux") {
        "Linux"
    } else {
        ""
    };
    match (browser.is_empty(), os.is_empty()) {
        (false, false) => format!("{browser} · {os}"),
        (false, true) => browser.to_string(),
        (true, false) => os.to_string(),
        (true, true) => u.chars().take(24).collect(),
    }
}

/// 用户公开信息（与 /auth/login 返回的 user 结构一致）
fn user_json(st: &AppState, user_id: &str) -> AppResult<JsonValue> {
    let row = st
        .db
        .call(|c| {
            c.query_row(
                "SELECT id, username, display_name, avatar, is_admin, is_owner FROM users WHERE id = ?1",
                [user_id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, Option<String>>(3)?,
                        r.get::<_, i64>(4)?,
                        r.get::<_, i64>(5)?,
                    ))
                },
            )
            .optional()
        })
        .map_err(AppError::from)?;
    let Some((id, username, display_name, avatar, is_admin, is_owner)) = row else {
        return Err(AppError::unauthorized("账号不存在或已删除"));
    };
    let display = effective_display_name(&display_name, &username);
    Ok(json!({
        "id": id,
        "username": username,
        "displayName": display,
        "avatar": avatar.unwrap_or_default(),
        "isAdmin": is_admin != 0,
        "isOwner": is_owner != 0
    }))
}

// ---------------------------------------------------------------- 生成登录码（未登录端调用）

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct QrCreateReq {
    /// 发起端类型：web / tv / windows / tablet / car；缺省 web
    #[serde(default)]
    kind: String,
    /// 发起端展示名；缺省按 User-Agent 识别
    #[serde(default)]
    device: String,
}

async fn qr_create(
    State(st): State<AppState>,
    headers: HeaderMap,
    body: Option<Json<QrCreateReq>>,
) -> AppResult<Json<JsonValue>> {
    let req = body.map(|Json(b)| b).unwrap_or_default();
    let now = now_secs();
    let ip = client_ip(&headers);
    let ttl = ttl_secs();
    // 32 位十六进制（128 bit 随机）：二维码更短、更好扫；一次性且 120 秒过期
    let code = uuid::Uuid::new_v4().simple().to_string();
    let kind = {
        let k = clean(&req.kind, 24);
        if k.is_empty() { "web".to_string() } else { k }
    };
    let ua = headers.get(header::USER_AGENT).and_then(|v| v.to_str().ok()).unwrap_or("");
    let device = {
        let d = clean(&req.device, 48);
        if d.is_empty() { describe_ua(ua) } else { d }
    };

    {
        let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
        sweep(&mut g.sessions, now);
        if g.create_rate.len() > 2000 {
            g.create_rate.retain(|_, (_, t)| now - *t < CREATE_WINDOW_SECS);
        }
        // 先看上限再记一次生成（避免拿到 entry 的可变借用后再读 sessions）
        if g.sessions.len() >= MAX_ACTIVE {
            return Err(AppError::too_many_requests("待确认的登录二维码过多，请稍后再试"));
        }
        let e = g.create_rate.entry(ip.clone()).or_insert((0, now));
        if now - e.1 >= CREATE_WINDOW_SECS {
            *e = (0, now);
        }
        if e.0 >= CREATE_MAX_PER_MIN {
            return Err(AppError::too_many_requests("生成登录二维码过于频繁，请一分钟后再试"));
        }
        e.0 += 1;
        g.sessions.insert(
            code.clone(),
            QrSession {
                expires_at: now + ttl,
                status: QrStatus::Pending,
                kind: kind.clone(),
                device: device.clone(),
                ip,
                approver_id: None,
                approver_name: None,
                user_id: None,
                token: None,
            },
        );
    }
    tracing::info!("扫码登录：生成登录码 {}（{} / {}）", short(&code), kind, device);
    Ok(ok(json!({
        "code": code,
        "qr": format!("qingning://login?code={code}"),
        "expiresAt": now + ttl,
        "expiresIn": ttl,
        "device": device,
        "kind": kind
    })))
}

// ---------------------------------------------------------------- 轮询状态（未登录端调用）

enum PollOut {
    Expired,
    Active(JsonValue),
    Deliver(QrSession),
}

async fn qr_poll(State(st): State<AppState>, headers: HeaderMap, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    let out = {
        let Some(s) = g.sessions.get(&code) else {
            return Ok(ok(json!({ "status": "expired" })));
        };
        if now >= s.expires_at {
            PollOut::Expired
        } else {
            match s.status {
                QrStatus::Pending => PollOut::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device,
                    "expiresAt": s.expires_at,
                    "expiresIn": s.expires_at - now
                })),
                QrStatus::Scanned => PollOut::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device,
                    "expiresAt": s.expires_at,
                    "expiresIn": s.expires_at - now,
                    "approver": { "username": s.approver_name.clone().unwrap_or_default() }
                })),
                QrStatus::Denied => PollOut::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device
                })),
                QrStatus::Approved => PollOut::Deliver(s.clone()),
            }
        }
    };
    match out {
        PollOut::Expired => {
            g.sessions.remove(&code);
            Ok(ok(json!({ "status": "expired" })))
        }
        PollOut::Active(v) => Ok(ok(v)),
        PollOut::Deliver(sess) => {
            // token 只交付一次：发起端取走后立即销毁登录码
            g.sessions.remove(&code);
            drop(g);
            let token = sess.token.clone().unwrap_or_default();
            let user = user_json(&st, sess.user_id.as_deref().unwrap_or(""))?;
            // 有效登录：让服务端从本次请求的 Host 学习公网地址（与密码登录一致）
            crate::network::observe_request(&st, &headers);
            tracing::info!("扫码登录：登录码 {} 已交付会话（{} / {}）", short(&code), sess.kind, sess.device);
            Ok(ok(json!({
                "status": "approved",
                "token": token,
                "user": user,
                "device": sess.device,
                "kind": sess.kind
            })))
        }
    }
}

// ---------------------------------------------------------------- 手机端：扫码 / 确认 / 拒绝（需已登录）

/// 手机端扫到登录码：标记「已扫码待确认」，返回发起端信息给确认页展示
async fn qr_scan(State(st): State<AppState>, user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    sweep(&mut g.sessions, now);
    let Some(s) = g.sessions.get_mut(&code) else {
        return Err(AppError::not_found("二维码已失效，请刷新后重新扫码"));
    };
    match s.status {
        QrStatus::Approved => return Err(AppError::conflict("该二维码已确认登录，无需重复操作")),
        QrStatus::Denied => return Err(AppError::bad_request("该二维码已被拒绝，请在发起端刷新后重试")),
        _ => {}
    }
    s.status = QrStatus::Scanned;
    s.approver_id = Some(user.user_id.clone());
    s.approver_name = Some(user.username.clone());
    Ok(ok(json!({
        "status": QrStatus::Scanned.as_str(),
        "kind": s.kind,
        "device": s.device,
        "ip": s.ip,
        "expiresAt": s.expires_at,
        "expiresIn": (s.expires_at - now).max(0),
        "approver": { "username": user.username }
    })))
}

/// 手机端确认授权：给发起端签发会话 token（同一账号、同一套 sessions 表，与密码登录等价）
async fn qr_approve(State(st): State<AppState>, user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    let token = new_token();
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    sweep(&mut g.sessions, now);
    let (device, kind) = {
        let Some(s) = g.sessions.get(&code) else {
            return Err(AppError::not_found("二维码已失效，请刷新后重新扫码"));
        };
        match s.status {
            QrStatus::Approved => return Err(AppError::conflict("该二维码已确认登录，请勿重复操作")),
            QrStatus::Denied => return Err(AppError::bad_request("该二维码已被拒绝，请在发起端刷新后重试")),
            QrStatus::Scanned if s.approver_id.as_deref() != Some(user.user_id.as_str()) => {
                return Err(AppError::conflict("该二维码已被其他账号扫描，请重新扫码"));
            }
            _ => {}
        }
        (s.device.clone(), s.kind.clone())
    };
    // 先写会话表再改状态：入库失败时登录码保持原状，不会出现「已确认却拿到无效 token」
    let device_id = format!("qr:{}", device.chars().take(48).collect::<String>());
    st.db.call(|c| {
        c.execute(
            "INSERT INTO sessions(token, user_id, device_id, created_at, last_seen_at) VALUES (?1, ?2, ?3, ?4, ?4)",
            params![token, user.user_id, device_id, now],
        )
    })?;
    prune_sessions(&st, &user.user_id);
    if let Some(s) = g.sessions.get_mut(&code) {
        s.status = QrStatus::Approved;
        s.approver_id = Some(user.user_id.clone());
        s.approver_name = Some(user.username.clone());
        s.user_id = Some(user.user_id.clone());
        s.token = Some(token);
    }
    drop(g);
    tracing::info!("扫码登录：{} 确认授权登录（{} / {}）", user.username, kind, device);
    Ok(ok(json!({ "status": QrStatus::Approved.as_str(), "device": device, "kind": kind })))
}

/// 手机端拒绝授权
async fn qr_deny(State(st): State<AppState>, _user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    sweep(&mut g.sessions, now);
    let Some(s) = g.sessions.get_mut(&code) else {
        return Err(AppError::not_found("二维码已失效，请刷新后重新扫码"));
    };
    if s.status == QrStatus::Approved {
        return Err(AppError::conflict("该二维码已确认登录，无法再拒绝"));
    }
    s.status = QrStatus::Denied;
    s.token = None;
    tracing::info!("扫码登录：{} 拒绝了登录码 {}", _user.username, short(&code));
    Ok(ok(json!({ "status": QrStatus::Denied.as_str() })))
}
