//! 应用核心状态与业务逻辑（与界面解耦）：会话、曲库、播放调度、收藏/歌单、歌词、封面。
//! 供 `main.rs` 里的 Tauri 命令层调用。

use crate::api::{normalize_host, Api, ApiErr};
use crate::audio::AudioHandle;
use crate::lyrics::{current_line, parse_lrc};
use crate::models::*;
use crate::session::{self, Session};
use base64::Engine;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter};

#[derive(Debug, Clone)]
pub struct PlayCandidate {
    pub path: String,
    pub key: String,
    pub ext: String,
}

#[derive(Debug, Clone, Default)]
pub struct QrState {
    pub code: String,
    pub base: String,
}

pub struct Inner {
    pub session: Session,
    pub base: String,
    pub api: Api,
    pub user: Option<User>,
    pub logged_in: bool,
    pub server_version: String,

    // 播放
    pub queue: Vec<Track>,
    pub queue_idx: usize,
    pub queue_ver: u64,
    pub playing_track: Option<Track>,
    pub loading: bool,
    pub error: Option<String>,
    pub play_gen: u64,
    pub candidates: Vec<PlayCandidate>,
    /// 下一首本地起播成功后要跳到的位置（从流转模式切回本机时用）
    pub pending_seek_ms: i64,

    // 歌词 / 封面
    pub lyric_track: String,
    pub lyrics: Vec<(i64, String)>,
    pub lyric_none: bool,
    pub covers: HashMap<String, String>,
    pub cover_failed: HashSet<String>,

    // 收藏
    pub fav_ids: HashSet<String>,

    // 扫码登录
    pub qr: Option<QrState>,
}

pub struct AppCtx {
    pub app: AppHandle,
    pub audio: AudioHandle,
    pub inner: Mutex<Inner>,
}

pub fn urlencode(s: &str) -> String {
    let mut out = String::new();
    for b in s.as_bytes() {
        match *b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => out.push(*b as char),
            b' ' => out.push_str("%20"),
            _ => out.push_str(&format!("%{:02X}", b)),
        }
    }
    out
}

// ---------------------------------------------------------------- 公共歌词（lrclib.net）

fn public_lyric_cache() -> &'static Mutex<HashMap<String, Vec<(i64, String)>>> {
    use std::sync::OnceLock;
    static CACHE: OnceLock<Mutex<HashMap<String, Vec<(i64, String)>>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn fetch_public_lyrics(t: &Track) -> Vec<(i64, String)> {
    let key = format!("{}|{}|{}", t.title.trim(), t.artist.trim(), t.duration_ms);
    if let Ok(c) = public_lyric_cache().lock() {
        if let Some(v) = c.get(&key) {
            return v.clone();
        }
    }
    let lines = fetch_public_lyrics_remote(t).unwrap_or_default();
    if let Ok(mut c) = public_lyric_cache().lock() {
        if c.len() > 400 {
            c.clear();
        }
        c.insert(key, lines.clone());
    }
    lines
}

fn fetch_public_lyrics_remote(t: &Track) -> Option<Vec<(i64, String)>> {
    let title = t.title.trim();
    if title.is_empty() {
        return None;
    }
    let artist = t.artist.trim();
    let album = t.album.trim();
    let client = reqwest::blocking::Client::builder()
        .connect_timeout(std::time::Duration::from_secs(5))
        .timeout(std::time::Duration::from_secs(8))
        .user_agent("QingNingMusic-Windows/0.1.0 (https://github.com/ziyang89/QingningMusicEcosystem)")
        .build()
        .ok()?;
    let get_json = |url: &str| -> Option<Value> {
        let resp = client.get(url).send().ok()?;
        if !resp.status().is_success() {
            return None;
        }
        resp.json::<Value>().ok()
    };
    let dur_sec = if t.duration_ms > 0 { (t.duration_ms + 500) / 1000 } else { 0 };
    // 1) 精确匹配
    let mut u = format!(
        "https://lrclib.net/api/get?track_name={}&artist_name={}",
        urlencode(title),
        urlencode(artist)
    );
    if !album.is_empty() {
        u.push_str(&format!("&album_name={}", urlencode(album)));
    }
    if dur_sec > 0 {
        u.push_str(&format!("&duration={dur_sec}"));
    }
    if let Some(v) = get_json(&u) {
        if let Some(l) = lyrics_from_lrclib(&v) {
            if !l.is_empty() {
                return Some(l);
            }
        }
    }
    // 2) 模糊搜索：优先时长接近且带时间轴的结果
    let u2 = format!(
        "https://lrclib.net/api/search?track_name={}&artist_name={}",
        urlencode(title),
        urlencode(artist)
    );
    let arr = get_json(&u2)?;
    let mut best: Option<(f64, Vec<(i64, String)>)> = None;
    for item in arr.as_array()? {
        let Some(l) = lyrics_from_lrclib(item) else { continue };
        if l.is_empty() {
            continue;
        }
        let d = item.get("duration").and_then(|x| x.as_f64()).unwrap_or(0.0);
        let synced = item
            .get("syncedLyrics")
            .and_then(|x| x.as_str())
            .map(|s| !s.trim().is_empty())
            .unwrap_or(false);
        let score = (d - dur_sec as f64).abs() + if synced { 0.0 } else { 1000.0 };
        if best.as_ref().map(|(s, _)| score < *s).unwrap_or(true) {
            best = Some((score, l));
            if score < 1.0 {
                break;
            }
        }
    }
    best.map(|(_, l)| l)
}

fn lyrics_from_lrclib(v: &Value) -> Option<Vec<(i64, String)>> {
    if let Some(s) = v.get("syncedLyrics").and_then(|x| x.as_str()) {
        let lines = parse_lrc(s);
        if !lines.is_empty() {
            return Some(lines);
        }
    }
    if let Some(p) = v.get("plainLyrics").and_then(|x| x.as_str()) {
        let raw: Vec<&str> = p.lines().map(|l| l.trim()).filter(|l| !l.is_empty()).collect();
        if raw.is_empty() {
            return None;
        }
        // 无时间轴：按歌曲时长均匀铺开，保证滚动与高亮仍可用
        let dur_ms = v
            .get("duration")
            .and_then(|x| x.as_f64())
            .map(|d| (d * 1000.0) as i64)
            .unwrap_or(240_000)
            .max(10_000);
        let step = (dur_ms / (raw.len() as i64 + 1)).max(1000);
        return Some(raw.iter().enumerate().map(|(i, s)| (step * i as i64, s.to_string())).collect());
    }
    None
}

/// 直放判定（仅按 codec）：
/// - m4a/mp4 里可能是 ALAC（rodio 解不了）
/// - AAC 在 rodio 0.19 的 symphonia 探测阶段会 panic，改走服务端转码
/// - opus 无解码器，同样走转码
pub fn direct_playable(track: &Track) -> bool {
    let codec = track.codec.trim().to_lowercase();
    let fmt = track.format.trim().to_lowercase();
    if !codec.is_empty() {
        return matches!(codec.as_str(), "flac" | "mp3" | "wav" | "vorbis" | "ogg" | "pcm");
    }
    matches!(fmt.as_str(), "flac" | "mp3" | "wav" | "ogg")
}

fn direct_ext(track: &Track) -> String {
    let f = track.format.trim().to_lowercase();
    let clean: String = f.chars().filter(|c| c.is_ascii_alphanumeric()).collect();
    if clean.is_empty() || clean.len() > 5 {
        "bin".into()
    } else {
        clean
    }
}

fn qr_svg(payload: &str) -> String {
    let Ok(code) = qrcode::QrCode::with_error_correction_level(payload.as_bytes(), qrcode::EcLevel::M) else {
        return String::new();
    };
    let n = code.width();
    let colors = code.to_colors();
    let quiet = 4usize;
    let total = n + quiet * 2;
    let mut rects = String::new();
    for y in 0..n {
        for x in 0..n {
            if colors[y * n + x] == qrcode::types::Color::Dark {
                rects.push_str(&format!("<rect x=\"{}\" y=\"{}\" width=\"1\" height=\"1\"/>", x + quiet, y + quiet));
            }
        }
    }
    format!(
        "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 {total} {total}\" shape-rendering=\"crispEdges\"><rect width=\"{total}\" height=\"{total}\" fill=\"#ffffff\"/><g fill=\"#120d10\">{rects}</g></svg>"
    )
}

/// 通用分页拉取：按服务端 total / 成功空页结束，不设固定页数上限。
/// 任意一页请求失败直接返回错误；异常重复返回同一页也返回错误，绝不静默截断。
fn fetch_all_pages<T, F, Id>(page_size: usize, mut fetch: F, mut id_of: Id) -> Result<Vec<T>, ApiErr>
where
    F: FnMut(i64) -> Result<(Vec<T>, i64), ApiErr>,
    Id: FnMut(&T) -> String,
{
    let mut out: Vec<T> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut page = 1i64;
    loop {
        let (list, total) = fetch(page)?;
        let received = list.len();
        let mut added = 0usize;
        for item in list {
            if seen.insert(id_of(&item)) {
                out.push(item);
                added += 1;
            }
        }
        if received == 0 || received < page_size || (total > 0 && out.len() as i64 >= total) {
            break;
        }
        if added == 0 {
            return Err(ApiErr::new("列表分页未前进，加载已中止"));
        }
        page += 1;
    }
    Ok(out)
}

fn fetch_all_tracks(api: &Api) -> Result<Vec<Track>, ApiErr> {
    fetch_all_pages(
        500,
        |page| {
            let p: TracksPage = api.get(&format!("/api/v1/tracks?page={page}&size=500&sort=title,asc"))?;
            Ok((p.list, p.total))
        },
        |t: &Track| t.id.clone(),
    )
}

fn fetch_all_albums(api: &Api) -> Result<Vec<Album>, ApiErr> {
    fetch_all_pages(
        100,
        |page| {
            let p: AlbumsPage = api.get(&format!("/api/v1/albums?page={page}&size=100"))?;
            Ok((p.list, p.total))
        },
        |a: &Album| a.id.clone(),
    )
}

fn fetch_all_favorites(api: &Api) -> Result<Vec<Track>, ApiErr> {
    fetch_all_pages(
        500,
        |page| {
            let p: ListPage<Track> = api.get(&format!("/api/v1/favorites?page={page}&size=500"))?;
            Ok((p.list, p.total))
        },
        |t: &Track| t.id.clone(),
    )
}

fn fetch_artist_tracks(api: &Api, id: &str) -> Result<Vec<Track>, ApiErr> {
    fetch_all_pages(
        500,
        |page| {
            let p: TracksPage = api.get(&format!("/api/v1/artists/{id}/tracks?page={page}&size=500"))?;
            Ok((p.list, p.total))
        },
        |t: &Track| t.id.clone(),
    )
}

impl AppCtx {
    pub fn new(app: AppHandle) -> Arc<Self> {
        let mut sess = session::load_session().unwrap_or_default();
        let base = if !sess.current_url.is_empty() {
            sess.current_url.clone()
        } else {
            normalize_host(&sess.host)
        };
        let api = Api::with_base(&base, sess.token.clone());
        let audio = AudioHandle::spawn(sess.volume);
        let inner = Inner {
            session: sess.clone(),
            base,
            api,
            user: None,
            logged_in: false,
            server_version: String::new(),
            queue: Vec::new(),
            queue_idx: 0,
            queue_ver: 0,
            playing_track: None,
            loading: false,
            error: None,
            play_gen: 0,
            candidates: Vec::new(),
            pending_seek_ms: 0,
            lyric_track: String::new(),
            lyrics: Vec::new(),
            lyric_none: false,
            covers: HashMap::new(),
            cover_failed: HashSet::new(),
            fav_ids: HashSet::new(),
            qr: None,
        };
        let _ = sess.ensure_device_id();
        Arc::new(Self { app, audio, inner: Mutex::new(inner) })
    }

    pub fn emit_player(&self) {
        let _ = self.app.emit("player", ());
    }

    // ---------------------------------------------------------------- 启动 / 会话恢复

    /// 启动时恢复上次会话：校验 token（health + /me）；401 清掉本地会话，网络失败保留信息但未登录
    pub fn boot(&self) -> Value {
        let (base, token) = {
            let g = self.inner.lock().unwrap();
            (g.base.clone(), g.session.token.clone())
        };
        let mut out = json!({
            "version": env!("CARGO_PKG_VERSION"),
            "host": base,
            "loggedIn": false,
        });
        let Some(token) = token.filter(|t| !t.is_empty()) else { return out };
        if base.is_empty() {
            return out;
        }
        let health = Api::health(&base);
        match health {
            Err(e) => {
                out["error"] = json!(e.msg);
                return out;
            }
            Ok(h) => {
                let mut g = self.inner.lock().unwrap();
                g.server_version = h.version.clone();
            }
        }
        let api = Api::with_base(&base, Some(token.clone()));
        match api.get::<MeData>("/api/v1/me") {
            Ok(me) => {
                let net = Api::network(&base).ok();
                let ver = {
                    let g = self.inner.lock().unwrap();
                    g.server_version.clone()
                };
                let mut info = self.finish_login(&base, token, me.user, net, ver);
                info["loggedIn"] = json!(true);
                info
            }
            Err(e) if e.unauthorized => {
                let mut g = self.inner.lock().unwrap();
                g.session.token = None;
                g.api = Api::with_base(&base, None);
                session::clear_session();
                out["error"] = json!("登录已过期，请重新登录");
                out
            }
            Err(e) => {
                out["error"] = json!(e.msg);
                out
            }
        }
    }

    pub fn finish_login(&self, base: &str, token: String, user: User, net: Option<NetworkInfo>, version: String) -> Value {
        let server_name = net
            .as_ref()
            .map(|n| n.name.clone())
            .filter(|n| !n.is_empty())
            .unwrap_or_else(|| "青柠音乐".into());
        let mut g = self.inner.lock().unwrap();
        g.base = base.to_string();
        g.session.host = base.to_string();
        g.session.username = user.username.clone();
        g.session.token = Some(token.clone());
        g.session.server_id = net.as_ref().map(|n| n.server_id.clone()).unwrap_or_default();
        g.session.server_name = server_name.clone();
        g.session.endpoints = net.as_ref().map(|n| n.endpoints.clone()).unwrap_or_default();
        g.session.current_url = base.to_string();
        g.session.ensure_device_id();
        session::save_session(&g.session);
        g.api = Api::with_base(base, Some(token));
        g.user = Some(user.clone());
        g.logged_in = true;
        g.error = None;
        g.loading = false;
        g.play_gen += 1;
        g.queue.clear();
        g.queue_idx = 0;
        g.queue_ver += 1;
        g.playing_track = None;
        g.candidates.clear();
        g.fav_ids.clear();
        g.lyric_track.clear();
        g.lyrics.clear();
        g.lyric_none = false;
        g.qr = None;
        g.server_version = version.clone();
        drop(g);
        self.audio.stop();
        self.emit_player();
        json!({
            "user": user,
            "serverName": server_name,
            "version": version,
            "base": base,
        })
    }

    pub fn login_password(&self, base: &str, username: &str, password: &str) -> Result<Value, String> {
        let base = normalize_host(base);
        if base.is_empty() {
            return Err("请填写服务器地址".into());
        }
        let user = username.trim();
        if user.is_empty() {
            return Err("请填写用户名".into());
        }
        if password.is_empty() {
            return Err("请填写密码".into());
        }
        let health = Api::health(&base).map_err(|e| e.msg)?;
        let mut device_id = {
            let mut g = self.inner.lock().unwrap();
            g.session.ensure_device_id()
        };
        if device_id.is_empty() {
            device_id = format!("win-{}", uuid::Uuid::new_v4().simple());
        }
        let data = Api::login(&base, user, password, &device_id).map_err(|e| e.msg)?;
        let net = Api::network(&base).ok();
        Ok(self.finish_login(&base, data.token, data.user, net, health.version))
    }

    pub fn qr_start(&self, base: &str) -> Result<Value, String> {
        let base = normalize_host(base);
        if base.is_empty() {
            return Err("请填写服务器地址".into());
        }
        Api::health(&base).map_err(|e| e.msg)?;
        let c = Api::qr_create(&base, "windows", "青柠音乐 Windows").map_err(|e| e.msg)?;
        let svg = qr_svg(&c.qr);
        {
            let mut g = self.inner.lock().unwrap();
            g.qr = Some(QrState {
                code: c.code.clone(),
                base: base.clone(),
            });
        }
        Ok(json!({ "code": c.code, "qr": c.qr, "svg": svg, "expiresIn": c.expires_in, "expiresAt": c.expires_at }))
    }

    pub fn qr_poll(&self, code: &str) -> Result<Value, String> {
        let (base, known) = {
            let g = self.inner.lock().unwrap();
            let b = g.qr.as_ref().filter(|q| q.code == code).map(|q| q.base.clone()).unwrap_or_else(|| g.base.clone());
            (b, g.qr.as_ref().map(|q| q.code == code).unwrap_or(false))
        };
        if base.is_empty() || !known {
            return Ok(json!({ "status": "expired" }));
        }
        let p = Api::qr_poll(&base, code).map_err(|e| e.msg)?;
        match p.status.as_str() {
            "approved" => {
                let token = p.token.clone().ok_or_else(|| "服务端未返回登录凭据".to_string())?;
                let user = p.user.clone().unwrap_or_default();
                let net = Api::network(&base).ok();
                let health = Api::health(&base).ok();
                let info = self.finish_login(&base, token, user, net, health.map(|h| h.version).unwrap_or_default());
                Ok(json!({ "status": "approved", "login": info }))
            }
            other => Ok(json!({
                "status": other,
                "expiresIn": p.expires_in,
                "approver": p.approver,
                "device": p.device,
                "kind": p.kind,
            })),
        }
    }

    pub fn qr_cancel(&self, code: &str) {
        let base = {
            let mut g = self.inner.lock().unwrap();
            let b = g.qr.as_ref().map(|q| q.base.clone()).unwrap_or_else(|| g.base.clone());
            if g.qr.as_ref().map(|q| q.code == code).unwrap_or(false) {
                g.qr = None;
            }
            b
        };
        if !base.is_empty() && !code.is_empty() {
            Api::qr_revoke(&base, code);
        }
    }

    pub fn logout(&self) {
        let api = {
            let g = self.inner.lock().unwrap();
            g.api.clone()
        };
        if !api.base.is_empty() {
            let _ = api.logout();
        }
        {
            let mut g = self.inner.lock().unwrap();
            g.session.token = None;
            g.session.host = String::new();
            g.session.current_url = String::new();
            g.session.username = String::new();
            g.api = Api::with_base("", None);
            g.base = String::new();
            g.user = None;
            g.logged_in = false;
            g.play_gen += 1;
            g.queue.clear();
            g.queue_idx = 0;
            g.queue_ver += 1;
            g.playing_track = None;
            g.loading = false;
            g.error = None;
            g.candidates.clear();
            g.fav_ids.clear();
            g.lyric_track.clear();
            g.lyrics.clear();
            g.lyric_none = false;
            g.qr = None;
        }
        session::clear_session();
        self.audio.stop();
        self.emit_player();
    }

    // ---------------------------------------------------------------- 曲库

    pub fn load_library(&self) -> Result<Value, String> {
        let api = {
            let g = self.inner.lock().unwrap();
            g.api.clone()
        };
        let user = api.get::<MeData>("/api/v1/me").ok().map(|m| m.user);
        let tracks = fetch_all_tracks(&api).map_err(|e| e.msg)?;
        let albums = fetch_all_albums(&api).map_err(|e| e.msg)?;
        let artists = api.get::<Vec<Artist>>("/api/v1/artists").map_err(|e| e.msg)?;
        let favorites = fetch_all_favorites(&api).map_err(|e| e.msg)?;
        let history = api.get::<ListPage<Track>>("/api/v1/history?limit=100").map(|p| p.list).map_err(|e| e.msg)?;
        let recommend = api.get::<ListPage<Track>>("/api/v1/recommend?limit=30").map(|p| p.list).map_err(|e| e.msg)?;
        let playlists = api.get::<ListPage<Playlist>>("/api/v1/playlists").map(|p| p.list).map_err(|e| e.msg)?;
        {
            let mut g = self.inner.lock().unwrap();
            if let Some(ref u) = user {
                g.user = Some(u.clone());
                g.logged_in = true;
            }
            g.fav_ids = favorites.iter().map(|t| t.id.clone()).collect();
        }
        Ok(json!({
            "user": user, "tracks": tracks, "albums": albums, "artists": artists,
            "favorites": favorites, "history": history, "recommend": recommend, "playlists": playlists,
        }))
    }

    pub fn playlists(&self) -> Result<Vec<Playlist>, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<ListPage<Playlist>>("/api/v1/playlists").map(|p| p.list).map_err(|e| e.msg)
    }

    pub fn search(&self, q: &str) -> Result<SearchResult, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<SearchResult>(&format!("/api/v1/search?q={}&limit=50", urlencode(q.trim()))).map_err(|e| e.msg)
    }

    pub fn album_detail(&self, id: &str) -> Result<AlbumDetail, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<AlbumDetail>(&format!("/api/v1/albums/{id}")).map_err(|e| e.msg)
    }

    pub fn artist_tracks(&self, id: &str) -> Result<Vec<Track>, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        fetch_artist_tracks(&api, id).map_err(|e| e.msg)
    }

    pub fn playlist_detail(&self, id: &str) -> Result<PlaylistDetail, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<PlaylistDetail>(&format!("/api/v1/playlists/{id}")).map_err(|e| e.msg)
    }

    pub fn toggle_favorite(&self, track_id: &str) -> Result<bool, String> {
        let (api, on) = {
            let g = self.inner.lock().unwrap();
            (g.api.clone(), !g.fav_ids.contains(track_id))
        };
        let res = if on {
            api.post::<Value>(&format!("/api/v1/favorites/{track_id}"), json!({})).map(|_| ())
        } else {
            api.delete::<Value>(&format!("/api/v1/favorites/{track_id}")).map(|_| ())
        };
        res.map_err(|e| e.msg)?;
        let mut g = self.inner.lock().unwrap();
        if on {
            g.fav_ids.insert(track_id.to_string());
        } else {
            g.fav_ids.remove(track_id);
        }
        Ok(on)
    }

    pub fn playlist_create(&self, name: &str, desc: &str) -> Result<Playlist, String> {
        let name = name.trim();
        if name.is_empty() {
            return Err("歌单名称不能为空".into());
        }
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post::<Playlist>("/api/v1/playlists", json!({ "name": name, "description": desc.trim() })).map_err(|e| e.msg)
    }

    pub fn playlist_add(&self, playlist_id: &str, track_id: &str) -> Result<(), String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post::<Value>(&format!("/api/v1/playlists/{playlist_id}/tracks"), json!({ "trackId": track_id }))
            .map(|_| ())
            .map_err(|e| e.msg)
    }

    pub fn playlist_delete(&self, id: &str) -> Result<(), String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.delete::<Value>(&format!("/api/v1/playlists/{id}")).map(|_| ()).map_err(|e| e.msg)
    }

    pub fn playlist_remove_track(&self, playlist_id: &str, track_id: &str) -> Result<(), String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.delete::<Value>(&format!("/api/v1/playlists/{playlist_id}/tracks/{track_id}")).map(|_| ()).map_err(|e| e.msg)
    }

    // ---------------------------------------------------------------- 播放调度

    pub fn start_current(self: &Arc<Self>) {
        let gen = {
            let mut g = self.inner.lock().unwrap();
            let Some(track) = g.queue.get(g.queue_idx).cloned() else { return };
            g.play_gen += 1;
            let gen = g.play_gen;
            g.playing_track = Some(track.clone());
            g.loading = true;
            g.error = None;
            let mut cands: Vec<PlayCandidate> = Vec::new();
            let direct = direct_playable(&track);
            if direct {
                let ext = direct_ext(&track);
                cands.push(PlayCandidate {
                    path: format!("/api/v1/stream/{}", track.id),
                    key: format!("{}-direct-{}", track.id, ext),
                    ext,
                });
            } else {
                // 高风险格式（ALAC / AAC / APE / DSD / opus…）先尝试服务端无损转 FLAC，再降级 MP3 320 / 128
                cands.push(PlayCandidate {
                    path: format!("/api/v1/transcode/{}?codec=flac", track.id),
                    key: format!("{}-tflac", track.id),
                    ext: "flac".into(),
                });
            }
            cands.push(PlayCandidate {
                path: format!("/api/v1/transcode/{}?codec=mp3&bitrate=320", track.id),
                key: format!("{}-tmp3-320", track.id),
                ext: "mp3".into(),
            });
            cands.push(PlayCandidate {
                path: format!("/api/v1/transcode/{}?codec=mp3&bitrate=128", track.id),
                key: format!("{}-tmp3-128", track.id),
                ext: "mp3".into(),
            });
            g.candidates = cands;
            gen
        };
        // 记录播放历史（失败无感）
        let api = { self.inner.lock().unwrap().api.clone() };
        if let Some(t) = self.inner.lock().unwrap().playing_track.clone() {
            let tid = t.id.clone();
            thread::spawn(move || {
                let _ = api.post::<Value>(&format!("/api/v1/history/{tid}"), json!({}));
            });
        }
        self.spawn_candidate(gen, 0);
        self.emit_player();
    }

    fn spawn_candidate(self: &Arc<Self>, gen: u64, cand: usize) {
        let info = {
            let g = self.inner.lock().unwrap();
            match (g.candidates.get(cand).cloned(), g.playing_track.clone()) {
                (Some(c), Some(t)) => (c, g.api.clone(), t.id.clone(), t.duration_ms),
                _ => return,
            }
        };
        let (c, api, track_id, dur) = info;
        let dest = session::audio_cache_dir().join(format!("{}.{}", c.key, c.ext));
        let ctx = self.clone();
        thread::spawn(move || {
            let res = if dest.metadata().map(|m| m.len() > 4096).unwrap_or(false) {
                Ok(())
            } else {
                api.download_to(&c.path, &dest).map(|_| ()).map_err(|e| e.msg)
            };
            ctx.finish_audio(gen, track_id, cand, dest, dur, res);
        });
    }

    fn finish_audio(self: &Arc<Self>, gen: u64, _track_id: String, cand: usize, dest: PathBuf, dur: i64, res: Result<(), String>) {
        {
            let g = self.inner.lock().unwrap();
            if gen != g.play_gen {
                return;
            }
        }
        let res = match res {
            Ok(()) => {
                let audio = self.audio.clone();
                audio.play_file(dest, dur)
            }
            Err(e) => Err(e),
        };
        if res.is_ok() {
            let seek_to = {
                let mut g = self.inner.lock().unwrap();
                if gen == g.play_gen {
                    g.loading = false;
                    g.error = None;
                    std::mem::take(&mut g.pending_seek_ms)
                } else {
                    0
                }
            };
            if seek_to > 0 {
                let _ = self.audio.seek(seek_to);
            }
            self.emit_player();
            return;
        }
        let e = res.err().unwrap_or_default();
        let next = {
            let mut g = self.inner.lock().unwrap();
            if gen != g.play_gen {
                return;
            }
            if cand + 1 < g.candidates.len() {
                Some(cand + 1)
            } else {
                g.loading = false;
                g.error = Some(e);
                None
            }
        };
        match next {
            Some(n) => self.spawn_candidate(gen, n),
            None => self.emit_player(),
        }
    }

    pub fn play_list(self: &Arc<Self>, list: Vec<Track>, start: usize) {
        if list.is_empty() {
            return;
        }
        {
            let mut g = self.inner.lock().unwrap();
            g.queue = list;
            g.queue_idx = start.min(g.queue.len().saturating_sub(1));
            g.queue_ver += 1;
            g.pending_seek_ms = 0;
        }
        self.start_current();
    }

    /// 设置队列并从指定曲目起播，加载完成后跳到 `pos_ms`（取消流转后把本机播放接回来）
    pub fn play_list_from(self: &Arc<Self>, list: Vec<Track>, start: usize, pos_ms: i64) {
        if list.is_empty() {
            return;
        }
        {
            let mut g = self.inner.lock().unwrap();
            g.queue = list;
            g.queue_idx = start.min(g.queue.len().saturating_sub(1));
            g.queue_ver += 1;
            g.pending_seek_ms = pos_ms.max(0);
        }
        self.start_current();
    }

    pub fn play_shuffled(self: &Arc<Self>, mut list: Vec<Track>) {
        if list.is_empty() {
            return;
        }
        // xorshift 洗牌（避免引入 rand 依赖）
        let mut seed = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos() as u64).unwrap_or(0x9E3779B97F4A7C15) | 1;
        let n = list.len();
        for i in (1..n).rev() {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            let j = (seed % (i as u64 + 1)) as usize;
            list.swap(i, j);
        }
        self.play_list(list, 0);
    }

    pub fn player_toggle(self: &Arc<Self>) {
        {
            let g = self.inner.lock().unwrap();
            if g.loading {
                return;
            }
        }
        if self.audio.toggle().is_some() {
            self.emit_player();
            return;
        }
        let can = {
            let g = self.inner.lock().unwrap();
            g.playing_track.is_some() && !g.queue.is_empty()
        };
        if can {
            self.start_current();
        }
    }

    pub fn player_next(self: &Arc<Self>) {
        let mut reload = false;
        {
            let mut g = self.inner.lock().unwrap();
            if g.queue.is_empty() {
                return;
            }
            if g.queue_idx + 1 < g.queue.len() {
                g.queue_idx += 1;
                reload = true;
            } else {
                g.play_gen += 1;
                g.loading = false;
                g.error = None;
            }
        }
        if reload {
            self.start_current();
        } else {
            self.audio.stop();
            self.emit_player();
        }
    }

    pub fn player_prev(self: &Arc<Self>) {
        let st = self.audio.state();
        let can_reload = {
            let g = self.inner.lock().unwrap();
            !g.queue.is_empty()
        };
        if !can_reload {
            return;
        }
        let ended = !st.loaded || st.ended;
        if !ended && st.pos_ms > 3000 {
            let _ = self.audio.seek(0);
            self.emit_player();
            return;
        }
        let mut reload = false;
        {
            let mut g = self.inner.lock().unwrap();
            if g.queue_idx > 0 {
                g.queue_idx -= 1;
                reload = true;
            } else if ended {
                reload = true;
            }
        }
        if reload {
            self.start_current();
        } else {
            let _ = self.audio.seek(0);
            self.emit_player();
        }
    }

    pub fn player_jump(self: &Arc<Self>, idx: usize) {
        let ok = {
            let mut g = self.inner.lock().unwrap();
            if idx < g.queue.len() {
                g.queue_idx = idx;
                true
            } else {
                false
            }
        };
        if ok {
            self.start_current();
        }
    }

    /// 拖动重排播放队列：保持「当前正在播放的那一首」不变
    pub fn queue_reorder(self: &Arc<Self>, from: usize, to: usize) {
        let changed = {
            let mut g = self.inner.lock().unwrap();
            let len = g.queue.len();
            if from >= len || to >= len || from == to {
                false
            } else {
                let t = g.queue.remove(from);
                g.queue.insert(to, t);
                if g.queue_idx == from {
                    g.queue_idx = to;
                } else if from < g.queue_idx && to >= g.queue_idx {
                    g.queue_idx -= 1;
                } else if from > g.queue_idx && to <= g.queue_idx {
                    g.queue_idx += 1;
                }
                g.queue_ver += 1;
                true
            }
        };
        if changed {
            self.emit_player();
        }
    }

    pub fn player_seek(&self, ms: i64) -> Result<(), String> {
        self.audio.seek(ms).map_err(|e| format!("无法定位到该位置：{e}"))
    }

    pub fn player_volume(&self, v: f32) {
        let v = v.clamp(0.0, 1.0);
        {
            let mut g = self.inner.lock().unwrap();
            g.session.volume = v;
            session::save_session(&g.session);
        }
        self.audio.set_volume(v);
    }

    pub fn player_state(&self) -> Value {
        let st = self.audio.state();
        let g = self.inner.lock().unwrap();
        let dur = g.playing_track.as_ref().map(|t| t.duration_ms).unwrap_or(0);
        let pos = if st.loaded { st.pos_ms.min(if dur > 0 { dur } else { st.pos_ms }) } else { 0 };
        json!({
            "loggedIn": g.logged_in,
            "user": g.user,
            "serverName": g.session.server_name,
            "serverVersion": g.server_version,
            "base": g.base,
            "track": g.playing_track,
            "playing": st.loaded && !st.paused && !st.ended,
            "loading": g.loading,
            "error": g.error,
            "pos": pos,
            "dur": dur,
            "volume": g.session.volume,
            "queueIdx": g.queue_idx,
            "queueLen": g.queue.len(),
            "queueVer": g.queue_ver,
            "favIds": g.fav_ids.iter().cloned().collect::<Vec<_>>(),
        })
    }

    pub fn queue_get(&self) -> Vec<Track> {
        self.inner.lock().unwrap().queue.clone()
    }

    // ---------------------------------------------------------------- 歌词 / 封面

    pub fn lyric_get(&self, track_id: &str) -> Value {
        {
            let g = self.inner.lock().unwrap();
            if g.lyric_track == track_id {
                return json!({ "lines": g.lyrics, "none": g.lyric_none });
            }
        }
        let api = { self.inner.lock().unwrap().api.clone() };
        let content = api
            .get::<LyricData>(&format!("/api/v1/lyrics/{track_id}"))
            .ok()
            .map(|d| d.content)
            .filter(|c| !c.trim().is_empty());
        let mut lines = content.as_deref().map(parse_lrc).unwrap_or_default();
        if lines.is_empty() {
            // 服务端没有歌词：从公共歌词库（lrclib.net）按歌名/歌手/专辑/时长匹配
            let track = {
                let g = self.inner.lock().unwrap();
                g.queue
                    .iter()
                    .find(|t| t.id == track_id)
                    .cloned()
                    .or_else(|| g.playing_track.clone().filter(|t| t.id == track_id))
            };
            if let Some(t) = track {
                lines = fetch_public_lyrics(&t);
            }
        }
        let none = lines.is_empty();
        let mut g = self.inner.lock().unwrap();
        g.lyric_track = track_id.to_string();
        g.lyrics = lines.clone();
        g.lyric_none = none;
        json!({ "lines": lines, "none": none, "current": if none { -1 } else { current_line(&lines, 0) as i64 } })
    }

    pub fn cover_get(&self, uri: &str) -> Result<String, String> {
        if uri.is_empty() {
            return Err("empty".into());
        }
        {
            let g = self.inner.lock().unwrap();
            if let Some(d) = g.covers.get(uri) {
                return Ok(d.clone());
            }
            if g.cover_failed.contains(uri) {
                return Err("failed".into());
            }
        }
        let api = { self.inner.lock().unwrap().api.clone() };
        match api.get_bytes(uri) {
            Ok(bytes) => {
                let mime = if bytes.starts_with(&[0x89, b'P', b'N', b'G']) {
                    "image/png"
                } else if bytes.starts_with(&[0xFF, 0xD8]) {
                    "image/jpeg"
                } else if bytes.starts_with(b"RIFF") {
                    "image/webp"
                } else if bytes.starts_with(b"GIF8") {
                    "image/gif"
                } else {
                    "image/jpeg"
                };
                let url = format!("data:{mime};base64,{}", base64::engine::general_purpose::STANDARD.encode(&bytes));
                let mut g = self.inner.lock().unwrap();
                g.covers.insert(uri.to_string(), url.clone());
                Ok(url)
            }
            Err(_) => {
                let mut g = self.inner.lock().unwrap();
                g.cover_failed.insert(uri.to_string());
                Err("failed".into())
            }
        }
    }

    // ---------------------------------------------------------------- 账号 / 更新

    pub fn change_password(&self, old: &str, new: &str) -> Result<i64, String> {
        if old.is_empty() {
            return Err("请填写当前密码".into());
        }
        if new.chars().count() < 6 {
            return Err("新密码至少 6 位".into());
        }
        if old == new {
            return Err("新密码不能与当前密码相同".into());
        }
        let api = { self.inner.lock().unwrap().api.clone() };
        api.change_password(old, new).map(|r| r.revoked_sessions).map_err(|e| e.msg)
    }

    /// 检查更新：先问服务端 `/api/v1/client/version`，服务端没有 windows 条目时回退 GitHub Release 的 versions.json；
    /// 只有远端版本高于当前版本才标记 available=true。
    pub fn check_update(&self) -> Result<Value, String> {
        let (base, session_host) = {
            let g = self.inner.lock().unwrap();
            (g.base.clone(), g.session.host.clone())
        };
        let b = if base.is_empty() { normalize_host(&session_host) } else { base };
        let cur = env!("CARGO_PKG_VERSION");
        let mut best: Option<(String, String, String, String)> = None; // (version, url, notes, sha256)

        // 1) 服务端优先：`/api/v1/client/version`（1.0.0 起服务端在 clients.json 缺失时会自动从 GitHub versions.json 推导，带 sha256）
        if !b.is_empty() {
            if let Ok(info) = Api::client_version(&b, "windows", "release") {
                if info.available && !info.version.trim().is_empty() && !info.url.trim().is_empty() {
                    best = Some((
                        info.version.trim().to_string(),
                        info.url.trim().to_string(),
                        info.notes.clone(),
                        info.sha256.trim().to_ascii_lowercase(),
                    ));
                }
            }
        }
        // 2) 服务端没有可用条目（旧服务端 / 网络失败 / 未连接）时才回退 GitHub Release 的 versions.json
        if best.is_none() {
            if let Some(w) = fetch_github_versions() {
                if let Some(win) = w.get("windows") {
                    let ver = win.get("versionName").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
                    let asset = win.get("asset").and_then(|v| v.as_str()).unwrap_or("").trim();
                    let notes = win.get("notes").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    let sha = win.get("sha256").and_then(|v| v.as_str()).unwrap_or("").trim().to_ascii_lowercase();
                    if !ver.is_empty() && !asset.is_empty() {
                        // 与服务端 / Android 一致：versions.json 显式给了 url 就用它，否则用 releases/latest/download/<asset>
                        let url = win.get("url").and_then(|v| v.as_str()).map(str::trim).filter(|s| !s.is_empty())
                            .map(str::to_string)
                            .unwrap_or_else(|| format!("https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/{asset}"));
                        best = Some((ver, url, notes, sha));
                    }
                }
            }
        }
        let (version, url, notes, sha256) = best.unwrap_or_default();
        let available = !version.is_empty() && semver_cmp(&version, cur) > 0;
        Ok(json!({
            "platform": "windows", "channel": "release", "available": available,
            "version": version, "url": if available { url } else { String::new() },
            "notes": notes, "sha256": sha256, "current": cur, "latest": version,
            "mandatory": false,
        }))
    }

    /// 下载更新 MSI 到临时目录（流式写入并 emit `update_progress`），校验大小与 SHA-256
    pub fn update_download(&self, app: &AppHandle, url: &str, version: &str, sha256: &str) -> Result<String, String> {
        if !(url.starts_with("https://") || url.starts_with("http://")) {
            return Err("更新地址无效".into());
        }
        let safe_ver: String = version.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '.' || *c == '-').collect();
        let dest = std::env::temp_dir().join(format!("QingNingMusic-Windows-{}-update.msi", if safe_ver.is_empty() { "new" } else { &safe_ver }));
        let client = reqwest::blocking::Client::builder()
            .connect_timeout(std::time::Duration::from_secs(10))
            .timeout(std::time::Duration::from_secs(600))
            .user_agent(format!("QingNingMusic-Windows/{}", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|e| e.to_string())?;
        let mut resp = client.get(url).send().map_err(|e| format!("下载失败：{e}"))?;
        let status = resp.status();
        if !status.is_success() {
            return Err(format!("下载失败（HTTP {}）", status.as_u16()));
        }
        use std::io::{Read, Write};
        use sha2::Digest;
        let total = resp.content_length().unwrap_or(0);
        let mut file = std::fs::File::create(&dest).map_err(|e| format!("无法写入更新文件：{e}"))?;
        let mut hasher = sha2::Sha256::new();
        let mut done: u64 = 0;
        let mut buf = [0u8; 64 * 1024];
        loop {
            let n = resp.read(&mut buf).map_err(|e| format!("下载中断：{e}"))?;
            if n == 0 {
                break;
            }
            file.write_all(&buf[..n]).map_err(|e| format!("写入更新文件失败：{e}"))?;
            hasher.update(&buf[..n]);
            done += n as u64;
            let _ = app.emit("update_progress", json!({ "done": done, "total": total }));
        }
        drop(file);
        if done < 1024 {
            let _ = std::fs::remove_file(&dest);
            return Err("下载的更新包不完整".into());
        }
        let expect = sha256.trim().to_ascii_lowercase();
        if !expect.is_empty() {
            let got = hasher.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>();
            if got != expect {
                let _ = std::fs::remove_file(&dest);
                return Err("更新包校验失败（SHA-256 不一致）".into());
            }
        }
        Ok(dest.to_string_lossy().to_string())
    }

    /// 启动 MSI 安装（被动模式：显示进度条，无需交互）并退出当前进程
    pub fn update_install(app: &AppHandle, path: &str) -> Result<(), String> {
        let p = std::path::Path::new(path);
        if !p.is_file() || !path.to_ascii_lowercase().ends_with(".msi") {
            return Err("更新包不存在".into());
        }
        use std::os::windows::process::CommandExt;
        std::process::Command::new("msiexec")
            .args(["/i", path, "/passive", "/norestart", "AUTOLAUNCHAPP=1"])
            .creation_flags(0x0000_0008) // DETACHED_PROCESS：安装器独立于当前进程
            .spawn()
            .map_err(|e| format!("无法启动安装程序：{e}"))?;
        let handle = app.clone();
        thread::spawn(move || {
            thread::sleep(std::time::Duration::from_millis(900));
            handle.exit(0);
        });
        Ok(())
    }

    // ---------------------------------------------------------------- 流转到小爱音箱

    pub fn cast_status(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<Value>("/api/v1/cast/status").map_err(|e| e.msg)
    }

    pub fn cast_devices(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<Value>("/api/v1/cast/devices").map_err(|e| e.msg)
    }

    pub fn cast_select_device(&self, device_id: &str) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post::<Value>("/api/v1/cast/device", json!({ "deviceId": device_id })).map_err(|e| e.msg)
    }

    /// 把曲目推送到小爱音箱；成功后暂停本机播放，避免两边同时出声
    pub fn cast_play(&self, track_id: &str) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        let r = api
            .post_long::<Value>("/api/v1/cast/play", json!({ "trackId": track_id }))
            .map_err(|e| e.msg)?;
        self.audio.pause();
        Ok(r)
    }

    pub fn cast_stop(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post::<Value>("/api/v1/cast/stop", json!({})).map_err(|e| e.msg)
    }

    /// 实时探测小爱音箱状态（流转模式下约每秒调用一次，同时续占用心跳）
    pub fn cast_live(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.get::<Value>("/api/v1/cast/live").map_err(|e| e.msg)
    }

    /// 暂停小爱音箱（服务端可能探测重试，耗时 1~2 秒）
    pub fn cast_pause(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post_long::<Value>("/api/v1/cast/pause", json!({})).map_err(|e| e.msg)
    }

    /// 继续播放小爱音箱（服务端按暂停位置续播或重推续播片段）
    pub fn cast_resume(&self) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        api.post_long::<Value>("/api/v1/cast/resume", json!({})).map_err(|e| e.msg)
    }

    /// 调节小爱音箱音量（0~100）
    pub fn cast_volume(&self, volume: i64) -> Result<Value, String> {
        let api = { self.inner.lock().unwrap().api.clone() };
        let v = volume.clamp(0, 100);
        api.post_long::<Value>("/api/v1/cast/volume", json!({ "volume": v })).map_err(|e| e.msg)
    }

    pub fn discover(&self) -> Vec<EndpointInfo> {
        match Api::udp_discover() {
            Some((url, name)) => vec![EndpointInfo { id: "lan".into(), kind: "lan".into(), url, label: name }],
            None => Vec::new(),
        }
    }
}

/// 供前端展示的调色板（与 Web 端一致的哈希，0..8）
pub fn _palette_hash(s: &str) -> i32 {
    let mut h: u32 = 0;
    for b in s.bytes() {
        h = h.wrapping_mul(31).wrapping_add(b as u32);
    }
    (h % 8) as i32
}

// ---------------------------------------------------------------- 更新检查辅助

/// 比较 x.y.z 版本号：a>b 返回 1，相等 0，小于 -1
fn semver_cmp(a: &str, b: &str) -> i32 {
    fn parts(s: &str) -> Vec<i64> {
        s.trim().trim_start_matches('v').split(|c: char| c == '.' || c == '-' || c == '+')
            .map(|p| p.parse::<i64>().unwrap_or(0)).collect()
    }
    let (pa, pb) = (parts(a), parts(b));
    for i in 0..pa.len().max(pb.len()) {
        let x = *pa.get(i).unwrap_or(&0);
        let y = *pb.get(i).unwrap_or(&0);
        if x != y { return if x > y { 1 } else { -1 }; }
    }
    0
}

/// 拉取 GitHub Release 的 versions.json（带 gh-proxy 镜像兜底）
fn fetch_github_versions() -> Option<Value> {
    let urls = [
        "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/versions.json",
        "https://gh-proxy.com/https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/versions.json",
    ];
    let c = reqwest::blocking::Client::builder()
        .connect_timeout(std::time::Duration::from_secs(6))
        .timeout(std::time::Duration::from_secs(12))
        .user_agent(format!("QingNingMusic-Windows/{}", env!("CARGO_PKG_VERSION")))
        .build()
        .ok()?;
    for u in urls {
        if let Ok(r) = c.get(u).send() {
            if r.status().is_success() {
                if let Ok(v) = r.json::<Value>() {
                    return Some(v);
                }
            }
        }
    }
    None
}

#[cfg(test)]
mod paging_tests {
    use super::*;

    #[derive(Clone, Debug)]
    struct Item {
        id: String,
    }

    #[test]
    fn fetch_all_pages_has_no_sixty_page_cap() {
        let mut calls = 0;
        let out = fetch_all_pages::<Item, _, _>(
            2,
            |page| {
                calls += 1;
                assert!(page <= 65);
                Ok((
                    vec![Item { id: format!("t{}", page * 2 - 1) }, Item { id: format!("t{}", page * 2) }],
                    130,
                ))
            },
            |item: &Item| item.id.clone(),
        )
        .expect("超过 60 页也应完整拉取");
        assert_eq!(out.len(), 130);
        assert_eq!(calls, 65);
    }

    #[test]
    fn fetch_all_pages_propagates_page_error() {
        let err = fetch_all_pages::<Item, _, _>(
            2,
            |page| {
                if page == 1 {
                    Ok((vec![Item { id: "t1".into() }, Item { id: "t2".into() }], 4))
                } else {
                    Err(ApiErr::new("网络中断"))
                }
            },
            |item: &Item| item.id.clone(),
        )
        .expect_err("后续页失败必须返回错误");
        assert!(err.msg.contains("网络中断"));
    }

    #[test]
    fn fetch_all_pages_rejects_repeated_page() {
        let err = fetch_all_pages::<Item, _, _>(
            2,
            |_| Ok((vec![Item { id: "t1".into() }, Item { id: "t2".into() }], 4)),
            |item: &Item| item.id.clone(),
        )
        .expect_err("重复页应返回错误而不是静默截断");
        assert!(err.msg.contains("分页未前进"));
    }
}
