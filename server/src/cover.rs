use std::fs;
use std::path::{Path, PathBuf};

use sha2::{Digest, Sha256};

pub const EXTS: &[&str] = &["jpg", "png", "webp", "gif", "bmp"];

/// 按文件头判断图片类型（不信任标签里的 MIME）
fn detect_ext(data: &[u8], mime_hint: Option<&str>) -> (&'static str, &'static str) {
    if data.len() >= 12 && &data[0..4] == b"RIFF" && &data[8..12] == b"WEBP" {
        return ("webp", "image/webp");
    }
    if data.len() >= 8 && &data[0..8] == b"\x89PNG\r\n\x1a\n" {
        return ("png", "image/png");
    }
    if data.len() >= 3 && data[0..3] == [0xFF, 0xD8, 0xFF] {
        return ("jpg", "image/jpeg");
    }
    if data.len() >= 6 && (&data[0..6] == b"GIF87a" || &data[0..6] == b"GIF89a") {
        return ("gif", "image/gif");
    }
    if data.len() >= 2 && &data[0..2] == b"BM" {
        return ("bmp", "image/bmp");
    }
    if let Some(m) = mime_hint {
        let m = m.to_ascii_lowercase();
        if m.contains("png") {
            return ("png", "image/png");
        }
        if m.contains("webp") {
            return ("webp", "image/webp");
        }
        if m.contains("gif") {
            return ("gif", "image/gif");
        }
        if m.contains("bmp") {
            return ("bmp", "image/bmp");
        }
    }
    ("jpg", "image/jpeg")
}

/// 保存封面原图到数据目录（按内容哈希去重），返回 coverId
pub fn store_cover(
    conn: &rusqlite::Connection,
    covers_dir: &Path,
    data: &[u8],
    mime_hint: Option<&str>,
) -> Option<String> {
    if data.is_empty() {
        return None;
    }
    let (ext, mime) = detect_ext(data, mime_hint);
    let digest = Sha256::digest(data);
    let id = hex::encode(digest)[..16].to_string();
    let _ = fs::create_dir_all(covers_dir);
    let path = covers_dir.join(format!("{id}.{ext}"));
    if !path.exists() && fs::write(&path, data).is_err() {
        return None;
    }
    let now = crate::models::now_secs();
    let _ = conn.execute(
        "INSERT OR IGNORE INTO covers(id, mime, size, created_at) VALUES (?1, ?2, ?3, ?4)",
        rusqlite::params![id, mime, data.len() as i64, now],
    );
    Some(id)
}

pub fn is_valid_cover_id(id: &str) -> bool {
    id.len() == 16 && id.chars().all(|c| c.is_ascii_hexdigit())
}

pub fn find_cover_file(covers_dir: &Path, id: &str) -> Option<(PathBuf, &'static str)> {
    for ext in EXTS {
        let p = covers_dir.join(format!("{id}.{ext}"));
        if p.is_file() {
            let mime = match *ext {
                "png" => "image/png",
                "webp" => "image/webp",
                "gif" => "image/gif",
                "bmp" => "image/bmp",
                _ => "image/jpeg",
            };
            return Some((p, mime));
        }
    }
    None
}

/// 生成（或复用）缩略图，返回缩略图文件路径；失败返回 None，调用方退回原图
pub fn make_thumb(thumbs_dir: &Path, src: &Path, id: &str, size: u32) -> Option<PathBuf> {
    let _ = fs::create_dir_all(thumbs_dir);
    let dst = thumbs_dir.join(format!("{id}_{size}.jpg"));
    if dst.is_file() {
        return Some(dst);
    }
    let img = image::open(src).ok()?;
    let resized = img.resize(size, size, image::imageops::FilterType::Lanczos3);
    let rgb = resized.to_rgb8();
    let mut buf: Vec<u8> = Vec::with_capacity(64 * 1024);
    let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut buf, 82);
    enc.encode_image(&rgb).ok()?;
    let tmp = dst.with_extension("jpg.tmp");
    fs::write(&tmp, &buf).ok()?;
    fs::rename(&tmp, &dst).ok()?;
    Some(dst)
}


/// 回收不再被任何曲目 / 专辑 / 艺术家引用的封面（删 covers 行、原图、缩略图），返回清理数量。
/// 只清理入库超过 1 小时的：正在被在线补全「刚存入 covers 行、还没来得及挂到曲目/艺术家上」的封面不能被误删
pub fn gc_covers(conn: &rusqlite::Connection, covers_dir: &Path, thumbs_dir: &Path) -> usize {
    let cutoff = crate::models::now_secs() - 3600;
    let ids: Vec<String> = match conn.prepare(
        "SELECT id FROM covers WHERE created_at < ?1 \
         AND id NOT IN (SELECT cover_id FROM tracks WHERE cover_id IS NOT NULL) \
         AND id NOT IN (SELECT cover_id FROM albums WHERE cover_id IS NOT NULL) \
         AND id NOT IN (SELECT avatar_id FROM artists WHERE avatar_id IS NOT NULL)",
    ) {
        Ok(mut stmt) => stmt.query_map([cutoff], |r| r.get::<_, String>(0)).map(|rows| rows.flatten().collect()).unwrap_or_default(),
        Err(_) => return 0,
    };
    if ids.is_empty() {
        return 0;
    }
    let thumbs: Vec<PathBuf> = fs::read_dir(thumbs_dir)
        .map(|rd| rd.flatten().map(|e| e.path()).collect())
        .unwrap_or_default();
    let mut n = 0usize;
    for id in &ids {
        for ext in EXTS {
            let p = covers_dir.join(format!("{id}.{ext}"));
            if p.is_file() {
                let _ = fs::remove_file(&p);
            }
        }
        let prefix = format!("{id}_");
        for t in &thumbs {
            if t.file_name().map(|x| x.to_string_lossy().starts_with(&prefix)).unwrap_or(false) {
                let _ = fs::remove_file(t);
            }
        }
        if conn.execute("DELETE FROM covers WHERE id = ?1", [id]).is_ok() {
            n += 1;
        }
    }
    n
}
