//! 在线歌词 / 封面自动获取（公开接口，无需登录）
//!
//! 参考小爱点歌台（ziyang89/xiaoai-jukebox）使用的公共接口：
//! - QQ 音乐：搜索建议 `smartbox_new.fcg`（免签）→ 单曲详情 `fcg_play_single_song.fcg`（拿 albummid/时长）
//!   → 歌词 `fcg_query_lyric_new.fcg?songmid=..&nobase64=1`；封面 `y.gtimg.cn/music/photo_new/T002R500x500M000<albummid>.jpg`
//! - 网易云音乐：搜索 `api/cloudsearch/pc`（带专辑封面 `al.picUrl`、时长 `dt`）→ 歌词 `api/song/lyric?id=..`
//!
//! 匹配策略：按「歌名 + 歌手」搜索，对候选打分（歌名精确 > 包含；歌手命中加分；时长接近加分；翻唱/伴奏/钢琴版等降权），
//! 低于阈值就当作没找到，不乱配。结果缓存：歌词写到 `data_dir/lyrics/<trackId>.lrc`，封面走 `store_cover` 写入曲库。

use std::collections::HashMap;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use regex::Regex;
use rusqlite::{params, OptionalExtension};
use serde::Serialize;
use serde_json::Value;
use std::sync::LazyLock;

use crate::cover::store_cover;
use crate::models::now_secs;
use crate::state::AppState;
use crate::tidy;

const UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
const MAX_ONLINE_COVER: usize = 8 * 1024 * 1024;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EnrichStatus {
    /// idle / running / done / failed
    pub state: String,
    pub total: i64,
    pub done: i64,
    pub covers: i64,
    pub lyrics: i64,
    /// 本次自动获取到的艺术家头像数
    pub avatars: i64,
    pub current: String,
    pub started_at: i64,
    pub finished_at: i64,
    pub message: String,
}

impl Default for EnrichStatus {
    fn default() -> Self {
        Self {
            state: "idle".into(),
            total: 0,
            done: 0,
            covers: 0,
            lyrics: 0,
            avatars: 0,
            current: String::new(),
            started_at: 0,
            finished_at: 0,
            message: "还没有进行在线补全".into(),
        }
    }
}

pub fn make_client() -> reqwest::Client {
    reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(4))
        .timeout(Duration::from_secs(9))
        .user_agent(UA)
        .build()
        .unwrap_or_else(|_| reqwest::Client::new())
}

// ---------------------------------------------------------------- 候选与打分

#[derive(Debug, Clone)]
struct Candidate {
    source: &'static str,
    id: String,
    title: String,
    artists: Vec<String>,
    album: String,
    duration_ms: i64,
    /// QQ：专辑 mid（拼封面 CDN）；网易云：picUrl
    album_mid: String,
    pic_url: String,
}

static RE_BRACKET_GROUP: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[\(\[（【][^\)\]）】]*[\)\]）】]").unwrap());
static NOISE_WORDS: &[&str] = &[
    "伴奏", "翻唱", "钢琴", "纯音乐", "演奏", "八音盒", "吉他", "dj", "remix", "cover", "live", "现场", "铃声",
    "片段", "demo", "女声版", "男声版", "加速版", "慢速版", "烟嗓", "治愈版", "原唱", "热播", "完整版", "串烧", "remix",
];

fn base_title(s: &str) -> String {
    let no_fmt = tidy::strip_format_noise(s);
    let stripped = RE_BRACKET_GROUP.replace_all(&no_fmt, " ");
    tidy::fold_key(&stripped)
}

fn has_noise(s: &str) -> bool {
    let low = s.to_lowercase();
    NOISE_WORDS.iter().any(|w| low.contains(w))
}

fn want_artists(artist: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    let cleaned = artist.replace("feat.", " / ").replace("ft.", " / ").replace("feat ", " / ").replace("Feat.", " / ");
    for part in cleaned.split(['/', '、', '&', '＆', ',', '，', ';', '；', '·']) {
        let p = tidy::fold_key(part);
        if p.is_empty() {
            continue;
        }
        if matches!(p.as_str(), "未知歌手" | "未知艺术家" | "未知艺人" | "unknown" | "unknownartist" | "群星" | "variousartists" | "va") {
            continue;
        }
        if !out.contains(&p) {
            out.push(p);
        }
    }
    out
}

fn score_candidate(c: &Candidate, w_title: &str, w_base: &str, w_artists: &[String], w_album: &str, w_dur: i64) -> i32 {
    let c_base = base_title(&c.title);
    let c_full = tidy::fold_key(&tidy::strip_format_noise(&c.title));
    let w_full = tidy::fold_key(&tidy::strip_format_noise(w_title));
    let title_score = if !c_base.is_empty() && c_base == w_base {
        52
    } else if !c_full.is_empty() && c_full == w_full {
        50
    } else if c_base.len() >= 2 && w_base.len() >= 2 && (c_base.contains(w_base) || w_base.contains(c_base.as_str())) {
        26
    } else {
        return i32::MIN / 2; // 歌名对不上直接淘汰
    };
    let mut s = title_score;
    if has_noise(&c.title) && !has_noise(w_title) {
        s -= 38;
    }
    // 歌手
    let c_artists: Vec<String> = c.artists.iter().map(|a| tidy::fold_key(a)).filter(|a| !a.is_empty()).collect();
    if !w_artists.is_empty() && !c_artists.is_empty() {
        let hit = w_artists.iter().any(|w| c_artists.iter().any(|a| a == w || (a.len() >= 2 && w.len() >= 2 && (a.contains(w.as_str()) || w.contains(a.as_str())))));
        if hit {
            s += 40;
        } else {
            s -= 20;
        }
    }
    // 时长
    if w_dur > 0 && c.duration_ms > 0 {
        let d = (w_dur - c.duration_ms).abs();
        if d <= 3000 {
            s += 15;
        } else if d <= 8000 {
            s += 6;
        } else if d >= 30000 {
            s -= 20;
        }
    }
    // 专辑
    if !w_album.is_empty() && !c.album.is_empty() && tidy::fold_key(w_album) == tidy::fold_key(&c.album) {
        s += 8;
    }
    if c.source == "qq" {
        s += 1;
    }
    s
}

fn pick_best(cands: &[Candidate], title: &str, artist: &str, album: &str, duration_ms: i64) -> Option<Candidate> {
    let w_base = base_title(title);
    if w_base.is_empty() {
        return None;
    }
    let w_artists = want_artists(artist);
    let threshold = if w_artists.is_empty() { 46 } else { 58 };
    let mut best: Option<(i32, &Candidate)> = None;
    for c in cands {
        let sc = score_candidate(c, title, &w_base, &w_artists, album, duration_ms);
        if sc >= threshold && best.map(|(b, _)| sc > b).unwrap_or(true) {
            best = Some((sc, c));
        }
    }
    best.map(|(sc, c)| {
        tracing::debug!("在线匹配 {}：{} - {}（{} 分）", c.source, c.artists.join("/"), c.title, sc);
        c.clone()
    })
}

fn keywords(title: &str, artist: &str) -> Vec<String> {
    let t = tidy::strip_format_noise(title);
    let t = RE_BRACKET_GROUP.replace_all(&t, " ").to_string();
    let t = tidy::normalize_value(&t);
    if t.is_empty() {
        return Vec::new();
    }
    let w = want_artists(artist);
    let primary = artist.split(['/', '、']).next().unwrap_or("").trim().to_string();
    let primary_clean = tidy::normalize_value(&primary.replace("feat.", " ").replace("ft.", " ").replace("Feat.", " "));
    let mut out: Vec<String> = Vec::new();
    let mut add = |k: String| {
        let k = tidy::normalize_value(&k);
        if !k.is_empty() && !out.contains(&k) {
            out.push(k);
        }
    };
    let _ = w;
    if !primary_clean.is_empty() {
        add(format!("{primary_clean} {t}"));
    }
    // 多歌手时再试整串署名
    let full_artist = tidy::normalize_value(&artist.replace("feat.", " ").replace("ft.", " ").replace("Feat.", " "));
    if !full_artist.is_empty() && full_artist != primary_clean {
        add(format!("{full_artist} {t}"));
    }
    add(t);
    out
}

// ---------------------------------------------------------------- QQ 音乐

async fn qq_suggest(client: &reqwest::Client, kw: &str) -> Result<Vec<(String, String, String)>, String> {
    let r = client
        .get("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg")
        .query(&[("format", "json"), ("outCharset", "utf-8"), ("is_xml", "0"), ("key", kw)])
        .header("Referer", "https://y.qq.com/")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("QQ 搜索 HTTP {}", r.status().as_u16()));
    }
    let v: Value = r.json().await.map_err(|e| e.to_string())?;
    let list = v["data"]["song"]["itemlist"].as_array().cloned().unwrap_or_default();
    Ok(list
        .into_iter()
        .filter_map(|x| {
            let mid = x["mid"].as_str().unwrap_or("").trim().to_string();
            let name = x["name"].as_str().unwrap_or("").trim().to_string();
            let singer = x["singer"].as_str().unwrap_or("").trim().to_string();
            if mid.is_empty() || name.is_empty() {
                None
            } else {
                Some((mid, name, singer))
            }
        })
        .collect())
}

async fn qq_song_detail(client: &reqwest::Client, mid: &str) -> Option<Candidate> {
    let url = format!(
        "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid={mid}&tpl=yqq_song_detail&format=json&platform=yqq&needNewCode=0"
    );
    let r = client.get(&url).header("Referer", "https://y.qq.com/").send().await.ok()?;
    if !r.status().is_success() {
        return None;
    }
    let v: Value = r.json().await.ok()?;
    let s = v["data"].as_array()?.first()?.clone();
    let name = s["name"].as_str().unwrap_or("").trim().to_string();
    if name.is_empty() {
        return None;
    }
    let artists: Vec<String> = s["singer"]
        .as_array()
        .map(|a| a.iter().filter_map(|x| x["name"].as_str().map(|s| s.to_string())).collect())
        .unwrap_or_default();
    let album = s["album"]["name"].as_str().unwrap_or("").to_string();
    let album_mid = s["album"]["mid"].as_str().unwrap_or("").to_string();
    let iv = s["interval"].as_i64().unwrap_or(0);
    let duration_ms = if iv > 3600 { iv } else { iv * 1000 };
    Some(Candidate {
        source: "qq",
        id: mid.to_string(),
        title: name,
        artists,
        album,
        duration_ms,
        album_mid,
        pic_url: String::new(),
    })
}

async fn qq_lyric(client: &reqwest::Client, mid: &str) -> Option<String> {
    let ts = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).ok()?.as_millis();
    let url = format!("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid={mid}&format=json&nobase64=1&pcachetime={ts}");
    let r = client.get(&url).header("Referer", "https://y.qq.com/portal/player.html").send().await.ok()?;
    if !r.status().is_success() {
        return None;
    }
    let v: Value = r.json().await.ok()?;
    let lrc = v["lyric"].as_str().unwrap_or("").to_string();
    Some(lrc)
}

fn qq_cover_url(album_mid: &str) -> Option<String> {
    if album_mid.trim().is_empty() {
        return None;
    }
    Some(format!("https://y.gtimg.cn/music/photo_new/T002R500x500M000{}.jpg", album_mid.trim()))
}

async fn qq_candidates(client: &reqwest::Client, kw: &str) -> Result<Vec<Candidate>, String> {
    let hits = qq_suggest(client, kw).await?;
    let mut out: Vec<Candidate> = Vec::new();
    // smartbox 只给 mid/歌名/歌手；取前 3 个补单曲详情（专辑 mid、时长）
    for (mid, name, singer) in hits.into_iter().take(3) {
        match qq_song_detail(client, &mid).await {
            Some(c) => out.push(c),
            None => out.push(Candidate {
                source: "qq",
                id: mid,
                title: name,
                artists: if singer.is_empty() { vec![] } else { vec![singer] },
                album: String::new(),
                duration_ms: 0,
                album_mid: String::new(),
                pic_url: String::new(),
            }),
        }
    }
    Ok(out)
}

// ---------------------------------------------------------------- 网易云音乐

async fn ne_candidates(client: &reqwest::Client, kw: &str) -> Result<Vec<Candidate>, String> {
    let r = client
        .get("https://music.163.com/api/cloudsearch/pc")
        .query(&[("s", kw), ("type", "1"), ("limit", "8"), ("offset", "0")])
        .header("Referer", "https://music.163.com/")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("网易云搜索 HTTP {}", r.status().as_u16()));
    }
    let v: Value = r.json().await.map_err(|e| e.to_string())?;
    let songs = v["result"]["songs"].as_array().cloned().unwrap_or_default();
    Ok(songs
        .into_iter()
        .filter_map(|s| {
            let id = s["id"].as_i64()?;
            let name = s["name"].as_str().unwrap_or("").trim().to_string();
            if name.is_empty() {
                return None;
            }
            let artists: Vec<String> = s["ar"]
                .as_array()
                .map(|a| a.iter().filter_map(|x| x["name"].as_str().map(|s| s.to_string())).collect())
                .unwrap_or_default();
            let album = s["al"]["name"].as_str().unwrap_or("").to_string();
            let pic_url = s["al"]["picUrl"].as_str().unwrap_or("").to_string();
            let duration_ms = s["dt"].as_i64().unwrap_or(0);
            Some(Candidate {
                source: "netease",
                id: id.to_string(),
                title: name,
                artists,
                album,
                duration_ms,
                album_mid: String::new(),
                pic_url,
            })
        })
        .collect())
}

async fn ne_lyric(client: &reqwest::Client, id: &str) -> Option<String> {
    let url = format!("https://music.163.com/api/song/lyric?id={id}&lv=1&kv=1&tv=-1");
    let r = client.get(&url).header("Referer", "https://music.163.com/").send().await.ok()?;
    if !r.status().is_success() {
        return None;
    }
    let v: Value = r.json().await.ok()?;
    Some(v["lrc"]["lyric"].as_str().unwrap_or("").to_string())
}

// ---------------------------------------------------------------- 匹配入口

/// 依次用 QQ 音乐、网易云的公开搜索匹配歌曲；全部来源网络失败时返回 Err（调用方不写「已尝试」标记，下次还会重试）
async fn find_match(client: &reqwest::Client, title: &str, artist: &str, album: &str, duration_ms: i64) -> Result<Option<Candidate>, String> {
    if title.trim().is_empty() || title.trim() == "未知曲目" {
        return Ok(None);
    }
    let kws = keywords(title, artist);
    if kws.is_empty() {
        return Ok(None);
    }
    let mut cands: Vec<Candidate> = Vec::new();
    let mut ok_any = false;
    let mut last_err = String::new();
    for kw in kws.iter().take(2) {
        match qq_candidates(client, kw).await {
            Ok(list) => {
                ok_any = true;
                let best = pick_best(&list, title, artist, album, duration_ms);
                if let Some(b) = &best {
                    if score_candidate(b, title, &base_title(title), &want_artists(artist), album, duration_ms) >= 86 {
                        return Ok(best); // 歌名 + 歌手都精确命中，不再查网易云
                    }
                }
                cands.extend(list);
            }
            Err(e) => last_err = e,
        }
    }
    // 网易云：多关键词都查一下，取最好的
    for kw in kws.iter().take(2) {
        match ne_candidates(client, kw).await {
            Ok(list) => {
                ok_any = true;
                cands.extend(list);
            }
            Err(e) => last_err = e,
        }
    }
    if !ok_any {
        return Err(if last_err.is_empty() { "在线搜索失败".into() } else { last_err });
    }
    Ok(pick_best(&cands, title, artist, album, duration_ms))
}

async fn fetch_lyric(client: &reqwest::Client, c: &Candidate) -> Option<String> {
    let txt = match c.source {
        "qq" => qq_lyric(client, &c.id).await,
        "netease" => ne_lyric(client, &c.id).await,
        _ => None,
    }?;
    if valid_lyric(&txt) {
        Some(txt)
    } else {
        None
    }
}

fn valid_lyric(txt: &str) -> bool {
    let t = txt.trim();
    if t.chars().count() < 16 {
        return false;
    }
    // 至少有一个 [mm:ss] 时间标签才算有同步歌词
    static RE_TIME: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]").unwrap());
    RE_TIME.is_match(t)
}

async fn download_cover(client: &reqwest::Client, c: &Candidate) -> Option<Vec<u8>> {
    let mut urls: Vec<String> = Vec::new();
    if let Some(u) = qq_cover_url(&c.album_mid) {
        urls.push(u);
    }
    if !c.pic_url.trim().is_empty() {
        urls.push(c.pic_url.clone());
    }
    for url in urls {
        let Ok(r) = client.get(&url).header("Referer", "https://music.163.com/").send().await else { continue };
        if !r.status().is_success() {
            continue;
        }
        let Ok(bytes) = r.bytes().await else { continue };
        let b = bytes.to_vec();
        if b.len() < 512 || b.len() > MAX_ONLINE_COVER {
            continue;
        }
        if image::guess_format(&b).is_err() {
            continue;
        }
        return Some(b);
    }
    None
}

// ---------------------------------------------------------------- 曲库读写辅助

#[derive(Debug, Clone)]
pub struct TrackLite {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub album_id: Option<String>,
    pub duration_ms: i64,
    pub cover_id: Option<String>,
    pub path: String,
}

pub fn load_track(state: &AppState, id: &str) -> Option<TrackLite> {
    state
        .db
        .call(|c| {
            c.query_row(
                "SELECT id, title, artist_name, album_name, album_id, duration_ms, cover_id, path FROM tracks WHERE id = ?1",
                [id],
                |r| {
                    Ok(TrackLite {
                        id: r.get(0)?,
                        title: r.get(1)?,
                        artist: r.get(2)?,
                        album: r.get(3)?,
                        album_id: r.get(4)?,
                        duration_ms: r.get(5)?,
                        cover_id: r.get(6)?,
                        path: r.get(7)?,
                    })
                },
            )
            .optional()
        })
        .ok()
        .flatten()
}

pub fn lyrics_dir(state: &AppState) -> std::path::PathBuf {
    state.data_dir.join("lyrics")
}

pub fn cached_lyric_path(state: &AppState, track_id: &str) -> std::path::PathBuf {
    lyrics_dir(state).join(format!("{track_id}.lrc"))
}

/// 歌曲同目录同名 .lrc（本地歌词）。只接受与曲目同目录的真实文件：
/// 符号链接（可能指向音乐目录之外）与其它目录一律忽略。
pub fn local_lyric_text(path: &str) -> Option<String> {
    let p = std::path::Path::new(path);
    let parent = p.parent()?;
    let parent_real = std::fs::canonicalize(parent).ok()?;
    let stem = p.file_stem()?.to_string_lossy();
    for ext in ["lrc", "LRC"] {
        let lrc = parent.join(format!("{stem}.{ext}"));
        let Ok(md) = std::fs::symlink_metadata(&lrc) else {
            continue;
        };
        if !md.file_type().is_file() {
            continue;
        }
        match std::fs::canonicalize(&lrc) {
            Ok(real) if real.parent() == Some(parent_real.as_path()) => {}
            _ => continue,
        }
        if let Ok(bytes) = std::fs::read(&lrc) {
            let text = String::from_utf8_lossy(&bytes).trim_start_matches('\u{feff}').to_string();
            if !text.trim().is_empty() {
                return Some(text);
            }
        }
    }
    None
}

/// 本地同名 .lrc 如果是可用的时间轴歌词则返回其内容（空文件、无时间标签的说明文字不算）
pub fn local_lyric_ok(path: &str) -> Option<String> {
    local_lyric_text(path).filter(|t| valid_lyric(t))
}

/// 业务入口：曲目文件必须位于当前音乐目录内（规范化后判断），才读取同目录的本地歌词
pub fn local_lyric_ok_in_music(state: &AppState, path: &str) -> Option<String> {
    if !crate::library::file_in_music_dirs(state, path) {
        return None;
    }
    local_lyric_ok(path)
}

/// 业务入口：曲目文件位于当前音乐目录内时才判定本地歌词状态，否则视为没有本地歌词
fn local_lyric_state_in_music(state: &AppState, path: &str) -> (bool, bool) {
    if !crate::library::file_in_music_dirs(state, path) {
        return (false, false);
    }
    local_lyric_state(path)
}

/// 本地歌词状态：(有可用的时间轴歌词, 有同名 .lrc 但不是时间轴歌词)
fn local_lyric_state(path: &str) -> (bool, bool) {
    match local_lyric_text(path) {
        Some(t) => (valid_lyric(&t), !valid_lyric(&t)),
        None => (false, false),
    }
}

/// 读取已缓存的在线歌词（返回 (内容, 来源)）
pub fn cached_lyric(state: &AppState, track_id: &str) -> Option<(String, &'static str)> {
    let p = cached_lyric_path(state, track_id);
    std::fs::read_to_string(&p).ok().map(|t| (t, lyric_source(state, track_id))).filter(|(t, _)| !t.trim().is_empty())
}

fn lyric_source(state: &AppState, track_id: &str) -> &'static str {
    let src: Option<String> = state
        .db
        .call(|c| c.query_row("SELECT source FROM online_meta WHERE track_id = ?1", [track_id], |r| r.get(0)).optional())
        .ok()
        .flatten();
    match src.as_deref() {
        Some("qq") => "qq",
        Some("netease") => "netease",
        _ => "online",
    }
}

#[derive(Debug, Default, Clone)]
struct MetaFlags {
    cover_done: bool,
    lyric_done: bool,
    source: String,
}

/// online_meta.source 标记：本地同名 .lrc 不是有效歌词，已改为走在线匹配（避免每次重试）
const LOCAL_BAD_SOURCE: &str = "local-bad";

fn meta_flags(state: &AppState, track_id: &str) -> MetaFlags {
    state
        .db
        .call(|c| {
            c.query_row("SELECT cover_done, lyric_done, source FROM online_meta WHERE track_id = ?1", [track_id], |r| {
                Ok(MetaFlags {
                    cover_done: r.get::<_, i64>(0)? != 0,
                    lyric_done: r.get::<_, i64>(1)? != 0,
                    source: r.get::<_, String>(2).unwrap_or_default(),
                })
            })
            .optional()
        })
        .ok()
        .flatten()
        .unwrap_or_default()
}

/// 这首歌现在是否还需要联网取歌词。
/// 本地 .lrc 无效（如放的是说明文字）时忽略旧的 lyric_done —— 以前可能因为「本地有 .lrc」被记成已处理；
/// 在线试过仍没有歌词时 source 会记为 `local-bad`，之后不再重复请求。
fn lyric_pending(flags: &MetaFlags, local_ok: bool, local_bad: bool, cached: bool, force: bool) -> bool {
    if local_ok || cached {
        return false;
    }
    !flags.lyric_done || force || (local_bad && flags.source != LOCAL_BAD_SOURCE)
}

fn save_meta(state: &AppState, track_id: &str, source: &str, matched_id: &str, cover_done: bool, lyric_done: bool) {
    let now = now_secs();
    let _ = state.db.call(|c| {
        c.execute(
            "INSERT INTO online_meta(track_id, source, matched_id, cover_done, lyric_done, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6) \
             ON CONFLICT(track_id) DO UPDATE SET source = CASE WHEN excluded.source <> '' THEN excluded.source ELSE online_meta.source END, \
             matched_id = CASE WHEN excluded.matched_id <> '' THEN excluded.matched_id ELSE online_meta.matched_id END, \
             cover_done = MAX(online_meta.cover_done, excluded.cover_done), lyric_done = MAX(online_meta.lyric_done, excluded.lyric_done), updated_at = excluded.updated_at",
            params![track_id, source, matched_id, if cover_done { 1 } else { 0 }, if lyric_done { 1 } else { 0 }, now],
        )
    });
}

fn save_lyric_file(state: &AppState, track_id: &str, text: &str) -> bool {
    let dir = lyrics_dir(state);
    if std::fs::create_dir_all(&dir).is_err() {
        return false;
    }
    let tmp = dir.join(format!("{track_id}.lrc.tmp"));
    let dst = cached_lyric_path(state, track_id);
    if std::fs::write(&tmp, text.as_bytes()).is_err() {
        return false;
    }
    std::fs::rename(&tmp, &dst).is_ok()
}

fn attach_cover(state: &AppState, t: &TrackLite, data: &[u8]) -> bool {
    let covers_dir = state.covers_dir();
    let now = now_secs();
    let res: rusqlite::Result<Option<String>> = state.db.call(|c| {
        let Some(cid) = store_cover(c, &covers_dir, data, None) else { return Ok(None) };
        c.execute("UPDATE tracks SET cover_id = ?2, updated_at = ?3 WHERE id = ?1", params![t.id, cid, now])?;
        if let Some(aid) = &t.album_id {
            let _ = c.execute(
                "UPDATE albums SET cover_id = ?2 WHERE id = ?1 AND (cover_id IS NULL OR cover_id = '')",
                params![aid, cid],
            );
        }
        Ok(Some(cid))
    });
    matches!(res, Ok(Some(_)))
}

#[derive(Debug, Default, Clone, Copy)]
pub struct EnrichOutcome {
    pub cover_added: bool,
    pub lyric_added: bool,
}

/// 每首曲目一把异步锁：多端（手机 / 平板 / TV / Web / Windows）同时为同一首歌请求补全时串行执行，
/// 后到的请求等前一个完成后重新读一次标记，不会重复请求 QQ / 网易云接口。
static TRACK_LOCKS: LazyLock<Mutex<HashMap<String, Arc<tokio::sync::Mutex<()>>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

async fn lock_track(track_id: &str) -> tokio::sync::OwnedMutexGuard<()> {
    let m = {
        let mut map = TRACK_LOCKS.lock().unwrap_or_else(|e| e.into_inner());
        map.entry(track_id.to_string())
            .or_insert_with(|| Arc::new(tokio::sync::Mutex::new(())))
            .clone()
    };
    m.lock_owned().await
}

/// 补全一首歌（封面 + 歌词），respect 已尝试标记；`force_lyric` 时忽略「歌词已尝试但没有」的标记重试
pub async fn enrich_track(state: &AppState, track_id: &str, force_lyric: bool, force_cover: bool) -> EnrichOutcome {
    let _guard = lock_track(track_id).await;
    let Some(t) = load_track(state, track_id) else { return EnrichOutcome::default() };
    let flags = meta_flags(state, track_id);
    let (local_ok, local_bad) = local_lyric_state_in_music(state, &t.path);
    let lyric_cached = cached_lyric_path(state, track_id).is_file();
    // 曲库里的 cover_id 必须对应到真实的封面文件；文件丢失时按缺封面处理，重新联网补
    let covers_dir = state.covers_dir();
    let has_cover = t.cover_id.as_deref().map(|c| !c.is_empty() && crate::cover::find_cover_file(&covers_dir, c).is_some()).unwrap_or(false);
    let need_cover = (!has_cover && !flags.cover_done) || force_cover;
    let need_lyric = lyric_pending(&flags, local_ok, local_bad, lyric_cached, force_lyric);
    if local_ok && !flags.lyric_done {
        save_meta(state, track_id, "", "", flags.cover_done, true);
    }
    if !need_cover && !need_lyric {
        return EnrichOutcome::default();
    }
    let mut out = EnrichOutcome::default();
    let m = match find_match(&state.http, &t.title, &t.artist, &t.album, t.duration_ms).await {
        Ok(m) => m,
        Err(e) => {
            // 网络失败：不写「已尝试」，下次还能重试
            tracing::debug!("在线匹配失败（网络）：{} - {}：{e}", t.artist, t.title);
            return out;
        }
    };
    let mut cover_done = flags.cover_done;
    let mut lyric_done = flags.lyric_done;
    let mut source = String::new();
    let mut matched_id = String::new();
    if let Some(c) = &m {
        source = c.source.to_string();
        matched_id = c.id.clone();
        if need_cover {
            if let Some(bytes) = download_cover(&state.http, c).await {
                if attach_cover(state, &t, &bytes) {
                    out.cover_added = true;
                }
            }
            cover_done = true;
        }
        if need_lyric {
            if let Some(txt) = fetch_lyric(&state.http, c).await {
                if save_lyric_file(state, track_id, &txt) {
                    out.lyric_added = true;
                }
            }
            lyric_done = true;
        }
    } else {
        if need_cover {
            cover_done = true;
        }
        if need_lyric {
            lyric_done = true;
        }
    }
    // 本地 .lrc 无效且在线也没取到歌词：记下 local-bad，表示已绕过旧的「本地歌词」标记在线试过
    let saved_source: &str = if local_bad && !cached_lyric_path(state, track_id).is_file() { LOCAL_BAD_SOURCE } else { &source };
    save_meta(state, track_id, saved_source, &matched_id, cover_done, lyric_done);
    out
}

/// 播放页按需取歌词：已有缓存直接返回；否则在线匹配一次并缓存（已确认没有的不会反复请求）
pub async fn fetch_lyric_now(state: &AppState, track_id: &str) -> Option<String> {
    if let Some((txt, _)) = cached_lyric(state, track_id) {
        return Some(txt);
    }
    if !state.online_enabled() {
        return None;
    }
    let Some(t) = load_track(state, track_id) else { return None };
    if local_lyric_ok_in_music(state, &t.path).is_some() {
        return None;
    }
    let out = enrich_track(state, track_id, false, false).await;
    let _ = out;
    cached_lyric(state, track_id).map(|(t, _)| t)
}

// ---------------------------------------------------------------- 艺术家头像（公开接口自动获取）
//
// - QQ 音乐：搜索建议 smartbox_new.fcg 的 singer 列表自带 `pic`（T001R150x150M000<mid>_NN.jpg），按歌手名精确匹配后换 300 尺寸
// - 网易云音乐：cloudsearch/pc?type=100 歌手搜索的 `picUrl`（拼 ?param=300y300），同样按名字精确匹配
// 只认「名字完全一致（忽略大小写与多余空白）」的候选，宁缺毋滥；头像下载后走 store_cover 存进 covers 表，artists.avatar_id 指向它。
// artists.avatar_done 记录「已尝试」：确认没有头像的不再反复请求；网络失败不写标记，下次还能重试。

#[derive(Debug, Clone)]
struct ArtistLite {
    name: String,
    avatar_id: Option<String>,
    avatar_done: bool,
}

fn load_artist(state: &AppState, id: &str) -> Option<ArtistLite> {
    state
        .db
        .call(|c| {
            c.query_row("SELECT name, avatar_id, avatar_done FROM artists WHERE id = ?1", [id], |r| {
                Ok(ArtistLite {
                    name: r.get(0)?,
                    avatar_id: r.get(1)?,
                    avatar_done: r.get::<_, i64>(2)? != 0,
                })
            })
            .optional()
        })
        .ok()
        .flatten()
}

fn artist_placeholder_name(name: &str) -> bool {
    let n = name.trim().to_lowercase();
    n.is_empty()
        || matches!(n.as_str(), "未知" | "未知歌手" | "未知艺术家" | "unknown" | "unknown artist" | "various artists" | "群星")
}

/// 歌手名归一化：忽略大小写、空白、撇号 / 句点等标点（如 "Fools Garden" 与 "Fool's Garden" 视为同一人）
fn norm_artist_name(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .filter(|c| !c.is_whitespace() && !matches!(c, '\'' | '\u{2019}' | '\u{2018}' | '`' | '.' | '\u{00b7}' | '-' | '_'))
        .collect()
}

async fn qq_artist_pic(client: &reqwest::Client, name: &str) -> Result<Option<String>, String> {
    let r = client
        .get("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg")
        .query(&[("format", "json"), ("outCharset", "utf-8"), ("is_xml", "0"), ("key", name)])
        .header("Referer", "https://y.qq.com/")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("QQ 歌手搜索 HTTP {}", r.status().as_u16()));
    }
    let v: Value = r.json().await.map_err(|e| e.to_string())?;
    let want = norm_artist_name(name);
    let list = v["data"]["singer"]["itemlist"].as_array().cloned().unwrap_or_default();
    for x in list {
        if norm_artist_name(x["name"].as_str().unwrap_or("")) != want {
            continue;
        }
        let pic = x["pic"].as_str().unwrap_or("").trim();
        if pic.is_empty() {
            continue;
        }
        // 接口默认给 150×150，换成 300×300 更清晰；顺手升级到 https
        let big = pic.replace("R150x150", "R300x300").replacen("http://", "https://", 1);
        return Ok(Some(big));
    }
    Ok(None)
}

async fn ne_artist_pic(client: &reqwest::Client, name: &str) -> Result<Option<String>, String> {
    let r = client
        .get("https://music.163.com/api/cloudsearch/pc")
        .query(&[("s", name), ("type", "100"), ("limit", "6"), ("offset", "0")])
        .header("Referer", "https://music.163.com/")
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("网易云歌手搜索 HTTP {}", r.status().as_u16()));
    }
    let v: Value = r.json().await.map_err(|e| e.to_string())?;
    let want = norm_artist_name(name);
    let list = v["result"]["artists"].as_array().cloned().unwrap_or_default();
    for x in list {
        if norm_artist_name(x["name"].as_str().unwrap_or("")) != want {
            continue;
        }
        let pic = x["picUrl"].as_str().unwrap_or("").trim();
        if pic.is_empty() {
            continue;
        }
        let u = if pic.contains('?') { pic.to_string() } else { format!("{pic}?param=300y300") };
        return Ok(Some(u));
    }
    Ok(None)
}

async fn download_artist_pic(client: &reqwest::Client, url: &str) -> Option<Vec<u8>> {
    let referer = if url.contains("126.net") || url.contains("163.com") { "https://music.163.com/" } else { "https://y.qq.com/" };
    let r = client.get(url).header("Referer", referer).send().await.ok()?;
    if !r.status().is_success() {
        return None;
    }
    let b = r.bytes().await.ok()?.to_vec();
    if b.len() < 512 || b.len() > MAX_ONLINE_COVER {
        return None;
    }
    if !matches!(image::guess_format(&b), Ok(image::ImageFormat::Jpeg | image::ImageFormat::Png | image::ImageFormat::WebP)) {
        return None;
    }
    // 没有头像的歌手接口常给很小的默认占位图，小于 80×80 直接当作没拿到。
    // 这里只读图片头拿宽高（不解码整张图），避免补全上千位艺术家时把 NAS 的 CPU 吃满
    match image::ImageReader::new(std::io::Cursor::new(&b)).with_guessed_format().ok().and_then(|r| r.into_dimensions().ok()) {
        Some((w, h)) if w >= 80 && h >= 80 => Some(b),
        _ => None,
    }
}

fn save_artist_avatar(state: &AppState, artist_id: &str, data: &[u8]) -> bool {
    let covers_dir = state.covers_dir();
    let res: rusqlite::Result<Option<String>> = state.db.call(|c| {
        let Some(cid) = store_cover(c, &covers_dir, data, None) else { return Ok(None) };
        c.execute("UPDATE artists SET avatar_id = ?2, avatar_done = 1 WHERE id = ?1", params![artist_id, cid])?;
        Ok(Some(cid))
    });
    matches!(res, Ok(Some(_)))
}

fn mark_artist_avatar_done(state: &AppState, artist_id: &str) {
    let _ = state.db.call(|c| c.execute("UPDATE artists SET avatar_done = 1 WHERE id = ?1", [artist_id]));
}

struct ArtistInflightGuard<'a> {
    state: &'a AppState,
    id: String,
}

impl Drop for ArtistInflightGuard<'_> {
    fn drop(&mut self) {
        self.state.artist_inflight.lock().unwrap_or_else(|e| e.into_inner()).remove(&self.id);
    }
}

/// 给一位艺术家从公开接口（QQ 音乐 / 网易云）获取头像；返回是否新增了头像。
/// 同一艺术家同时只会有一个请求在飞（run_enrich 与打开艺术家页触发的后台任务可能并发）
pub async fn enrich_artist_avatar(state: &AppState, artist_id: &str) -> bool {
    let Some(a) = load_artist(state, artist_id) else { return false };
    if artist_placeholder_name(&a.name) {
        mark_artist_avatar_done(state, artist_id);
        return false;
    }
    {
        let mut inflight = state.artist_inflight.lock().unwrap_or_else(|e| e.into_inner());
        if !inflight.insert(artist_id.to_string()) {
            return false; // 已有另一处在抓这位艺术家
        }
    }
    let _guard = ArtistInflightGuard { state, id: artist_id.to_string() };
    // 等锁期间可能已被另一处抓完，重新读一次最新状态
    let Some(a) = load_artist(state, artist_id) else { return false };
    let covers_dir = state.covers_dir();
    let has_avatar = a
        .avatar_id
        .as_deref()
        .map(|c| !c.is_empty() && crate::cover::find_cover_file(&covers_dir, c).is_some())
        .unwrap_or(false);
    if has_avatar || a.avatar_done {
        return false;
    }
    let mut url: Option<String> = None;
    let mut ok_any = false;
    let mut last_err = String::new();
    match qq_artist_pic(&state.http, &a.name).await {
        Ok(p) => {
            ok_any = true;
            if p.is_some() {
                url = p;
            }
        }
        Err(e) => last_err = e,
    }
    if url.is_none() {
        match ne_artist_pic(&state.http, &a.name).await {
            Ok(p) => {
                ok_any = true;
                if p.is_some() {
                    url = p;
                }
            }
            Err(e) => last_err = e,
        }
    }
    if !ok_any {
        tracing::debug!("艺术家头像匹配失败（网络）：{}：{}", a.name, last_err);
        return false; // 网络全失败：不写已尝试标记，下次还能重试
    }
    let mut saved = false;
    if let Some(u) = url {
        if let Some(bytes) = download_artist_pic(&state.http, &u).await {
            saved = save_artist_avatar(state, artist_id, &bytes);
        }
    }
    if !saved {
        mark_artist_avatar_done(state, artist_id);
    }
    saved
}

/// 待补头像的艺术家（有曲目、没头像、没尝试过）
fn pending_artist_avatars(state: &AppState) -> Vec<(String, String)> {
    state
        .db
        .call(|c| {
            let mut stmt = c.prepare(
                "SELECT ar.id, ar.name FROM artists ar JOIN ( \
                    SELECT ta.artist_id, COUNT(*) cnt FROM track_artists ta JOIN tracks t ON t.id = ta.track_id AND t.missing = 0 \
                    GROUP BY ta.artist_id \
                 ) x ON x.artist_id = ar.id \
                 WHERE (ar.avatar_id IS NULL OR ar.avatar_id = '') AND ar.avatar_done = 0 \
                 ORDER BY x.cnt DESC, ar.name COLLATE NOCASE ASC",
            )?;
            let v: Vec<(String, String)> = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.flatten().collect();
            Ok(v)
        })
        .unwrap_or_default()
}

/// 打开「艺术家」页时调用：把还没头像的艺术家丢到后台逐个从公开接口补全（不阻塞页面返回）
pub fn spawn_artist_enrich(state: AppState) -> bool {
    if !state.online_enabled() {
        return false;
    }
    if state.artist_enrich.swap(true, Ordering::SeqCst) {
        return false; // 已有任务在跑
    }
    let todo = pending_artist_avatars(&state);
    if todo.is_empty() {
        state.artist_enrich.store(false, Ordering::SeqCst);
        return false;
    }
    tokio::spawn(async move {
        struct Reset(std::sync::Arc<std::sync::atomic::AtomicBool>);
        impl Drop for Reset {
            fn drop(&mut self) {
                self.0.store(false, Ordering::SeqCst);
            }
        }
        let _reset = Reset(state.artist_enrich.clone());
        let mut n = 0i64;
        for (id, _name) in todo {
            if !state.online_enabled() {
                break;
            }
            if enrich_artist_avatar(&state, &id).await {
                n += 1;
            }
            tokio::time::sleep(Duration::from_millis(180)).await;
        }
        if n > 0 {
            tracing::info!("艺术家头像自动补全：新增 {n} 张");
        }
    });
    true
}

// ---------------------------------------------------------------- 后台批量补全

fn set_status(state: &AppState, f: impl FnOnce(&mut EnrichStatus)) {
    let mut s = state.enrich.lock().unwrap_or_else(|e| e.into_inner());
    f(&mut s);
}

pub fn get_status(state: &AppState) -> EnrichStatus {
    state.enrich.lock().map(|s| s.clone()).unwrap_or_default()
}

/// 启动后台在线补全（未开启 / 正在运行 / 曲库为空时返回 false）
pub fn spawn_enrich(state: AppState) -> bool {
    if !state.online_enabled() {
        return false;
    }
    {
        let mut s = state.enrich.lock().unwrap_or_else(|e| e.into_inner());
        if s.state == "running" {
            return false;
        }
        *s = EnrichStatus {
            state: "running".into(),
            started_at: now_secs(),
            message: "正在检查需要补全的曲目…".into(),
            ..Default::default()
        };
    }
    state.enrich_cancel.store(false, Ordering::SeqCst);
    tokio::spawn(async move {
        let res = run_enrich(&state).await;
        let mut s = state.enrich.lock().unwrap_or_else(|e| e.into_inner());
        s.finished_at = now_secs();
        s.current.clear();
        match res {
            Ok((total, done, covers, lyrics, avatars)) => {
                s.state = "done".into();
                s.total = total;
                s.done = done;
                s.covers = covers;
                s.lyrics = lyrics;
                s.avatars = avatars;
                s.message = if total == 0 {
                    "曲库封面、歌词与艺术家头像都已齐全，无需补全".into()
                } else {
                    format!("在线补全完成：检查 {total} 项，补全封面 {covers} 张、歌词 {lyrics} 首、艺术家头像 {avatars} 张")
                };
                tracing::info!("{}", s.message);
            }
            Err(e) if e == "已取消" => {
                // 用户主动取消不算失败：单独一种状态，界面显示「已取消在线补全」
                s.state = "cancelled".into();
                s.message = "已取消在线补全".into();
                tracing::info!("{}", s.message);
            }
            Err(e) => {
                s.state = "failed".into();
                s.message = format!("在线补全失败：{e}");
                tracing::warn!("{}", s.message);
            }
        }
    });
    true
}

pub fn cancel_enrich(state: &AppState) -> bool {
    let running = {
        let s = state.enrich.lock().unwrap_or_else(|e| e.into_inner());
        s.state == "running"
    };
    if running {
        state.enrich_cancel.store(true, Ordering::SeqCst);
    }
    running
}

async fn run_enrich(state: &AppState) -> Result<(i64, i64, i64, i64, i64), String> {
    // 一条 JOIN 查出曲目 + 补全标记（替代逐曲查询 meta_flags / load_track 的 N+1），文件系统检查在下面统一做
    let rows: Vec<(String, String, Option<String>, i64, i64, String)> = state
        .db
        .call(|c| {
            let mut stmt = c.prepare(
                "SELECT t.id, t.path, t.cover_id, COALESCE(m.cover_done, 0), COALESCE(m.lyric_done, 0), COALESCE(m.source, '') \
                 FROM tracks t LEFT JOIN online_meta m ON m.track_id = t.id \
                 WHERE t.missing = 0 ORDER BY t.created_at DESC",
            )?;
            let v: Vec<(String, String, Option<String>, i64, i64, String)> =
                stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)))?.flatten().collect();
            Ok(v)
        })
        .map_err(|e| e.to_string())?;
    // 筛出真正需要联网的曲目：缺封面且没试过 / 缺歌词且没试过且本地没有有效时间轴 .lrc
    // （本地 .lrc 是无效说明文字时，旧的 lyric_done 不算数，见 lyric_pending）
    let mut todo: Vec<String> = Vec::new();
    {
        let covers_dir = state.covers_dir();
        for (id, path, cover_id, cover_done, lyric_done, source) in rows {
            let cached = cached_lyric_path(state, &id).is_file();
            let has_cover = cover_id
                .as_deref()
                .map(|c| !c.is_empty() && crate::cover::find_cover_file(&covers_dir, c).is_some())
                .unwrap_or(false);
            let (local_ok, local_bad) = local_lyric_state_in_music(state, &path);
            let flags = MetaFlags { cover_done: cover_done != 0, lyric_done: lyric_done != 0, source };
            let need_cover = !has_cover && cover_done == 0;
            let need_lyric = lyric_pending(&flags, local_ok, local_bad, cached, false);
            if need_cover || need_lyric {
                todo.push(id);
            }
        }
    }
    // 艺术家头像也一起补：没有头像且没尝试过的
    let artists_todo = pending_artist_avatars(state);
    let total = todo.len() as i64 + artists_todo.len() as i64;
    set_status(state, |s| {
        s.total = total;
        s.avatars = 0;
        s.message = if total == 0 { "曲库封面、歌词与艺术家头像都已齐全".into() } else { format!("待补全 {total} 项") };
    });
    let (mut done, mut covers, mut lyric_n, mut avatar_n) = (0i64, 0i64, 0i64, 0i64);
    for id in todo {
        if state.enrich_cancel.load(Ordering::SeqCst) {
            return Err("已取消".into());
        }
        // 中途关掉「自动获取」：不再发新请求，已完成的计数照常返回
        if !state.online_enabled() {
            break;
        }
        let flags = meta_flags(state, &id);
        let t = load_track(state, &id);
        let (local_ok, local_bad) = t.as_ref().map(|x| local_lyric_state_in_music(state, &x.path)).unwrap_or((false, false));
        let lyric_cached = cached_lyric_path(state, &id).is_file();
        let covers_dir = state.covers_dir();
        let has_cover = t.as_ref().map(|x| x.cover_id.as_deref().map(|c| !c.is_empty() && crate::cover::find_cover_file(&covers_dir, c).is_some()).unwrap_or(false)).unwrap_or(false);
        if local_ok && !flags.lyric_done {
            save_meta(state, &id, "", "", flags.cover_done, true);
        }
        let need_cover = !has_cover && !flags.cover_done;
        let need_lyric = lyric_pending(&flags, local_ok, local_bad, lyric_cached, false);
        if need_cover || need_lyric {
            let label = t.as_ref().map(|x| format!("{} - {}", x.artist, x.title)).unwrap_or_default();
            set_status(state, |s| {
                s.done = done;
                s.covers = covers;
                s.lyrics = lyric_n;
                s.avatars = avatar_n;
                s.current = label.clone();
            });
            let out = enrich_track(state, &id, false, false).await;
            if out.cover_added {
                covers += 1;
            }
            if out.lyric_added {
                lyric_n += 1;
            }
            // 对公开接口客气一点，避免触发限流
            tokio::time::sleep(Duration::from_millis(180)).await;
        }
        done += 1;
        set_status(state, |s| {
            s.done = done;
            s.covers = covers;
            s.lyrics = lyric_n;
            s.avatars = avatar_n;
        });
    }
    // 艺术家头像：逐个从公开接口获取
    for (aid, aname) in &artists_todo {
        if state.enrich_cancel.load(Ordering::SeqCst) {
            return Err("已取消".into());
        }
        if !state.online_enabled() {
            break;
        }
        set_status(state, |s| {
            s.done = done;
            s.avatars = avatar_n;
            s.current = format!("{aname} · 艺术家头像");
        });
        if enrich_artist_avatar(state, aid).await {
            avatar_n += 1;
        }
        tokio::time::sleep(Duration::from_millis(180)).await;
        done += 1;
        set_status(state, |s| {
            s.done = done;
            s.avatars = avatar_n;
        });
    }
    Ok((total, done, covers, lyric_n, avatar_n))
}

// 供单曲接口返回最新封面字段
pub fn cover_fields(state: &AppState, track_id: &str) -> (Option<String>, Option<String>) {
    let cid: Option<String> = state
        .db
        .call(|c| c.query_row("SELECT cover_id FROM tracks WHERE id = ?1", [track_id], |r| r.get(0)).optional())
        .ok()
        .flatten()
        .flatten();
    let uri = cid.as_ref().map(|c| format!("/api/v1/cover/{c}?size=480"));
    (cid, uri)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp_dir(tag: &str) -> std::path::PathBuf {
        let d = std::env::temp_dir().join(format!("qn-online-test-{}-{}-{}", tag, std::process::id(), now_secs()));
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    #[test]
    fn local_lyric_must_have_timestamps() {
        // 本地同名 .lrc 是带时间轴的有效歌词才算数；无时间标签的说明文字不算
        let dir = tmp_dir("lyric");
        let track = dir.join("song.flac");
        std::fs::write(&track, b"x").unwrap();
        let lrc = dir.join("song.lrc");
        let path = track.to_string_lossy().to_string();

        std::fs::write(&lrc, "风格：嘻哈说唱 Hip Hop/Rap\nBPM：135\nBeat Maker : Chen_NoMoney\n").unwrap();
        assert_eq!(local_lyric_state(&path), (false, true));
        assert!(local_lyric_ok(&path).is_none());

        std::fs::write(&lrc, "[ti:歌名]\r\n[00:01.20]第一句\r\n[00:05.00]第二句\r\n").unwrap();
        assert_eq!(local_lyric_state(&path), (true, false));
        assert!(local_lyric_ok(&path).is_some());

        std::fs::write(&lrc, "   \n").unwrap();
        assert_eq!(local_lyric_state(&path), (false, false));

        std::fs::remove_file(&lrc).unwrap();
        assert_eq!(local_lyric_state(&path), (false, false));
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn lyric_pending_retries_bad_local_once() {
        let base = MetaFlags::default();
        // 全新曲目：需要在线取
        assert!(lyric_pending(&base, false, false, false, false));
        // 本地有效歌词 / 已有缓存：不需要
        assert!(!lyric_pending(&base, true, false, false, false));
        assert!(!lyric_pending(&base, false, false, true, false));
        // 旧的 lyric_done（可能因为本地有无效 .lrc 被记成 1）：源码非 local-bad 时再试一次
        let legacy = MetaFlags { lyric_done: true, source: "qq".into(), ..Default::default() };
        assert!(lyric_pending(&legacy, false, true, false, false));
        // 在线试过仍没有，记为 local-bad：不再重试
        let tried = MetaFlags { lyric_done: true, source: LOCAL_BAD_SOURCE.into(), ..Default::default() };
        assert!(!lyric_pending(&tried, false, true, false, false));
        // force 重试仍然有效
        assert!(lyric_pending(&tried, false, true, false, true));
        // 正常「确认没有歌词」的曲目不受影响
        let none = MetaFlags { lyric_done: true, ..Default::default() };
        assert!(!lyric_pending(&none, false, false, false, false));
    }
}
