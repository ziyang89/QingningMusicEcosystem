use std::collections::HashSet;

use axum::body::Body;
use axum::extract::{Path, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use rusqlite::types::Value;
use rusqlite::{params, params_from_iter, OptionalExtension};
use serde::Deserialize;
use serde_json::{json, Value as JsonValue};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio_stream::wrappers::ReceiverStream;
use tokio_util::io::ReaderStream;

use crate::auth::{client_ip, hash_password, new_token, prune_sessions, session_valid, token_from_headers, verify_password, AdminUser, AuthUser};
use crate::cover::{find_cover_file, is_valid_cover_id, make_thumb};
use crate::error::{AppError, AppResult};
use crate::library;
use crate::models::{now_secs, track_from_row, AlbumDto, ArtistDto, TrackDto, TRACK_COLS};
use crate::online;
use crate::state::AppState;
use crate::xiaomi;

fn ok(data: JsonValue) -> Json<JsonValue> {
    Json(json!({ "code": 0, "msg": "ok", "data": data }))
}

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/v1/health", get(health))
        .route("/api/v1/client/version", get(client_version))
        .route("/api/v1/client/downloads", get(client_downloads))
        .route("/api/v1/ping", get(ping))
        .route("/api/v1/network", get(network_info))
        .route("/api/v1/network/settings", get(network_settings).put(network_settings_update))
        .route("/api/v1/setup/status", get(setup_status))
        .route("/api/v1/setup/account", post(setup_account))
        .route("/api/v1/setup/complete", post(setup_complete))
        .route("/api/v1/auth/login", post(login))
        .route("/api/v1/auth/logout", post(logout))
        .route("/api/v1/me", get(me))
        .route("/api/v1/me/profile", post(update_profile))
        .route("/api/v1/users", get(list_users).post(create_user))
        .route("/api/v1/users/{id}/password", post(reset_user_password))
        .route("/api/v1/users/{id}/role", post(set_user_role))
        .route("/api/v1/users/{id}/cast", post(set_user_cast))
        .route("/api/v1/users/{id}", delete(delete_user))
        .route("/api/v1/tracks", get(list_tracks))
        .route("/api/v1/tracks/{id}", get(get_track))
        .route("/api/v1/albums", get(list_albums))
        .route("/api/v1/albums/{id}", get(get_album))
        .route("/api/v1/artists", get(list_artists))
        .route("/api/v1/artists/{id}", get(get_artist))
        .route("/api/v1/artists/{id}/tracks", get(artist_tracks))
        .route("/api/v1/search", get(search))
        .route("/api/v1/stream/{id}", get(stream_audio))
        .route("/api/v1/transcode/{id}", get(transcode_audio))
        .route("/api/v1/cover/{id}", get(get_cover))
        .route("/api/v1/lyrics/{id}", get(get_lyrics))
        .route("/api/v1/favorites", get(list_favorites))
        .route("/api/v1/favorites/{track_id}", post(add_favorite).delete(remove_favorite))
        .route("/api/v1/history", get(list_history))
        .route("/api/v1/history/{track_id}", post(add_history))
        .route("/api/v1/library/scan", post(start_scan))
        .route("/api/v1/library/scan/cancel", post(cancel_scan))
        .route("/api/v1/library/dirs", get(list_dirs).post(add_dir))
        .route("/api/v1/library/dirs/remove", post(remove_dir))
        .route("/api/v1/library/enrich/status", get(enrich_status))
        .route("/api/v1/library/enrich/start", post(start_enrich))
        .route("/api/v1/library/enrich/cancel", post(cancel_enrich))
        .route("/api/v1/library/enrich/config", post(enrich_config))
        .route("/api/v1/tracks/{id}/enrich", post(enrich_track_now))
        .route("/api/v1/library/status", get(scan_status))
        .route("/api/v1/library/stats", get(stats))
        .route("/api/v1/cast/status", get(cast_status))
        .route("/api/v1/cast/live", get(cast_live))
        .route("/api/v1/cast/account", post(cast_login).delete(cast_logout))
        .route("/api/v1/cast/qr", post(cast_qr_start).get(cast_qr_status).delete(cast_qr_cancel))
        .route("/api/v1/cast/qr/poll", post(cast_qr_poll))
        .route("/api/v1/cast/captcha", post(cast_captcha))
        .route("/api/v1/cast/captcha/refresh", post(cast_captcha_refresh))
        .route("/api/v1/cast/verify", post(cast_verify))
        .route("/api/v1/cast/devices", get(cast_devices))
        .route("/api/v1/cast/device", post(cast_device))
        .route("/api/v1/cast/config", post(cast_config))
        .route("/api/v1/cast/play", post(cast_play))
        .route("/api/v1/cast/queue", post(cast_queue_set).get(cast_queue_get).delete(cast_queue_clear))
        .route("/api/v1/cast/pause", post(cast_pause))
        .route("/api/v1/cast/resume", post(cast_resume))
        .route("/api/v1/cast/stop", post(cast_stop))
        .route("/api/v1/cast/volume", post(cast_volume))
        .route("/api/v1/cast/audio/{token}", get(cast_audio))
        .route("/api/v1/tls", put(tls_upload).delete(tls_remove))
        .route("/api/v1/tls/status", get(tls_status))
        .merge(crate::social::router())
        .merge(crate::qrlogin::router())
}

// ---------------------------------------------------------------- system

fn no_store(mut resp: Response) -> Response {
    resp.headers_mut().insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    resp
}

/// 客户端版本检查（公开，0.3.6 起）：优先读 `data_dir/clients.json`（每次请求实时读取，改完即生效）。
/// 文件结构：`{ "<platform>": { "<channel>": { version, versionCode, url, notes, mandatory, sha256? } } }`，
/// platform ∈ tv / pad / car / phone / windows；channel 省略时为 release，找不到指定渠道时回落到 release。
///
/// 1.0.0 起：clients.json 缺失 / 损坏 / 没有对应平台条目时，自动从 GitHub Release 的 `versions.json`
/// 推导条目（见 `crate::update`，可用 `QN_VERSIONS_FALLBACK=off` 关闭）；`clients.json` 始终优先，
/// 可用来覆盖版本号 / 下载地址 / 说明 / 强制更新 / 灰度渠道。响应新增 `asset`、`sha256`、`source`
/// （`clients.json` 或 `github`，都没有时为空串）三个字段。
#[derive(Deserialize)]
struct ClientVersionQuery {
    platform: Option<String>,
    channel: Option<String>,
}

/// 解析某平台 / 渠道的版本条目：先读 `data_dir/clients.json`（每次请求实时读），
/// 没有时（且未关闭兜底）再从 GitHub Release `versions.json` 推导。返回 (条目, 来源)。
/// 平台 / 渠道先统一成规范名（pad / tv + legacy），并兼容旧键（hd / tvLegacy / tvlegacy）。
async fn client_entry(st: &AppState, platform: &str, channel: &str) -> (Option<JsonValue>, &'static str) {
    let (platform, channel) = crate::update::canonical_platform_channel(platform, channel);
    let (platform, channel) = (platform.as_str(), channel.as_str());
    let doc: Option<JsonValue> = std::fs::read(st.data_dir.join("clients.json"))
        .ok()
        .and_then(|b| serde_json::from_slice(&b).ok());
    let entry: Option<JsonValue> = doc
        .as_ref()
        .and_then(|d| crate::update::clients_lookup(d, platform, channel));
    if entry.is_some() {
        return (entry, "clients.json");
    }
    if crate::update::fallback_enabled() {
        if let Some(gh) = crate::update::github_versions().await {
            if let Some(e) = crate::update::entry_from_github(&gh, platform, channel) {
                return (Some(e), "github");
            }
        }
    }
    (None, "")
}

async fn client_version(State(st): State<AppState>, Query(q): Query<ClientVersionQuery>) -> AppResult<Response> {
    let raw_platform = q.platform.unwrap_or_default();
    let raw_platform = raw_platform.trim();
    if raw_platform.is_empty() || raw_platform.len() > 24 {
        return Err(AppError::bad_request("缺少 platform 参数（tv / pad / car / phone / windows）"));
    }
    let (platform, channel) = crate::update::canonical_platform_channel(raw_platform, q.channel.as_deref().unwrap_or(""));
    let (entry, source) = client_entry(&st, &platform, &channel).await;
    let text = |e: &JsonValue, k: &str| e.get(k).and_then(|v| v.as_str()).unwrap_or("").to_string();
    let (version, version_code, url, asset, notes, mandatory, sha256, size) = match entry.as_ref() {
        Some(e) => (
            text(e, "version"),
            e.get("versionCode").and_then(|v| v.as_i64()).unwrap_or(0),
            text(e, "url"),
            text(e, "asset"),
            text(e, "notes"),
            e.get("mandatory").and_then(|v| v.as_bool()).unwrap_or(false),
            text(e, "sha256").trim().to_ascii_lowercase(),
            e.get("size").and_then(|v| v.as_i64()).unwrap_or(0),
        ),
        None => (String::new(), 0, String::new(), String::new(), String::new(), false, String::new(), 0),
    };
    Ok(no_store(
        ok(json!({
            "platform": platform,
            "channel": channel,
            "available": entry.is_some(),
            "version": version,
            "versionCode": version_code,
            "url": url,
            "asset": asset,
            "size": size,
            "notes": notes,
            "mandatory": mandatory,
            "sha256": sha256,
            "source": source,
        }))
        .into_response(),
    ))
}

/// 客户端下载列表（公开，1.0.0 起）：Web 端「设置 → 客户端下载」卡片的数据源。
/// 与 `/api/v1/client/version` 同一套解析（`clients.json` 优先 → GitHub `versions.json` 兜底），
/// 固定给出 6 个客户端（Windows / 手机 / 平板 / TV / TV 兼容版 / 车机）与飞牛 NAS 服务端 fpk 的下载地址，
/// 链接均为 `releases/latest/download/<asset>`，发新版无需改前端。
async fn client_downloads(State(st): State<AppState>) -> AppResult<Response> {
    // (platform, channel, key, 名称, 类型说明, 小标签)
    const ITEMS: [(&str, &str, &str, &str, &str, &str); 6] = [
        ("windows", "release", "windows", "Windows 桌面端", "MSI 安装包", ""),
        ("phone", "release", "phone", "Android 手机端", "APK", ""),
        ("pad", "release", "pad", "Android 平板端", "APK", ""),
        ("tv", "release", "tv", "Android TV 端", "APK", ""),
        ("tv", "legacy", "tvLegacy", "TV 兼容版", "APK", "Android 5/6 老电视"),
        ("car", "release", "car", "Android 车机端", "APK", ""),
    ];
    let mut items = Vec::with_capacity(ITEMS.len());
    for (platform, channel, key, name, hint, tag) in ITEMS {
        let (entry, source) = client_entry(&st, platform, channel).await;
        let text = |k: &str| entry.as_ref().and_then(|e| e.get(k)).and_then(|v| v.as_str()).unwrap_or("").to_string();
        let url = text("url");
        let available = entry.is_some() && !url.is_empty();
        items.push(json!({
            "platform": key,
            "name": name,
            "hint": hint,
            "tag": tag,
            "available": available,
            "version": text("version"),
            "versionCode": entry.as_ref().and_then(|e| e.get("versionCode")).and_then(|v| v.as_i64()).unwrap_or(0),
            "size": entry.as_ref().and_then(|e| e.get("size")).and_then(|v| v.as_i64()).unwrap_or(0),
            "asset": text("asset"),
            "url": if available { url } else { String::new() },
            "sha256": text("sha256").trim().to_ascii_lowercase(),
            "source": source,
        }));
    }
    // 飞牛 NAS 服务端 fpk：优先 versions.json 的 server 条目；没有时用本进程版本拼出约定附件名
    let mut server = json!({
        "name": "飞牛 NAS 服务端",
        "hint": "fpk",
        "version": env!("CARGO_PKG_VERSION"),
        "size": 0,
        "url": format!("{}QingNingMusic_{}_x86.fpk", crate::update::ASSET_BASE, env!("CARGO_PKG_VERSION")),
        "asset": format!("QingNingMusic_{}_x86.fpk", env!("CARGO_PKG_VERSION")),
    });
    if crate::update::fallback_enabled() {
        if let Some(gh) = crate::update::github_versions().await {
            if let Some(sv) = crate::update::server_from_github(&gh) {
                server = json!({
                    "name": "飞牛 NAS 服务端",
                    "hint": "fpk",
                    "version": sv["version"],
                    "size": sv["size"],
                    "url": sv["url"],
                    "asset": sv["asset"],
                });
            }
        }
    }
    Ok(no_store(
        ok(json!({
            "releaseUrl": "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest",
            "siteUrl": SITE_URL,
            "backupUrl": backup_download_url(),
            "items": items,
            "server": server,
        }))
        .into_response(),
    ))
}

/// 项目介绍页（GitHub Pages 宣传站，1.0.1 起 Web 端「设置 → 关于」展示）
pub(crate) const SITE_URL: &str = "https://ziyang89.github.io/QingningMusicEcosystem/";

/// 备用下载地址（百度网盘分享，1.0.1 起 Web 端「客户端下载」卡片展示）。
/// 可用环境变量 `QN_BACKUP_URL` 覆盖；设为空串则前端不显示该链接。
fn backup_download_url() -> String {
    match std::env::var("QN_BACKUP_URL") {
        Ok(v) => v.trim().to_string(),
        Err(_) => "https://pan.baidu.com/s/5EntiWanq04YJPX-UEcZxBA?".to_string(),
    }
}

/// 极小响应体的探针接口（无需登录）：客户端用它测往返时延、并核对返回的 serverId 是否是同一台服务端
async fn ping(State(st): State<AppState>) -> Response {
    no_store(Json(json!({ "ok": true, "serverId": st.net.server_id, "ts": crate::network::now_ms() })).into_response())
}

/// 网络信息（无需登录）：serverId、显示名、版本、全部可用端点（LAN 在前，公网在后）。
/// 客户端只要连上任意一个已知地址，就能从这里拿到这台服务端的其余地址。
/// 若请求带了有效登录凭证（Bearer / Cookie / ?token=），同样参与公网地址学习/刷新
async fn network_info(State(st): State<AppState>, headers: HeaderMap, Query(q): Query<std::collections::HashMap<String, String>>) -> Response {
    if let Some(tok) = token_from_headers(&headers, q.get("token").map(|s| s.as_str())) {
        if session_valid(&st, &tok) {
            crate::network::observe_request(&st, &headers);
        }
    }
    no_store(Json(st.net.info_json()).into_response())
}

fn net_settings_json(st: &AppState) -> JsonValue {
    let s = st.net.settings();
    json!({
        "name": st.net.name(),
        "customName": s.name,
        "defaultName": st.net.default_name,
        "publicUrl": st.net.public_url(),
        "customPublicUrl": s.public_url,
        "defaultPublicUrl": st.net.default_public_url,
        "learnedPublicUrl": s.observed_url,
        "learnedSeenAt": s.observed_seen_at,
        "learnedHistory": s.observed_history,
        "discover": s.discover,
        "discoverPort": if st.net.discover_enabled() { st.net.discover_port } else { 0 },
        "externalAccess": s.external_access,
        "serverId": st.net.server_id,
    })
}

/// 网络设置（登录可读）
async fn network_settings(State(st): State<AppState>, _u: AuthUser) -> AppResult<Json<JsonValue>> {
    Ok(ok(net_settings_json(&st)))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct NetSettingsReq {
    name: Option<String>,
    public_url: Option<String>,
    discover: Option<bool>,
    /// 是否允许外网访问（默认关闭）；切换会即时重绑监听地址，无需重启
    external_access: Option<bool>,
}

/// 修改网络设置（管理员）：显示名 / 公网地址（空串=清空为默认）/ 是否开启 UDP 局域网发现 / 是否允许外网访问
async fn network_settings_update(
    State(st): State<AppState>,
    _a: AdminUser,
    Json(req): Json<NetSettingsReq>,
) -> AppResult<Json<JsonValue>> {
    let mut s = st.net.settings();
    if let Some(n) = req.name {
        let n = n.trim();
        if n.chars().count() > 40 {
            return Err(AppError::bad_request("显示名过长（最多 40 字）"));
        }
        s.name = n.to_string();
    }
    if let Some(u) = req.public_url {
        s.public_url = crate::network::normalize_public_url(&u).map_err(AppError::bad_request)?;
    }
    if let Some(d) = req.discover {
        s.discover = d;
    }
    let prev_ext = s.external_access;
    if let Some(ext) = req.external_access {
        s.external_access = ext;
    }
    let ext_changed = s.external_access != prev_ext;
    if ext_changed {
        // 先按新状态重绑监听（失败则不改配置、原监听已自动回滚）
        let ctl = st
            .bind
            .get()
            .cloned()
            .ok_or_else(|| AppError::internal("监听控制器未就绪"))?;
        let addrs = ctl
            .apply(s.external_access)
            .await
            .map_err(|e| AppError::internal(format!("切换外网访问失败：{e}")))?;
        tracing::info!(
            "外网访问已{}：监听 {}",
            if s.external_access { "开启（所有接口，含公网 IPv6 / IPv4）" } else { "关闭（仅本机与局域网地址）" },
            addrs.join(" / ")
        );
    }
    if let Err(e) = crate::network::save_settings(&st.data_dir, &s) {
        if ext_changed {
            // 写盘失败：把监听恢复回原状态
            if let Some(ctl) = st.bind.get() {
                let _ = ctl.apply(prev_ext).await;
            }
        }
        return Err(AppError::bad_request(e));
    }
    *st.net.settings.lock().unwrap_or_else(|e| e.into_inner()) = s.clone();
    tracing::info!(
        "网络设置已更新：显示名「{}」 公网地址={:?} 发现={} 外网访问={}",
        st.net.name(),
        st.net.public_url(),
        s.discover,
        s.external_access
    );
    Ok(ok(net_settings_json(&st)))
}

fn tls_files(st: &AppState) -> (std::path::PathBuf, std::path::PathBuf) {
    match (&st.cfg.tls_cert, &st.cfg.tls_key) {
        (Some(c), Some(k)) => (c.clone(), k.clone()),
        _ => (st.data_dir.join("cert.pem"), st.data_dir.join("key.pem")),
    }
}

/// HTTPS 状态（登录可看）：是否已启用、证书/私钥文件位置
async fn tls_status(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    let (cp, kp) = tls_files(&st);
    Ok(ok(json!({
        "enabled": crate::tls::is_enabled(),
        "certPath": cp.to_string_lossy(),
        "keyPath": kp.to_string_lossy(),
        "certExists": cp.is_file(),
        "keyExists": kp.is_file(),
    })))
}

#[derive(Deserialize)]
struct TlsUploadReq {
    cert: String,
    key: String,
}

/// 上传证书与私钥（PEM 文本，管理员）：校验通过后写入 data 目录并立即生效（无需重启），重启后自动重新加载
async fn tls_upload(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<TlsUploadReq>) -> AppResult<Json<JsonValue>> {
    let cfg = crate::tls::build_server_config(&req.cert, &req.key).map_err(AppError::bad_request)?;
    let (cp, kp) = tls_files(&st);
    std::fs::write(&cp, req.cert.as_bytes()).map_err(|e| AppError::bad_request(format!("写入证书失败：{e}")))?;
    std::fs::write(&kp, req.key.as_bytes()).map_err(|e| AppError::bad_request(format!("写入私钥失败：{e}")))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&kp, std::fs::Permissions::from_mode(0o600));
    }
    crate::tls::install(cfg);
    tracing::info!("HTTPS 已启用（设置页上传证书）");
    Ok(ok(json!({ "enabled": true })))
}

/// 关闭 HTTPS（管理员）：删除保存的证书/私钥并停用
async fn tls_remove(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let (cp, kp) = tls_files(&st);
    let _ = std::fs::remove_file(&cp);
    let _ = std::fs::remove_file(&kp);
    crate::tls::disable();
    tracing::info!("HTTPS 已关闭（仅提供 HTTP）");
    Ok(ok(json!({ "enabled": false })))
}

async fn health(State(st): State<AppState>, headers: HeaderMap) -> Json<JsonValue> {
    // 音乐目录绝对路径只对已登录请求返回，未登录时不下发本机路径信息
    let authed = token_from_headers(&headers, None).map(|tok| session_valid(&st, &tok)).unwrap_or(false);
    let dirs: Vec<String> = if authed {
        st.current_dirs().iter().map(|p| library::path_string(p)).collect()
    } else {
        Vec::new()
    };
    ok(json!({
        "name": "qingning-music",
        "version": env!("CARGO_PKG_VERSION"),
        "time": now_secs(),
        "musicDirs": dirs,
        "transcode": st.cfg.transcode_enabled,
        "onlineMeta": st.online_enabled(),
    }))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct LoginReq {
    username: String,
    password: String,
    #[serde(default)]
    device_id: String,
}

async fn login(State(st): State<AppState>, headers: HeaderMap, Json(req): Json<LoginReq>) -> AppResult<Response> {
    let username = req.username.trim().to_string();
    if username.is_empty() || req.password.is_empty() {
        return Err(AppError::bad_request("请输入用户名和密码"));
    }
    // 登录失败限流：同一用户名 5 分钟内连续失败 8 次后暂时锁定，防暴力猜密码
    const LOGIN_MAX_FAIL: u32 = 8;
    const LOGIN_WINDOW_SECS: i64 = 300;
    let now = now_secs();
    {
        let mut m = st.login_fail.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(&(cnt, first)) = m.get(&username) {
            if now - first >= LOGIN_WINDOW_SECS {
                m.remove(&username);
            } else if cnt >= LOGIN_MAX_FAIL {
                let wait = (LOGIN_WINDOW_SECS - (now - first)).max(1);
                return Err(AppError::too_many_requests(format!("登录尝试过于频繁，请 {} 秒后再试", wait)));
            }
        }
    }
    // 同一来源 IP 5 分钟内连续失败 20 次也锁定（防换用户名撞库 / 分布式猜同一个词表）
    const LOGIN_IP_MAX_FAIL: u32 = 20;
    let ip = client_ip(&headers);
    {
        let mut m = st.login_fail_ip.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(&(cnt, first)) = m.get(&ip) {
            if now - first >= LOGIN_WINDOW_SECS {
                m.remove(&ip);
            } else if cnt >= LOGIN_IP_MAX_FAIL {
                let wait = (LOGIN_WINDOW_SECS - (now - first)).max(1);
                return Err(AppError::too_many_requests(format!("该网络登录尝试过于频繁，请 {} 秒后再试", wait)));
            }
        }
    }
    let note_fail = |st: &AppState| {
        {
            let mut m = st.login_fail.lock().unwrap_or_else(|e| e.into_inner());
            if m.len() > 2000 {
                m.retain(|_, (_, first)| now - *first < LOGIN_WINDOW_SECS);
            }
            let e = m.entry(username.clone()).or_insert((0, now));
            if now - e.1 >= LOGIN_WINDOW_SECS {
                *e = (0, now);
            }
            e.0 += 1;
        }
        {
            let mut m = st.login_fail_ip.lock().unwrap_or_else(|e| e.into_inner());
            if m.len() > 5000 {
                m.retain(|_, (_, first)| now - *first < LOGIN_WINDOW_SECS);
            }
            let e = m.entry(ip.clone()).or_insert((0, now));
            if now - e.1 >= LOGIN_WINDOW_SECS {
                *e = (0, now);
            }
            e.0 += 1;
        }
    };
    let row = st
        .db
        .call(|c| {
            c.query_row(
                "SELECT id, username, password_hash, is_admin, is_owner, display_name, avatar, cast_enabled FROM users WHERE username = ?1",
                [&username],
                |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, i64>(3)?, r.get::<_, i64>(4)?, r.get::<_, String>(5)?, r.get::<_, Option<String>>(6)?, r.get::<_, i64>(7)?)),
            )
            .optional()
        })
        .map_err(AppError::from)?;
    let Some((id, uname, hash, is_admin, is_owner, display_name, avatar, cast_enabled)) = row else {
        note_fail(&st);
        return Err(AppError::unauthorized("用户名或密码错误"));
    };
    let pw = req.password.clone();
    let valid = tokio::task::spawn_blocking(move || verify_password(&hash, &pw)).await.unwrap_or(false);
    if !valid {
        note_fail(&st);
        return Err(AppError::unauthorized("用户名或密码错误"));
    }
    st.login_fail.lock().unwrap_or_else(|e| e.into_inner()).remove(&username);
    st.login_fail_ip.lock().unwrap_or_else(|e| e.into_inner()).remove(&ip);
    let token = new_token();
    let now = now_secs();
    // 设备标识只做展示/排障用：限制长度与字符集，避免任意大字段入库
    let device: String = req.device_id.trim().chars().filter(|c| !c.is_control()).take(64).collect();
    st.db.call(|c| {
        c.execute(
            "INSERT INTO sessions(token, user_id, device_id, created_at, last_seen_at) VALUES (?1, ?2, ?3, ?4, ?4)",
            params![token, id, device, now],
        )
    })?;
    prune_sessions(&st, &id);
    // 登录成功即带有效身份：从本次请求的 Host 学习公网地址
    crate::network::observe_request(&st, &headers);
    let cookie = format!("qn_token={token}; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000");
    let display = effective_display_name(&display_name, &uname);
    let mut resp = ok(json!({
        "token": token,
        "user": { "id": id, "username": uname, "displayName": display, "avatar": avatar.unwrap_or_default(), "isAdmin": is_admin != 0, "isOwner": is_owner != 0, "castEnabled": is_owner != 0 || cast_enabled != 0 }
    }))
    .into_response();
    if let Ok(v) = HeaderValue::from_str(&cookie) {
        resp.headers_mut().insert(header::SET_COOKIE, v);
    }
    Ok(resp)
}

// ---------------------------------------------------------------- 首次安装引导（1.0.2 起，见 setup.rs）

fn setup_user_count(st: &AppState) -> AppResult<i64> {
    Ok(st.db.call(|c| c.query_row("SELECT COUNT(*) FROM users", [], |r| r.get(0)))?)
}

/// 首次引导状态（公开，`no-store`）：
/// - `needsAccount`：系统里还没有任何账号 → Web 端先显示「设置管理员账号密码」；
/// - `needsCast`：通过引导建好账号、但第 2 步「绑定小爱音箱」还没完成或跳过；
/// - `defaultUsername`：建议的管理员用户名（来自 `--admin-user` / `QN_ADMIN_USER`，默认 admin）。
async fn setup_status(State(st): State<AppState>) -> AppResult<Response> {
    let count = setup_user_count(&st)?;
    let pending = count > 0 && crate::setup::pending_cast(&st.data_dir);
    Ok(no_store(
        ok(json!({
            "needsAccount": count == 0,
            "needsCast": pending,
            "defaultUsername": st.cfg.admin_user,
        }))
        .into_response(),
    ))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SetupAccountReq {
    username: String,
    password: String,
    #[serde(default)]
    device_id: String,
}

/// 首次引导第 1 步：创建最高权限管理员账号并直接登录（返回 token 与 user，同时写 Cookie）。
/// 仅当系统里还没有任何账号时可调用；再次调用返回 400「已完成初始化，请直接登录」。
async fn setup_account(State(st): State<AppState>, headers: HeaderMap, Json(req): Json<SetupAccountReq>) -> AppResult<Response> {
    if setup_user_count(&st)? > 0 {
        return Err(AppError::bad_request("已完成初始化，请直接登录"));
    }
    let username = validate_username(&req.username).map_err(AppError::bad_request)?;
    validate_password(&req.password).map_err(AppError::bad_request)?;
    let pw = req.password.clone();
    let hash = tokio::task::spawn_blocking(move || hash_password(&pw))
        .await
        .map_err(|e| AppError::internal(format!("密码加密失败: {e}")))?
        .map_err(|e| AppError::internal(e.message))?;
    let id = uuid::Uuid::new_v4().simple().to_string();
    let now = now_secs();
    // 并发保护：在同一事务里再确认一次 users 为空，避免两个请求同时初始化出两个管理员
    let inserted = st.db.call(|c| {
        let n: i64 = c.query_row("SELECT COUNT(*) FROM users", [], |r| r.get(0))?;
        if n > 0 {
            return Ok(false);
        }
        c.execute(
            "INSERT INTO users(id, username, password_hash, is_admin, is_owner, display_name, avatar, created_at) VALUES (?1, ?2, ?3, 1, 1, '', '', ?4)",
            params![id, username, hash, now],
        )?;
        Ok::<bool, rusqlite::Error>(true)
    })?;
    if !inserted {
        return Err(AppError::bad_request("已完成初始化，请直接登录"));
    }
    crate::setup::save(&st.data_dir, &crate::setup::SetupState { pending_cast: true, completed_at: 0 })
        .map_err(AppError::internal)?;
    let token = new_token();
    let device: String = req.device_id.trim().chars().filter(|c| !c.is_control()).take(64).collect();
    st.db.call(|c| {
        c.execute(
            "INSERT INTO sessions(token, user_id, device_id, created_at, last_seen_at) VALUES (?1, ?2, ?3, ?4, ?4)",
            params![token, id, device, now],
        )
    })?;
    crate::network::observe_request(&st, &headers);
    tracing::info!("首次引导：已创建管理员账号「{}」", username);
    let cookie = format!("qn_token={token}; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000");
    let mut resp = ok(json!({
        "token": token,
        "user": { "id": id, "username": username, "displayName": username, "avatar": "", "isAdmin": true, "isOwner": true }
    }))
    .into_response();
    if let Ok(v) = HeaderValue::from_str(&cookie) {
        resp.headers_mut().insert(header::SET_COOKIE, v);
    }
    Ok(resp)
}

#[derive(Deserialize)]
struct SetupCompleteReq {
    #[serde(default)]
    skipped: bool,
}

/// 首次引导第 2 步结束：已绑定小爱音箱（`skipped=false`）或选择跳过（`skipped=true`）。
/// 需要管理员登录；清除 `setup.json` 的待完成标记，之后 Web 端直接进入主界面。
async fn setup_complete(State(st): State<AppState>, user: AuthUser, Json(req): Json<SetupCompleteReq>) -> AppResult<Json<JsonValue>> {
    if !user.is_admin {
        return Err(AppError::forbidden("只有管理员可以完成首次引导"));
    }
    crate::setup::save(&st.data_dir, &crate::setup::SetupState { pending_cast: false, completed_at: now_secs() })
        .map_err(AppError::internal)?;
    tracing::info!("首次引导完成（{}）", if req.skipped { "跳过小爱音箱绑定" } else { "已绑定小爱音箱" });
    Ok(ok(json!({ "ok": true, "skipped": req.skipped })))
}

async fn logout(State(st): State<AppState>, headers: HeaderMap) -> AppResult<Response> {
    if let Some(t) = token_from_headers(&headers, None) {
        let _ = st.db.call(|c| c.execute("DELETE FROM sessions WHERE token = ?1", [&t]));
    }
    let mut resp = ok(json!({ "ok": true })).into_response();
    resp.headers_mut().insert(header::SET_COOKIE, HeaderValue::from_static("qn_token=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0"));
    Ok(resp)
}

// ---------------------------------------------------------------- 账号与个人资料

pub(crate) fn effective_display_name(stored: &str, username: &str) -> String {
    let t = stored.trim();
    if t.is_empty() { username.to_string() } else { t.to_string() }
}

fn validate_username(raw: &str) -> Result<String, String> {
    let u = raw.trim();
    let n = u.chars().count();
    if !(2..=24).contains(&n) {
        return Err("用户名长度需为 2–24 个字符".into());
    }
    if u.chars().any(|c| c.is_control() || c.is_whitespace() || matches!(c, '/' | '\\' | ':' | '@' | '"' | '\'' | '<' | '>' | '&' | '=' | '?' | '#')) {
        return Err("用户名不能包含空格或特殊符号（/ : @ 等）".into());
    }
    Ok(u.to_string())
}

pub(crate) fn validate_password(raw: &str) -> Result<(), String> {
    let n = raw.chars().count();
    if !(6..=64).contains(&n) {
        return Err("密码长度需为 6–64 位".into());
    }
    Ok(())
}

fn validate_display_name(raw: &str) -> Result<String, String> {
    let v = raw.trim();
    if v.chars().count() > 24 {
        return Err("昵称最多 24 个字符".into());
    }
    if v.chars().any(|c| c.is_control()) {
        return Err("昵称包含非法字符".into());
    }
    Ok(v.to_string())
}

/// 头像只接受前端压缩后的 data URL（png/jpeg/webp，≤ 300KB 左右），空串表示用首字母头像
fn validate_avatar(raw: &str) -> Result<String, String> {
    let v = raw.trim();
    if v.is_empty() {
        return Ok(String::new());
    }
    let Some((head, b64)) = v.split_once(";base64,") else {
        return Err("头像格式不正确".into());
    };
    if !matches!(head, "data:image/png" | "data:image/jpeg" | "data:image/webp") {
        return Err("头像仅支持 PNG / JPEG / WebP 图片".into());
    }
    if b64.len() > 420_000 {
        return Err("头像图片太大，请换一张小一点的".into());
    }
    if b64.is_empty() || !b64.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'/' | b'=')) {
        return Err("头像数据损坏，请重新选择图片".into());
    }
    Ok(v.to_string())
}

fn is_owner_user(st: &AppState, user_id: &str) -> AppResult<bool> {
    let v: Option<i64> = st.db.call(|c| c.query_row("SELECT is_owner FROM users WHERE id = ?1", [user_id], |r| r.get(0)).optional())?;
    Ok(v.unwrap_or(0) != 0)
}

fn user_public_at(st: &AppState, id: &str) -> AppResult<Option<JsonValue>> {
    let row = st.db.call(|c| {
        c.query_row(
            "SELECT id, username, display_name, avatar, is_admin, is_owner, created_at, cast_enabled FROM users WHERE id = ?1",
            [id],
            |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, Option<String>>(3)?,
                    r.get::<_, i64>(4)?,
                    r.get::<_, i64>(5)?,
                    r.get::<_, i64>(6)?,
                    r.get::<_, i64>(7)?,
                ))
            },
        )
        .optional()
    })?;
    Ok(row.map(|(id, username, dn, avatar, is_admin, is_owner, created_at, cast_enabled)| {
        let display = effective_display_name(&dn, &username);
        json!({
            "id": id,
            "username": username,
            "displayName": display,
            "avatar": avatar.unwrap_or_default(),
            "isAdmin": is_admin != 0,
            "isOwner": is_owner != 0,
            "castEnabled": is_owner != 0 || cast_enabled != 0,
            "createdAt": created_at,
        })
    }))
}

async fn me(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    let count: i64 = st.db.call(|c| c.query_row("SELECT COUNT(*) FROM favorites WHERE user_id = ?1", [&user.user_id], |r| r.get(0)))?;
    let u = user_public_at(&st, &user.user_id)?.unwrap_or_else(|| json!({ "id": user.user_id, "username": user.username, "displayName": user.username, "avatar": "", "isAdmin": user.is_admin, "isOwner": false }));
    Ok(ok(json!({ "user": u, "favoriteCount": count })))
}

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct ProfileReq {
    display_name: Option<String>,
    avatar: Option<String>,
}

/// 所有登录用户都可以改自己的昵称和头像
async fn update_profile(State(st): State<AppState>, user: AuthUser, Json(req): Json<ProfileReq>) -> AppResult<Json<JsonValue>> {
    if let Some(dn) = req.display_name.as_deref() {
        let v = validate_display_name(dn).map_err(AppError::bad_request)?;
        st.db.call(|c| c.execute("UPDATE users SET display_name = ?1 WHERE id = ?2", params![v, user.user_id]))?;
    }
    if let Some(av) = req.avatar.as_deref() {
        let v = validate_avatar(av).map_err(AppError::bad_request)?;
        st.db.call(|c| c.execute("UPDATE users SET avatar = ?1 WHERE id = ?2", params![v, user.user_id]))?;
    }
    let u = user_public_at(&st, &user.user_id)?.ok_or_else(|| AppError::not_found("账号不存在"))?;
    Ok(ok(json!({ "user": u })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CreateUserReq {
    username: String,
    password: String,
    #[serde(default)]
    display_name: String,
    #[serde(default)]
    is_admin: bool,
}

/// 账号列表（仅管理员）：带收藏数、播放次数、最近活跃时间
async fn list_users(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let users: Vec<JsonValue> = st.db.call(|c| {
        let mut stmt = c.prepare(
            "SELECT u.id, u.username, u.display_name, u.avatar, u.is_admin, u.is_owner, u.cast_enabled, u.created_at, \
             (SELECT COUNT(*) FROM favorites f WHERE f.user_id = u.id), \
             (SELECT COUNT(*) FROM play_history h WHERE h.user_id = u.id), \
             (SELECT COALESCE(MAX(s.last_seen_at), 0) FROM sessions s WHERE s.user_id = u.id) \
             FROM users u ORDER BY u.is_owner DESC, u.created_at ASC, u.username ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, Option<String>>(3)?,
                r.get::<_, i64>(4)?,
                r.get::<_, i64>(5)?,
                r.get::<_, i64>(6)?,
                r.get::<_, i64>(7)?,
                r.get::<_, i64>(8)?,
                r.get::<_, i64>(9)?,
                r.get::<_, i64>(10)?,
            ))
        })?;
        let mut v = Vec::new();
        for x in rows {
            let (id, username, dn, avatar, is_admin, is_owner, cast_enabled, created_at, favs, plays, seen) = x?;
            let display = effective_display_name(&dn, &username);
            v.push(json!({
                "id": id,
                "username": username,
                "displayName": display,
                "avatar": avatar.unwrap_or_default(),
                "isAdmin": is_admin != 0,
                "isOwner": is_owner != 0,
                "castEnabled": is_owner != 0 || cast_enabled != 0,
                "createdAt": created_at,
                "favoriteCount": favs,
                "playCount": plays,
                "lastSeenAt": seen,
            }));
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "users": users, "total": users.len() })))
}

/// 新增账号（仅管理员）
async fn create_user(State(st): State<AppState>, admin: AdminUser, Json(req): Json<CreateUserReq>) -> AppResult<Json<JsonValue>> {
    if req.is_admin && !is_owner_user(&st, &admin.0.user_id)? {
        return Err(AppError::forbidden("只有最高权限管理员可以新增管理员账号"));
    }
    let username = validate_username(&req.username).map_err(AppError::bad_request)?;
    validate_password(&req.password).map_err(AppError::bad_request)?;
    let display = validate_display_name(&req.display_name).map_err(AppError::bad_request)?;
    let exists: Option<String> = st.db.call(|c| c.query_row("SELECT id FROM users WHERE username = ?1", [&username], |r| r.get(0)).optional())?;
    if exists.is_some() {
        return Err(AppError::bad_request(format!("用户名「{username}」已被使用")));
    }
    let pw = req.password.clone();
    let hash = tokio::task::spawn_blocking(move || hash_password(&pw))
        .await
        .map_err(|e| AppError::internal(format!("密码加密失败: {e}")))?
        .map_err(|e| AppError::internal(e.message))?;
    let id = uuid::Uuid::new_v4().simple().to_string();
    let now = now_secs();
    let r = st.db.call(|c| {
        c.execute(
            "INSERT INTO users(id, username, password_hash, is_admin, is_owner, display_name, avatar, created_at) VALUES (?1, ?2, ?3, ?4, 0, ?5, '', ?6)",
            params![id, username, hash, if req.is_admin { 1 } else { 0 }, display, now],
        )
    });
    if let Err(e) = r {
        return Err(AppError::bad_request(format!("创建账号失败：{e}")));
    }
    let u = user_public_at(&st, &id)?.ok_or_else(|| AppError::internal("创建账号失败"))?;
    tracing::info!("管理员新建账号「{}」（{}）", u["username"].as_str().unwrap_or(""), if req.is_admin { "管理员" } else { "普通用户" });
    let _ = &admin;
    Ok(ok(json!({ "user": u })))
}

#[derive(Deserialize)]
struct PasswordReq {
    password: String,
}

/// 重置指定账号密码（仅管理员）：重置后该账号已有登录全部失效
async fn reset_user_password(State(st): State<AppState>, admin: AdminUser, Path(id): Path<String>, Json(req): Json<PasswordReq>) -> AppResult<Json<JsonValue>> {
    validate_password(&req.password).map_err(AppError::bad_request)?;
    let target: Option<(String, String, i64, i64)> = st.db.call(|c| {
        c.query_row("SELECT id, username, is_admin, is_owner FROM users WHERE id = ?1", [&id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))).optional()
    })?;
    let Some((uid, uname, was_admin, was_owner)) = target else {
        return Err(AppError::not_found("账号不存在"));
    };
    if was_owner != 0 && uid != admin.0.user_id {
        return Err(AppError::forbidden("最高权限管理员账号不能被其他管理员修改"));
    }
    if was_admin != 0 && uid != admin.0.user_id && !is_owner_user(&st, &admin.0.user_id)? {
        return Err(AppError::forbidden("只有最高权限管理员可以管理管理员账号"));
    }
    let pw = req.password.clone();
    let hash = tokio::task::spawn_blocking(move || hash_password(&pw))
        .await
        .map_err(|e| AppError::internal(format!("密码加密失败: {e}")))?
        .map_err(|e| AppError::internal(e.message))?;
    st.db.call(|c| c.execute("UPDATE users SET password_hash = ?1 WHERE id = ?2", params![hash, uid]))?;
    let keep = if uid == admin.0.user_id { 1 } else { 0 };
    let _ = st.db.call(|c| c.execute("DELETE FROM sessions WHERE user_id = ?1 AND ?2 = 0", params![uid, keep]));
    Ok(ok(json!({ "ok": true, "user": { "id": uid, "username": uname } })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RoleReq {
    is_admin: bool,
}

/// 设置/取消管理员（仅管理员；不能改自己的角色，不能取消最后一个管理员）
async fn set_user_role(State(st): State<AppState>, admin: AdminUser, Path(id): Path<String>, Json(req): Json<RoleReq>) -> AppResult<Json<JsonValue>> {
    let target: Option<(String, i64, i64)> = st.db.call(|c| {
        c.query_row("SELECT id, is_admin, is_owner FROM users WHERE id = ?1", [&id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))).optional()
    })?;
    let Some((uid, was_admin, was_owner)) = target else {
        return Err(AppError::not_found("账号不存在"));
    };
    if uid == admin.0.user_id {
        return Err(AppError::bad_request("不能修改当前登录账号自己的角色"));
    }
    if was_owner != 0 {
        return Err(AppError::bad_request("最高权限管理员不能取消或更改角色"));
    }
    if !is_owner_user(&st, &admin.0.user_id)? {
        return Err(AppError::forbidden("只有最高权限管理员可以调整管理员角色"));
    }
    if was_admin != 0 && !req.is_admin {
        let admins: i64 = st.db.call(|c| c.query_row("SELECT COUNT(*) FROM users WHERE is_admin = 1", [], |r| r.get(0)))?;
        if admins <= 1 {
            return Err(AppError::bad_request("至少需要保留一个管理员"));
        }
    }
    st.db.call(|c| c.execute("UPDATE users SET is_admin = ?1 WHERE id = ?2", params![if req.is_admin { 1 } else { 0 }, uid]))?;
    let u = user_public_at(&st, &uid)?.ok_or_else(|| AppError::not_found("账号不存在"))?;
    Ok(ok(json!({ "user": u })))
}

#[derive(Deserialize)]
struct CastAccessReq {
    enabled: bool,
}

/// 设置某个账号能否流转到小爱音箱（管理员）。
/// 最高权限管理员始终允许、不能修改；后设置的管理员仅最高权限管理员可改；不能改当前登录账号自己。
/// 关闭时若该账号正占用音箱，自动停止推流并释放占用。
async fn set_user_cast(State(st): State<AppState>, admin: AdminUser, Path(id): Path<String>, Json(req): Json<CastAccessReq>) -> AppResult<Json<JsonValue>> {
    let target: Option<(String, i64, i64)> = st.db.call(|c| {
        c.query_row("SELECT id, is_admin, is_owner FROM users WHERE id = ?1", [&id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))).optional()
    })?;
    let Some((uid, was_admin, was_owner)) = target else {
        return Err(AppError::not_found("账号不存在"));
    };
    if was_owner != 0 {
        return Err(AppError::bad_request("最高权限管理员始终允许流转，不能修改"));
    }
    if uid == admin.0.user_id {
        return Err(AppError::bad_request("不能修改当前登录账号自己的流转权限"));
    }
    if was_admin != 0 && !is_owner_user(&st, &admin.0.user_id)? {
        return Err(AppError::forbidden("只有最高权限管理员可以管理管理员账号"));
    }
    st.db.call(|c| c.execute("UPDATE users SET cast_enabled = ?1 WHERE id = ?2", params![if req.enabled { 1 } else { 0 }, uid]))?;
    let mut cast_stopped = false;
    if !req.enabled {
        let snap = xiaomi::snapshot(&st, &uid, false).await;
        let owns = snap["castLock"]["busy"].as_bool() == Some(true) && snap["castLock"]["mine"].as_bool() == Some(true);
        if owns {
            cast_stopped = true;
            if let Err(e) = xiaomi::stop_cast(&st, &uid, false).await {
                tracing::warn!("关闭流转开关时停止推流失败（占用已释放）：{e}");
            }
        }
    }
    let u = user_public_at(&st, &uid)?.ok_or_else(|| AppError::not_found("账号不存在"))?;
    tracing::info!("管理员{}账号「{}」的小爱流转权限", if req.enabled { "开启" } else { "关闭" }, u["username"].as_str().unwrap_or(""));
    Ok(ok(json!({ "user": u, "castStopped": cast_stopped })))
}

/// 删除账号（仅管理员；不能删自己）：同时清掉它的登录会话、收藏、播放记录；曲库文件与其他账号数据不受影响
async fn delete_user(State(st): State<AppState>, admin: AdminUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    let target: Option<(String, i64, i64)> = st.db.call(|c| {
        c.query_row("SELECT id, is_admin, is_owner FROM users WHERE id = ?1", [&id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))).optional()
    })?;
    let Some((uid, was_admin, was_owner)) = target else {
        return Err(AppError::not_found("账号不存在"));
    };
    if uid == admin.0.user_id {
        return Err(AppError::bad_request("不能删除或注销当前登录的账号"));
    }
    if was_owner != 0 {
        return Err(AppError::bad_request("最高权限管理员账号不能删除或注销"));
    }
    if was_admin != 0 && !is_owner_user(&st, &admin.0.user_id)? {
        return Err(AppError::forbidden("只有最高权限管理员可以管理管理员账号"));
    }
    if was_admin != 0 {
        let admins: i64 = st.db.call(|c| c.query_row("SELECT COUNT(*) FROM users WHERE is_admin = 1", [], |r| r.get(0)))?;
        if admins <= 1 {
            return Err(AppError::bad_request("至少需要保留一个管理员"));
        }
    }
    st.db.call(|c| {
        let tx = c.transaction()?;
        // 该账号保留的播放历史对应的播放次数从计数表里扣回（计数表记的是全库累计播放次数）
        {
            let mut stmt = tx.prepare("SELECT track_id, COUNT(*) FROM play_history WHERE user_id = ?1 GROUP BY track_id")?;
            let rows: Vec<(String, i64)> = stmt.query_map([&uid], |r| Ok((r.get(0)?, r.get(1)?)))?.flatten().collect();
            for (tid, n) in rows {
                tx.execute("UPDATE track_plays SET plays = MAX(0, plays - ?2) WHERE track_id = ?1", params![tid, n])?;
            }
        }
        tx.execute("DELETE FROM sessions WHERE user_id = ?1", [&uid])?;
        tx.execute("DELETE FROM favorites WHERE user_id = ?1", [&uid])?;
        tx.execute("DELETE FROM play_history WHERE user_id = ?1", [&uid])?;
        tx.execute("DELETE FROM playlist_tracks WHERE playlist_id IN (SELECT id FROM playlists WHERE user_id = ?1)", [&uid])?;
        tx.execute("DELETE FROM playlists WHERE user_id = ?1", [&uid])?;
        tx.execute("DELETE FROM users WHERE id = ?1", [&uid])?;
        tx.commit()?;
        Ok(())
    })?;
    xiaomi::release_cast_owner(&st, &uid).await;
    tracing::info!("管理员删除账号「{}」", uid);
    Ok(ok(json!({ "deleted": uid })))
}

// ---------------------------------------------------------------- library browse

fn fav_set(st: &AppState, user_id: &str) -> AppResult<HashSet<String>> {
    let ids = st.db.call(|c| {
        let mut stmt = c.prepare("SELECT track_id FROM favorites WHERE user_id = ?1")?;
        let rows = stmt.query_map([user_id], |r| r.get::<_, String>(0))?;
        let mut set = HashSet::new();
        for x in rows {
            set.insert(x?);
        }
        Ok(set)
    })?;
    Ok(ids)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct TracksQuery {
    page: Option<i64>,
    size: Option<i64>,
    sort: Option<String>,
    favorite: Option<i64>,
    artist_id: Option<String>,
    album_id: Option<String>,
    /// 关键词过滤（0.3.6 起）：空格分隔多词 AND，匹配标题/歌手/专辑，支持中文、拼音全拼与首字母
    q: Option<String>,
}

fn like_escape(s: &str) -> String {
    s.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_")
}

/// 空格分隔的多关键词 → LIKE 模式（AND 语义）
fn like_terms(raw: &str) -> Vec<String> {
    raw.split_whitespace().map(|t| format!("%{}%", like_escape(t))).collect()
}

/// 曲目匹配条件：标题 / 歌手 / 专辑 + 对应拼音检索键（每个词 6 个占位符）
fn push_track_match(wh: &mut Vec<String>, vals: &mut Vec<Value>, terms: &[String]) {
    for term in terms {
        wh.push(
            "(t.title LIKE ? ESCAPE '\\' OR t.artist_name LIKE ? ESCAPE '\\' OR t.album_name LIKE ? ESCAPE '\\' \
             OR t.title_py LIKE ? ESCAPE '\\' OR t.artist_py LIKE ? ESCAPE '\\' OR t.album_py LIKE ? ESCAPE '\\')"
                .into(),
        );
        for _ in 0..6 {
            vals.push(Value::Text(term.clone()));
        }
    }
}

fn tracks_page(st: &AppState, user_id: &str, q: &TracksQuery) -> AppResult<JsonValue> {
    let page = q.page.unwrap_or(1).max(1);
    let size = q.size.unwrap_or(100).clamp(1, 5000);
    let order = match q.sort.as_deref().unwrap_or("") {
        "title,asc" | "title" => "t.title COLLATE NOCASE ASC, t.id ASC",
        "artist,asc" | "artist" => "t.artist_name COLLATE NOCASE ASC, t.album_name COLLATE NOCASE ASC, t.track_no ASC, t.title ASC",
        "album,asc" | "album" => "t.album_name COLLATE NOCASE ASC, t.disc_no ASC, t.track_no ASC, t.title ASC",
        "plays,desc" | "playCount,desc" | "playcount,desc" => "COALESCE((SELECT tp.plays FROM track_plays tp WHERE tp.track_id = t.id), 0) DESC, t.created_at DESC, t.id DESC",
        "random" => "RANDOM()",
        _ => "t.created_at DESC, t.id DESC",
    };
    let mut wh: Vec<String> = vec!["t.missing = 0".into()];
    let mut vals: Vec<Value> = Vec::new();
    if q.favorite == Some(1) {
        wh.push("t.id IN (SELECT track_id FROM favorites WHERE user_id = ?)".into());
        vals.push(Value::Text(user_id.to_string()));
    }
    if let Some(a) = q.artist_id.as_ref().filter(|s| !s.is_empty()) {
        // 多艺术家：按关联表取该艺术家参与的全部曲目（含合唱）
        wh.push("t.id IN (SELECT track_id FROM track_artists WHERE artist_id = ?)".into());
        vals.push(Value::Text(a.clone()));
    }
    if let Some(a) = q.album_id.as_ref().filter(|s| !s.is_empty()) {
        wh.push("t.album_id = ?".into());
        vals.push(Value::Text(a.clone()));
    }
    if let Some(raw) = q.q.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let terms = like_terms(raw);
        push_track_match(&mut wh, &mut vals, &terms);
    }
    let where_sql = wh.join(" AND ");
    let total: i64 = st.db.call(|c| {
        c.query_row(&format!("SELECT COUNT(*) FROM tracks t WHERE {where_sql}"), params_from_iter(vals.iter()), |r| r.get(0))
    })?;
    let mut vals2 = vals.clone();
    vals2.push(Value::Integer(size));
    vals2.push(Value::Integer((page - 1) * size));
    let sql = format!("SELECT {TRACK_COLS} FROM tracks t WHERE {where_sql} ORDER BY {order} LIMIT ? OFFSET ?");
    let mut list: Vec<TrackDto> = st.db.call(|c| {
        let mut stmt = c.prepare(&sql)?;
        let rows = stmt.query_map(params_from_iter(vals2.iter()), |r| track_from_row(r, false))?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    let favs = fav_set(st, user_id)?;
    for t in &mut list {
        t.is_favorite = favs.contains(&t.id);
    }
    Ok(json!({ "total": total, "page": page, "size": size, "list": list }))
}

async fn list_tracks(State(st): State<AppState>, user: AuthUser, Query(q): Query<TracksQuery>) -> AppResult<Json<JsonValue>> {
    Ok(ok(tracks_page(&st, &user.user_id, &q)?))
}

async fn get_track(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    let t: Option<TrackDto> = st.db.call(|c| {
        c.query_row(&format!("SELECT {TRACK_COLS} FROM tracks t WHERE t.id = ?1"), [&id], |r| track_from_row(r, false)).optional()
    })?;
    let Some(mut t) = t else {
        return Err(AppError::not_found("曲目不存在"));
    };
    let fav = fav_set(&st, &user.user_id)?.contains(&t.id);
    t.is_favorite = fav;
    Ok(ok(json!(t)))
}

#[derive(Deserialize)]
struct AlbumQuery {
    page: Option<i64>,
    size: Option<i64>,
}

async fn list_albums(State(st): State<AppState>, _user: AuthUser, Query(q): Query<AlbumQuery>) -> AppResult<Json<JsonValue>> {
    let page = q.page.unwrap_or(1).max(1);
    let size = q.size.unwrap_or(100).clamp(1, 500);
    let total: i64 = st.db.call(|c| {
        c.query_row(
            "SELECT COUNT(*) FROM albums a WHERE a.id IN (SELECT album_id FROM tracks WHERE missing = 0 AND album_id IS NOT NULL)",
            [],
            |r| r.get(0),
        )
    })?;
    let list: Vec<AlbumDto> = st.db.call(|c| {
        // 先把 tracks 按 album_id 聚合一次（走 idx_tracks_album），再与 albums 连接；避免逐专辑回表计数
        let mut stmt = c.prepare(
            "SELECT a.id, a.name, a.artist_name, a.artist_id, a.year, a.cover_id, x.cnt, x.dur, x.mx \
             FROM albums a JOIN ( \
                SELECT album_id, COUNT(*) cnt, COALESCE(SUM(duration_ms), 0) dur, MAX(created_at) mx \
                FROM tracks WHERE missing = 0 AND album_id IS NOT NULL GROUP BY album_id \
             ) x ON x.album_id = a.id \
             ORDER BY x.mx DESC, a.name COLLATE NOCASE ASC LIMIT ?1 OFFSET ?2",
        )?;
        let rows = stmt.query_map(params![size, (page - 1) * size], |r| {
            let cover_id: Option<String> = r.get(5)?;
            Ok(AlbumDto {
                id: r.get(0)?,
                name: r.get(1)?,
                artist: r.get(2)?,
                artist_id: r.get(3)?,
                year: r.get(4)?,
                cover_uri: cover_id.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480")),
                cover_id,
                track_count: r.get(6)?,
                duration_ms: r.get(7)?,
            })
        })?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "total": total, "page": page, "size": size, "list": list })))
}

async fn get_album(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    let album: Option<AlbumDto> = st.db.call(|c| {
        c.query_row(
            "SELECT a.id, a.name, a.artist_name, a.artist_id, a.year, a.cover_id, COUNT(t.id), COALESCE(SUM(t.duration_ms), 0) \
             FROM albums a JOIN tracks t ON t.album_id = a.id AND t.missing = 0 WHERE a.id = ?1 GROUP BY a.id",
            [&id],
            |r| {
                let cover_id: Option<String> = r.get(5)?;
                Ok(AlbumDto {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    artist: r.get(2)?,
                    artist_id: r.get(3)?,
                    year: r.get(4)?,
                    cover_uri: cover_id.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480")),
                    cover_id,
                    track_count: r.get(6)?,
                    duration_ms: r.get(7)?,
                })
            },
        )
        .optional()
    })?;
    let Some(album) = album else {
        return Err(AppError::not_found("专辑不存在"));
    };
    let mut tracks: Vec<TrackDto> = st.db.call(|c| {
        let mut stmt = c.prepare(&format!(
            "SELECT {TRACK_COLS} FROM tracks t WHERE t.album_id = ?1 AND t.missing = 0 ORDER BY t.disc_no ASC, t.track_no ASC, t.title COLLATE NOCASE ASC"
        ))?;
        let rows = stmt.query_map([&id], |r| track_from_row(r, false))?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    let favs = fav_set(&st, &user.user_id)?;
    for t in &mut tracks {
        t.is_favorite = favs.contains(&t.id);
    }
    Ok(ok(json!({ "album": album, "tracks": tracks })))
}

fn artist_dto_from_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<ArtistDto> {
    let avatar_id: Option<String> = r.get(4)?;
    let avatar_id = avatar_id.filter(|x| !x.is_empty());
    Ok(ArtistDto {
        id: r.get(0)?,
        name: r.get(1)?,
        track_count: r.get(2)?,
        album_count: r.get(3)?,
        avatar_uri: avatar_id.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480")),
        avatar_id,
    })
}

async fn list_artists(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    let (list, pending): (Vec<ArtistDto>, i64) = st.db.call(|c| {
        // tracks 按 artist_id 聚合一次（走 idx_tracks_artist）再连接 artists；不再对 1200+ 位艺术家逐个相关子查询
        let mut stmt = c.prepare(
            "SELECT ar.id, ar.name, x.cnt, x.albums, ar.avatar_id \
             FROM artists ar JOIN ( \
                SELECT ta.artist_id, COUNT(*) cnt, COUNT(DISTINCT t.album_id) albums \
                FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 \
                GROUP BY ta.artist_id \
             ) x ON x.artist_id = ar.id \
             ORDER BY x.cnt DESC, ar.name COLLATE NOCASE ASC",
        )?;
        let rows = stmt.query_map([], artist_dto_from_row)?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        let pending: i64 = c.query_row(
            "SELECT COUNT(*) FROM artists ar WHERE (ar.avatar_id IS NULL OR ar.avatar_id = '') AND ar.avatar_done = 0 \
             AND ar.id IN (SELECT artist_id FROM track_artists)",
            [],
            |r| r.get(0),
        )?;
        Ok((v, pending))
    })?;
    // 有艺术家还没头像也没尝试过：后台从公开接口（QQ 音乐 / 网易云）自动补全，不阻塞本次返回
    if pending > 0 {
        online::spawn_artist_enrich(st.clone());
    }
    Ok(ok(json!(list)))
}

async fn get_artist(State(st): State<AppState>, _user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    let dto: Option<ArtistDto> = st.db.call(|c| {
        c.query_row(
            "SELECT ar.id, ar.name, \
                    (SELECT COUNT(*) FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 WHERE ta.artist_id = ar.id) cnt, \
                    (SELECT COUNT(DISTINCT t.album_id) FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 WHERE ta.artist_id = ar.id) albums, \
                    ar.avatar_id \
             FROM artists ar WHERE ar.id = ?1",
            [&id],
            artist_dto_from_row,
        )
        .optional()
    })?;
    match dto {
        Some(d) => {
            if d.avatar_id.is_none() {
                online::spawn_artist_enrich(st.clone());
            }
            Ok(ok(json!(d)))
        }
        None => Err(AppError::not_found("艺术家不存在")),
    }
}

async fn artist_tracks(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    // 单页上限 5000；超出时按 total 继续翻页并合并，避免「群星」等大合集被静默截断
    const PAGE_SIZE: i64 = 5000;
    let mut all: Vec<JsonValue> = Vec::new();
    let mut page = 1i64;
    let mut total: i64;
    let mut prev_first: Option<String> = None;
    loop {
        let q = TracksQuery {
            page: Some(page),
            size: Some(PAGE_SIZE),
            sort: Some("album,asc".into()),
            favorite: None,
            artist_id: Some(id.clone()),
            album_id: None,
            q: None,
        };
        let res = tracks_page(&st, &user.user_id, &q)?;
        let page_total = res.get("total").and_then(JsonValue::as_i64).unwrap_or(0);
        total = page_total;
        let batch: Vec<JsonValue> = res
            .get("list")
            .and_then(JsonValue::as_array)
            .cloned()
            .unwrap_or_default();
        let received = batch.len();
        let first_id = batch
            .first()
            .and_then(|v| v.get("id"))
            .and_then(JsonValue::as_str)
            .map(str::to_string);
        if received > 0 && first_id.is_some() && first_id == prev_first {
            return Err(AppError::internal("艺术家曲目分页未前进，加载已中止"));
        }
        prev_first = first_id;
        all.extend(batch);
        if received == 0 || received < PAGE_SIZE as usize || (total > 0 && all.len() as i64 >= total) {
            break;
        }
        page += 1;
    }
    Ok(ok(json!({ "total": total, "page": 1, "size": all.len(), "list": all })))
}

#[derive(Deserialize)]
struct SearchQuery {
    q: Option<String>,
    limit: Option<i64>,
    /// 只查某一类：tracks / albums / artists（缺省 all = 三类都查）
    #[serde(rename = "type")]
    kind: Option<String>,
    /// 配合 type=tracks|albums|artists 分页（type=all 时忽略）
    page: Option<i64>,
    size: Option<i64>,
}

async fn search(State(st): State<AppState>, user: AuthUser, headers: HeaderMap, Query(q): Query<SearchQuery>) -> AppResult<Json<JsonValue>> {
    // 搜索限流（按来源 IP）：同一 IP 60 秒内最多 120 次，超出返回 429
    {
        const SEARCH_MAX: u32 = 120;
        const SEARCH_WINDOW_SECS: i64 = 60;
        let ip = client_ip(&headers);
        let now = now_secs();
        let mut m = st.search_rate.lock().unwrap_or_else(|e| e.into_inner());
        if m.len() > 5000 {
            m.retain(|_, (_, first)| now - *first < SEARCH_WINDOW_SECS);
        }
        let e = m.entry(ip).or_insert((0, now));
        if now - e.1 >= SEARCH_WINDOW_SECS {
            *e = (0, now);
        }
        if e.0 >= SEARCH_MAX {
            let wait = (SEARCH_WINDOW_SECS - (now - e.1)).max(1);
            return Err(AppError::too_many_requests(format!("搜索过于频繁，请 {} 秒后再试", wait)));
        }
        e.0 += 1;
    }
    let raw = q.q.unwrap_or_default().trim().to_string();
    let limit = q.limit.unwrap_or(50).clamp(1, 200);
    let kind = match q.kind.as_deref().unwrap_or("all").trim() {
        "tracks" => "tracks",
        "albums" => "albums",
        "artists" => "artists",
        _ => "all",
    };
    let page = q.page.unwrap_or(1).max(1);
    let size = q.size.unwrap_or(limit).clamp(1, 200);
    if raw.is_empty() {
        return Ok(ok(json!({
            "tracks": [], "albums": [], "artists": [],
            "total": { "tracks": 0, "albums": 0, "artists": 0 }
        })));
    }
    let terms = like_terms(&raw);
    let mut tracks: Vec<TrackDto> = Vec::new();
    let mut albums: Vec<AlbumDto> = Vec::new();
    let mut artists: Vec<ArtistDto> = Vec::new();
    let mut total_tracks = 0i64;
    let mut total_albums = 0i64;
    let mut total_artists = 0i64;

    // ---- 曲目（标题/歌手/专辑 + 拼音检索键；整串命中标题 > 标题前缀命中 > 拼音前缀命中 > 最新入库）
    if kind == "all" || kind == "tracks" {
        let mut twh: Vec<String> = vec!["t.missing = 0".into()];
        let mut vals: Vec<Value> = Vec::new();
        push_track_match(&mut twh, &mut vals, &terms);
        let where_sql = twh.join(" AND ");
        total_tracks = st.db.call(|c| {
            c.query_row(&format!("SELECT COUNT(*) FROM tracks t WHERE {where_sql}"), params_from_iter(vals.iter()), |r| r.get(0))
        })?;
        let (lim, off) = if kind == "tracks" { (size, (page - 1) * size) } else { (limit, 0) };
        let sql = format!(
            "SELECT {TRACK_COLS} FROM tracks t WHERE {where_sql} \
             ORDER BY (t.title = ? COLLATE NOCASE) DESC, (t.title LIKE ? ESCAPE '\\') DESC, (t.title_py LIKE ? ESCAPE '\\') DESC, t.created_at DESC \
             LIMIT ? OFFSET ?"
        );
        // 占位符顺序：WHERE 里的 terms（每词 6 个）→ 整串标题 → 首词标题模式 → 首词拼音前缀模式 → LIMIT → OFFSET
        let mut params_t: Vec<Value> = vals.clone();
        params_t.push(Value::Text(raw.clone()));
        params_t.push(Value::Text(terms.first().cloned().unwrap_or_default()));
        params_t.push(Value::Text(format!("{}%", like_escape(raw.split_whitespace().next().unwrap_or("")))));
        params_t.push(Value::Integer(lim));
        params_t.push(Value::Integer(off));
        tracks = st.db.call(|c| {
            let mut stmt = c.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(params_t.iter()), |r| track_from_row(r, false))?;
            let mut v = Vec::new();
            for x in rows {
                v.push(x?);
            }
            Ok(v)
        })?;
        let favs = fav_set(&st, &user.user_id)?;
        for t in &mut tracks {
            t.is_favorite = favs.contains(&t.id);
        }
    }

    // ---- 专辑（专辑名/歌手 + 拼音检索键）
    if kind == "all" || kind == "albums" {
        let mut awh: Vec<String> = Vec::new();
        let mut avals: Vec<Value> = Vec::new();
        for term in &terms {
            awh.push(
                "(a.name LIKE ? ESCAPE '\\' OR a.artist_name LIKE ? ESCAPE '\\' OR a.name_py LIKE ? ESCAPE '\\' OR a.artist_py LIKE ? ESCAPE '\\')"
                    .into(),
            );
            for _ in 0..4 {
                avals.push(Value::Text(term.clone()));
            }
        }
        let where_a = awh.join(" AND ");
        total_albums = st.db.call(|c| {
            c.query_row(
                &format!("SELECT COUNT(*) FROM (SELECT a.id FROM albums a JOIN tracks t ON t.album_id = a.id AND t.missing = 0 WHERE {where_a} GROUP BY a.id)"),
                params_from_iter(avals.iter()),
                |r| r.get(0),
            )
        })?;
        let (lim, off) = if kind == "albums" { (size, (page - 1) * size) } else { (limit.min(30), 0) };
        let asql = format!(
            "SELECT a.id, a.name, a.artist_name, a.artist_id, a.year, a.cover_id, COUNT(t.id), COALESCE(SUM(t.duration_ms), 0) \
             FROM albums a JOIN tracks t ON t.album_id = a.id AND t.missing = 0 WHERE {where_a} GROUP BY a.id ORDER BY COUNT(t.id) DESC LIMIT ? OFFSET ?"
        );
        let mut p = avals.clone();
        p.push(Value::Integer(lim));
        p.push(Value::Integer(off));
        albums = st.db.call(|c| {
            let mut stmt = c.prepare(&asql)?;
            let rows = stmt.query_map(params_from_iter(p.iter()), |r| {
                let cover_id: Option<String> = r.get(5)?;
                Ok(AlbumDto {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    artist: r.get(2)?,
                    artist_id: r.get(3)?,
                    year: r.get(4)?,
                    cover_uri: cover_id.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480")),
                    cover_id,
                    track_count: r.get(6)?,
                    duration_ms: r.get(7)?,
                })
            })?;
            let mut v = Vec::new();
            for x in rows {
                v.push(x?);
            }
            Ok(v)
        })?;
    }

    // ---- 艺术家（当前名字 + 原始联合署名 + 拼音检索键）
    if kind == "all" || kind == "artists" {
        let mut rvals: Vec<Value> = Vec::new();
        let mut rwh: Vec<String> = Vec::new();
        for term in &terms {
            // 同时匹配艺术家当前名字，以及“原始联合署名”（如 张学友/周慧敏）：搜索原署名也能找到拆分后的各位艺术家
            rwh.push(
                "(ar.name LIKE ? ESCAPE '\\' OR ar.name_py LIKE ? ESCAPE '\\' OR EXISTS(SELECT 1 FROM track_artists ta2 JOIN tracks t2 ON t2.id = ta2.track_id AND t2.missing = 0 WHERE ta2.artist_id = ar.id AND (t2.artist_name LIKE ? ESCAPE '\\' OR t2.artist_py LIKE ? ESCAPE '\\')))"
                    .into(),
            );
            for _ in 0..4 {
                rvals.push(Value::Text(term.clone()));
            }
        }
        let where_r = rwh.join(" AND ");
        total_artists = st.db.call(|c| {
            c.query_row(&format!("SELECT COUNT(*) FROM artists ar WHERE {where_r}"), params_from_iter(rvals.iter()), |r| r.get(0))
        })?;
        let (lim, off) = if kind == "artists" { (size, (page - 1) * size) } else { (limit.min(30), 0) };
        rvals.push(Value::Integer(lim));
        rvals.push(Value::Integer(off));
        let rsql = format!(
            "SELECT ar.id, ar.name, \
                    (SELECT COUNT(*) FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 WHERE ta.artist_id = ar.id), \
                    (SELECT COUNT(DISTINCT t.album_id) FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 WHERE ta.artist_id = ar.id), ar.avatar_id \
             FROM artists ar WHERE {where_r} ORDER BY 3 DESC LIMIT ? OFFSET ?"
        );
        artists = st.db.call(|c| {
            let mut stmt = c.prepare(&rsql)?;
            let rows = stmt.query_map(params_from_iter(rvals.iter()), |r| artist_dto_from_row(r))?;
            let mut v = Vec::new();
            for x in rows {
                v.push(x?);
            }
            Ok(v)
        })?;
    }

    // 搜索结果里出现艺术家时，顺手把还缺头像的艺术家丢到后台自动获取（幂等，无待补时零开销）
    if !artists.is_empty() {
        online::spawn_artist_enrich(st.clone());
    }
    Ok(ok(json!({
        "tracks": tracks,
        "albums": albums,
        "artists": artists,
        "total": { "tracks": total_tracks, "albums": total_albums, "artists": total_artists }
    })))
}

// ---------------------------------------------------------------- favorites / history

#[derive(Deserialize)]
struct PageQuery {
    page: Option<i64>,
    size: Option<i64>,
}

async fn list_favorites(State(st): State<AppState>, user: AuthUser, Query(q): Query<PageQuery>) -> AppResult<Json<JsonValue>> {
    let page = q.page.unwrap_or(1).max(1);
    let size = q.size.unwrap_or(100).clamp(1, 500);
    let total: i64 = st.db.call(|c| c.query_row("SELECT COUNT(*) FROM favorites f JOIN tracks t ON t.id = f.track_id AND t.missing = 0 WHERE f.user_id = ?1", [&user.user_id], |r| r.get(0)))?;
    let list: Vec<TrackDto> = st.db.call(|c| {
        let sql = format!(
            "SELECT {TRACK_COLS} FROM tracks t JOIN favorites f ON f.track_id = t.id AND f.user_id = ?1 WHERE t.missing = 0 ORDER BY f.created_at DESC LIMIT ?2 OFFSET ?3"
        );
        let mut stmt = c.prepare(&sql)?;
        let rows = stmt.query_map(params![user.user_id, size, (page - 1) * size], |r| track_from_row(r, true))?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "total": total, "page": page, "size": size, "list": list })))
}

async fn add_favorite(State(st): State<AppState>, user: AuthUser, Path(track_id): Path<String>) -> AppResult<Json<JsonValue>> {
    let exists: Option<String> = st.db.call(|c| c.query_row("SELECT id FROM tracks WHERE id = ?1 AND missing = 0", [&track_id], |r| r.get(0)).optional())?;
    if exists.is_none() {
        return Err(AppError::not_found("曲目不存在"));
    }
    st.db.call(|c| {
        c.execute("INSERT OR IGNORE INTO favorites(user_id, track_id, created_at) VALUES (?1, ?2, ?3)", params![user.user_id, track_id, now_secs()])
    })?;
    Ok(ok(json!({ "trackId": track_id, "isFavorite": true })))
}

async fn remove_favorite(State(st): State<AppState>, user: AuthUser, Path(track_id): Path<String>) -> AppResult<Json<JsonValue>> {
    st.db.call(|c| c.execute("DELETE FROM favorites WHERE user_id = ?1 AND track_id = ?2", params![user.user_id, track_id]))?;
    Ok(ok(json!({ "trackId": track_id, "isFavorite": false })))
}

#[derive(Deserialize)]
struct HistoryQuery {
    limit: Option<i64>,
}

async fn list_history(State(st): State<AppState>, user: AuthUser, Query(q): Query<HistoryQuery>) -> AppResult<Json<JsonValue>> {
    let limit = q.limit.unwrap_or(50).clamp(1, 500);
    let list: Vec<TrackDto> = st.db.call(|c| {
        let sql = format!(
            "SELECT {TRACK_COLS} FROM tracks t JOIN (SELECT track_id, MAX(played_at) mp FROM play_history WHERE user_id = ?1 GROUP BY track_id) h ON h.track_id = t.id \
             WHERE t.missing = 0 ORDER BY h.mp DESC LIMIT ?2"
        );
        let mut stmt = c.prepare(&sql)?;
        let favs: HashSet<String> = {
            let mut fs = c.prepare("SELECT track_id FROM favorites WHERE user_id = ?1")?;
            let rows = fs.query_map([&user.user_id], |r| r.get::<_, String>(0))?;
            let mut s = HashSet::new();
            for x in rows {
                s.insert(x?);
            }
            s
        };
        let rows = stmt.query_map(params![user.user_id, limit], |r| Ok((track_from_row(r, false)?,)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        let mut v = Vec::new();
        for (t,) in rows {
            let mut t = t;
            t.is_favorite = favs.contains(&t.id);
            v.push(t);
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "list": list })))
}

async fn add_history(State(st): State<AppState>, user: AuthUser, Path(track_id): Path<String>) -> AppResult<Json<JsonValue>> {
    let exists: Option<String> = st.db.call(|c| c.query_row("SELECT id FROM tracks WHERE id = ?1", [&track_id], |r| r.get(0)).optional())?;
    if exists.is_none() {
        return Err(AppError::not_found("曲目不存在"));
    }
    st.db.call(|c| {
        let tx = c.transaction()?;
        tx.execute("INSERT INTO play_history(user_id, track_id, played_at) VALUES (?1, ?2, ?3)", params![user.user_id, track_id, now_secs()])?;
        // 播放次数单独累计（不随历史裁剪丢失）；排序直接读计数表，不再每次扫 play_history 分组
        tx.execute(
            "INSERT INTO track_plays(track_id, plays) VALUES (?1, 1) ON CONFLICT(track_id) DO UPDATE SET plays = plays + 1",
            [&track_id],
        )?;
        // 播放历史只保留每个账号最近 500 条，避免表无限增长
        tx.execute(
            "DELETE FROM play_history WHERE user_id = ?1 AND id NOT IN (SELECT id FROM play_history WHERE user_id = ?1 ORDER BY played_at DESC, id DESC LIMIT 500)",
            [&user.user_id],
        )?;
        tx.commit()?;
        Ok(())
    })?;
    Ok(ok(json!({ "ok": true })))
}

// ---------------------------------------------------------------- streaming

fn parse_range(header_val: &str, len: u64) -> Option<(u64, u64)> {
    let s = header_val.trim().strip_prefix("bytes=")?;
    let part = s.split(',').next()?.trim();
    let (a, b) = part.split_once('-')?;
    if a.is_empty() {
        // suffix: bytes=-N
        let n: u64 = b.trim().parse().ok()?;
        if n == 0 || len == 0 {
            return None;
        }
        let start = len.saturating_sub(n);
        Some((start, len - 1))
    } else {
        let start: u64 = a.trim().parse().ok()?;
        let end = if b.trim().is_empty() { len.checked_sub(1)? } else { b.trim().parse::<u64>().ok()?.min(len.saturating_sub(1)) };
        if start > end || start >= len {
            None
        } else {
            Some((start, end))
        }
    }
}

/// 本地音频文件按 Range 分块输出（/stream 与小爱流转 /cast/audio 共用）
async fn serve_file_range(path: &str, ctype: &str, headers: &HeaderMap) -> AppResult<Response> {
    let meta = tokio::fs::metadata(path).await.map_err(|_| AppError::not_found("音频文件不存在"))?;
    let len = meta.len();
    let range_hdr = headers.get(header::RANGE).and_then(|v| v.to_str().ok());

    if len == 0 {
        let mut resp = Response::new(Body::empty());
        resp.headers_mut().insert(header::CONTENT_TYPE, HeaderValue::from_str(ctype).unwrap_or(HeaderValue::from_static("application/octet-stream")));
        resp.headers_mut().insert(header::CONTENT_LENGTH, HeaderValue::from_static("0"));
        resp.headers_mut().insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
        return Ok(resp);
    }

    let (start, end, status) = match range_hdr {
        Some(r) => match parse_range(r, len) {
            Some((s, e)) => (s, e, StatusCode::PARTIAL_CONTENT),
            None => {
                let mut resp = Response::new(Body::empty());
                *resp.status_mut() = StatusCode::RANGE_NOT_SATISFIABLE;
                resp.headers_mut().insert(header::CONTENT_RANGE, HeaderValue::from_str(&format!("bytes */{len}")).unwrap_or(HeaderValue::from_static("bytes */0")));
                return Ok(resp);
            }
        },
        None => (0, len - 1, StatusCode::OK),
    };

    let mut file = tokio::fs::File::open(path).await?;
    if start > 0 {
        file.seek(std::io::SeekFrom::Start(start)).await?;
    }
    let take = file.take(end - start + 1);
    let stream = ReaderStream::with_capacity(take, 64 * 1024);
    let mut resp = Response::new(Body::from_stream(stream));
    *resp.status_mut() = status;
    let h = resp.headers_mut();
    h.insert(header::CONTENT_TYPE, HeaderValue::from_str(ctype).unwrap_or(HeaderValue::from_static("application/octet-stream")));
    h.insert(header::CONTENT_LENGTH, HeaderValue::from_str(&(end - start + 1).to_string()).unwrap());
    h.insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
    if status == StatusCode::PARTIAL_CONTENT {
        h.insert(header::CONTENT_RANGE, HeaderValue::from_str(&format!("bytes {start}-{end}/{len}")).unwrap());
    }
    h.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
    Ok(resp)
}

async fn stream_audio(
    State(st): State<AppState>,
    _user: AuthUser,
    Path(id): Path<String>,
    headers: HeaderMap,
) -> AppResult<Response> {
    let row: Option<String> = st.db.call(|c| c.query_row("SELECT path FROM tracks WHERE id = ?1", [&id], |r| r.get(0)).optional())?;
    let Some(path) = row else {
        return Err(AppError::not_found("曲目不存在"));
    };
    // 统一校验：实际文件（解析符号链接后）必须位于当前音乐目录内，否则按不存在处理
    if !library::file_in_music_dirs(&st, &path) {
        return Err(AppError::not_found("音频文件不存在"));
    }
    let ctype = mime_guess::from_path(&path).first_raw().unwrap_or("application/octet-stream").to_string();
    serve_file_range(&path, &ctype, &headers).await
}

#[derive(Deserialize)]
struct TranscodeQuery {
    codec: Option<String>,
    bitrate: Option<u32>,
    start: Option<f64>,
}

async fn transcode_audio(
    State(st): State<AppState>,
    _user: AuthUser,
    Path(id): Path<String>,
    Query(q): Query<TranscodeQuery>,
) -> AppResult<Response> {
    if !st.cfg.transcode_enabled {
        return Err(AppError::new(StatusCode::NOT_IMPLEMENTED, 50100, "服务端未启用转码"));
    }
    let row: Option<String> = st.db.call(|c| c.query_row("SELECT path FROM tracks WHERE id = ?1", [&id], |r| r.get(0)).optional())?;
    let Some(path) = row else {
        return Err(AppError::not_found("曲目不存在"));
    };
    // 统一校验：只允许转码当前音乐目录内的文件（解析符号链接后判断），防止越过音乐目录让 ffmpeg 读宿主文件
    if !library::file_in_music_dirs(&st, &path) {
        return Err(AppError::not_found("音频文件不存在"));
    }
    if !std::path::Path::new(&path).is_file() {
        return Err(AppError::not_found("音频文件不存在"));
    }
    let codec = q.codec.unwrap_or_else(|| "mp3".into()).to_ascii_lowercase();
    let (encoder, muxer, ctype, default_br, max_br) = match codec.as_str() {
        "mp3" => ("libmp3lame", "mp3", "audio/mpeg", 320u32, 320u32),
        "flac" => ("flac", "flac", "audio/flac", 0u32, 0u32),
        "aac" => ("aac", "adts", "audio/aac", 256u32, 320u32),
        "opus" => ("libopus", "ogg", "audio/ogg", 128u32, 256u32),
        other => return Err(AppError::bad_request(format!("不支持的转码格式: {other}（可选 mp3 / flac / aac / opus）"))),
    };
    // ffmpeg 并发上限（2 个）：转码很吃 NAS CPU，超出排队最多 20 秒，仍拿不到就提示稍后重试
    let Some(permit) = crate::state::ffmpeg_permit(20).await else {
        return Err(AppError::new(StatusCode::SERVICE_UNAVAILABLE, 50300, "转码任务繁忙，请稍后重试"));
    };
    let mut args: Vec<String> = vec!["-v".into(), "error".into(), "-nostdin".into()];
    if let Some(s) = q.start.filter(|s| s.is_finite() && *s > 0.0) {
        args.push("-ss".into());
        args.push(format!("{:.3}", s.min(86400.0)));
    }
    args.extend(["-i".into(), path.clone(), "-vn".into(), "-map".into(), "0:a:0".into(), "-c:a".into(), encoder.into()]);
    if max_br > 0 {
        let br = q.bitrate.unwrap_or(default_br).clamp(32, max_br);
        args.push("-b:a".into());
        args.push(format!("{br}k"));
    }
    args.extend(["-f".into(), muxer.into(), "pipe:1".into()]);

    let mut cmd = tokio::process::Command::new(&st.cfg.ffmpeg);
    cmd.args(&args).stdin(std::process::Stdio::null()).stdout(std::process::Stdio::piped()).stderr(std::process::Stdio::null()).kill_on_drop(true);
    let mut child = cmd.spawn().map_err(|e| AppError::internal(format!("无法启动 ffmpeg（{}）: {e}", st.cfg.ffmpeg)))?;
    let mut stdout = child.stdout.take().ok_or_else(|| AppError::internal("无法读取 ffmpeg 输出"))?;
    let (tx, rx) = tokio::sync::mpsc::channel::<Result<bytes::Bytes, std::io::Error>>(16);
    tokio::spawn(async move {
        let _permit = permit; // 名额随 ffmpeg 进程存活，进程结束（或客户端断开被杀）后释放
        let mut buf = vec![0u8; 32 * 1024];
        loop {
            match stdout.read(&mut buf).await {
                Ok(0) => break,
                Ok(n) => {
                    if tx.send(Ok(bytes::Bytes::copy_from_slice(&buf[..n]))).await.is_err() {
                        // 客户端断开：杀掉 ffmpeg
                        let _ = child.kill().await;
                        break;
                    }
                }
                Err(_) => break,
            }
        }
        let _ = child.wait().await;
    });
    let stream = ReceiverStream::new(rx);
    let mut resp = Response::new(Body::from_stream(stream));
    let h = resp.headers_mut();
    h.insert(header::CONTENT_TYPE, HeaderValue::from_static(ctype));
    h.insert(header::ACCEPT_RANGES, HeaderValue::from_static("none"));
    h.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    Ok(resp)
}

async fn get_cover(
    State(st): State<AppState>,
    _user: AuthUser,
    Path(id): Path<String>,
    Query(q): Query<CoverQuery>,
) -> AppResult<Response> {
    if !is_valid_cover_id(&id) {
        return Err(AppError::not_found("封面不存在"));
    }
    let covers_dir = st.covers_dir();
    let Some((src_path, mime)) = find_cover_file(&covers_dir, &id) else {
        return Err(AppError::not_found("封面不存在"));
    };
    let size = q.size.unwrap_or(0).clamp(0, 1600);
    let (bytes, ctype) = if size >= 64 {
        let thumbs_dir = st.thumbs_dir();
        let src2 = src_path.clone();
        let id2 = id.clone();
        let thumb = tokio::task::spawn_blocking(move || make_thumb(&thumbs_dir, &src2, &id2, size)).await.ok().flatten();
        match thumb {
            Some(p) => (tokio::fs::read(&p).await?, "image/jpeg"),
            None => (tokio::fs::read(&src_path).await?, mime),
        }
    } else {
        (tokio::fs::read(&src_path).await?, mime)
    };
    let mut resp = Response::new(Body::from(bytes));
    let h = resp.headers_mut();
    h.insert(header::CONTENT_TYPE, HeaderValue::from_static(ctype));
    h.insert(header::CACHE_CONTROL, HeaderValue::from_static("public, max-age=86400, immutable"));
    Ok(resp)
}

#[derive(Deserialize)]
struct CoverQuery {
    size: Option<u32>,
}

async fn get_lyrics(State(st): State<AppState>, _user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    // 1) 歌曲同目录同名 .lrc（只认带时间轴的有效歌词；无时间标签的说明文字不算）
    if let Some(t) = online::load_track(&st, &id) {
        if let Some(text) = online::local_lyric_ok_in_music(&st, &t.path) {
            return Ok(ok(json!({ "content": text, "source": "local" })));
        }
    }
    // 2) 之前在线获取并缓存的歌词
    if let Some((text, source)) = online::cached_lyric(&st, &id) {
        return Ok(ok(json!({ "content": text, "source": source })));
    }
    // 3) 在线匹配获取（开启在线补全时；已确认没有的不会反复请求）
    if let Some(text) = online::fetch_lyric_now(&st, &id).await {
        let src = online::cached_lyric(&st, &id).map(|(_, s)| s).unwrap_or("online");
        return Ok(ok(json!({ "content": text, "source": src })));
    }
    Ok(ok(json!({ "content": "", "source": "" })))
}

// ---------------------------------------------------------------- 在线补全（歌词 / 封面）

async fn enrich_status(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    let mut v = serde_json::to_value(online::get_status(&st)).unwrap_or_else(|_| json!({}));
    if let Some(o) = v.as_object_mut() {
        o.insert("enabled".into(), json!(st.online_enabled()));
    }
    Ok(ok(v))
}

async fn start_enrich(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let started = online::spawn_enrich(st.clone());
    Ok(ok(json!({ "started": started, "status": online::get_status(&st), "enabled": st.online_enabled() })))
}

async fn cancel_enrich(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let cancelled = online::cancel_enrich(&st);
    Ok(ok(json!({ "cancelled": cancelled, "status": online::get_status(&st) })))
}

#[derive(Deserialize)]
struct EnrichConfigReq {
    enabled: bool,
}

async fn enrich_config(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<EnrichConfigReq>) -> AppResult<Json<JsonValue>> {
    st.set_online_enabled(req.enabled).map_err(AppError::internal)?;
    let started = if req.enabled { online::spawn_enrich(st.clone()) } else { false };
    Ok(ok(json!({ "enabled": st.online_enabled(), "started": started, "status": online::get_status(&st) })))
}

/// 单曲按需补全：播放一首缺封面 / 歌词的歌时调用，返回最新封面与歌词状态
async fn enrich_track_now(State(st): State<AppState>, _user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    // 关闭「自动获取歌词、封面与头像」时不做任何在线请求，只返回当前状态
    let out = if st.online_enabled() {
        online::enrich_track(&st, &id, false, false).await
    } else {
        online::EnrichOutcome::default()
    };
    let (cover_id, cover_uri) = online::cover_fields(&st, &id);
    let has_lyric = online::cached_lyric(&st, &id).is_some();
    Ok(ok(json!({
        "coverAdded": out.cover_added,
        "lyricAdded": out.lyric_added,
        "coverId": cover_id,
        "coverUri": cover_uri,
        "hasLyric": has_lyric,
    })))
}

// ---------------------------------------------------------------- library tasks

async fn start_scan(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let started = library::spawn_scan(st.clone());
    let status = library::get_status(&st);
    Ok(ok(json!({ "started": started, "status": status })))
}

async fn cancel_scan(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let cancelled = library::cancel_scan(&st);
    Ok(ok(json!({ "cancelled": cancelled, "status": library::get_status(&st) })))
}

/// 目录变化后立刻重扫：若当前有扫描在进行，先请求停止并等它收尾，再启动新一轮
async fn kick_scan(st: &AppState) -> bool {
    for _ in 0..50 {
        let scanning = {
            let s = st.scan.lock().unwrap_or_else(|e| e.into_inner());
            s.state == "scanning"
        };
        if !scanning {
            break;
        }
        library::cancel_scan(st);
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
    }
    if st.current_dirs().is_empty() {
        return false;
    }
    library::spawn_scan(st.clone())
}

async fn list_dirs(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    let dirs: Vec<JsonValue> = st
        .current_dirs()
        .iter()
        .map(|p| json!({ "path": library::path_string(p), "exists": p.is_dir() }))
        .collect();
    Ok(ok(json!({ "dirs": dirs })))
}

#[derive(Deserialize)]
struct DirReq {
    path: String,
}

async fn add_dir(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<DirReq>) -> AppResult<Json<JsonValue>> {
    let dirs = library::add_music_dir(&st, &req.path).map_err(AppError::bad_request)?;
    let started = kick_scan(&st).await;
    Ok(ok(json!({ "dirs": dirs, "scanStarted": started })))
}

async fn remove_dir(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<DirReq>) -> AppResult<Json<JsonValue>> {
    let dirs = library::remove_music_dir(&st, &req.path).map_err(AppError::bad_request)?;
    let started = kick_scan(&st).await;
    Ok(ok(json!({ "dirs": dirs, "scanStarted": started })))
}

async fn scan_status(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    Ok(ok(json!(library::get_status(&st))))
}

async fn stats(State(st): State<AppState>, _user: AuthUser) -> AppResult<Json<JsonValue>> {
    let (tracks, albums, artists, duration_ms, size_bytes, formats) = st.db.call(|c| library::library_stats(c))?;
    let fmts: Vec<JsonValue> = formats
        .iter()
        .map(|(f, c, sz)| json!({ "format": f, "count": c, "sizeBytes": sz }))
        .collect();
    Ok(ok(json!({
        "tracks": tracks,
        "albums": albums,
        "artists": artists,
        "durationMs": duration_ms,
        "sizeBytes": size_bytes,
        "formats": fmts,
    })))
}

// ---------------------------------------------------------------- 小爱音箱流转（Mina UBus 适配，见 xiaomi.rs）

/// 账号当前是否允许使用小爱流转：最高权限管理员始终允许；其余看 users.cast_enabled（默认允许）
fn user_cast_allowed(st: &AppState, user_id: &str) -> AppResult<bool> {
    let row: Option<(i64, i64)> = st.db.call(|c| {
        c.query_row(
            "SELECT is_owner, cast_enabled FROM users WHERE id = ?1",
            [user_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()
    })?;
    let Some((is_owner, cast_enabled)) = row else {
        return Err(AppError::unauthorized("账号不存在或已失效"));
    };
    Ok(is_owner != 0 || cast_enabled != 0)
}

/// 未开启流转权限的账号调用流转接口 → 403；数据库异常默认拒绝
fn require_cast_allowed(st: &AppState, user: &AuthUser) -> AppResult<()> {
    if user_cast_allowed(st, &user.user_id)? {
        Ok(())
    } else {
        Err(AppError::forbidden("当前账号未开启小爱流转，请联系管理员"))
    }
}

/// 小米相关错误归类：本地配置 / 没有绑定 / 需要重新登录 → 400（前端直接提示去设置）；
/// 小米云端或音箱执行失败 → 502
fn xiaomi_err(e: String) -> AppError {
    let client_side = e.starts_with("还没有绑定")
        || e.contains("请到「设置")
        || e.contains("请到设置")
        || e.starts_with("缺少")
        || e.contains("设备列表里没有");
    if client_side { AppError::bad_request(e) } else { AppError::bad_gateway(e) }
}

async fn cast_status(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    let base = xiaomi::public_base(&st).await;
    let mut snap = xiaomi::snapshot(&st, &user.user_id, user.is_admin).await;
    if let Some(o) = snap.as_object_mut() {
        o.insert("castBase".into(), json!(base));
        o.insert("castAllowed".into(), json!(user_cast_allowed(&st, &user.user_id)?));
    }
    Ok(ok(snap))
}

async fn cast_live(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    xiaomi::live_status(&st, &user.user_id).await.map(ok).map_err(xiaomi_err)
}

/// 占用者账号显示名：优先用户设置的昵称，其次登录名
fn cast_owner_name(st: &AppState, user: &AuthUser) -> String {
    use rusqlite::OptionalExtension;
    st.db
        .call(|c| {
            c.query_row("SELECT display_name, username FROM users WHERE id = ?1", [&user.user_id], |r| {
                Ok((r.get::<_, Option<String>>(0)?, r.get::<_, String>(1)?))
            })
            .optional()
        })
        .ok()
        .flatten()
        .map(|(dn, un)| effective_display_name(&dn.unwrap_or_default(), &un))
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| user.username.clone())
}

/// 推送冲突（音箱正被别的用户占用）→ 409；其余仍按小爱错误分类
fn cast_play_err(e: String) -> AppError {
    if e.contains("正由「") {
        AppError::conflict(e)
    } else {
        xiaomi_err(e)
    }
}

/// 控制类接口：被别的用户占用 → 403；其余按小爱错误分类
fn cast_ctrl_err(e: String) -> AppError {
    if e.contains("正由「") {
        AppError::forbidden(e)
    } else {
        xiaomi_err(e)
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CastLoginReq {
    username: String,
    password: String,
}

async fn cast_login(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<CastLoginReq>) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::login_password(&st, &req.username, &req.password).await.map_err(AppError::bad_request)?;
    Ok(ok(json!(r)))
}

/// 生成米家扫码登录二维码 → `{ state:"qr", id, image, expiresAt, tips, message }`
async fn cast_qr_start(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::start_qr_login(&st).await.map_err(AppError::bad_request)?;
    Ok(ok(json!(r)))
}

/// 当前扫码会话快照（页面重渲染时恢复同一张码）→ `{ state:"qr", ... } | { state:"none" } | { state:"expired" }`
async fn cast_qr_status(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    Ok(ok(xiaomi::qr_snapshot(&st).await))
}

/// 放弃当前扫码会话
async fn cast_qr_cancel(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    xiaomi::cancel_qr_login(&st).await;
    Ok(ok(json!({ "ok": true })))
}

/// 扫码状态长轮询（挂起最多约 15 秒）→ `{ state:"pending" } | { state:"ok" } | { state:"expired", message }`
async fn cast_qr_poll(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::poll_qr_login(&st).await.map_err(xiaomi_err)?;
    Ok(ok(json!(r)))
}

#[derive(Deserialize)]
struct CodeReq {
    code: String,
}

async fn cast_captcha(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<CodeReq>) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::login_captcha(&st, &req.code).await.map_err(AppError::bad_request)?;
    Ok(ok(json!(r)))
}

async fn cast_captcha_refresh(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::refresh_captcha(&st).await.map_err(AppError::bad_request)?;
    Ok(ok(json!(r)))
}

async fn cast_verify(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<CodeReq>) -> AppResult<Json<JsonValue>> {
    let r = xiaomi::login_verify(&st, &req.code).await.map_err(AppError::bad_request)?;
    Ok(ok(json!(r)))
}

async fn cast_logout(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    xiaomi::unbind(&st).await.map_err(AppError::bad_request)?;
    Ok(ok(json!({ "ok": true })))
}

async fn cast_devices(State(st): State<AppState>, _admin: AdminUser) -> AppResult<Json<JsonValue>> {
    let list = xiaomi::list_devices(&st).await.map_err(xiaomi_err)?;
    Ok(ok(json!({ "devices": list })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CastDeviceReq {
    device_id: String,
}

async fn cast_device(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<CastDeviceReq>) -> AppResult<Json<JsonValue>> {
    let d = xiaomi::select_device(&st, &req.device_id).await.map_err(AppError::bad_request)?;
    Ok(ok(json!({ "device": d })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CastConfigReq {
    #[serde(default)]
    cast_base: String,
}

async fn cast_config(State(st): State<AppState>, _admin: AdminUser, Json(req): Json<CastConfigReq>) -> AppResult<Json<JsonValue>> {
    let v = xiaomi::set_cast_base(&st, &req.cast_base).await.map_err(AppError::bad_request)?;
    let base = xiaomi::public_base(&st).await;
    Ok(ok(json!({ "castBaseOverride": v, "castBase": base })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CastPlayReq {
    track_id: String,
    #[serde(default)]
    dry_run: bool,
}

/// 流转：把曲库里的一首歌推给小爱音箱（`dryRun: true` 只准备拉流地址与转码缓存，不碰音箱，用于自测）
async fn cast_play(State(st): State<AppState>, user: AuthUser, Json(req): Json<CastPlayReq>) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    // 先做占用校验（别人正在推送 → 409，不等转码）；真正的占用判定在 push_cast 的互斥锁里再做一次，防并发抢推。
    // dryRun 只准备拉流地址与转码缓存、不碰音箱，不受占用限制。
    if !req.dry_run {
        if let Err(why) = xiaomi::check_cast_available(&st, &user.user_id).await {
            return if why.starts_with("还没有绑定") || why.starts_with("缺少") {
                Err(AppError::bad_request(why))
            } else {
                Err(AppError::conflict(format!("小爱音箱正由「{why}」推送中，等对方结束推送后再试")))
            };
        }
    }
    let media = xiaomi::issue_media(&st, &req.track_id).await.map_err(AppError::bad_request)?;
    if media.transcode {
        xiaomi::ensure_media_ready(&st, &media).await.map_err(AppError::bad_request)?;
    }
    let base = xiaomi::public_base(&st).await;
    let url = format!("{base}/api/v1/cast/audio/{}", media.token);
    if req.dry_run {
        return Ok(ok(json!({ "dryRun": true, "url": url, "token": media.token, "format": media.format, "transcode": media.transcode })));
    }
    let owner_name = cast_owner_name(&st, &user);
    // push_cast 在 CAST_OP 内原子清理旧托管队列后推送，避免 supervisor 与手动点歌交错。
    // dryRun 在上方提前返回，不会清队列。
    let out = xiaomi::push_cast(&st, &media, &url, &user.user_id, &owner_name).await.map_err(cast_play_err)?;
    Ok(ok(json!({
        "ok": true,
        "url": url,
        "format": media.format,
        "transcode": media.transcode,
        "deviceName": out.device_name,
        "lastCast": out.last_cast,
        "status": out.status,
    })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CastQueueReq {
    track_ids: Vec<String>,
    #[serde(default)]
    index: usize,
    #[serde(default)]
    current_track_id: String,
    #[serde(default)]
    mode: String,
    #[serde(default = "cast_queue_play_now_default")]
    play_now: bool,
}

fn cast_queue_play_now_default() -> bool {
    true
}

/// 服务端托管流转队列：上传/同步队列与播放模式，playNow=true 时立即推当前曲并开始服务端自动连播
async fn cast_queue_set(State(st): State<AppState>, user: AuthUser, Json(req): Json<CastQueueReq>) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let owner_name = cast_owner_name(&st, &user);
    xiaomi::set_cast_queue(
        &st,
        &user.user_id,
        &owner_name,
        req.track_ids,
        req.index,
        &req.current_track_id,
        &req.mode,
        req.play_now,
    )
    .await
    .map(ok)
    .map_err(cast_play_err)
}

async fn cast_queue_get(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let g = st.xiaomi.lock().await;
    Ok(ok(json!({ "queue": g.queue })))
}

async fn cast_queue_clear(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    xiaomi::clear_cast_queue_api(&st, &user.user_id, user.is_admin).await.map_err(cast_play_err)?;
    Ok(ok(json!({ "ok": true })))
}

async fn cast_pause(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let s = xiaomi::pause_cast(&st, &user.user_id, user.is_admin).await.map_err(cast_ctrl_err)?;
    Ok(ok(json!({ "status": s })))
}

async fn cast_resume(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let s = xiaomi::resume_cast(&st, &user.user_id, user.is_admin).await.map_err(cast_ctrl_err)?;
    Ok(ok(json!({ "status": s })))
}

/// 停止播放并释放占用：占用者本人 = 取消推送；管理员 = 强制结束别人的占用
async fn cast_stop(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let s = xiaomi::stop_cast(&st, &user.user_id, user.is_admin).await.map_err(cast_ctrl_err)?;
    Ok(ok(json!({ "status": s })))
}

#[derive(Deserialize)]
struct CastVolumeReq {
    volume: i64,
}

async fn cast_volume(State(st): State<AppState>, user: AuthUser, Json(req): Json<CastVolumeReq>) -> AppResult<Json<JsonValue>> {
    require_cast_allowed(&st, &user)?;
    let v = xiaomi::set_volume_cast(&st, req.volume, &user.user_id, user.is_admin).await.map_err(cast_ctrl_err)?;
    Ok(ok(json!({ "volume": v })))
}

#[derive(Deserialize)]
struct CastAudioQuery {
    /// 断点续播：从整首歌的第几毫秒起（毫秒）；服务端按该偏移生成缓存片段再返回
    from: Option<i64>,
}

/// 音箱自己来拉流：不需要登录，URL 里的随机 token 即凭证（短效、仅对本次流转的曲目有效）。
/// 带 `?from=<ms>` 时返回从该偏移起的续播片段（暂停时被停流的型号恢复播放用）。
async fn cast_audio(State(st): State<AppState>, Path(token): Path<String>, Query(q): Query<CastAudioQuery>, headers: HeaderMap) -> AppResult<Response> {
    if token.len() < 16 || !token.bytes().all(|b| b.is_ascii_alphanumeric()) {
        return Err(AppError::not_found("流转链接不存在"));
    }
    let Some(media) = xiaomi::get_media(&st, &token).await else {
        return Err(AppError::not_found("流转链接不存在或已过期"));
    };
    // 记下音箱首次取流时刻（推流 / 重推后只记一次）
    xiaomi::mark_fetched(&st, &token).await;
    if let Some(from) = q.from.filter(|v| *v >= 800) {
        let (path, ct) = xiaomi::resume_clip_for(&st, &media, from).await.map_err(AppError::bad_request)?;
        // 统一校验：只允许音乐目录内或服务端流转缓存（data_dir/cast_cache）内的文件
        if !library::file_allowed_for_audio(&st, &path) {
            return Err(AppError::not_found("音频文件不存在"));
        }
        return serve_file_range(&library::path_string(&path), &ct, &headers).await;
    }
    let path = xiaomi::audio_path(&st, &media).await.map_err(AppError::not_found)?;
    if !library::file_allowed_for_audio(&st, &path) {
        return Err(AppError::not_found("音频文件不存在"));
    }
    serve_file_range(&library::path_string(&path), &media.content_type, &headers).await
}
