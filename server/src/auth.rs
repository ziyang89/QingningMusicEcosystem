use argon2::password_hash::phc::PasswordHash;
use argon2::{Argon2, PasswordHasher, PasswordVerifier};
use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use axum::http::{header, HeaderMap};
use rusqlite::OptionalExtension;
use sha2::{Digest, Sha256};
use uuid::Uuid;

use crate::error::AppError;
use crate::models::now_secs;
use crate::state::AppState;

/// 会话活跃时间写库节流间隔（秒）
const SESSION_TOUCH_SECS: i64 = 60;

pub fn hash_password(pw: &str) -> Result<String, AppError> {
    let hash = Argon2::default()
        .hash_password(pw.as_bytes())
        .map_err(|e| AppError::internal(format!("密码加密失败: {e}")))?;
    Ok(hash.to_string())
}

pub fn verify_password(hash: &str, pw: &str) -> bool {
    match PasswordHash::new(hash) {
        Ok(parsed) => Argon2::default().verify_password(pw.as_bytes(), &parsed).is_ok(),
        Err(_) => false,
    }
}

/// 256 bit 随机 token（两个 UUIDv4 拼起来 = 32 字节随机数）
pub fn new_token() -> String {
    format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple())
}

pub fn token_from_headers(headers: &HeaderMap, query_token: Option<&str>) -> Option<String> {
    if let Some(a) = headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok()) {
        let rest = a.strip_prefix("Bearer ").or_else(|| a.strip_prefix("bearer "));
        if let Some(t) = rest {
            let t = t.trim();
            if !t.is_empty() {
                return Some(t.to_string());
            }
        }
    }
    if let Some(cookie) = headers.get(header::COOKIE).and_then(|v| v.to_str().ok()) {
        for part in cookie.split(';') {
            let part = part.trim();
            if let Some(v) = part.strip_prefix("qn_token=") {
                let t = v.trim();
                if !t.is_empty() {
                    return Some(t.to_string());
                }
            }
        }
    }
    query_token.filter(|t| !t.is_empty()).map(|s| s.to_string())
}

fn query_token(parts: &Parts) -> Option<String> {
    let q = parts.uri.query()?;
    for kv in q.split('&') {
        if let Some((k, v)) = kv.split_once('=') {
            if k == "token" && !v.is_empty() {
                return Some(v.to_string());
            }
        }
    }
    None
}

/// 校验 token 是否是有效会话（不刷新 last_seen_at、不学习公网地址）：health / network 等公开接口按需判断身份用
pub fn session_valid(state: &AppState, token: &str) -> bool {
    state
        .db
        .call(|c| c.query_row("SELECT 1 FROM sessions WHERE token = ?1", [token], |r| r.get::<_, i64>(0)).optional())
        .ok()
        .flatten()
        .is_some()
}

/// 会话表清理（登录时调用）：删掉 180 天未活跃的会话；每个账号最多保留最近活跃的 20 个
pub fn prune_sessions(state: &AppState, user_id: &str) {
    let now = now_secs();
    let expire_before = now - 180 * 24 * 3600;
    let _ = state.db.call(|c| {
        c.execute("DELETE FROM sessions WHERE last_seen_at < ?1", [expire_before])?;
        c.execute(
            "DELETE FROM sessions WHERE user_id = ?1 AND token NOT IN (SELECT token FROM sessions WHERE user_id = ?1 ORDER BY last_seen_at DESC, created_at DESC LIMIT 20)",
            [user_id],
        )?;
        Ok(())
    });
}

/// 真实对端 IP（由连接层注入的 x-qn-peer；客户端伪造的同名头已在连接层清掉）。取不到时返回 "unknown"。
pub fn client_ip(headers: &HeaderMap) -> String {
    headers
        .get("x-qn-peer")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "unknown".to_string())
}

// ---------------------------------------------------------------- 媒体短效令牌（?token= 用）

/// 媒体短效令牌：`m1.<userId>.<exp>.<sig>`，sig = hex(sha256("qn-media-v1:<userId>:<exp>:<secret>"))
/// 只能访问媒体接口（stream / transcode / cover / lyrics），到期自动失效；会话 token 仍可照常放在 ?token= 里使用。
pub fn media_sign(secret: &str, user_id: &str, exp: i64) -> String {
    let mut h = Sha256::new();
    h.update(format!("qn-media-v1:{user_id}:{exp}:{secret}").as_bytes());
    hex::encode(h.finalize())
}

pub fn new_media_token(secret: &str, user_id: &str, exp: i64) -> String {
    format!("m1.{}.{}.{}", user_id, exp, media_sign(secret, user_id, exp))
}

fn is_hex_str(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_hexdigit())
}

/// 校验媒体短效令牌：返回 user_id；格式不对 / 过期 / 签名不符返回 None
pub fn verify_media_token(secret: &str, token: &str) -> Option<String> {
    let mut it = token.split('.');
    if it.next()? != "m1" {
        return None;
    }
    let uid = it.next()?;
    let exp_s = it.next()?;
    let sig = it.next()?;
    if it.next().is_some() || !is_hex_str(uid) || uid.len() > 64 || sig.len() != 64 || !is_hex_str(sig) {
        return None;
    }
    let exp: i64 = exp_s.parse().ok()?;
    if exp <= now_secs() {
        return None;
    }
    let expect = media_sign(secret, uid, exp);
    // 定长十六进制签名逐字节比较（避免提前返回泄露前缀信息）
    let (a, b) = (sig.as_bytes(), expect.as_bytes());
    if a.len() != b.len() {
        return None;
    }
    let mut diff = 0u8;
    for i in 0..a.len() {
        diff |= a[i] ^ b[i];
    }
    if diff != 0 {
        return None;
    }
    Some(uid.to_string())
}

/// 媒体令牌只允许访问这些路径前缀
fn is_media_path(path: &str) -> bool {
    path.starts_with("/api/v1/stream/")
        || path.starts_with("/api/v1/transcode/")
        || path.starts_with("/api/v1/cover/")
        || path.starts_with("/api/v1/lyrics/")
}

/// 已登录用户（支持 Authorization: Bearer、Cookie qn_token、?token= 三种方式）
pub struct AuthUser {
    pub user_id: String,
    pub username: String,
    pub is_admin: bool,
}

impl FromRequestParts<AppState> for AuthUser {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, Self::Rejection> {
        let qt = query_token(parts);
        let token = token_from_headers(&parts.headers, qt.as_deref())
            .ok_or_else(|| AppError::unauthorized("未登录"))?;
        // 媒体短效令牌（m1.…）：只放行媒体接口，不查会话表、不续期
        if token.starts_with("m1.") {
            if !is_media_path(parts.uri.path()) {
                return Err(AppError::unauthorized("该令牌仅用于媒体访问"));
            }
            let uid = verify_media_token(&state.media_secret, &token).ok_or_else(|| AppError::unauthorized("媒体令牌无效或已过期"))?;
            let uname: Option<String> = state
                .db
                .call(|c| c.query_row("SELECT username FROM users WHERE id = ?1", [&uid], |r| r.get(0)).optional())
                .map_err(AppError::from)?;
            let Some(username) = uname else {
                return Err(AppError::unauthorized("媒体令牌无效或已过期"));
            };
            return Ok(AuthUser { user_id: uid, username, is_admin: false });
        }
        let row = state
            .db
            .call(|c| {
                c.query_row(
                    "SELECT u.id, u.username, u.is_admin, s.last_seen_at FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token = ?1",
                    [&token],
                    |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, i64>(2)?, r.get::<_, i64>(3)?)),
                )
                .optional()
            })
            .map_err(AppError::from)?;
        match row {
            Some((user_id, username, is_admin, last_seen_at)) => {
                // 活跃时间心跳节流：同一会话 60 秒内最多写一次库（流转时前端每秒轮询，避免每秒写 SQLite）
                let now = now_secs();
                if now - last_seen_at >= SESSION_TOUCH_SECS {
                    let _ = state.db.call(|c| {
                        c.execute("UPDATE sessions SET last_seen_at = ?1 WHERE token = ?2", rusqlite::params![now, token])
                    });
                }
                // 已登录的有效请求：顺手学习公网地址（外网用 DDNS 域名访问时记下 Host，无需用户设置）
                crate::network::observe_request(state, &parts.headers);
                Ok(AuthUser { user_id, username, is_admin: is_admin != 0 })
            }
            None => Err(AppError::unauthorized("登录已失效，请重新登录")),
        }
    }
}

/// 管理员用户
#[allow(dead_code)]
pub struct AdminUser(pub AuthUser);

impl FromRequestParts<AppState> for AdminUser {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, Self::Rejection> {
        let u = AuthUser::from_request_parts(parts, state).await?;
        if !u.is_admin {
            return Err(AppError::forbidden("需要管理员权限"));
        }
        Ok(AdminUser(u))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media_token_sign_verify_and_expiry() {
        let secret = "0123456789abcdef0123456789abcdef";
        let exp = now_secs() + 600;
        let t = new_media_token(secret, "abc123", exp);
        assert!(t.starts_with("m1.abc123."));
        assert_eq!(verify_media_token(secret, &t).as_deref(), Some("abc123"));
        // 密钥不同 / 篡改用户 / 篡改过期时间 → 拒绝
        assert!(verify_media_token("ffffffffffffffffffffffffffffffff", &t).is_none());
        assert!(verify_media_token(secret, &t.replacen("abc123", "abc124", 1)).is_none());
        let mut bad = t.clone().into_bytes();
        let last = bad.len() - 1;
        bad[last] = if bad[last] == b'0' { b'1' } else { b'0' };
        assert!(verify_media_token(secret, &String::from_utf8(bad).unwrap()).is_none());
        // 过期 → 拒绝
        let expired = new_media_token(secret, "abc", now_secs() - 5);
        assert!(verify_media_token(secret, &expired).is_none());
        // 畸形 / 非媒体令牌 → 拒绝
        assert!(verify_media_token(secret, "m1.abc.9999999999999.deadbeef").is_none());
        assert!(verify_media_token(secret, "plain-session-token").is_none());
        assert!(verify_media_token(secret, &new_media_token(secret, "../x", exp)).is_none());
        assert!(verify_media_token(secret, &format!("{}.extra", t)).is_none());
    }
}
