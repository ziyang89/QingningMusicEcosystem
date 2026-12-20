use rusqlite::Row;
use serde::Serialize;

pub fn now_secs() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

/// 对外曲目结构（字段与青柠客户端现有 Track 模型对齐，camelCase）
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackDto {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub artist_id: Option<String>,
    pub album: String,
    pub album_id: Option<String>,
    pub duration_ms: i64,
    pub format: String,
    pub codec: String,
    pub genre: String,
    pub bitrate_bps: i64,
    pub sample_rate_hz: i64,
    pub channels: i64,
    pub bit_depth: i64,
    pub size_bytes: i64,
    pub cover_id: Option<String>,
    pub cover_uri: Option<String>,
    pub stream_uri: String,
    pub is_favorite: bool,
    pub missing: bool,
    pub track_no: i64,
    pub year: i64,
    /// 入库时间（Unix 秒），用于「最近添加 / 今天 N 首」
    pub created_at: i64,
}

/// 统一查询列（顺序必须与 [track_from_row] 对应）
pub const TRACK_COLS: &str = "t.id, t.title, t.artist_id, t.artist_name, t.album_id, t.album_name, \
t.duration_ms, t.format, t.codec, t.genre, t.bitrate_bps, t.sample_rate_hz, t.channels, t.bit_depth, \
t.size_bytes, t.cover_id, t.missing, t.track_no, t.year, t.created_at";

pub fn track_from_row(row: &Row<'_>, is_favorite: bool) -> rusqlite::Result<TrackDto> {
    let id: String = row.get(0)?;
    let cover_id: Option<String> = row.get(15)?;
    let cover_uri = cover_id.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480"));
    Ok(TrackDto {
        stream_uri: format!("/api/v1/stream/{id}"),
        id,
        title: row.get(1)?,
        artist_id: row.get(2)?,
        artist: row.get(3)?,
        album_id: row.get(4)?,
        album: row.get(5)?,
        duration_ms: row.get(6)?,
        format: row.get(7)?,
        codec: row.get(8)?,
        genre: row.get(9)?,
        bitrate_bps: row.get(10)?,
        sample_rate_hz: row.get(11)?,
        channels: row.get(12)?,
        bit_depth: row.get(13)?,
        size_bytes: row.get(14)?,
        cover_id,
        cover_uri,
        is_favorite,
        missing: row.get::<_, i64>(16)? != 0,
        track_no: row.get(17)?,
        year: row.get(18)?,
        created_at: row.get(19)?,
    })
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AlbumDto {
    pub id: String,
    pub name: String,
    pub artist: String,
    pub artist_id: Option<String>,
    pub year: i64,
    pub cover_id: Option<String>,
    pub cover_uri: Option<String>,
    pub track_count: i64,
    pub duration_ms: i64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtistDto {
    pub id: String,
    pub name: String,
    pub track_count: i64,
    pub album_count: i64,
    /// 艺术家头像（covers 表 id，前端走 /api/v1/cover/{id} 取图）；没有头像时不返回
    #[serde(skip_serializing_if = "Option::is_none")]
    pub avatar_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub avatar_uri: Option<String>,
}
