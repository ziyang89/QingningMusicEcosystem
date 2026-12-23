//! 0.3.10 社交 / 体验类接口：歌单、跨端播放进度同步、用户自助改密、推荐、媒体短效令牌。
//! 全部按账号隔离；歌单与进度只能读写自己的数据。

use std::collections::{HashMap, HashSet};

use axum::extract::{Path, Query, State};
use axum::http::HeaderMap;
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use rusqlite::{params, OptionalExtension};
use serde::Deserialize;
use serde_json::{json, Value as JsonValue};

use crate::api::validate_password;
use crate::auth::{hash_password, token_from_headers, verify_password, AuthUser};
use crate::error::{AppError, AppResult};
use crate::models::{now_secs, track_from_row, TrackDto, TRACK_COLS};
use crate::state::AppState;

fn ok(data: JsonValue) -> Json<JsonValue> {
    Json(json!({ "code": 0, "msg": "ok", "data": data }))
}

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/v1/me/password", post(change_my_password))
        .route("/api/v1/playlists", get(list_playlists).post(create_playlist))
        .route("/api/v1/playlists/{id}", get(get_playlist).put(update_playlist).delete(delete_playlist))
        .route("/api/v1/playlists/{id}/tracks", post(add_playlist_tracks))
        .route("/api/v1/playlists/{id}/tracks/order", put(reorder_playlist_tracks))
        .route("/api/v1/playlists/{id}/tracks/{track_id}", delete(remove_playlist_track))
        .route("/api/v1/progress", get(list_progress))
        .route("/api/v1/progress/{track_id}", get(get_progress).put(put_progress))
        .route("/api/v1/recommend", get(recommend))
        .route("/api/v1/media/token", post(issue_media_token))
}

// ---------------------------------------------------------------- 自助改密

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ChangePasswordReq {
    old_password: String,
    new_password: String,
}

/// 用户修改自己的密码：需要旧密码；改完该账号其他登录全部失效，仅保留当前会话
async fn change_my_password(
    State(st): State<AppState>,
    user: AuthUser,
    headers: HeaderMap,
    Json(req): Json<ChangePasswordReq>,
) -> AppResult<Json<JsonValue>> {
    validate_password(&req.new_password).map_err(AppError::bad_request)?;
    if req.old_password == req.new_password {
        return Err(AppError::bad_request("新密码不能与旧密码相同"));
    }
    let hash: Option<String> = st
        .db
        .call(|c| c.query_row("SELECT password_hash FROM users WHERE id = ?1", [&user.user_id], |r| r.get(0)).optional())?;
    let Some(hash) = hash else {
        return Err(AppError::not_found("账号不存在"));
    };
    let old = req.old_password.clone();
    let valid = tokio::task::spawn_blocking(move || verify_password(&hash, &old)).await.unwrap_or(false);
    if !valid {
        return Err(AppError::bad_request("旧密码不正确"));
    }
    let new_pw = req.new_password.clone();
    let new_hash = tokio::task::spawn_blocking(move || hash_password(&new_pw))
        .await
        .map_err(|e| AppError::internal(format!("密码加密失败: {e}")))??;
    st.db.call(|c| c.execute("UPDATE users SET password_hash = ?1 WHERE id = ?2", params![new_hash, user.user_id]))?;
    // 其他会话全部失效（当前会话保留，避免改完密码自己被踢下线）
    let cur = token_from_headers(&headers, None).unwrap_or_default();
    let revoked = st
        .db
        .call(|c| c.execute("DELETE FROM sessions WHERE user_id = ?1 AND token != ?2", params![user.user_id, cur]))?;
    tracing::info!("用户「{}」修改了自己的密码（其他 {} 个会话已失效）", user.username, revoked);
    Ok(ok(json!({ "ok": true, "revokedSessions": revoked })))
}

// ---------------------------------------------------------------- 歌单

fn validate_playlist_name(raw: &str) -> Result<String, String> {
    let v = raw.trim();
    let n = v.chars().count();
    if n == 0 {
        return Err("歌单名称不能为空".into());
    }
    if n > 60 {
        return Err("歌单名称最多 60 个字符".into());
    }
    if v.chars().any(|c| c.is_control()) {
        return Err("歌单名称包含非法字符".into());
    }
    Ok(v.to_string())
}

fn validate_playlist_desc(raw: &str) -> Result<String, String> {
    let v = raw.trim();
    if v.chars().count() > 200 {
        return Err("歌单简介最多 200 个字符".into());
    }
    if v.chars().any(|c| c.is_control() && c != '\n') {
        return Err("歌单简介包含非法字符".into());
    }
    Ok(v.to_string())
}

/// 歌单摘要 JSON（含曲目数、封面取自第一首有封面的歌）
fn playlist_summary(st: &AppState, user_id: &str, id: &str) -> AppResult<Option<JsonValue>> {
    let row = st.db.call(|c| {
        let sql = "SELECT p.id, p.name, p.description, p.created_at, p.updated_at, \
            (SELECT COUNT(*) FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id AND t.missing = 0 WHERE pt.playlist_id = p.id), \
            (SELECT pt.track_id FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id AND t.missing = 0 WHERE pt.playlist_id = p.id ORDER BY pt.position ASC, pt.added_at ASC, pt.track_id ASC LIMIT 1), \
            (SELECT t2.cover_id FROM tracks t2 WHERE t2.id = (SELECT pt.track_id FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id AND t.missing = 0 WHERE pt.playlist_id = p.id ORDER BY pt.position ASC, pt.added_at ASC, pt.track_id ASC LIMIT 1)) \
            FROM playlists p WHERE p.id = ?1 AND p.user_id = ?2";
        c.query_row(sql, params![id, user_id], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)?,
                r.get::<_, i64>(4)?,
                r.get::<_, i64>(5)?,
                r.get::<_, Option<String>>(6)?,
                r.get::<_, Option<String>>(7)?,
            ))
        })
        .optional()
    })?;
    let Some((id, name, description, created_at, updated_at, count, cover_track, cover_id)) = row else {
        return Ok(None);
    };
    Ok(Some(json!({
        "id": id,
        "name": name,
        "description": description,
        "trackCount": count,
        "coverTrackId": cover_track,
        "coverUri": cover_id.map(|c| format!("/api/v1/cover/{c}?size=320")),
        "createdAt": created_at,
        "updatedAt": updated_at,
    })))
}

/// 歌单内曲目（按 position 顺序，隐藏已缺失文件；isFavorite 按当前账号标记）
fn playlist_tracks(st: &AppState, user_id: &str, playlist_id: &str) -> AppResult<Vec<TrackDto>> {
    let v = st.db.call(|c| {
        let favs: HashSet<String> = {
            let mut fs = c.prepare("SELECT track_id FROM favorites WHERE user_id = ?1")?;
            let rows = fs.query_map([user_id], |r| r.get::<_, String>(0))?;
            let mut s = HashSet::new();
            for x in rows {
                s.insert(x?);
            }
            s
        };
        let sql = format!(
            "SELECT {TRACK_COLS} FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id \
             WHERE pt.playlist_id = ?1 AND t.missing = 0 ORDER BY pt.position ASC, pt.added_at ASC, pt.track_id ASC"
        );
        let mut stmt = c.prepare(&sql)?;
        let rows = stmt.query_map([playlist_id], |r| track_from_row(r, false))?;
        let mut v = Vec::new();
        for x in rows {
            let mut t = x?;
            t.is_favorite = favs.contains(&t.id);
            v.push(t);
        }
        Ok(v)
    })?;
    Ok(v)
}

/// 校验歌单属于当前账号，不存在或不属于自己统一返回 404（不泄露他人歌单是否存在）
fn ensure_owned(st: &AppState, user_id: &str, id: &str) -> AppResult<()> {
    let exists: Option<i64> = st
        .db
        .call(|c| c.query_row("SELECT 1 FROM playlists WHERE id = ?1 AND user_id = ?2", params![id, user_id], |r| r.get(0)).optional())?;
    if exists.is_none() {
        return Err(AppError::not_found("歌单不存在"));
    }
    Ok(())
}

async fn list_playlists(State(st): State<AppState>, user: AuthUser) -> AppResult<Json<JsonValue>> {
    let ids: Vec<String> = st.db.call(|c| {
        let mut stmt = c.prepare("SELECT id FROM playlists WHERE user_id = ?1 ORDER BY updated_at DESC, created_at DESC, id ASC")?;
        let rows = stmt.query_map([&user.user_id], |r| r.get::<_, String>(0))?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    let mut list = Vec::with_capacity(ids.len());
    for id in &ids {
        if let Some(p) = playlist_summary(&st, &user.user_id, id)? {
            list.push(p);
        }
    }
    Ok(ok(json!({ "total": list.len(), "list": list })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PlaylistCreateReq {
    name: String,
    #[serde(default)]
    description: String,
}

async fn create_playlist(State(st): State<AppState>, user: AuthUser, Json(req): Json<PlaylistCreateReq>) -> AppResult<Json<JsonValue>> {
    let name = validate_playlist_name(&req.name).map_err(AppError::bad_request)?;
    let desc = validate_playlist_desc(&req.description).map_err(AppError::bad_request)?;
    let count: i64 = st.db.call(|c| c.query_row("SELECT COUNT(*) FROM playlists WHERE user_id = ?1", [&user.user_id], |r| r.get(0)))?;
    if count >= 200 {
        return Err(AppError::bad_request("歌单数量已达上限（200 个），请先删除不用的歌单"));
    }
    let id = uuid::Uuid::new_v4().simple().to_string();
    let now = now_secs();
    st.db.call(|c| {
        c.execute(
            "INSERT INTO playlists(id, user_id, name, description, created_at, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
            params![id, user.user_id, name, desc, now],
        )
    })?;
    let p = playlist_summary(&st, &user.user_id, &id)?.ok_or_else(|| AppError::internal("创建歌单失败"))?;
    Ok(ok(p))
}

async fn get_playlist(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    let Some(mut p) = playlist_summary(&st, &user.user_id, &id)? else {
        return Err(AppError::not_found("歌单不存在"));
    };
    let tracks = playlist_tracks(&st, &user.user_id, &id)?;
    if let Some(o) = p.as_object_mut() {
        o.insert("tracks".into(), serde_json::to_value(&tracks).unwrap_or(JsonValue::Null));
    }
    Ok(ok(p))
}

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct PlaylistUpdateReq {
    name: Option<String>,
    description: Option<String>,
}

async fn update_playlist(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>, Json(req): Json<PlaylistUpdateReq>) -> AppResult<Json<JsonValue>> {
    ensure_owned(&st, &user.user_id, &id)?;
    if req.name.is_none() && req.description.is_none() {
        return Err(AppError::bad_request("没有需要修改的内容"));
    }
    let now = now_secs();
    if let Some(n) = req.name.as_deref() {
        let name = validate_playlist_name(n).map_err(AppError::bad_request)?;
        st.db.call(|c| c.execute("UPDATE playlists SET name = ?1, updated_at = ?2 WHERE id = ?3 AND user_id = ?4", params![name, now, id, user.user_id]))?;
    }
    if let Some(d) = req.description.as_deref() {
        let desc = validate_playlist_desc(d).map_err(AppError::bad_request)?;
        st.db.call(|c| c.execute("UPDATE playlists SET description = ?1, updated_at = ?2 WHERE id = ?3 AND user_id = ?4", params![desc, now, id, user.user_id]))?;
    }
    let p = playlist_summary(&st, &user.user_id, &id)?.ok_or_else(|| AppError::not_found("歌单不存在"))?;
    Ok(ok(p))
}

async fn delete_playlist(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>) -> AppResult<Json<JsonValue>> {
    ensure_owned(&st, &user.user_id, &id)?;
    st.db.call(|c| {
        let tx = c.transaction()?;
        tx.execute("DELETE FROM playlist_tracks WHERE playlist_id = ?1", [&id])?;
        tx.execute("DELETE FROM playlists WHERE id = ?1 AND user_id = ?2", params![id, user.user_id])?;
        tx.commit()?;
        Ok(())
    })?;
    Ok(ok(json!({ "deleted": id })))
}

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct PlaylistTracksAddReq {
    track_id: Option<String>,
    track_ids: Option<Vec<String>>,
}

async fn add_playlist_tracks(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>, Json(req): Json<PlaylistTracksAddReq>) -> AppResult<Json<JsonValue>> {
    ensure_owned(&st, &user.user_id, &id)?;
    let mut raw: Vec<String> = Vec::new();
    if let Some(t) = req.track_id {
        raw.push(t);
    }
    if let Some(v) = req.track_ids {
        raw.extend(v);
    }
    // 去重（保持顺序）
    let mut ids: Vec<String> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    for t in raw {
        let t = t.trim().to_string();
        if !t.is_empty() && seen.insert(t.clone()) {
            ids.push(t);
        }
    }
    if ids.is_empty() {
        return Err(AppError::bad_request("请选择要添加的歌曲"));
    }
    if ids.len() > 500 {
        return Err(AppError::bad_request("一次最多添加 500 首歌曲"));
    }
    // 校验曲目都存在且未缺失
    {
        let ids2 = ids.clone();
        let missing = st.db.call(move |c| {
            let mut stmt = c.prepare("SELECT 1 FROM tracks WHERE id = ?1 AND missing = 0")?;
            let mut bad = Vec::new();
            for t in &ids2 {
                let ok: Option<i64> = stmt.query_row([t], |r| r.get(0)).optional()?;
                if ok.is_none() {
                    bad.push(t.clone());
                }
            }
            Ok(bad)
        })?;
        if !missing.is_empty() {
            return Err(AppError::not_found(format!("曲目不存在：{}", missing[0])));
        }
    }
    let now = now_secs();
    let added = st.db.call(|c| {
        let tx = c.transaction()?;
        let mut pos: i64 = tx.query_row("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_tracks WHERE playlist_id = ?1", [&id], |r| r.get(0))?;
        let mut added = 0i64;
        {
            let mut ins = tx.prepare("INSERT OR IGNORE INTO playlist_tracks(playlist_id, track_id, position, added_at) VALUES (?1, ?2, ?3, ?4)")?;
            for t in &ids {
                let n = ins.execute(params![id, t, pos, now])?;
                if n > 0 {
                    added += 1;
                    pos += 1;
                }
            }
        }
        tx.execute("UPDATE playlists SET updated_at = ?1 WHERE id = ?2 AND user_id = ?3", params![now, id, user.user_id])?;
        tx.commit()?;
        Ok(added)
    })?;
    let p = playlist_summary(&st, &user.user_id, &id)?.ok_or_else(|| AppError::not_found("歌单不存在"))?;
    Ok(ok(json!({ "playlist": p, "added": added })))
}

async fn remove_playlist_track(State(st): State<AppState>, user: AuthUser, Path((id, track_id)): Path<(String, String)>) -> AppResult<Json<JsonValue>> {
    ensure_owned(&st, &user.user_id, &id)?;
    let now = now_secs();
    let removed = st.db.call(|c| {
        let tx = c.transaction()?;
        let n = tx.execute("DELETE FROM playlist_tracks WHERE playlist_id = ?1 AND track_id = ?2", params![id, track_id])?;
        if n > 0 {
            // 删除后把 position 重新压紧为 0..n-1
            let remaining: Vec<String> = {
                let mut stmt = tx.prepare("SELECT track_id FROM playlist_tracks WHERE playlist_id = ?1 ORDER BY position ASC, added_at ASC, track_id ASC")?;
                let rows = stmt.query_map([&id], |r| r.get::<_, String>(0))?;
                let mut v = Vec::new();
                for x in rows {
                    v.push(x?);
                }
                v
            };
            {
                let mut upd = tx.prepare("UPDATE playlist_tracks SET position = ?1 WHERE playlist_id = ?2 AND track_id = ?3")?;
                for (i, t) in remaining.iter().enumerate() {
                    upd.execute(params![i as i64, id, t])?;
                }
            }
            tx.execute("UPDATE playlists SET updated_at = ?1 WHERE id = ?2 AND user_id = ?3", params![now, id, user.user_id])?;
        }
        tx.commit()?;
        Ok(n > 0)
    })?;
    let p = playlist_summary(&st, &user.user_id, &id)?.ok_or_else(|| AppError::not_found("歌单不存在"))?;
    Ok(ok(json!({ "playlist": p, "removed": removed })))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PlaylistOrderReq {
    track_ids: Vec<String>,
}

async fn reorder_playlist_tracks(State(st): State<AppState>, user: AuthUser, Path(id): Path<String>, Json(req): Json<PlaylistOrderReq>) -> AppResult<Json<JsonValue>> {
    ensure_owned(&st, &user.user_id, &id)?;
    let ids = req.track_ids.clone();
    let current: Vec<String> = st.db.call(|c| {
        let mut stmt = c.prepare("SELECT track_id FROM playlist_tracks WHERE playlist_id = ?1")?;
        let rows = stmt.query_map([&id], |r| r.get::<_, String>(0))?;
        let mut v = Vec::new();
        for x in rows {
            v.push(x?);
        }
        Ok(v)
    })?;
    let cur_set: HashSet<&String> = current.iter().collect();
    let new_set: HashSet<&String> = ids.iter().collect();
    if ids.len() != current.len() || new_set.len() != ids.len() || cur_set != new_set {
        return Err(AppError::bad_request("顺序列表必须包含歌单内的全部曲目且不能重复"));
    }
    let now = now_secs();
    st.db.call(|c| {
        let tx = c.transaction()?;
        {
            let mut upd = tx.prepare("UPDATE playlist_tracks SET position = ?1 WHERE playlist_id = ?2 AND track_id = ?3")?;
            for (i, t) in ids.iter().enumerate() {
                upd.execute(params![i as i64, id, t])?;
            }
        }
        tx.execute("UPDATE playlists SET updated_at = ?1 WHERE id = ?2 AND user_id = ?3", params![now, id, user.user_id])?;
        tx.commit()?;
        Ok(())
    })?;
    let p = playlist_summary(&st, &user.user_id, &id)?.ok_or_else(|| AppError::not_found("歌单不存在"))?;
    Ok(ok(p))
}

// ---------------------------------------------------------------- 播放进度同步

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ProgressPutReq {
    position_ms: i64,
    #[serde(default)]
    duration_ms: Option<i64>,
    /// 客户端记录的最后更新时间（Unix 秒，可选）；比服务端已有的旧则忽略本次写入（后写胜出）
    #[serde(default)]
    updated_at: Option<i64>,
}

fn progress_json(track_id: &str, position_ms: i64, duration_ms: i64, updated_at: i64) -> JsonValue {
    json!({ "trackId": track_id, "positionMs": position_ms, "durationMs": duration_ms, "updatedAt": updated_at })
}

fn track_duration(st: &AppState, track_id: &str) -> AppResult<Option<i64>> {
    let row: Option<(i64, i64)> = st
        .db
        .call(|c| c.query_row("SELECT duration_ms, missing FROM tracks WHERE id = ?1", [track_id], |r| Ok((r.get(0)?, r.get(1)?))).optional())?;
    Ok(row.and_then(|(d, m)| if m == 0 { Some(d) } else { None }))
}

async fn put_progress(State(st): State<AppState>, user: AuthUser, Path(track_id): Path<String>, Json(req): Json<ProgressPutReq>) -> AppResult<Json<JsonValue>> {
    if req.position_ms < 0 {
        return Err(AppError::bad_request("positionMs 不能为负数"));
    }
    let Some(track_dur) = track_duration(&st, &track_id)? else {
        return Err(AppError::not_found("曲目不存在"));
    };
    let dur = if track_dur > 0 { track_dur } else { req.duration_ms.unwrap_or(0).max(0) };
    let mut pos = req.position_ms;
    if dur > 0 && pos > dur {
        pos = dur;
    }
    let now = now_secs();
    // 客户端时间戳只接受合理范围（不能是 0/负数，也不能领先服务端超过 10 分钟）
    let mut ts = req.updated_at.unwrap_or(now);
    if ts <= 0 || ts > now + 600 {
        ts = now;
    }
    st.db.call(|c| {
        let tx = c.transaction()?;
        tx.execute(
            "INSERT INTO play_progress(user_id, track_id, position_ms, duration_ms, updated_at) VALUES (?1, ?2, ?3, ?4, ?5) \
             ON CONFLICT(user_id, track_id) DO UPDATE SET position_ms = excluded.position_ms, duration_ms = excluded.duration_ms, updated_at = excluded.updated_at \
             WHERE excluded.updated_at >= play_progress.updated_at",
            params![user.user_id, track_id, pos, dur, ts],
        )?;
        // 每个账号只保留最近 300 条进度，避免表无限增长
        tx.execute(
            "DELETE FROM play_progress WHERE user_id = ?1 AND track_id NOT IN (SELECT track_id FROM play_progress WHERE user_id = ?1 ORDER BY updated_at DESC, track_id ASC LIMIT 300)",
            [&user.user_id],
        )?;
        tx.commit()?;
        Ok(())
    })?;
    let row: (i64, i64, i64) = st
        .db
        .call(|c| c.query_row("SELECT position_ms, duration_ms, updated_at FROM play_progress WHERE user_id = ?1 AND track_id = ?2", params![user.user_id, track_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))))?;
    Ok(ok(progress_json(&track_id, row.0, row.1, row.2)))
}

async fn get_progress(State(st): State<AppState>, user: AuthUser, Path(track_id): Path<String>) -> AppResult<Json<JsonValue>> {
    let Some(track_dur) = track_duration(&st, &track_id)? else {
        return Err(AppError::not_found("曲目不存在"));
    };
    let row: Option<(i64, i64, i64)> = st
        .db
        .call(|c| c.query_row("SELECT position_ms, duration_ms, updated_at FROM play_progress WHERE user_id = ?1 AND track_id = ?2", params![user.user_id, track_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))).optional())?;
    let (pos, dur, ts) = row.unwrap_or((0, track_dur, 0));
    Ok(ok(progress_json(&track_id, pos, dur, ts)))
}

#[derive(Deserialize)]
struct ProgressQuery {
    limit: Option<i64>,
}

/// 最近 N 首的播放进度（按 updatedAt 倒序，带完整曲目信息，用于各端「继续聆听」）
async fn list_progress(State(st): State<AppState>, user: AuthUser, Query(q): Query<ProgressQuery>) -> AppResult<Json<JsonValue>> {
    let limit = q.limit.unwrap_or(30).clamp(1, 100);
    let list: Vec<JsonValue> = st.db.call(|c| {
        let favs: HashSet<String> = {
            let mut fs = c.prepare("SELECT track_id FROM favorites WHERE user_id = ?1")?;
            let rows = fs.query_map([&user.user_id], |r| r.get::<_, String>(0))?;
            let mut s = HashSet::new();
            for x in rows {
                s.insert(x?);
            }
            s
        };
        let sql = format!(
            "SELECT {TRACK_COLS}, p.position_ms, p.duration_ms, p.updated_at FROM tracks t JOIN play_progress p ON p.track_id = t.id AND p.user_id = ?1 \
             WHERE t.missing = 0 ORDER BY p.updated_at DESC, t.id ASC LIMIT ?2"
        );
        let mut stmt = c.prepare(&sql)?;
        let rows = stmt.query_map(params![user.user_id, limit], |r| {
            let t = track_from_row(r, false)?;
            Ok((t, r.get::<_, i64>(20)?, r.get::<_, i64>(21)?, r.get::<_, i64>(22)?))
        })?;
        let mut v = Vec::new();
        for x in rows {
            let (mut t, pos, dur, ts) = x?;
            t.is_favorite = favs.contains(&t.id);
            v.push(json!({ "track": t, "positionMs": pos, "durationMs": dur, "updatedAt": ts }));
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "total": list.len(), "list": list })))
}

// ---------------------------------------------------------------- 推荐（收藏 + 播放历史 + 全库热度）

fn fnv1a(s: &str) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in s.as_bytes() {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    h
}

#[derive(Deserialize)]
struct RecommendQuery {
    limit: Option<i64>,
}

async fn recommend(State(st): State<AppState>, user: AuthUser, Query(q): Query<RecommendQuery>) -> AppResult<Json<JsonValue>> {
    let limit = q.limit.unwrap_or(30).clamp(1, 100) as usize;
    let now = now_secs();
    let (tracks, favs, hist) = st.db.call(|c| {
        let mut stmt = c.prepare("SELECT t.id, t.artist_name, t.genre, t.album_name, COALESCE(tp.plays, 0) FROM tracks t LEFT JOIN track_plays tp ON tp.track_id = t.id WHERE t.missing = 0")?;
        let tracks: Vec<(String, String, String, String, i64)> = stmt
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)))?
            .flatten()
            .collect();
        let favs: Vec<String> = {
            let mut s = c.prepare("SELECT track_id FROM favorites WHERE user_id = ?1")?;
            let rows = s.query_map([&user.user_id], |r| r.get::<_, String>(0))?;
            let mut v = Vec::new();
            for x in rows {
                v.push(x?);
            }
            v
        };
        let hist: Vec<(String, i64, i64)> = {
            let mut s = c.prepare("SELECT track_id, COUNT(*), MAX(played_at) FROM play_history WHERE user_id = ?1 GROUP BY track_id")?;
            let rows = s.query_map([&user.user_id], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?, r.get::<_, i64>(2)?)))?;
            let mut v = Vec::new();
            for x in rows {
                v.push(x?);
            }
            v
        };
        Ok((tracks, favs, hist))
    })?;
    if tracks.is_empty() {
        return Ok(ok(json!({ "list": [], "total": 0, "algorithm": "affinity-v1" })));
    }
    let fav_set: HashSet<&str> = favs.iter().map(|s| s.as_str()).collect();
    let meta: HashMap<&str, (&str, &str, &str)> = tracks.iter().map(|(id, a, g, al, _)| (id.as_str(), (a.as_str(), g.as_str(), al.as_str()))).collect();
    let mut artist_w: HashMap<&str, f64> = HashMap::new();
    let mut genre_w: HashMap<&str, f64> = HashMap::new();
    let mut album_w: HashMap<&str, f64> = HashMap::new();
    for fid in &favs {
        if let Some((a, g, al)) = meta.get(fid.as_str()) {
            *artist_w.entry(a).or_insert(0.0) += 4.0;
            *genre_w.entry(g).or_insert(0.0) += 2.0;
            *album_w.entry(al).or_insert(0.0) += 2.4;
        }
    }
    let mut last_played: HashMap<&str, (i64, i64)> = HashMap::new();
    for (tid, cnt, last) in &hist {
        last_played.insert(tid.as_str(), (*cnt, *last));
        if let Some((a, g, al)) = meta.get(tid.as_str()) {
            let age_h = ((now - last).max(0) as f64) / 3600.0;
            let decay = 0.5f64.powf(age_h / 72.0).max(0.15);
            let w = (1.0 + *cnt as f64).ln() * 0.9 * decay;
            *artist_w.entry(a).or_insert(0.0) += w;
            *genre_w.entry(g).or_insert(0.0) += w * 0.5;
            *album_w.entry(al).or_insert(0.0) += w * 0.6;
        }
    }
    let norm = |m: &HashMap<&str, f64>| m.values().cloned().fold(0.0f64, f64::max).max(1.0);
    let (ma, mg, mal) = (norm(&artist_w), norm(&genre_w), norm(&album_w));
    let day = now / 86400;
    let mut scored: Vec<(f64, usize)> = tracks
        .iter()
        .enumerate()
        .map(|(i, (id, a, g, al, plays))| {
            let hot = (1.0 + *plays as f64).ln() * 0.45;
            let mut s = 1.9 * artist_w.get(a.as_str()).copied().unwrap_or(0.0) / ma
                + 0.8 * genre_w.get(g.as_str()).copied().unwrap_or(0.0) / mg
                + 0.6 * album_w.get(al.as_str()).copied().unwrap_or(0.0) / mal
                + hot;
            if let Some((_, last)) = last_played.get(id.as_str()) {
                let age = now - last;
                if age < 2 * 3600 {
                    s -= 100.0; // 最近 2 小时听过：几乎排到最后
                } else if age < 24 * 3600 {
                    s -= 1.5 * (1.0 - age as f64 / (24.0 * 3600.0));
                }
            }
            // 当天稳定的轻微随机抖动，避免每次刷新顺序完全一样
            let jitter = ((fnv1a(id) ^ (day as u64).wrapping_mul(0x9e37_79b9_7f4a_7c15)) % 1000) as f64 / 1000.0 * 0.35;
            (s + jitter, i)
        })
        .collect();
    scored.sort_by(|x, y| y.0.partial_cmp(&x.0).unwrap_or(std::cmp::Ordering::Equal).then_with(|| tracks[x.1].0.cmp(&tracks[y.1].0)));
    let mut picked: Vec<usize> = Vec::new();
    let mut per_artist: HashMap<&str, usize> = HashMap::new();
    for &(_, i) in &scored {
        if picked.len() >= limit {
            break;
        }
        let a = tracks[i].1.as_str();
        let c = per_artist.get(a).copied().unwrap_or(0);
        if c >= 2 {
            continue; // 同一歌手最多 2 首，提升多样性
        }
        per_artist.insert(a, c + 1);
        picked.push(i);
    }
    if picked.len() < limit {
        let chosen: HashSet<usize> = picked.iter().copied().collect();
        for &(_, i) in &scored {
            if picked.len() >= limit {
                break;
            }
            if !chosen.contains(&i) {
                picked.push(i);
            }
        }
    }
    let ids: Vec<String> = picked.iter().map(|&i| tracks[i].0.clone()).collect();
    let list: Vec<TrackDto> = st.db.call(|c| {
        let sql = format!("SELECT {TRACK_COLS} FROM tracks t WHERE t.id = ?1 AND t.missing = 0");
        let mut stmt = c.prepare(&sql)?;
        let mut v = Vec::new();
        for id in &ids {
            let row = stmt.query_row([id], |r| track_from_row(r, false)).optional()?;
            if let Some(mut t) = row {
                t.is_favorite = fav_set.contains(t.id.as_str());
                v.push(t);
            }
        }
        Ok(v)
    })?;
    Ok(ok(json!({ "total": list.len(), "list": list, "algorithm": "affinity-v1" })))
}

// ---------------------------------------------------------------- 媒体短效令牌

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct MediaTokenReq {
    ttl: Option<i64>,
}

/// 签发媒体短效令牌：客户端拿到后拼到 `?token=` 上访问 stream/transcode/cover/lyrics；
/// 默认 6 小时有效（60 秒 ~ 7 天可调），只能用于媒体接口，到期自动失效。
async fn issue_media_token(State(st): State<AppState>, user: AuthUser, body: Option<Json<MediaTokenReq>>) -> AppResult<Json<JsonValue>> {
    let req = body.map(|j| j.0).unwrap_or_default();
    let ttl = req.ttl.unwrap_or(6 * 3600).clamp(60, 7 * 24 * 3600);
    let exp = now_secs() + ttl;
    let token = crate::auth::new_media_token(&st.media_secret, &user.user_id, exp);
    Ok(ok(json!({ "token": token, "expiresAt": exp, "ttl": ttl })))
}
