use argon2::password_hash::phc::PasswordHash;
use argon2::{Argon2, PasswordHasher, PasswordVerifier};
use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use axum::http::{header, HeaderMap};
use rusqlite::OptionalExtension;
use uuid::Uuid;

use crate::error::AppError;
use crate::models::now_secs;
use crate::state::AppState;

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
        let row = state
            .db
            .call(|c| {
                c.query_row(
                    "SELECT u.id, u.username, u.is_admin FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token = ?1",
                    [&token],
                    |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, i64>(2)?)),
                )
                .optional()
            })
            .map_err(AppError::from)?;
        match row {
            Some((user_id, username, is_admin)) => {
                let now = now_secs();
                let _ = state.db.call(|c| {
                    c.execute("UPDATE sessions SET last_seen_at = ?1 WHERE token = ?2", rusqlite::params![now, token])
                });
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
