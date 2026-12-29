use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant, UNIX_EPOCH};

use lofty::prelude::*;
use lofty::probe::Probe;
use rayon::prelude::*;
use rusqlite::{params, Connection};
use serde::Serialize;
use sha2::{Digest, Sha256};
use uuid::Uuid;
use walkdir::WalkDir;

use crate::cover::store_cover;
use crate::models::now_secs;
use crate::state::AppState;

const AUDIO_EXTS: &[&str] = &[
    "mp3", "flac", "m4a", "mp4", "aac", "ogg", "oga", "opus", "wav", "aiff", "aif", "ape", "wv", "dsf",
    "dff", "mpc",
];
const DIR_COVER_NAMES: &[&str] = &[
    "cover.jpg", "cover.jpeg", "cover.png", "cover.webp", "folder.jpg", "folder.jpeg", "folder.png",
    "front.jpg", "front.jpeg", "front.png", "albumart.jpg", "albumart.png",
];
const UNKNOWN_ARTIST: &str = "未知歌手";
const UNKNOWN_ALBUM: &str = "未知专辑";
const MAX_COVER_BYTES: usize = 16 * 1024 * 1024;
/// 用户取消扫描时返回给状态机的固定文案
const CANCELLED: &str = "已取消扫描";
/// 单个文件调用 ffprobe 兜底解析的超时，避免坏文件把整次扫描卡死
const FFPROBE_TIMEOUT: Duration = Duration::from_secs(15);

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScanStatus {
    pub state: String,
    pub started_at: i64,
    pub finished_at: i64,
    pub roots: Vec<String>,
    pub total_found: i64,
    /// 待解析文件数（本轮需要解析标签的文件；未变化的会被跳过）
    pub to_parse: i64,
    pub processed: i64,
    /// 当前阶段：walk（遍历目录）/ parse（解析标签）/ write（写入曲库）/ 空（结束）
    pub stage: String,
    /// 当前正在处理的文件（仅文件名，供界面滚动显示）
    pub current: String,
    pub added: i64,
    pub updated: i64,
    pub moved: i64,
    pub skipped: i64,
    pub missing: i64,
    pub errors: i64,
    pub message: String,
}

impl Default for ScanStatus {
    fn default() -> Self {
        Self {
            state: "idle".into(),
            started_at: 0,
            finished_at: 0,
            roots: Vec::new(),
            total_found: 0,
            to_parse: 0,
            processed: 0,
            stage: String::new(),
            current: String::new(),
            added: 0,
            updated: 0,
            moved: 0,
            skipped: 0,
            missing: 0,
            errors: 0,
            message: "尚未扫描".into(),
        }
    }
}

#[derive(Debug, Clone)]
struct Entry {
    path: PathBuf,
    size: i64,
    mtime: i64,
}

/// 目录遍历结果：entries 是实际读到的文件；read_errors 记录遍历/元数据读取失败。
/// 只要 read_errors 非空，本次扫描视为「不完整」，不得执行缺失对账（missing=1）。
struct Collected {
    entries: Vec<Entry>,
    read_errors: Vec<String>,
}

#[derive(Debug, Clone, Default)]
struct Parsed {
    title: String,
    artist: String,
    album: String,
    track_no: i64,
    disc_no: i64,
    year: i64,
    genre: String,
    duration_ms: i64,
    bitrate_bps: i64,
    sample_rate_hz: i64,
    channels: i64,
    bit_depth: i64,
    format: String,
    codec: String,
    cover: Option<Vec<u8>>,
    cover_mime: Option<String>,
}

#[derive(Debug, Default)]
struct Summary {
    total_found: i64,
    processed: i64,
    added: i64,
    updated: i64,
    moved: i64,
    skipped: i64,
    missing: i64,
    errors: i64,
    /// 遍历/读取失败次数；> 0 表示扫描不完整，已跳过缺失对账
    incomplete: i64,
}

pub fn path_string(p: &Path) -> String {
    let s = p.to_string_lossy().to_string();
    s.strip_prefix(r"\\?\").unwrap_or(&s).to_string()
}

fn ext_lower(p: &Path) -> String {
    p.extension().and_then(|e| e.to_str()).map(|s| s.to_ascii_lowercase()).unwrap_or_default()
}

fn is_audio(p: &Path) -> bool {
    AUDIO_EXTS.contains(&ext_lower(p).as_str())
}

fn format_label(ext: &str) -> String {
    match ext {
        "mp3" => "MP3",
        "flac" => "FLAC",
        "m4a" => "M4A",
        "mp4" => "MP4",
        "aac" => "AAC",
        "ogg" | "oga" => "OGG",
        "opus" => "OPUS",
        "wav" => "WAV",
        "aiff" | "aif" => "AIFF",
        "ape" => "APE",
        "wv" => "WAVPACK",
        "dsf" => "DSF",
        "dff" => "DFF",
        "mpc" => "MPC",
        other => other,
    }
    .to_ascii_uppercase()
}

fn codec_guess(ext: &str) -> &'static str {
    match ext {
        "mp3" => "mp3",
        "flac" => "flac",
        "m4a" | "mp4" | "aac" => "aac",
        "ogg" | "oga" => "vorbis",
        "opus" => "opus",
        "wav" => "pcm",
        "aiff" | "aif" => "pcm",
        "ape" => "ape",
        "wv" => "wavpack",
        "dsf" | "dff" => "dsd",
        "mpc" => "musepack",
        _ => "",
    }
}

fn clean(s: String) -> String {
    s.trim().trim_matches('\0').trim().to_string()
}

fn pid_of(p: &Parsed) -> String {
    if p.title.is_empty() || p.duration_ms <= 0 {
        return String::new();
    }
    let raw = format!(
        "{}|{}|{}|{}|{}",
        p.title.to_lowercase(),
        p.artist.to_lowercase(),
        p.album.to_lowercase(),
        p.duration_ms / 1000,
        p.track_no
    );
    hex::encode(Sha256::digest(raw.as_bytes()))[..24].to_string()
}

fn probe_fallback(p: &Path, ffprobe: &str) -> Option<Parsed> {
    use std::io::Read;
    use std::process::{Command, Stdio};
    let mut child = Command::new(ffprobe)
        .args(["-v", "error", "-print_format", "json", "-show_format", "-show_streams"])
        .arg(p)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .ok()?;
    // 带超时等待：坏文件或异常磁盘可能让 ffprobe 永远不返回
    let deadline = Instant::now() + FFPROBE_TIMEOUT;
    let status = loop {
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    tracing::warn!("ffprobe 超过 {} 秒未返回，已跳过：{}", FFPROBE_TIMEOUT.as_secs(), path_string(p));
                    return None;
                }
                std::thread::sleep(Duration::from_millis(30));
            }
            Err(_) => {
                let _ = child.kill();
                let _ = child.wait();
                return None;
            }
        }
    };
    if !status.success() {
        return None;
    }
    let mut stdout = Vec::new();
    if let Some(mut so) = child.stdout.take() {
        let _ = so.read_to_end(&mut stdout);
    }
    let v: serde_json::Value = serde_json::from_slice(&stdout).ok()?;
    let fmt = &v["format"];
    let ext = ext_lower(p);
    let mut r = Parsed {
        format: format_label(&ext),
        codec: codec_guess(&ext).to_string(),
        ..Default::default()
    };
    if let Some(d) = fmt["duration"].as_str().and_then(|s| s.parse::<f64>().ok()) {
        r.duration_ms = (d * 1000.0) as i64;
    }
    if let Some(br) = fmt["bit_rate"].as_str().and_then(|s| s.parse::<i64>().ok()) {
        r.bitrate_bps = br;
    }
    let tag = |keys: &[&str]| -> String {
        for k in keys {
            if let Some(s) = fmt["tags"].get(*k).and_then(|x| x.as_str()) {
                if !s.trim().is_empty() {
                    return clean(s.to_string());
                }
            }
        }
        String::new()
    };
    r.title = tag(&["title", "TITLE", "Title"]);
    r.artist = tag(&["artist", "ARTIST", "Artist", "album_artist", "ALBUM_ARTIST"]);
    r.album = tag(&["album", "ALBUM", "Album"]);
    r.genre = tag(&["genre", "GENRE", "Genre"]);
    if let Some(streams) = v["streams"].as_array() {
        if let Some(a) = streams.iter().find(|s| s["codec_type"] == "audio") {
            if let Some(c) = a["codec_name"].as_str() {
                r.codec = c.to_string();
            }
            if let Some(sr) = a["sample_rate"].as_str().and_then(|s| s.parse::<i64>().ok()) {
                r.sample_rate_hz = sr;
            }
            if let Some(ch) = a["channels"].as_i64() {
                r.channels = ch;
            }
            let bd = a["bits_per_sample"].as_i64().filter(|x| *x > 0).or_else(|| a["bits_per_raw_sample"].as_str().and_then(|s| s.parse::<i64>().ok()));
            if let Some(bd) = bd {
                r.bit_depth = bd;
            }
        }
    }
    Some(r)
}

fn read_tagged(p: &Path) -> Option<lofty::file::TaggedFile> {
    let pr = Probe::open(p).ok()?;
    let pr = pr.guess_file_type().ok()?;
    pr.read().ok()
}

fn parse_file(p: &Path, ffprobe: &str) -> Result<Parsed, String> {
    let ext = ext_lower(p);
    let mut r = Parsed {
        format: format_label(&ext),
        codec: codec_guess(&ext).to_string(),
        ..Default::default()
    };
    let mut ok = false;
    if let Some(tagged) = read_tagged(p) {
        ok = true;
        let props = tagged.properties();
        r.duration_ms = props.duration().as_millis() as i64;
        if let Some(br) = props.audio_bitrate() {
            r.bitrate_bps = br as i64 * 1000;
        }
        if let Some(sr) = props.sample_rate() {
            r.sample_rate_hz = sr as i64;
        }
        if let Some(ch) = props.channels() {
            r.channels = ch as i64;
        }
        if let Some(bd) = props.bit_depth() {
            r.bit_depth = bd as i64;
        }
        if let Some(tag) = tagged.primary_tag().or_else(|| tagged.first_tag()) {
            if let Some(v) = tag.title() {
                r.title = clean(v.to_string());
            }
            if let Some(v) = tag.artist() {
                r.artist = clean(v.to_string());
            }
            if let Some(v) = tag.album() {
                r.album = clean(v.to_string());
            }
            if let Some(v) = tag.genre() {
                r.genre = clean(v.to_string());
            }
            r.year = tag.date().map(|d| d.year as i64).unwrap_or(0);
            r.track_no = tag.track().map(|v| v as i64).unwrap_or(0);
            r.disc_no = tag.disk().map(|v| v as i64).unwrap_or(0);
            if r.title.is_empty() {
                // 部分格式标题在别的 key 里（如 TIT2 已被映射，此处兜底 ItemKey::TrackTitle）
                if let Some(v) = tag.get_string(ItemKey::TrackTitle) {
                    r.title = clean(v.to_string());
                }
            }
            if let Some(pic) = tag.pictures().first() {
                let data = pic.data();
                if !data.is_empty() && data.len() <= MAX_COVER_BYTES {
                    r.cover = Some(data.to_vec());
                    r.cover_mime = pic.mime_type().map(|m| m.to_string());
                }
            }
        }
        // MP4/M4A 容器里可能是 AAC 也可能是 ALAC：用 lofty 的 Mp4Properties 精确区分
        if ext == "m4a" || ext == "mp4" {
            if let Ok(mut f) = std::fs::File::open(p) {
                if let Ok(mp4) = lofty::mp4::Mp4File::read_from(&mut f, lofty::config::ParseOptions::new()) {
                    if let Some(codec) = mp4.properties().codec() {
                        let c = match codec {
                            lofty::mp4::Mp4Codec::AAC => "aac",
                            lofty::mp4::Mp4Codec::ALAC => "alac",
                            lofty::mp4::Mp4Codec::MP3 => "mp3",
                            lofty::mp4::Mp4Codec::FLAC => "flac",
                            _ => "",
                        };
                        if !c.is_empty() {
                            r.codec = c.to_string();
                        }
                    }
                }
            }
        }
    }
    if !ok {
        match probe_fallback(p, ffprobe) {
            Some(fb) => {
                // ffprobe 的标签/编码更准，直接采用
                r = fb;
            }
            None => {
                return Err("无法解析音频文件（lofty/ffprobe 都失败）".into());
            }
        }
    }
    // 歌曲信息整理（参考 ROOMusic）：旧编码修复、格式噪声清理、曲名嘉宾、艺人多值、碟号、文件名/目录名兜底
    crate::tidy::tidy_track(
        crate::tidy::TidyInput {
            title: &mut r.title,
            artist: &mut r.artist,
            album: &mut r.album,
            track_no: &mut r.track_no,
            disc_no: &mut r.disc_no,
            year: &mut r.year,
        },
        p,
    );
    if r.title.is_empty() {
        r.title = "未知曲目".into();
    }
    Ok(r)
}

fn dir_cover(p: &Path, cache: &Mutex<HashMap<PathBuf, Option<(Vec<u8>, String)>>>) -> Option<(Vec<u8>, String)> {
    let dir = p.parent()?.to_path_buf();
    let mut g = cache.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(v) = g.get(&dir) {
        return v.clone();
    }
    let mut found: Option<(Vec<u8>, String)> = None;
    if let Ok(rd) = fs::read_dir(&dir) {
        let mut names: HashMap<String, PathBuf> = HashMap::new();
        for e in rd.flatten() {
            let name = e.file_name().to_string_lossy().to_ascii_lowercase();
            names.insert(name, e.path());
        }
        for want in DIR_COVER_NAMES {
            if let Some(path) = names.get(*want) {
                // 用 symlink_metadata：目录封面只认真实文件，拒绝符号链接指向音乐目录之外的文件
                if let Ok(md) = fs::symlink_metadata(path) {
                    if md.file_type().is_file() && md.len() > 0 && md.len() <= MAX_COVER_BYTES as u64 {
                        if let Ok(bytes) = fs::read(path) {
                            let mime = mime_guess::from_path(path).first_raw().unwrap_or("image/jpeg").to_string();
                            found = Some((bytes, mime));
                            break;
                        }
                    }
                }
            }
        }
    }
    g.insert(dir, found.clone());
    found
}

#[derive(Clone)]
struct Existing {
    id: String,
    mtime: i64,
    size: i64,
    missing: i64,
}

struct UpsertCtx<'a> {
    tx: &'a Connection,
    covers_dir: &'a Path,
    now: i64,
    artist_cache: HashMap<String, String>,
    album_cache: HashMap<(String, String), String>,
}

impl<'a> UpsertCtx<'a> {
    fn artist_id(&mut self, name: &str) -> rusqlite::Result<String> {
        if let Some(id) = self.artist_cache.get(name) {
            return Ok(id.clone());
        }
        let existing: Option<String> = self
            .tx
            .query_row("SELECT id FROM artists WHERE name = ?1", [name], |r| r.get(0))
            .ok();
        let id = match existing {
            Some(id) => id,
            None => {
                let id = Uuid::new_v4().simple().to_string();
                self.tx.execute(
                    "INSERT INTO artists(id, name, created_at, name_py) VALUES (?1, ?2, ?3, ?4)",
                    params![id, name, self.now, crate::pinyin::search_key(name)],
                )?;
                id
            }
        };
        self.artist_cache.insert(name.to_string(), id.clone());
        Ok(id)
    }

    fn album_id(&mut self, name: &str, artist_name: &str, artist_id: &str, year: i64, cover_id: Option<&str>) -> rusqlite::Result<String> {
        let key = (name.to_string(), artist_name.to_string());
        if let Some(id) = self.album_cache.get(&key) {
            if let Some(c) = cover_id {
                let _ = self.tx.execute("UPDATE albums SET cover_id = ?1 WHERE id = ?2 AND (cover_id IS NULL OR cover_id = '')", params![c, id]);
            }
            return Ok(id.clone());
        }
        let existing: Option<(String, i64, Option<String>)> = self
            .tx
            .query_row("SELECT id, year, cover_id FROM albums WHERE name = ?1 AND artist_name = ?2", params![name, artist_name], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
            .ok();
        let id = match existing {
            Some((id, old_year, old_cover)) => {
                if year > 0 && old_year == 0 {
                    let _ = self.tx.execute("UPDATE albums SET year = ?1 WHERE id = ?2", params![year, id]);
                }
                if let Some(c) = cover_id {
                    if old_cover.as_deref().unwrap_or("").is_empty() {
                        let _ = self.tx.execute("UPDATE albums SET cover_id = ?1 WHERE id = ?2", params![c, id]);
                    }
                }
                id
            }
            None => {
                let id = Uuid::new_v4().simple().to_string();
                self.tx.execute(
                    "INSERT INTO albums(id, name, artist_id, artist_name, year, cover_id, created_at, name_py, artist_py) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                    params![id, name, artist_id, artist_name, year, cover_id, self.now, crate::pinyin::search_key(name), crate::pinyin::search_key(artist_name)],
                )?;
                id
            }
        };
        self.album_cache.insert(key, id.clone());
        Ok(id)
    }
}

pub fn get_status(state: &AppState) -> ScanStatus {
    state.scan.lock().map(|s| s.clone()).unwrap_or_default()
}

/// 请求停止正在进行的扫描（扫描线程会在下一个检查点中止）
pub fn cancel_scan(state: &AppState) -> bool {
    let scanning = {
        let st = state.scan.lock().unwrap_or_else(|e| e.into_inner());
        st.state == "scanning"
    };
    if scanning {
        state.scan_cancel.store(true, Ordering::SeqCst);
    }
    scanning
}

/// 启动一次后台扫描（已在扫描中则忽略），返回是否成功启动
pub fn spawn_scan(state: AppState) -> bool {
    {
        let mut st = state.scan.lock().unwrap_or_else(|e| e.into_inner());
        if st.state == "scanning" {
            return false;
        }
        let roots: Vec<String> = state.current_dirs().iter().map(|p| path_string(p)).collect();
        *st = ScanStatus {
            state: "scanning".into(),
            started_at: now_secs(),
            roots,
            stage: "walk".into(),
            message: "正在扫描曲库…".into(),
            ..Default::default()
        };
    }
    state.scan_cancel.store(false, Ordering::SeqCst);
    let state_for_enrich = state.clone();
    tokio::task::spawn_blocking(move || {
        // 扫描过程用 catch_unwind 包住：即使某个古怪文件让解析库 panic，也要把状态从 scanning 收尾掉，不能永远卡在「扫描中」
        let res = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| run_scan_sync(&state))) {
            Ok(r) => r,
            Err(p) => {
                let msg = if let Some(s) = p.downcast_ref::<&str>() {
                    (*s).to_string()
                } else if let Some(s) = p.downcast_ref::<String>() {
                    s.clone()
                } else {
                    "未知异常".into()
                };
                Err(format!("扫描过程中出现异常：{msg}"))
            }
        };
        let mut st = state.scan.lock().unwrap_or_else(|e| e.into_inner());
        st.finished_at = now_secs();
        st.stage.clear();
        st.current.clear();
        match res {
            Ok(s) => {
                st.state = "done".into();
                st.total_found = s.total_found;
                st.to_parse = s.processed;
                st.processed = s.processed;
                st.added = s.added;
                st.updated = s.updated;
                st.moved = s.moved;
                st.skipped = s.skipped;
                st.missing = s.missing;
                st.errors = s.errors;
                st.message = if s.incomplete > 0 {
                    format!(
                        "扫描完成（不完整）：共 {} 个文件，新增 {}，更新 {}（其中移动/改名保留 {}），跳过 {}，缺失 {}，失败 {}；{} 处目录/文件读取失败，本次已跳过缺失判定",
                        s.total_found, s.added, s.updated, s.moved, s.skipped, s.missing, s.errors, s.incomplete
                    )
                } else {
                    format!(
                        "扫描完成：共 {} 个文件，新增 {}，更新 {}（其中移动/改名保留 {}），跳过 {}，缺失 {}，失败 {}",
                        s.total_found, s.added, s.updated, s.moved, s.skipped, s.missing, s.errors
                    )
                };
                tracing::info!("{}", st.message);
                drop(st);
                // 扫描完成后自动在后台补全缺失的封面与歌词（不阻塞扫描结果返回）
                crate::online::spawn_enrich(state_for_enrich);
                return;
            }
            Err(e) if e == CANCELLED => {
                st.state = "cancelled".into();
                st.message = CANCELLED.into();
                tracing::warn!("{}", st.message);
            }
            Err(e) => {
                st.state = "failed".into();
                st.message = format!("扫描失败：{e}");
                tracing::error!("{}", st.message);
            }
        }
    });
    true
}

/// 更新扫描进度（只在状态仍是 scanning 时写，避免覆盖收尾结果）
fn report_progress(state: &AppState, f: impl FnOnce(&mut ScanStatus)) {
    let mut st = state.scan.lock().unwrap_or_else(|e| e.into_inner());
    if st.state == "scanning" {
        f(&mut st);
    }
}

/// 本次扫描的根目录（规范化、仅保留存在的目录）
fn scan_roots(state: &AppState) -> Result<Vec<PathBuf>, String> {
    let mut roots: Vec<PathBuf> = Vec::new();
    for d in &state.current_dirs() {
        if d.is_dir() {
            roots.push(fs::canonicalize(d).unwrap_or_else(|_| d.clone()));
        } else {
            tracing::warn!("音乐目录不存在，跳过：{}", path_string(d));
        }
    }
    if roots.is_empty() {
        return Err("没有可用的音乐目录：请用 --music-dirs 或 QN_MUSIC_DIRS 指定，且目录需存在".into());
    }
    Ok(roots)
}

/// 阶段 1：遍历音乐目录收集音频文件（边遍历边回报进度）。
/// 不吞 WalkDir / metadata 的读取错误：记录下来并让上层跳过缺失对账，避免权限、
/// I/O、挂载异常把仍然存在的歌曲误判为 missing。
fn collect_entries(state: &AppState, roots: &[PathBuf]) -> Result<Collected, String> {
    let mut entries: Vec<Entry> = Vec::new();
    let mut read_errors: Vec<String> = Vec::new();
    report_progress(state, |st| {
        st.stage = "walk".into();
        st.message = "正在遍历音乐目录…".into();
    });
    for root in roots {
        for item in WalkDir::new(root)
            .follow_links(false)
            .into_iter()
            .filter_entry(|e| {
                if e.depth() == 0 {
                    return true;
                }
                let n = e.file_name().to_string_lossy();
                !(n.starts_with('.') || n.starts_with('$') || n.eq_ignore_ascii_case("System Volume Information") || n.eq_ignore_ascii_case("#recycle"))
            })
        {
            if state.scan_cancel.load(Ordering::Relaxed) {
                return Err(CANCELLED.into());
            }
            let e = match item {
                Ok(e) => e,
                Err(err) => {
                    let at = err.path().map(path_string).unwrap_or_else(|| path_string(root));
                    tracing::warn!("扫描遍历失败（本次跳过缺失判定）：{}：{}", at, err);
                    read_errors.push(format!("{}：{}", at, err));
                    continue;
                }
            };
            if !e.file_type().is_file() {
                continue;
            }
            let p = e.path();
            if !is_audio(p) {
                continue;
            }
            let md = match e.metadata() {
                Ok(m) => m,
                Err(err) => {
                    let at = path_string(p);
                    tracing::warn!("读取文件元数据失败（本次跳过缺失判定）：{}：{}", at, err);
                    read_errors.push(format!("{}：{}", at, err));
                    continue;
                }
            };
            let mtime = md.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map(|d| d.as_secs() as i64).unwrap_or(0);
            entries.push(Entry { path: p.to_path_buf(), size: md.len() as i64, mtime });
            let n = entries.len() as i64;
            if n % 16 == 0 {
                let name = p.file_name().map(|x| x.to_string_lossy().to_string()).unwrap_or_default();
                report_progress(state, |st| {
                    st.total_found = n;
                    st.current = name;
                });
            }
        }
    }
    Ok(Collected { entries, read_errors })
}

/// 阶段 2：读取现有曲库索引（path → id/mtime/size/missing）
fn load_existing(state: &AppState) -> Result<HashMap<String, Existing>, String> {
    state
        .db
        .call(|c| {
            let mut stmt = c.prepare("SELECT path, id, mtime, size_bytes, missing FROM tracks")?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    Existing { id: r.get::<_, String>(1)?, mtime: r.get::<_, i64>(2)?, size: r.get::<_, i64>(3)?, missing: r.get::<_, i64>(4)? },
                ))
            })?;
            let mut m = HashMap::new();
            for row in rows {
                let (k, v) = row?;
                m.insert(k, v);
            }
            Ok(m)
        })
        .map_err(|e| format!("读取曲库索引失败: {e}"))
}

type ParsedItem = Result<(PathBuf, i64, i64, Parsed), (PathBuf, String)>;

/// 阶段 3：并行解析标签（逐文件回报进度，可被「停止扫描」取消）
fn parse_entries(state: &AppState, to_parse: &[&Entry], ffprobe: &str, total_to_parse: i64) -> Result<Vec<ParsedItem>, String> {
    let dir_cache: Mutex<HashMap<PathBuf, Option<(Vec<u8>, String)>>> = Mutex::new(HashMap::new());
    let done = AtomicUsize::new(0);
    let parsed: Vec<ParsedItem> = to_parse
        .par_iter()
        .map(|e| {
            if state.scan_cancel.load(Ordering::Relaxed) {
                return Err((e.path.clone(), CANCELLED.to_string()));
            }
            let r = match parse_file(&e.path, ffprobe) {
                Ok(mut p) => {
                    if p.cover.is_none() {
                        if let Some((bytes, mime)) = dir_cover(&e.path, &dir_cache) {
                            p.cover = Some(bytes);
                            p.cover_mime = Some(mime);
                        }
                    }
                    Ok((e.path.clone(), e.size, e.mtime, p))
                }
                Err(msg) => Err((e.path.clone(), msg)),
            };
            let n = done.fetch_add(1, Ordering::Relaxed) + 1;
            if n % 4 == 0 || n as i64 == total_to_parse {
                let name = e.path.file_name().map(|x| x.to_string_lossy().to_string()).unwrap_or_default();
                report_progress(state, |st| {
                    st.processed = n as i64;
                    st.current = name;
                });
            }
            r
        })
        .collect();
    if state.scan_cancel.load(Ordering::SeqCst) {
        return Err(CANCELLED.into());
    }
    Ok(parsed)
}

/// 缺失对账候选：只对「本次实际扫到文件」的根目录标记缺失。
/// [scan_complete] 为 false（遍历/读取出现任何错误）时返回空，绝不把读取异常当歌曲删除。
fn missing_in_scanned_roots(
    all: &[(String, String, i64)],
    seen: &HashSet<String>,
    root_lower: &[String],
    scan_complete: bool,
) -> Vec<String> {
    if !scan_complete {
        return Vec::new();
    }
    let mut mark: Vec<String> = Vec::new();
    for (id, path, _) in all {
        let lower = path.to_ascii_lowercase();
        let in_scanned_root = root_lower.iter().any(|r| {
            lower.starts_with(r.as_str()) && lower.as_bytes().get(r.len()).map(|b| *b == b'\\' || *b == b'/').unwrap_or(false)
        });
        if in_scanned_root && !seen.contains(path) {
            mark.push(id.clone());
        }
    }
    mark
}

/// 阶段 4/5：单事务写入曲库 + 缺失对账 + 回收孤立封面
fn write_scan_result(
    state: &AppState,
    parsed: &[ParsedItem],
    existing: &HashMap<String, Existing>,
    root_lower: &[String],
    seen: &HashSet<String>,
    scan_complete: bool,
    summary: &mut Summary,
) -> Result<(), String> {
    let covers_dir = state.covers_dir();
    let res: rusqlite::Result<()> = state.db.call(|conn| {
        let tx = conn.transaction()?;
        let now = now_secs();
        {
            let mut ctx = UpsertCtx {
                tx: &tx,
                covers_dir: &covers_dir,
                now,
                artist_cache: HashMap::new(),
                album_cache: HashMap::new(),
            };
            // 搬家/改名检测查询提到循环外，只 prepare 一次
            let mut moved_stmt = tx.prepare("SELECT id, path, missing FROM tracks WHERE pid = ?1")?;
            for item in parsed {
                let (path, size, mtime, p) = match item {
                    Ok(x) => x,
                    Err((path, msg)) => {
                        tracing::warn!("解析失败 {}：{}", path_string(path), msg);
                        summary.errors += 1;
                        continue;
                    }
                };
                upsert_parsed(&mut ctx, existing, &mut moved_stmt, path, *size, *mtime, p, summary)?;
            }
        }

        // 缺失对账：只对「本次实际扫到文件」的根目录标记缺失，未挂载/不存在的根目录不动；
        // 扫描不完整（遍历/读取错误）时完全跳过，避免把权限/I/O/挂载异常误判成歌曲删除
        let mut stmt = tx.prepare("SELECT id, path, missing FROM tracks WHERE missing = 0")?;
        let all: Vec<(String, String, i64)> = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?.flatten().collect();
        stmt.finalize()?;
        let mark = missing_in_scanned_roots(&all, seen, root_lower, scan_complete);
        for id in &mark {
            tx.execute("UPDATE tracks SET missing = 1, updated_at = ?2 WHERE id = ?1", params![id, now])?;
        }
        summary.missing = mark.len() as i64;
        // 之前缺失（missing=1）、本次文件又在了（未变化被跳过的那批）：恢复 missing=0
        for (path, ex) in existing {
            if ex.missing != 0 && seen.contains(path) {
                tx.execute("UPDATE tracks SET missing = 0, updated_at = ?2 WHERE id = ?1", params![ex.id, now])?;
            }
        }
        tx.commit()?;
        // 扫描结束后顺手回收不再被引用的旧封面 / 旧艺术家头像文件（换封面、合并/清理艺术家后的孤儿）
        let cleaned = crate::cover::gc_covers(conn, &covers_dir, &state.thumbs_dir());
        if cleaned > 0 {
            tracing::info!("清理孤立封面 {cleaned} 张");
        }
        Ok(())
    });
    res.map_err(|e| format!("写入数据库失败: {e}"))
}

/// 写入单首解析结果（更新 / 搬家复用原 ID / 新增），并重建艺术家关联；返回曲目 ID
#[allow(clippy::too_many_arguments)]
fn upsert_parsed(
    ctx: &mut UpsertCtx<'_>,
    existing: &HashMap<String, Existing>,
    moved_stmt: &mut rusqlite::Statement<'_>,
    path: &Path,
    size: i64,
    mtime: i64,
    p: &Parsed,
    summary: &mut Summary,
) -> rusqlite::Result<String> {
    let ps = path_string(path);
    let now = ctx.now;
    let artist_name = if p.artist.trim().is_empty() { UNKNOWN_ARTIST.to_string() } else { p.artist.clone() };
    let album_name = if p.album.trim().is_empty() { UNKNOWN_ALBUM.to_string() } else { p.album.clone() };
    let cover_id = match &p.cover {
        Some(bytes) => store_cover(ctx.tx, ctx.covers_dir, bytes, p.cover_mime.as_deref()),
        None => None,
    };
    // 多艺术家：曲目显示仍保留原始 artist_name；实体按拆分后的名字分别建艺术家并写 track_artists 关联
    let artist_names = {
        let v = crate::tidy::split_artists(&artist_name);
        if v.is_empty() { vec![artist_name.clone()] } else { v }
    };
    let mut artist_ids: Vec<String> = Vec::new();
    for nm in &artist_names {
        let aid = ctx.artist_id(nm)?;
        if !artist_ids.contains(&aid) {
            artist_ids.push(aid);
        }
    }
    let artist_id = artist_ids[0].clone();
    let album_id = ctx.album_id(&album_name, &artist_name, &artist_id, p.year, cover_id.as_deref())?;
    let pid = pid_of(p);
    let track_id_used: String;
    let title_py = crate::pinyin::search_key(&p.title);
    let artist_py = crate::pinyin::search_key(&artist_name);
    let album_py = crate::pinyin::search_key(&album_name);

    match existing.get(&ps) {
        Some(x) => {
            ctx.tx.execute(
                "UPDATE tracks SET pid=?2, title=?3, artist_id=?4, artist_name=?5, album_id=?6, album_name=?7, track_no=?8, disc_no=?9, year=?10, genre=?11, duration_ms=?12, format=?13, codec=?14, bitrate_bps=?15, sample_rate_hz=?16, channels=?17, bit_depth=?18, size_bytes=?19, mtime=?20, cover_id=COALESCE(?21, cover_id), missing=0, title_py=?22, artist_py=?23, album_py=?24, updated_at=?25 WHERE id=?1",
                params![
                    x.id, pid, p.title, artist_id, artist_name, album_id, album_name, p.track_no, p.disc_no, p.year,
                    p.genre, p.duration_ms, p.format, p.codec, p.bitrate_bps, p.sample_rate_hz, p.channels, p.bit_depth,
                    size, mtime, cover_id, title_py, artist_py, album_py, now
                ],
            )?;
            track_id_used = x.id.clone();
            summary.updated += 1;
        }
        None => {
            // 搬家/改名检测：PID 相同且旧路径已不存在（或已被标缺失）的曲目，保留原 id 与收藏/历史
            let mut moved_id: Option<String> = None;
            if !pid.is_empty() {
                let cands: Vec<(String, String, i64)> = moved_stmt
                    .query_map([&pid], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
                    .flatten()
                    .collect();
                for (id, old_path, missing) in cands {
                    if !existing.contains_key(&old_path) {
                        continue;
                    }
                    if missing != 0 || !Path::new(&old_path).exists() {
                        moved_id = Some(id);
                        break;
                    }
                }
            }
            match moved_id {
                Some(id) => {
                    ctx.tx.execute(
                        "UPDATE tracks SET path=?2, pid=?3, title=?4, artist_id=?5, artist_name=?6, album_id=?7, album_name=?8, track_no=?9, disc_no=?10, year=?11, genre=?12, duration_ms=?13, format=?14, codec=?15, bitrate_bps=?16, sample_rate_hz=?17, channels=?18, bit_depth=?19, size_bytes=?20, mtime=?21, cover_id=COALESCE(?22, cover_id), missing=0, title_py=?23, artist_py=?24, album_py=?25, updated_at=?26 WHERE id=?1",
                        params![
                            id, ps, pid, p.title, artist_id, artist_name, album_id, album_name, p.track_no, p.disc_no, p.year,
                            p.genre, p.duration_ms, p.format, p.codec, p.bitrate_bps, p.sample_rate_hz, p.channels, p.bit_depth,
                            size, mtime, cover_id, title_py, artist_py, album_py, now
                        ],
                    )?;
                    track_id_used = id.clone();
                    summary.moved += 1;
                    summary.updated += 1;
                }
                None => {
                    let id = Uuid::new_v4().simple().to_string();
                    ctx.tx.execute(
                        "INSERT INTO tracks(id, path, pid, title, artist_id, artist_name, album_id, album_name, track_no, disc_no, year, genre, duration_ms, format, codec, bitrate_bps, sample_rate_hz, channels, bit_depth, size_bytes, mtime, cover_id, missing, title_py, artist_py, album_py, created_at, updated_at) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,?20,?21,?22,0,?23,?24,?25,?26,?26)",
                        params![
                            id, ps, pid, p.title, artist_id, artist_name, album_id, album_name, p.track_no, p.disc_no, p.year,
                            p.genre, p.duration_ms, p.format, p.codec, p.bitrate_bps, p.sample_rate_hz, p.channels, p.bit_depth,
                            size, mtime, cover_id, title_py, artist_py, album_py, now
                        ],
                    )?;
                    track_id_used = id;
                    summary.added += 1;
                }
            }
        }
    }
    // 重建该曲目的艺术家关联（拆分后的每位艺术家各一条，position 保持出现顺序）
    ctx.tx.execute("DELETE FROM track_artists WHERE track_id = ?1", [&track_id_used])?;
    for (pos, aid) in artist_ids.iter().enumerate() {
        ctx.tx.execute(
            "INSERT OR IGNORE INTO track_artists(track_id, artist_id, position) VALUES (?1, ?2, ?3)",
            params![track_id_used, aid, pos as i64],
        )?;
    }
    Ok(track_id_used)
}

/// 扫描主流程：收集 → 读索引 → 并行解析 → 写库 + 对账（各阶段拆成独立函数）
fn run_scan_sync(state: &AppState) -> Result<Summary, String> {
    let roots = scan_roots(state)?;
    let root_lower: Vec<String> = roots.iter().map(|r| path_string(r).to_ascii_lowercase()).collect();

    // 1) 收集音频文件；遍历/读取错误会让本次扫描标记为不完整
    let collected = collect_entries(state, &roots)?;
    let entries = collected.entries;
    let read_errors = collected.read_errors;
    let scan_complete = read_errors.is_empty();
    if !scan_complete {
        tracing::warn!("扫描不完整：{} 处目录/文件读取失败，将跳过缺失对账", read_errors.len());
    }
    let total_found = entries.len() as i64;
    tracing::info!("扫描：找到 {} 个音频文件（{} 个目录）", total_found, roots.len());
    report_progress(state, |st| {
        st.total_found = total_found;
        st.current.clear();
    });

    // 2) 读现有索引，挑出需要解析的文件
    let existing = load_existing(state)?;
    let mut to_parse: Vec<&Entry> = Vec::new();
    let mut skipped = 0i64;
    let mut seen: HashSet<String> = HashSet::with_capacity(entries.len());
    for e in &entries {
        let ps = path_string(&e.path);
        seen.insert(ps.clone());
        match existing.get(&ps) {
            Some(x) if x.mtime == e.mtime && x.size == e.size => {
                skipped += 1;
            }
            _ => to_parse.push(e),
        }
    }

    // 3) 并行解析
    let total_to_parse = to_parse.len() as i64;
    report_progress(state, |st| {
        st.stage = "parse".into();
        st.to_parse = total_to_parse;
        st.processed = 0;
        st.current.clear();
        st.message = "正在解析标签…".into();
    });
    tracing::info!("扫描：待解析 {} 首，未变化跳过 {} 首", total_to_parse, skipped);
    if state.scan_cancel.load(Ordering::SeqCst) {
        return Err(CANCELLED.into());
    }
    let parsed = parse_entries(state, &to_parse, &state.cfg.ffprobe, total_to_parse)?;
    let processed = parsed.len() as i64;
    let parse_failed = parsed.iter().filter(|x| x.is_err()).count();
    tracing::info!("扫描：解析完成 {} 首（失败 {}），开始写入曲库", processed, parse_failed);
    let mut summary = Summary { total_found, processed, skipped, incomplete: read_errors.len() as i64, ..Default::default() };

    // 4/5) 写库 + 对账
    report_progress(state, |st| {
        st.stage = "write".into();
        st.processed = processed;
        st.to_parse = processed;
        st.current.clear();
        st.message = "正在写入曲库…".into();
    });
    write_scan_result(state, &parsed, &existing, &root_lower, &seen, scan_complete, &mut summary)?;
    Ok(summary)
}

fn dir_key(p: &Path) -> String {
    path_string(p).trim_end_matches(['/', '\\']).to_string()
}

/// 设置页「添加文件夹」：先过统一路径安全策略（规范化 + 飞牛仅授权存储目录 / 其他部署拒绝系统目录），
/// 再校验可读、不重复后写入 settings.json 并立即生效（不重启）
pub fn add_music_dir(state: &AppState, raw: &str) -> Result<Vec<String>, String> {
    let raw = raw.trim();
    if raw.is_empty() {
        return Err("请输入文件夹路径".into());
    }
    // 不信任请求参数：canonicalize（解析 `..` 与符号链接）后按目录边界校验；拒绝 /etc、/tmp、/proc、/var/log 等系统路径
    let policy = crate::fspolicy::from_env();
    let canon = crate::fspolicy::validate_music_dir(raw, &policy)?;
    let key = dir_key(&canon);
    if key.is_empty() || key == "/" {
        return Err("不能把根目录当作音乐目录".into());
    }
    let cur = state.current_dirs();
    if cur.iter().any(|p| dir_key(p) == key) {
        return Err("这个文件夹已经在音乐目录里了".into());
    }
    {
        let mut prefs = state.dir_prefs.lock().unwrap_or_else(|e| e.into_inner());
        // 之前被移除过的同目录：恢复而不是重复添加
        prefs.disabled.retain(|d| {
            let c = fs::canonicalize(d).unwrap_or_else(|_| PathBuf::from(d));
            dir_key(&c) != key
        });
        let is_base = state.cfg.music_dirs.iter().any(|b| {
            let c = fs::canonicalize(b).unwrap_or_else(|_| b.clone());
            dir_key(&c) == key
        });
        if !is_base {
            let already = prefs.extra.iter().any(|e| {
                let c = fs::canonicalize(e).unwrap_or_else(|_| PathBuf::from(e));
                dir_key(&c) == key
            });
            if !already {
                prefs.extra.push(path_string(&canon));
            }
        }
    }
    state.reload_dirs();
    state.save_dir_prefs()?;
    Ok(state.current_dirs().iter().map(|p| path_string(p)).collect())
}

/// 设置页「移除」：把目录从曲库移出（初始目录会被记入 disabled，重启后也不会回来），该目录下的曲目标记为缺失（不删收藏/历史）
pub fn remove_music_dir(state: &AppState, raw: &str) -> Result<Vec<String>, String> {
    let raw = raw.trim();
    if raw.is_empty() {
        return Err("缺少文件夹路径".into());
    }
    let target = fs::canonicalize(PathBuf::from(raw)).unwrap_or_else(|_| PathBuf::from(raw));
    let key = dir_key(&target);
    let cur = state.current_dirs();
    if !cur.iter().any(|p| dir_key(p) == key) {
        return Err("这个文件夹不在当前音乐目录里".into());
    }
    {
        let mut prefs = state.dir_prefs.lock().unwrap_or_else(|e| e.into_inner());
        prefs.extra.retain(|e| {
            let c = fs::canonicalize(e).unwrap_or_else(|_| PathBuf::from(e));
            dir_key(&c) != key
        });
        let is_base = state.cfg.music_dirs.iter().any(|b| {
            let c = fs::canonicalize(b).unwrap_or_else(|_| b.clone());
            dir_key(&c) == key
        });
        let already_disabled = prefs.disabled.iter().any(|d| {
            let c = fs::canonicalize(d).unwrap_or_else(|_| PathBuf::from(d));
            dir_key(&c) == key
        });
        if is_base && !already_disabled {
            prefs.disabled.push(key.clone());
        }
    }
    state.reload_dirs();
    state.save_dir_prefs()?;
    // 目录下的曲目标记为缺失（与扫描的缺失对账一致：只是不显示，文件与收藏/历史都保留）
    let lower = key.to_ascii_lowercase();
    let _ = state.db.call(|c| {
        let mut stmt = c.prepare("SELECT id, path FROM tracks WHERE missing = 0")?;
        let rows: Vec<(String, String)> = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.flatten().collect();
        drop(stmt);
        let now = now_secs();
        for (id, path) in rows {
            let lp = path.to_ascii_lowercase();
            let in_root = lp.starts_with(&lower)
                && lp.as_bytes().get(lower.len()).map(|b| *b == b'\\' || *b == b'/').unwrap_or(false);
            if in_root {
                c.execute("UPDATE tracks SET missing = 1, updated_at = ?2 WHERE id = ?1", params![id, now])?;
            }
        }
        Ok(())
    });
    Ok(state.current_dirs().iter().map(|p| path_string(p)).collect())
}

/// 供 API 使用的简单统计
/// 曲库统计：曲目/专辑/歌手数、总时长、总占用，以及按格式汇总 [(格式, 首数, 字节数)]（按首数降序）
/// 文件是否位于当前生效的音乐目录内（规范化解析 `..` 与符号链接后按目录边界判断）。
/// 用于播放 / 转码 / 本地歌词等读取曲目文件前的统一校验（防止越过音乐目录读取宿主文件）。
pub fn file_in_music_dirs(state: &AppState, path: &str) -> bool {
    !path.is_empty() && crate::fspolicy::file_within_dirs(Path::new(path), &state.current_dirs())
}

/// 音频文件读取（/stream、/transcode、流转推流）前的统一校验：位于音乐目录内，或位于服务端自己的
/// 流转缓存目录（`data_dir/cast_cache`）内；其他路径一律拒绝。
pub fn file_allowed_for_audio(state: &AppState, path: &Path) -> bool {
    if crate::fspolicy::file_within_dirs(path, &state.current_dirs()) {
        return true;
    }
    let cache = state.data_dir.join("cast_cache");
    match fs::canonicalize(&cache) {
        Ok(c) => crate::fspolicy::file_within_dirs(path, &[c]),
        Err(_) => false,
    }
}

pub fn library_stats(conn: &Connection) -> rusqlite::Result<(i64, i64, i64, i64, i64, Vec<(String, i64, i64)>)> {
    // 单次扫描 tracks 同时算曲目数 / 总时长 / 总占用 / 专辑数 / 艺术家数（不再对 albums、artists 逐行 EXISTS 探测）
    let (tracks, duration_ms, size_bytes, albums): (i64, i64, i64, i64) = conn.query_row(
        "SELECT COUNT(*), COALESCE(SUM(duration_ms), 0), COALESCE(SUM(size_bytes), 0), COUNT(DISTINCT album_id) FROM tracks WHERE missing = 0",
        [],
        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
    )?;
    // 艺术家数按「曲目 ↔ 艺术家」多对多关联统计（合唱曲目计入每位参与者）
    let artists: i64 = conn.query_row(
        "SELECT COUNT(DISTINCT ta.artist_id) FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0",
        [],
        |r| r.get(0),
    )?;
    let mut stmt = conn.prepare(
        "SELECT lower(CASE WHEN TRIM(COALESCE(format, '')) = '' THEN 'other' ELSE TRIM(format) END) AS f, COUNT(*), COALESCE(SUM(size_bytes), 0)          FROM tracks WHERE missing = 0 GROUP BY f ORDER BY COUNT(*) DESC, f ASC",
    )?;
    let formats = stmt
        .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?, r.get::<_, i64>(2)?)))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok((tracks, albums, artists, duration_ms, size_bytes, formats))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn missing_reconciliation_skipped_when_scan_incomplete() {
        let all = vec![
            ("id1".to_string(), "/music/a.flac".to_string(), 0),
            ("id2".to_string(), "/music/b.flac".to_string(), 0),
            ("id3".to_string(), "/other/c.flac".to_string(), 0),
        ];
        let seen: HashSet<String> = HashSet::from(["/music/a.flac".to_string()]);
        let roots = vec!["/music".to_string()];

        // 完整扫描：只标记扫描根目录内、确实没被扫到的歌曲
        assert_eq!(missing_in_scanned_roots(&all, &seen, &roots, true), vec!["id2".to_string()]);
        // 不完整扫描（权限/I/O/挂载读取失败）：不标记任何歌曲缺失
        assert!(missing_in_scanned_roots(&all, &seen, &roots, false).is_empty());
    }

    #[test]
    fn missing_reconciliation_respects_root_boundary() {
        let all = vec![
            ("id1".to_string(), "/music2/a.flac".to_string(), 0),
            ("id2".to_string(), "/music/b/../c.flac".to_string(), 0),
        ];
        let seen = HashSet::new();
        let roots = vec!["/music".to_string()];
        let mark = missing_in_scanned_roots(&all, &seen, &roots, true);
        // /music2 不属于 /music 根目录，不应被标记
        assert_eq!(mark, vec!["id2".to_string()]);
    }
}
