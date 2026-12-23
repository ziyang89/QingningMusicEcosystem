//! 0.3.12 扫码登录（0.3.13 边界修复）：未登录端（网页 / TV / 桌面端等）展示一次性登录二维码，手机端已登录后扫码确认授权。
//!
//! 流程：
//! 1. 未登录端 `POST /api/v1/auth/qr` → `{ code, qr, expiresAt, expiresIn, device, kind }`，页面展示 `qr`（`qingning://login?code=<code>`）
//! 2. 手机端（已登录）扫到后 `POST /api/v1/auth/qr/{code}/scan` → 返回发起端设备信息（设备名、IP、有效期）供用户确认
//! 3. 手机端确认 `POST .../approve`（或拒绝 `.../deny`）→ 服务端给发起端签发会话 token（与密码登录同一账号、同一套 sessions 表）
//! 4. 未登录端轮询 `GET /api/v1/auth/qr/{code}`：`pending` → `scanned` → `approved`（返回 token 与用户信息）；过期 / 不存在 → `expired`
//! 5. 未登录端刷新 / 离开页面时 `DELETE /api/v1/auth/qr/{code}` 立即作废旧码（撤销已签发但尚未取走的会话）
//!
//! 安全：登录码 128 bit 随机、默认 120 秒有效；approve 后给发起端留交付宽限（默认 30 秒，从原有效期顺延），
//! 首次取走后默认 10 秒内重复轮询幂等返回同一个 token（发起端收到响应前断网也不会「已确认却拿不到会话」），
//! 超过重复窗口或宽限仍未取走则销毁登录码并撤销会话；二维码内容只含登录码，不包含任何账号、密码或令牌。
//! 发起码按来源 IP 限流（10 次/分钟），待确认码总量有上限（满时淘汰最早过期的码，不会拒绝新请求）。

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
/// 内存里同时保留的登录码上限（满时淘汰最早过期的码）
const MAX_ACTIVE: usize = 256;
/// 手机确认后，发起端取回 token 的交付宽限（秒）：确认时若剩余有效期不足则顺延到 now + 宽限
const DELIVERY_GRACE_DEFAULT: i64 = 30;
/// 首次交付后，同一登录码在该秒数内重复轮询会幂等返回同一个 token（防响应丢失）
const REPEAT_WINDOW_DEFAULT: i64 = 10;

fn env_clamped(name: &str, default: i64, min: i64, max: i64) -> i64 {
    match std::env::var(name).ok().and_then(|v| v.trim().parse::<i64>().ok()) {
        Some(v) => v.clamp(min, max),
        None => default,
    }
}

fn ttl_secs() -> i64 {
    env_clamped("QN_QR_TTL_SECS", QR_TTL_DEFAULT, QR_TTL_MIN, QR_TTL_MAX)
}
fn delivery_grace() -> i64 {
    env_clamped("QN_QR_GRACE_SECS", DELIVERY_GRACE_DEFAULT, 1, 300)
}
fn repeat_window() -> i64 {
    env_clamped("QN_QR_REPEAT_SECS", REPEAT_WINDOW_DEFAULT, 0, 60)
}
fn max_active() -> usize {
    env_clamped("QN_QR_MAX_ACTIVE", MAX_ACTIVE as i64, 2, 4096) as usize
}
fn create_rate_max() -> u32 {
    env_clamped("QN_QR_RATE_MAX", CREATE_MAX_PER_MIN as i64, 1, 1000) as u32
}

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/v1/auth/qr", post(qr_create))
        .route("/api/v1/auth/qr/{code}", get(qr_poll).delete(qr_revoke))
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
    /// 已确认：token 已签发，等待发起端轮询取走（取走后进入幂等重复窗口）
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
    /// 发起端类型：web / tv / windows / pad / car …（展示用）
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
    /// 确认后签发的会话 token（取走后仍在重复窗口内保留，用于幂等重试）
    pub token: Option<String>,
    /// 首次交付时间（Unix 秒）；None = 已确认但发起端还没取走
    pub delivered_at: Option<i64>,
    /// 生成序号（同秒生成的多个码淘汰时按先后排序）
    pub seq: u64,
}

#[derive(Default)]
pub struct QrState {
    pub sessions: HashMap<String, QrSession>,
    /// 生成登录码限流：IP → (窗口内次数, 窗口起始时间戳)
    pub create_rate: HashMap<String, (u32, i64)>,
    /// 自增序号：同一秒生成的登录码也能区分先后
    pub next_seq: u64,
}

/// 清理过期登录码；返回「已确认但从未交付」的会话 token（调用方负责从 sessions 表撤销）
fn sweep(sessions: &mut HashMap<String, QrSession>, now: i64) -> Vec<String> {
    let mut revoke = Vec::new();
    sessions.retain(|_, s| {
        if now < s.expires_at {
            return true;
        }
        if s.status == QrStatus::Approved && s.delivered_at.is_none() {
            if let Some(t) = s.token.take() {
                revoke.push(t);
            }
        }
        false
    });
    revoke
}

fn revoke_tokens(st: &AppState, tokens: &[String]) {
    for t in tokens {
        let _ = st.db.call(|c| c.execute("DELETE FROM sessions WHERE token = ?1", [t]));
    }
}

/// 先清过期码，再把过期未交付的会话从 sessions 表删掉
fn sweep_and_revoke(st: &AppState, now: i64) {
    let expired = {
        let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
        sweep(&mut g.sessions, now)
    };
    if !expired.is_empty() {
        tracing::info!("扫码登录：撤销 {} 个过期未交付的会话", expired.len());
        revoke_tokens(st, &expired);
    }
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
    /// 发起端类型：web / tv / windows / pad / car；缺省 web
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
    // 32 位十六进制（128 bit 随机）：二维码更短、更好扫；一次性，默认 120 秒过期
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

    sweep_and_revoke(&st, now);
    let mut revoke: Vec<String> = Vec::new();
    {
        let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
        if g.create_rate.len() > 2000 {
            g.create_rate.retain(|_, (_, t)| now - *t < CREATE_WINDOW_SECS);
        }
        {
            let e = g.create_rate.entry(ip.clone()).or_insert((0, now));
            if now - e.1 >= CREATE_WINDOW_SECS {
                *e = (0, now);
            }
            if e.0 >= create_rate_max() {
                return Err(AppError::too_many_requests("生成登录二维码过于频繁，请一分钟后再试"));
            }
            e.0 += 1;
        }
        // 数量到上限时淘汰最早过期的登录码（而不是拒绝新请求，避免把其他用户挡在门外）
        let cap = max_active();
        while g.sessions.len() >= cap {
            let Some(oldest) = g.sessions.iter().min_by_key(|(_, s)| (s.expires_at, s.seq)).map(|(k, _)| k.clone()) else {
                break;
            };
            if let Some(mut s) = g.sessions.remove(&oldest) {
                if s.status == QrStatus::Approved && s.delivered_at.is_none() {
                    if let Some(t) = s.token.take() {
                        revoke.push(t);
                    }
                }
            }
        }
        g.next_seq += 1;
        let seq = g.next_seq;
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
                delivered_at: None,
                seq,
            },
        );
    }
    if !revoke.is_empty() {
        revoke_tokens(&st, &revoke);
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

// ---------------------------------------------------------------- 轮询状态 / 撤销（未登录端调用）

/// 轮询第一段（持锁只读）得到的决策
enum PollStep {
    Expired,
    Active(JsonValue),
    /// 交付 token：`first = true` 表示首次交付（随后记录 delivered_at）；false 表示重复窗口内的幂等重试
    Deliver { sess: QrSession, first: bool },
    /// 已交付且超过幂等窗口 / 异常过期：销毁登录码（已交付的会话仍有效）
    DropSession,
}

async fn qr_poll(State(st): State<AppState>, headers: HeaderMap, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    sweep_and_revoke(&st, now);

    let step = {
        let g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
        match g.sessions.get(&code) {
            None => PollStep::Expired,
            Some(s) if now >= s.expires_at => PollStep::DropSession,
            Some(s) => match s.status {
                QrStatus::Pending => PollStep::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device,
                    "expiresAt": s.expires_at,
                    "expiresIn": s.expires_at - now
                })),
                QrStatus::Scanned => PollStep::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device,
                    "expiresAt": s.expires_at,
                    "expiresIn": s.expires_at - now,
                    "approver": { "username": s.approver_name.clone().unwrap_or_default() }
                })),
                QrStatus::Denied => PollStep::Active(json!({
                    "status": s.status.as_str(),
                    "kind": s.kind,
                    "device": s.device
                })),
                QrStatus::Approved => match s.delivered_at {
                    None => PollStep::Deliver { sess: s.clone(), first: true },
                    Some(first) if now - first <= repeat_window() => PollStep::Deliver { sess: s.clone(), first: false },
                    Some(_) => PollStep::DropSession,
                },
            },
        }
    };

    match step {
        PollStep::Active(v) => Ok(ok(v)),
        PollStep::Expired => Ok(ok(json!({ "status": "expired" }))),
        PollStep::DropSession => {
            let dropped = {
                let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
                g.sessions.remove(&code)
            };
            if let Some(mut s) = dropped {
                if s.status == QrStatus::Approved && s.delivered_at.is_none() {
                    if let Some(t) = s.token.take() {
                        revoke_tokens(&st, &[t]);
                    }
                }
            }
            Ok(ok(json!({ "status": "expired" })))
        }
        PollStep::Deliver { sess, first } => {
            let token = sess.token.clone().unwrap_or_default();
            if first {
                let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
                if let Some(x) = g.sessions.get_mut(&code) {
                    x.delivered_at = Some(now);
                }
            }
            let user = match user_json(&st, sess.user_id.as_deref().unwrap_or("")) {
                Ok(u) => u,
                Err(e) => {
                    // 账号在确认后被删除等异常：销毁登录码并撤销尚未成功交付的会话
                    {
                        let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
                        g.sessions.remove(&code);
                    }
                    if first && !token.is_empty() {
                        revoke_tokens(&st, &[token]);
                    }
                    return Err(e);
                }
            };
            // 有效登录：让服务端从本次请求的 Host 学习公网地址（与密码登录一致）
            crate::network::observe_request(&st, &headers);
            tracing::info!(
                "扫码登录：登录码 {} {}（{} / {}）",
                short(&code),
                if first { "已交付会话" } else { "重复交付会话（幂等重试）" },
                sess.kind,
                sess.device
            );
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

/// 未登录端主动撤销登录码（刷新二维码 / 离开页面时调用）：旧码立即失效；已签发但尚未取走的会话一并撤销；已取走的会话不受影响
async fn qr_revoke(State(st): State<AppState>, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let code = code.trim().to_string();
    let removed = {
        let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
        g.sessions.remove(&code)
    };
    let mut revoked_session = false;
    if let Some(mut s) = removed {
        if s.status == QrStatus::Approved && s.delivered_at.is_none() {
            if let Some(t) = s.token.take() {
                revoke_tokens(&st, &[t]);
                revoked_session = true;
            }
        }
        tracing::info!(
            "扫码登录：发起端撤销登录码 {}{}",
            short(&code),
            if revoked_session { "（同时撤销未取走的会话）" } else { "" }
        );
    }
    Ok(ok(json!({ "revoked": true })))
}

// ---------------------------------------------------------------- 手机端：扫码 / 确认 / 拒绝（需已登录）

/// 手机端扫到登录码：标记「已扫码待确认」，返回发起端信息给确认页展示。
/// 同一账号重复扫码幂等；已被其他账号扫过的码不允许抢占（409），需等原账号确认 / 拒绝或过期。
async fn qr_scan(State(st): State<AppState>, user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    sweep_and_revoke(&st, now);
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    let Some(s) = g.sessions.get_mut(&code) else {
        return Err(AppError::not_found("二维码已失效，请刷新后重新扫码"));
    };
    match s.status {
        QrStatus::Approved => return Err(AppError::conflict("该二维码已确认登录，无需重复操作")),
        QrStatus::Denied => return Err(AppError::bad_request("该二维码已被拒绝，请在发起端刷新后重试")),
        QrStatus::Scanned if s.approver_id.as_deref() != Some(user.user_id.as_str()) => {
            return Err(AppError::conflict("该二维码已被其他账号扫描，请重新扫码"));
        }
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

/// 手机端确认授权：给发起端签发会话 token（同一账号、同一套 sessions 表，与密码登录等价）。
/// 确认后顺延有效期到 now + 交付宽限，保证发起端下一次轮询一定能取到。
async fn qr_approve(State(st): State<AppState>, user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    let token = new_token();
    sweep_and_revoke(&st, now);
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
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
        s.delivered_at = None;
        // 交付宽限：临近过期才确认的码也留足时间让发起端取走
        s.expires_at = s.expires_at.max(now + delivery_grace());
    }
    drop(g);
    tracing::info!("扫码登录：{} 确认授权登录（{} / {}）", user.username, kind, device);
    Ok(ok(json!({ "status": QrStatus::Approved.as_str(), "device": device, "kind": kind })))
}

/// 手机端拒绝授权：只有扫码的账号本人可以拒绝（未扫码的码请用发起端刷新 / 关闭页面作废）
async fn qr_deny(State(st): State<AppState>, user: AuthUser, Path(code): Path<String>) -> AppResult<Json<JsonValue>> {
    let now = now_secs();
    let code = code.trim().to_string();
    sweep_and_revoke(&st, now);
    let mut g = st.qr_login.lock().unwrap_or_else(|e| e.into_inner());
    let Some(s) = g.sessions.get_mut(&code) else {
        return Err(AppError::not_found("二维码已失效，请刷新后重新扫码"));
    };
    match s.status {
        QrStatus::Approved => return Err(AppError::conflict("该二维码已确认登录，无法再拒绝")),
        QrStatus::Denied => return Ok(ok(json!({ "status": QrStatus::Denied.as_str() }))),
        QrStatus::Pending => return Err(AppError::bad_request("请先扫码后再拒绝")),
        QrStatus::Scanned if s.approver_id.as_deref() != Some(user.user_id.as_str()) => {
            return Err(AppError::conflict("该二维码已被其他账号扫描，无法拒绝"));
        }
        _ => {}
    }
    s.status = QrStatus::Denied;
    s.token = None;
    tracing::info!("扫码登录：{} 拒绝了登录码 {}", user.username, short(&code));
    Ok(ok(json!({ "status": QrStatus::Denied.as_str() })))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sess(status: QrStatus, expires_at: i64, token: Option<&str>, delivered_at: Option<i64>) -> QrSession {
        QrSession {
            expires_at,
            status,
            kind: "web".into(),
            device: "Chrome · Windows".into(),
            ip: "127.0.0.1".into(),
            approver_id: None,
            approver_name: None,
            user_id: None,
            token: token.map(|s| s.to_string()),
            delivered_at,
            seq: 0,
        }
    }

    #[test]
    fn sweep_revokes_only_undelivered_approved() {
        let mut m = HashMap::new();
        m.insert("pending".to_string(), sess(QrStatus::Pending, 10, None, None));
        m.insert("approved_undelivered".to_string(), sess(QrStatus::Approved, 10, Some("tok-a"), None));
        m.insert("approved_delivered".to_string(), sess(QrStatus::Approved, 10, Some("tok-b"), Some(8)));
        m.insert("alive".to_string(), sess(QrStatus::Approved, 20, Some("tok-c"), None));
        let revoke = sweep(&mut m, 15);
        assert_eq!(revoke, vec!["tok-a".to_string()]);
        assert!(m.contains_key("alive"));
        assert!(!m.contains_key("pending"));
        assert!(!m.contains_key("approved_delivered"));
    }

    #[test]
    fn short_code_prefix_is_eight_chars() {
        assert_eq!(short("0123456789abcdef"), "01234567");
    }
}
