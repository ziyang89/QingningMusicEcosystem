//! 青柠音乐服务端 `/api/v1` 数据模型（与 Android 端 `qn-client` 的 Models.kt 字段一一对应）。

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct User {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub display_name: String,
    #[serde(default)]
    pub is_admin: bool,
    #[serde(default)]
    pub is_owner: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Track {
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub album: String,
    #[serde(default)]
    pub album_id: String,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub palette: i32,
    #[serde(default)]
    pub cover_uri: Option<String>,
    #[serde(default)]
    pub stream_uri: Option<String>,
    #[serde(default)]
    pub format: String,
    #[serde(default)]
    pub genre: String,
    #[serde(default)]
    pub codec: String,
    #[serde(default)]
    pub bitrate_bps: i64,
    #[serde(default)]
    pub sample_rate_hz: i64,
    #[serde(default)]
    pub bit_depth: i64,
    #[serde(default)]
    pub track_no: i32,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub is_favorite: bool,
    #[serde(default)]
    pub size_bytes: i64,
    #[serde(default)]
    pub channels: i32,
    #[serde(default)]
    pub year: i32,
    #[serde(default)]
    pub cover_id: Option<String>,
    #[serde(default)]
    pub artist_id: String,
    #[serde(default)]
    pub missing: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Album {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub year: i32,
    #[serde(default)]
    pub cover_uri: Option<String>,
    #[serde(default)]
    pub track_count: i32,
    #[serde(default)]
    pub duration_ms: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Artist {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub track_count: i32,
    #[serde(default)]
    pub album_count: i32,
    #[serde(default)]
    pub avatar_uri: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Playlist {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub track_count: i32,
    #[serde(default)]
    pub cover_uri: Option<String>,
    #[serde(default)]
    pub updated_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaylistDetail {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub track_count: i32,
    #[serde(default)]
    pub cover_uri: Option<String>,
    #[serde(default)]
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SearchResult {
    #[serde(default)]
    pub tracks: Vec<Track>,
    #[serde(default)]
    pub albums: Vec<Album>,
    #[serde(default)]
    pub artists: Vec<Artist>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TracksPage {
    #[serde(default)]
    pub total: i64,
    #[serde(default)]
    pub page: i64,
    #[serde(default)]
    pub size: i64,
    #[serde(default)]
    pub list: Vec<Track>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AlbumsPage {
    #[serde(default)]
    pub total: i64,
    #[serde(default)]
    pub list: Vec<Album>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ListPage<T> {
    #[serde(default)]
    pub total: i64,
    #[serde(default)]
    pub list: Vec<T>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AlbumDetail {
    #[serde(default)]
    pub album: Album,
    #[serde(default)]
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct LyricData {
    #[serde(default)]
    pub content: String,
    #[serde(default)]
    pub source: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MeData {
    #[serde(default)]
    pub favorite_count: i64,
    #[serde(default)]
    pub user: User,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LoginData {
    #[serde(default)]
    pub token: String,
    #[serde(default)]
    pub user: User,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EndpointInfo {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub label: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkInfo {
    #[serde(default)]
    pub server_id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub port: i64,
    #[serde(default)]
    pub endpoints: Vec<EndpointInfo>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HealthInfo {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub version: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClientVersionInfo {
    #[serde(default)]
    pub platform: String,
    #[serde(default)]
    pub channel: String,
    #[serde(default)]
    pub available: bool,
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub version_code: i64,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub mandatory: bool,
    /// 服务端 1.0.0 起：附件文件名 / SHA-256 / 来源（clients.json 或 github），旧服务端没有这几个字段
    #[serde(default)]
    pub asset: String,
    #[serde(default)]
    pub sha256: String,
    #[serde(default)]
    pub source: String,
}

// ---------------------------------------------------------------- 扫码登录（服务端 0.3.12）

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QrLoginCreate {
    #[serde(default)]
    pub code: String,
    /// 二维码内容 `qingning://login?code=<32 hex>`
    #[serde(default)]
    pub qr: String,
    #[serde(default)]
    pub expires_at: i64,
    #[serde(default)]
    pub expires_in: i64,
    #[serde(default)]
    pub device: String,
    #[serde(default)]
    pub kind: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct QrApprover {
    #[serde(default)]
    pub username: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QrLoginPoll {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub device: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub expires_at: i64,
    #[serde(default)]
    pub expires_in: i64,
    #[serde(default)]
    pub approver: Option<QrApprover>,
    #[serde(default)]
    pub token: Option<String>,
    #[serde(default)]
    pub user: Option<User>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChangePasswordResult {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub revoked_sessions: i64,
}
