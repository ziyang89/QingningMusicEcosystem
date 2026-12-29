//! 小爱音箱流转：直连小米账号 / Mina UBus 协议控制小爱音箱播放青柠曲库里的歌。
//!
//! 协议参考：小爱点歌台（ziyang89/xiaoai-jukebox v2.3.14，CC BY-SA 4.0）的 MinaEngine 实现（Mina UBus 通道，
//! 与 madrays/trackferry 同一套协议）。青柠这边用 Rust 重写了一份精简版，职责：
//!   · 小米账号登录（account.xiaomi.com，三步密码登录 + 图形验证码 + 短信/邮箱二次验证）、会话持久化与 passToken 续期
//!   · 设备发现（admin/v2/device_list）与选择、UBus 远程控制（player_play_url / player_play_music / get_play_status /
//!     play_operation / set_volume）
//!   · 流转媒体：给音箱签发一次性短效拉流地址（/api/v1/cast/audio/<token>）；mp3 / flac / m4a(AAC) 直通，
//!     ALAC / APE / WAV 等无损转 FLAC、其它转 MP3 192k 并缓存在 data_dir/cast_cache
//!   · 记录最近一次流转（LastCast）与设备状态（CastStatusInfo），供 Web 弹层显示
//!
//! 所有对外函数都经由 `st.xiaomi`（tokio Mutex）串行化，和点歌台单线程语义一致。

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::Duration;

use base64::Engine as _;
use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use crate::models::now_secs;
use crate::state::AppState;

// ---------------------------------------------------------------- 常量

const DEFAULT_ACCOUNT_BASE: &str = "https://account.xiaomi.com";
const DEFAULT_API_BASE: &str = "https://api2.mina.mi.com";
const SID: &str = "micoapi";
/// 扫码登录用的 sid：小米账号的登录二维码要用 mijia（米家）才会被米家 App 扫得动，
/// 拿到的 passToken 再换 micoapi 的 serviceToken（见 trackferry internal/xiaomi/client.go）
const QR_SID: &str = "mijia";
/// 扫码登录轮询单次最长等待（秒）：到点没动静就当「还没扫」返回，前端会立刻再发一次
const QR_POLL_WAIT_SECS: u64 = 15;
/// 二维码有效期缺省/上下限（秒）
const QR_TTL_DEFAULT: i64 = 120;
const QR_TTL_MIN: i64 = 30;
const QR_TTL_MAX: i64 = 900;
const SDK_VERSION: &str = "3.8.6";
/// 推流时占用的 audio_id（TrackFerry 同款哨兵值，用于识别「音箱在播我们的流」）
const OUR_AUDIO_ID: &str = "1732418460076477549";
/// 需要走 player_play_music（Music API）的触屏型号；其余用 player_play_url
const MUSIC_API_MODELS: &[&str] = &[
    "X08C", "X08E", "X8S", "X8F", "X4B", "LX05", "OH11", "OH2", "OH2P", "OH1P", "OH1M", "OH8", "OH27", "X6A",
    "LX04", "L05B", "L05C", "LX06", "L06A", "X08A", "X10A", "L15A", "L16A", "L17A",
];
/// serviceToken 有效期 12h，到期前 2h 主动续
const TOKEN_LIFETIME_MS: i64 = 12 * 3600 * 1000;
const TOKEN_REFRESH_MARGIN_MS: i64 = 2 * 3600 * 1000;
/// 音箱能直接拉的格式（mp3 恒直通；m4a 里是 aac 也直通；其余一律转码）
const DIRECT_FORMATS: &[&str] = &["mp3", "flac"];
const LOSSLESS_CODECS: &[&str] = &["alac", "flac", "wav", "aiff", "aif", "ape", "wv", "dsf", "dff", "pcm"];
/// 流转拉流令牌有效期（秒）
const CAST_TOKEN_TTL: i64 = 12 * 3600;
/// 转码缓存上限（字节 / 文件数），超出后按修改时间从旧到新删
const CAST_CACHE_MAX_BYTES: u64 = 1536 * 1024 * 1024;
const CAST_CACHE_MAX_FILES: usize = 400;
/// 转码 MP3 码率
const CAST_MP3_BITRATE: &str = "192k";

fn account_base() -> String {
    std::env::var("QN_XIAOMI_ACCOUNT_BASE").ok().filter(|s| !s.trim().is_empty()).unwrap_or_else(|| DEFAULT_ACCOUNT_BASE.to_string())
}
fn api_base() -> String {
    std::env::var("QN_XIAOMI_API_BASE").ok().filter(|s| !s.trim().is_empty()).unwrap_or_else(|| DEFAULT_API_BASE.to_string())
}

fn now_ms() -> i64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

// ---------------------------------------------------------------- 小工具（纯函数，带单测）

fn strip_xiaomi_prefix(text: &str) -> &str {
    text.trim_start_matches("&&&START&&&").trim()
}

/// nonce 是超过 2^53 的大整数，不能按 JSON 数字解析（会丢精度），用正则从原文提取
fn extract_big_nonce(text: &str) -> Option<String> {
    static RE: OnceLock<Regex> = OnceLock::new();
    let re = RE.get_or_init(|| Regex::new(r#""nonce"\s*:\s*(\d+)"#).unwrap());
    re.captures(text).map(|c| c[1].to_string())
}

fn md5_upper_hex(s: &str) -> String {
    use md5::Digest as _;
    let mut h = md5::Md5::new();
    h.update(s.as_bytes());
    hex::encode_upper(h.finalize())
}

fn client_sign(nonce: &str, ssecurity: &str) -> String {
    use sha1::Digest as _;
    let mut h = sha1::Sha1::new();
    h.update(format!("nonce={nonce}&{ssecurity}").as_bytes());
    base64::engine::general_purpose::STANDARD.encode(h.finalize())
}

/// application/x-www-form-urlencoded 用的百分号编码（保留 RFC 3986 unreserved）
fn percent_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 8);
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => out.push(b as char),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

fn join_url(base: &str, loc: &str) -> String {
    reqwest::Url::parse(base).ok().and_then(|b| b.join(loc).ok()).map(|u| u.to_string()).unwrap_or_else(|| loc.to_string())
}

/// 解析一行 Set-Cookie，返回 (name, value)
fn parse_set_cookie(line: &str) -> Option<(String, String)> {
    let (k, rest) = line.split_once('=')?;
    let name = k.trim();
    if name.is_empty() {
        return None;
    }
    let val = rest.split(';').next().unwrap_or("").trim();
    if val.is_empty() {
        return None;
    }
    Some((name.to_string(), val.to_string()))
}

fn collect_cookies(headers: &reqwest::header::HeaderMap, jar: &mut HashMap<String, String>) {
    for v in headers.get_all(reqwest::header::SET_COOKIE).iter() {
        if let Ok(line) = v.to_str() {
            if let Some((k, val)) = parse_set_cookie(line) {
                jar.insert(k, val);
            }
        }
    }
}

fn cookie_header(jar: &HashMap<String, String>) -> String {
    jar.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ")
}

fn request_id() -> String {
    const ALPHABET: &[u8] = b"abcdefghijklmnopqrstuvwxyz0123456789";
    let b = uuid::Uuid::new_v4();
    let mut s = String::from("app_ios_");
    for x in b.as_bytes() {
        s.push(ALPHABET[(*x as usize) % ALPHABET.len()] as char);
    }
    s
}

fn new_cast_token() -> String {
    // 纯十六进制 ASCII 令牌：部分音箱 HTTP 栈对百分号编码不可靠，URL 必须保持纯 ASCII
    format!("{}{}", uuid::Uuid::new_v4().simple(), uuid::Uuid::new_v4().simple())
}

fn mask_account(u: &str) -> String {
    let t = u.trim();
    let n = t.chars().count();
    if n == 0 {
        return String::new();
    }
    if n <= 4 {
        return format!("{}***", t.chars().take(1).collect::<String>());
    }
    let head: String = t.chars().take(3).collect();
    let tail: String = t.chars().skip(n - 2).collect();
    format!("{head}****{tail}")
}

/// 音箱直通 / 转码规划（参考 xiaoai-jukebox `audio-transcode.planPlayback`）
/// - mp3 恒直通
/// - 在直通列表里（flac 等）且未被设备拒过 → 直通
/// - m4a 且容器内是 aac → 直通（alac 必须转码）
/// - 其它：无损源 → flac，有损源 → mp3
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PlayPlan {
    pub play_ext: String,
    pub transcode: bool,
    pub target: String,
}

pub fn plan_playback(ext: &str, codec: &str, direct: &[&str], rejected_ext: Option<&str>, flac_rejected: bool) -> PlayPlan {
    let e = ext.trim().trim_start_matches('.').to_lowercase();
    let c = {
        let x = codec.trim().to_lowercase();
        if x.is_empty() { e.clone() } else { x }
    };
    let in_direct = direct.iter().any(|d| d.eq_ignore_ascii_case(&e));
    let rejected = rejected_ext.map(|r| r.eq_ignore_ascii_case(&e)).unwrap_or(false);
    if e == "mp3" {
        return PlayPlan { play_ext: "mp3".into(), transcode: false, target: "mp3".into() };
    }
    if in_direct && !rejected {
        return PlayPlan { play_ext: e.clone(), transcode: false, target: e };
    }
    if e == "m4a" && c == "aac" && !rejected {
        return PlayPlan { play_ext: "m4a".into(), transcode: false, target: "m4a".into() };
    }
    let lossless = LOSSLESS_CODECS.contains(&c.as_str()) || LOSSLESS_CODECS.contains(&e.as_str());
    let target = if lossless && !flac_rejected && !rejected { "flac" } else { "mp3" };
    PlayPlan { play_ext: target.into(), transcode: true, target: target.into() }
}

fn content_type_of(play_ext: &str) -> &'static str {
    match play_ext {
        "mp3" => "audio/mpeg",
        "flac" => "audio/flac",
        "m4a" => "audio/mp4",
        "aac" => "audio/aac",
        _ => "application/octet-stream",
    }
}

// ---------------------------------------------------------------- 持久化结构

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct XiaomiConfig {
    #[serde(default)]
    pub username: String,
    /// 小米账号密码（仅保存在服务端 data 目录，不下发浏览器；和小爱点歌台 config.json 同样做法）
    #[serde(default)]
    pub password: String,
    /// 绑定方式："password"（账号密码）或 "qr"（米家扫码，没有密码，只靠 passToken 续期）；旧配置缺省按 password 处理
    #[serde(default)]
    pub login_mode: String,
    /// 登录用的模拟设备 ID（32 位 hex；换一个等于换台设备，可能触发风控）
    #[serde(default)]
    pub device_seed: String,
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub device_name: String,
    #[serde(default)]
    pub device_model: String,
    /// 音箱访问本服务的地址覆盖（如 http://192.168.5.6:58300）；留空自动取请求 Host 或本机局域网 IP
    #[serde(default)]
    pub cast_base: String,
    /// 按设备记忆的健康推流方式（device_id -> "music" | "music_type" | "url"）：
    /// 首次推流自动探测音箱是否进入正式音乐管线（有歌曲详情），学习成功后下次直接走该方式秒推
    #[serde(default)]
    pub play_api_map: HashMap<String, String>,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MinaSession {
    #[serde(default)]
    pub user_id: String,
    #[serde(default)]
    pub pass_token: String,
    #[serde(default)]
    pub service_token: String,
    #[serde(default)]
    pub ssecurity: String,
    /// 毫秒时间戳
    #[serde(default)]
    pub obtained_at: i64,
    #[serde(default)]
    pub account: String,
}

#[derive(Clone, Debug)]
pub struct PendingCaptcha {
    pub jar: HashMap<String, String>,
    pub ick: Option<String>,
    pub expires_at_ms: i64,
}

#[derive(Clone, Debug)]
pub struct PendingVerify {
    pub jar: HashMap<String, String>,
    pub notification_url: String,
    pub expires_at_ms: i64,
    pub account: String,
}

#[derive(Clone, Debug)]
pub struct PendingQr {
    pub id: String,
    /// 小米下发的长轮询地址（lp）
    pub poll_url: String,
    /// 官方二维码 PNG 的 base64（拿到就存下来，页面刷新/重渲染时可原样恢复同一张码）
    pub image: String,
    pub tips: String,
    pub message: String,
    pub expires_at_ms: i64,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CastMedia {
    pub token: String,
    pub track_id: String,
    /// 推给音箱的格式：mp3 / flac / m4a
    pub format: String,
    pub transcode: bool,
    pub content_type: String,
    pub title: String,
    pub artist: String,
    pub duration_ms: i64,
    pub created_at: i64,
    pub expires_at: i64,
    /// 音箱第一次来拉这次流的时刻（毫秒时间戳，0 = 还没来取过）；按 token 记，
    /// 这样推流过程中音箱抢在 `last_cast` 写入之前来取流也不会漏记（见 `mark_fetched`）
    #[serde(default)]
    pub fetched_at: i64,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LastCast {
    pub track_id: String,
    pub title: String,
    pub artist: String,
    pub format: String,
    pub token: String,
    pub url: String,
    pub started_at: i64,
    pub duration_ms: i64,
    /// 暂停时音箱不听话，已把流停掉（恢复要按 paused_ms 带偏移重推）；对前端透明，由 live 归一化显示「已暂停」
    #[serde(default)]
    pub halted: bool,
    /// 假暂停：音箱仍回报「播放中」但位置不再前进（靠位置不动判定出来的暂停）
    #[serde(default)]
    pub soft_paused: bool,
    /// 已暂停 / 已切断时在整首歌里的绝对位置（毫秒）
    #[serde(default)]
    pub paused_ms: i64,
    /// 当前推给音箱的流是从整首歌的第几毫秒开始的（断点续播时 > 0；音箱回报的位置要加上它才是绝对位置）
    #[serde(default)]
    pub offset_ms: i64,
    /// 音箱第一次来拉本次流的时刻（毫秒时间戳；推流 / 重推时清零，`/cast/audio/{token}` 首次请求时写入）
    #[serde(default)]
    pub fetched_at: i64,
}

#[derive(Clone, Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CastStatusInfo {
    /// 0=停止 1=播放中 2=暂停 3=空闲
    pub status: i64,
    pub playing: bool,
    pub volume: i64,
    pub audio_id: String,
    /// 音箱正在播的是我们推的流
    pub is_ours: bool,
    pub position_ms: i64,
    pub duration_ms: i64,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct XiaomiDevice {
    pub device_id: String,
    pub name: String,
    pub alias: String,
    pub model: String,
    pub hardware: String,
    pub miot_did: String,
    pub presence: String,
    pub ip: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum LoginResult {
    Ok,
    Captcha {
        #[serde(skip_serializing_if = "Option::is_none")]
        image: Option<String>,
        message: String,
    },
    Verify {
        message: String,
        /// 小米二次验证页面：真实流程需要用户在浏览器打开它并点「获取验证码」，短信/邮件才会下发
        #[serde(rename = "verifyUrl", skip_serializing_if = "Option::is_none")]
        verify_url: Option<String>,
    },
    /// 已生成米家扫码登录二维码（前端展示 image，随后轮询 /api/v1/cast/qr/poll）
    Qr {
        id: String,
        /// 官方二维码图片（PNG base64，无 data: 前缀）
        image: String,
        /// 过期时间（毫秒时间戳）
        #[serde(rename = "expiresAt")]
        expires_at: i64,
        tips: String,
        message: String,
    },
}

/// 扫码登录长轮询的一次结果
#[derive(Debug, Clone, Serialize)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum QrPoll {
    /// 还没扫，或手机上还没点确认
    Pending {
        #[serde(skip_serializing_if = "Option::is_none")]
        message: Option<String>,
    },
    /// 扫码确认成功，passToken 已换成会话
    Ok,
    Expired {
        message: String,
    },
}

pub struct XiaomiState {
    pub cfg: XiaomiConfig,
    pub session: Option<MinaSession>,
    pub pending_captcha: Option<PendingCaptcha>,
    pub pending_verify: Option<PendingVerify>,
    pub pending_qr: Option<PendingQr>,
    /// 扫码长轮询占用截止时间（毫秒时间戳）：避免两个页面同时打 lp；到点自动失效，即使请求中途被客户端断开也不会卡死
    pub qr_polling_until: i64,
    pub media: HashMap<String, CastMedia>,
    pub last_cast: Option<LastCast>,
    pub last_status: Option<CastStatusInfo>,
    /// 当前占用小爱音箱的用户（同一时间只允许一个用户推送/控制，管理员可强制结束）
    pub cast_owner: Option<CastOwner>,
    /// 服务端托管的流转队列（1.0.11+：由服务端循环自动切歌，手机息屏/杀后台/省电限制均不影响）
    pub queue: Option<CastQueue>,
    /// 托管队列运行时歌曲时钟（不持久化，每次推新曲重置）
    pub queue_clock: QueueClock,
    pub queue_net_fails: u32,
    /// 上次托管自动推流/恢复推流的时间（毫秒时间戳，用于失败退避）
    pub queue_last_action_ms: i64,
    pub data_dir: PathBuf,
}

impl XiaomiState {
    pub fn load(data_dir: &Path) -> Self {
        let cfg: XiaomiConfig = std::fs::read_to_string(data_dir.join("xiaomi.json"))
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        let session: Option<MinaSession> = std::fs::read_to_string(data_dir.join("xiaomi-session.json"))
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok());
        let queue: Option<CastQueue> = std::fs::read_to_string(data_dir.join("cast-queue.json"))
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok());
        Self {
            cfg,
            session,
            pending_captcha: None,
            pending_verify: None,
            pending_qr: None,
            qr_polling_until: 0,
            media: HashMap::new(),
            last_cast: None,
            last_status: None,
            cast_owner: None,
            queue,
            queue_clock: QueueClock::default(),
            queue_net_fails: 0,
            queue_last_action_ms: 0,
            data_dir: data_dir.to_path_buf(),
        }
    }

    fn save_json(&self, file: &str, text: &str) -> Result<(), String> {
        let tmp = self.data_dir.join(format!("{file}.tmp"));
        let dst = self.data_dir.join(file);
        std::fs::write(&tmp, text).map_err(|e| format!("写入 {file} 失败：{e}"))?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600));
        }
        std::fs::rename(&tmp, &dst).map_err(|e| format!("保存 {file} 失败：{e}"))
    }

    fn save_cfg(&self) -> Result<(), String> {
        let text = serde_json::to_string_pretty(&self.cfg).map_err(|e| e.to_string())?;
        self.save_json("xiaomi.json", &text)
    }

    fn save_session(&self) -> Result<(), String> {
        match &self.session {
            Some(s) => {
                let text = serde_json::to_string_pretty(s).map_err(|e| e.to_string())?;
                self.save_json("xiaomi-session.json", &text)
            }
            None => {
                let _ = std::fs::remove_file(self.data_dir.join("xiaomi-session.json"));
                Ok(())
            }
        }
    }

    fn seed(&mut self) -> String {
        if self.cfg.device_seed.trim().is_empty() {
            self.cfg.device_seed = uuid::Uuid::new_v4().simple().to_string();
            let _ = self.save_cfg();
        }
        self.cfg.device_seed.clone()
    }

    pub fn configured(&self) -> bool {
        (!self.cfg.username.trim().is_empty() && !self.cfg.password.is_empty()) || self.cfg.login_mode == "qr"
    }
    pub fn logged_in(&self) -> bool {
        self.session.as_ref().map(|s| !s.service_token.is_empty()).unwrap_or(false)
    }
    /// 设置页/弹层显示用的账号标识：密码登录显示打码账号，扫码登录显示「米家扫码 12****78」
    fn account_label(&self) -> String {
        if self.cfg.login_mode == "qr" {
            self.session.as_ref().map(|s| s.account.clone()).filter(|s| !s.is_empty()).unwrap_or_else(|| "米家扫码用户".into())
        } else {
            mask_account(&self.cfg.username)
        }
    }
    /// 本地判断当前占用者是否仍然有效（不访问小米云端）：占用者心跳新鲜，或还没到「当前曲预计结束 + 宽限」
    fn active_owner(&self) -> Option<CastOwner> {
        let o = self.cast_owner.as_ref()?;
        let lc = self.last_cast.as_ref()?;
        let now = now_ms();
        let hb_fresh = now - o.last_seen_ms <= CAST_HEARTBEAT_MS;
        let before_end = now <= lc.started_at + lc.duration_ms.max(0) + CAST_END_GRACE_MS;
        if hb_fresh || before_end { Some(o.clone()) } else { None }
    }
}

// ---------------------------------------------------------------- HTTP 基础（Xiaomi 专用客户端：手动跟随重定向、手动收 Cookie）

fn http() -> &'static reqwest::Client {
    static C: OnceLock<reqwest::Client> = OnceLock::new();
    C.get_or_init(|| {
        reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .connect_timeout(Duration::from_secs(5))
            .timeout(Duration::from_secs(20))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new())
    })
}

fn ua_for(seed: &str) -> String {
    format!("Android-7.1.1-1.0.0-ONEPLUS A3010-136-{seed} APP/xiaomi.smarthome APPV/62830")
}

fn base_cookie(seed: &str) -> String {
    format!("sdkVersion={SDK_VERSION}; deviceId={seed}")
}

async fn follow_redirects(ua: &str, jar: &mut HashMap<String, String>, start: &str, max_hops: usize) -> Result<Option<reqwest::Response>, String> {
    let mut cur = start.to_string();
    let mut last: Option<reqwest::Response> = None;
    for _ in 0..max_hops {
        let r = http()
            .get(&cur)
            .header(reqwest::header::USER_AGENT, ua)
            .header(reqwest::header::COOKIE, cookie_header(jar))
            .send()
            .await
            .map_err(|e| format!("连接小米服务失败：{e}"))?;
        collect_cookies(r.headers(), jar);
        let loc = r.headers().get(reqwest::header::LOCATION).and_then(|v| v.to_str().ok()).map(|s| s.to_string());
        let redirecting = r.status().is_redirection();
        if redirecting {
            if let Some(l) = loc {
                cur = join_url(&cur, &l);
                last = Some(r);
                continue;
            }
        }
        return Ok(Some(r));
    }
    let _ = last;
    Err("小米登录重定向次数过多".into())
}

async fn fetch_json_text(r: reqwest::Response, what: &str) -> Result<String, String> {
    let status = r.status();
    let text = r.text().await.map_err(|e| format!("{what}读取失败：{e}"))?;
    if status.as_u16() == 401 {
        return Err(format!("{what}返回 401（登录已失效）"));
    }
    Ok(text)
}

// ---------------------------------------------------------------- 认证

/// 密码三步登录（内部实现）。`capt_code` 为 Some 时带上验证码重试。
async fn login_inner(g: &mut XiaomiState, username: &str, password: &str, capt_code: Option<&str>) -> Result<LoginResult, String> {
    let seed = g.seed();
    let ua = ua_for(&seed);
    let account = account_base();
    let mut jar: HashMap<String, String> = match &g.pending_captcha {
        Some(p) if now_ms() < p.expires_at_ms => p.jar.clone(),
        _ => HashMap::new(),
    };
    let pending_ick = g.pending_captcha.as_ref().and_then(|p| p.ick.clone());

    // ① 拿登录表单参数
    let r1 = http()
        .get(format!("{account}/pass/serviceLogin?sid={SID}&_json=true"))
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, base_cookie(&seed))
        .send()
        .await
        .map_err(|e| format!("连接小米账号服务失败：{e}"))?;
    collect_cookies(r1.headers(), &mut jar);
    let t1 = fetch_json_text(r1, "小米登录表单").await?;
    let j1: Value = serde_json::from_str(strip_xiaomi_prefix(&t1)).unwrap_or_else(|_| json!({}));

    // ② 提交账号 + MD5(密码)
    let mut form: Vec<(&str, String)> = vec![
        ("user", username.to_string()),
        ("hash", md5_upper_hex(password)),
        ("callback", j1["callback"].as_str().unwrap_or("").to_string()),
        ("sid", SID.to_string()),
        ("qs", j1["qs"].as_str().unwrap_or("").to_string()),
        ("_sign", j1["_sign"].as_str().unwrap_or("").to_string()),
    ];
    if let Some(code) = capt_code {
        form.push(("captCode", code.to_string()));
        if let Some(ick) = pending_ick {
            jar.insert("ick".into(), ick);
        }
    }
    let body = form.iter().map(|(k, v)| format!("{}={}", k, percent_encode(v))).collect::<Vec<_>>().join("&");
    let r2 = http()
        .post(format!("{account}/pass/serviceLoginAuth2?_json=true"))
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, cookie_header(&jar))
        .header(reqwest::header::CONTENT_TYPE, "application/x-www-form-urlencoded")
        .body(body)
        .send()
        .await
        .map_err(|e| format!("提交小米账号失败：{e}"))?;
    collect_cookies(r2.headers(), &mut jar);
    let raw2 = fetch_json_text(r2, "小米登录结果").await?;
    let j2: Value = serde_json::from_str(strip_xiaomi_prefix(&raw2)).unwrap_or_else(|_| json!({}));

    // 图形验证码
    let captcha_url = j2["captchaUrl"].as_str().unwrap_or("").trim().to_string();
    let code = j2["code"].as_i64().unwrap_or(-1);
    let need_refresh_captcha = !captcha_url.is_empty() || (code == 87001 && g.pending_captcha.is_some());
    if need_refresh_captcha {
        let mut img: Option<String> = None;
        let img_url = if !captcha_url.is_empty() {
            captcha_url.clone()
        } else {
            format!("{account}/captcha.jpg?ts={}&sid={SID}", now_ms())
        };
        if let Ok(ir) = http().get(&img_url).header(reqwest::header::USER_AGENT, &ua).header(reqwest::header::COOKIE, cookie_header(&jar)).send().await {
            collect_cookies(ir.headers(), &mut jar);
            if ir.status().is_success() {
                if let Ok(b) = ir.bytes().await {
                    if !b.is_empty() {
                        img = Some(base64::engine::general_purpose::STANDARD.encode(&b));
                    }
                }
            }
        }
        let ick = jar.get("ick").cloned();
        let message = if capt_code.is_some() { "验证码不对，已换一张，请重新输入" } else { "小米要求图形验证码" };
        g.pending_captcha = Some(PendingCaptcha { jar, ick, expires_at_ms: now_ms() + 5 * 60 * 1000 });
        return Ok(LoginResult::Captcha { image: img, message: message.into() });
    }

    if code != 0 {
        let desc = j2["desc"].as_str().unwrap_or("").trim().to_string();
        let why = match code {
            70016 => "账号或密码错误".to_string(),
            70002 => "账号不存在".to_string(),
            87001 => "验证码错误".to_string(),
            _ => format!("code={code}{}", if desc.is_empty() { String::new() } else { format!("（{desc}）") }),
        };
        g.pending_captcha = None;
        return Err(format!("小米账号登录失败：{why}"));
    }
    g.pending_captcha = None;

    // 短信 / 邮箱二次验证
    let notif = j2["notificationUrl"].as_str().unwrap_or("").trim().to_string();
    if !notif.is_empty() {
        // 仅放行 http(s) 链接给前端，避免异常响应里的其它协议被渲染成可点击链接
        let verify_url = if notif.starts_with("https://") || notif.starts_with("http://") {
            Some(notif.clone())
        } else if notif.starts_with('/') {
            Some(format!("{account}{notif}"))
        } else {
            None
        };
        g.pending_verify = Some(PendingVerify { jar, notification_url: notif, expires_at_ms: now_ms() + 10 * 60 * 1000, account: username.to_string() });
        return Ok(LoginResult::Verify {
            message: "小米要求短信/邮箱二次验证：请先打开小米验证页面，在页面里点「获取验证码」，再把收到的验证码填到下面".into(),
            verify_url,
        });
    }

    // ③ clientSign + 重定向链收 serviceToken
    let loc = j2["location"].as_str().unwrap_or("").trim().to_string();
    if loc.is_empty() {
        return Err("小米登录响应缺少 location".into());
    }
    let nonce = extract_big_nonce(&raw2)
        .or_else(|| j2["nonce"].as_str().map(|s| s.to_string()))
        .or_else(|| j2["nonce"].as_i64().map(|n| n.to_string()))
        .unwrap_or_default();
    let ssecurity = j2["ssecurity"].as_str().unwrap_or("").to_string();
    if nonce.is_empty() || ssecurity.is_empty() {
        return Err("小米登录响应缺少 nonce/ssecurity".into());
    }
    let cs = client_sign(&nonce, &ssecurity);
    let sep = if loc.contains('?') { '&' } else { '?' };
    let final_url = format!("{loc}{sep}_userIdNeedEncrypt=true&clientSign={}", percent_encode(&cs));
    let _ = follow_redirects(&ua, &mut jar, &final_url, 10).await?;
    let service_token = jar.get("serviceToken").cloned().unwrap_or_default();
    if service_token.is_empty() {
        return Err("登录重定向链未返回 serviceToken".into());
    }
    let user_id = j2["userId"]
        .as_i64()
        .map(|v| v.to_string())
        .or_else(|| j2["userId"].as_str().map(|s| s.to_string()))
        .or_else(|| jar.get("userId").cloned())
        .unwrap_or_default();
    let sess = MinaSession {
        user_id,
        pass_token: jar.get("passToken").cloned().unwrap_or_default(),
        service_token,
        ssecurity,
        obtained_at: now_ms(),
        account: username.to_string(),
    };
    g.cfg.username = username.to_string();
    g.cfg.password = password.to_string();
    g.cfg.login_mode = "password".into();
    g.session = Some(sess);
    g.pending_verify = None;
    g.pending_qr = None;
    g.qr_polling_until = 0;
    let _ = g.save_cfg();
    let _ = g.save_session();
    tracing::info!("小爱音箱：小米账号登录成功（{}）", mask_account(username));
    Ok(LoginResult::Ok)
}

/// 登录成功后如果还没选过音箱，顺手按「在线 L17A → 在线 → 第一台」自动选一台并保存
async fn auto_pick_after_login(g: &mut XiaomiState) {
    if g.cfg.device_id.trim().is_empty() {
        if let Err(e) = pick_device_inner(g, true).await {
            tracing::warn!("小爱音箱：登录后自动挑选设备失败（稍后重试）：{e}");
        }
    }
}

/// 首次登录（账号 + 密码）
pub async fn login_password(st: &AppState, username: &str, password: &str) -> Result<LoginResult, String> {
    let username = username.trim();
    if username.is_empty() || password.is_empty() {
        return Err("请输入小米账号和密码".into());
    }
    let mut g = st.xiaomi.lock().await;
    // 换账号登录：丢掉旧的验证码会话
    if g.cfg.username != username {
        g.pending_captcha = None;
        g.pending_verify = None;
    }
    // 尝试中的账号密码先放进内存（不落盘）：图形验证码 / 二次验证的后续请求要用；
    // 失败则还原成之前已绑定的凭据，不破坏原有绑定
    let prev_user = g.cfg.username.clone();
    let prev_pass = g.cfg.password.clone();
    g.cfg.username = username.to_string();
    g.cfg.password = password.to_string();
    let r = login_inner(&mut g, username, password, None).await;
    match r {
        Ok(LoginResult::Ok) => {
            auto_pick_after_login(&mut g).await;
            Ok(LoginResult::Ok)
        }
        Ok(other) => Ok(other),
        Err(e) => {
            g.cfg.username = prev_user;
            g.cfg.password = prev_pass;
            g.pending_captcha = None;
            Err(e)
        }
    }
}

/// 提交图形验证码（需要之前 login_password 已把账号密码暂存到 cfg）
pub async fn login_captcha(st: &AppState, code: &str) -> Result<LoginResult, String> {
    let code = code.trim();
    if code.is_empty() {
        return Err("请输入图中的验证码".into());
    }
    let mut g = st.xiaomi.lock().await;
    let user = g.cfg.username.clone();
    let pass = g.cfg.password.clone();
    if user.is_empty() || pass.is_empty() {
        return Err("验证会话已失效，请重新输入小米账号和密码".into());
    }
    if g.pending_captcha.as_ref().map(|p| now_ms() >= p.expires_at_ms).unwrap_or(true) {
        return Err("验证码已过期（5 分钟），请重新点击登录".into());
    }
    let r = login_inner(&mut g, &user, &pass, Some(code)).await;
    match r {
        Ok(LoginResult::Ok) => {
            auto_pick_after_login(&mut g).await;
            Ok(LoginResult::Ok)
        }
        Ok(other) => Ok(other),
        // 失败时保留待验证会话与暂存凭据，用户可以只重输验证码（会话过期由 expires_at 兜底）
        Err(e) => Err(e),
    }
}

/// 重新拉一张验证码图
pub async fn refresh_captcha(st: &AppState) -> Result<LoginResult, String> {
    let mut g = st.xiaomi.lock().await;
    let Some(p) = g.pending_captcha.clone() else { return Err("没有进行中的验证码会话".into()) };
    if now_ms() >= p.expires_at_ms {
        return Err("验证码已过期（5 分钟），请重新点击登录".into());
    }
    let seed = g.seed();
    let ua = ua_for(&seed);
    let mut jar = p.jar.clone();
    let url = format!("{}/captcha.jpg?ts={}&sid={SID}", account_base(), now_ms());
    let r = http()
        .get(&url)
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, cookie_header(&jar))
        .send()
        .await
        .map_err(|e| format!("拉取验证码失败：{e}"))?;
    collect_cookies(r.headers(), &mut jar);
    let ick = jar.get("ick").cloned();
    if !r.status().is_success() {
        return Err(format!("拉取验证码失败：HTTP {}", r.status().as_u16()));
    }
    let b = r.bytes().await.map_err(|e| format!("拉取验证码失败：{e}"))?;
    g.pending_captcha = Some(PendingCaptcha { jar, ick, expires_at_ms: now_ms() + 5 * 60 * 1000 });
    Ok(LoginResult::Captcha { image: Some(base64::engine::general_purpose::STANDARD.encode(&b)), message: "已换一张验证码".into() })
}

/// 提交短信 / 邮箱二次验证码
pub async fn login_verify(st: &AppState, code: &str) -> Result<LoginResult, String> {
    let code = code.trim();
    if code.is_empty() {
        return Err("请输入短信/邮箱验证码".into());
    }
    let mut g = st.xiaomi.lock().await;
    let Some(pv) = g.pending_verify.clone() else { return Err("没有进行中的二次验证，请重新登录".into()) };
    if now_ms() >= pv.expires_at_ms {
        return Err("验证会话已过期（10 分钟），请重新输入账号密码".into());
    }
    let seed = g.seed();
    let ua = ua_for(&seed);
    let account = account_base();
    let mut jar = pv.jar.clone();
    let mut notif = pv.notification_url.clone();
    if !notif.starts_with("http") {
        notif = format!("{account}{notif}");
    }
    if notif.contains("/fe/service/identity/authStart") {
        let list_url = notif.replace("/fe/service/identity/authStart", "/identity/list");
        let _ = follow_redirects(&ua, &mut jar, &list_url, 8).await;
    }
    let is_email = notif.to_lowercase().contains("email");
    let (path, flag) = if is_email { ("/identity/auth/verifyEmail", "8") } else { ("/identity/auth/verifyPhone", "4") };
    let url = format!("{account}{path}?_dc={}", now_ms());
    let body = format!("ticket={}&trust=true&_json=true&_flag={flag}", percent_encode(code));
    let r = http()
        .post(&url)
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, cookie_header(&jar))
        .header(reqwest::header::CONTENT_TYPE, "application/x-www-form-urlencoded")
        .body(body)
        .send()
        .await
        .map_err(|e| format!("提交二次验证失败：{e}"))?;
    collect_cookies(r.headers(), &mut jar);
    let raw = fetch_json_text(r, "二次验证结果").await?;
    let j: Value = serde_json::from_str(strip_xiaomi_prefix(&raw)).unwrap_or_else(|_| json!({}));
    let c = j["code"].as_i64().unwrap_or(-1);
    if c != 0 {
        let msg = j["message"].as_str().or_else(|| j["desc"].as_str()).unwrap_or("");
        return Err(format!("二次验证失败：code={c}{}", if msg.is_empty() { String::new() } else { format!("，{msg}") }));
    }
    let loc = j["location"].as_str().unwrap_or("").trim().to_string();
    if loc.is_empty() {
        return Err("二次验证响应缺少 location".into());
    }
    let _ = follow_redirects(&ua, &mut jar, &loc, 10).await?;
    let pass_token = jar.get("passToken").cloned().unwrap_or_default();
    if pass_token.is_empty() {
        return Err("二次验证重定向链未返回 passToken，请重试".into());
    }
    let user_id_jar = jar.get("userId").cloned().unwrap_or_default();
    let c_user = jar.get("cUserId").cloned().unwrap_or_default();
    let mut sess = exchange_pass_token(&ua, &seed, &pass_token, &user_id_jar, &c_user).await?;
    // 二次验证响应的 serviceLogin 里也可能带 userId，jar 里没有就用它补
    if sess.user_id.is_empty() {
        sess.user_id = j2_uid(&raw);
    }
    sess.account = pv.account.clone();
    g.session = Some(sess);
    g.cfg.login_mode = "password".into();
    g.pending_verify = None;
    g.pending_captcha = None;
    g.pending_qr = None;
    g.qr_polling_until = 0;
    // 二次验证路径（密码 → 图形验证码 → 短信/邮箱）之前没落过盘，这里把账号密码一并持久化
    let _ = g.save_cfg();
    let _ = g.save_session();
    tracing::info!("小爱音箱：二次验证通过，小米账号已绑定（{}）", mask_account(&pv.account));
    auto_pick_after_login(&mut g).await;
    Ok(LoginResult::Ok)
}

fn j2_uid(raw: &str) -> String {
    let v: Value = serde_json::from_str(strip_xiaomi_prefix(raw)).unwrap_or_else(|_| json!({}));
    v["userId"].as_i64().map(|x| x.to_string()).or_else(|| v["userId"].as_str().map(|s| s.to_string())).unwrap_or_default()
}

fn mask_user_id(id: &str) -> String {
    let n = id.chars().count();
    if n <= 4 {
        return "****".into();
    }
    let head: String = id.chars().take(2).collect();
    let tail: String = id.chars().skip(n - 2).collect();
    format!("{head}****{tail}")
}

/// 用 passToken 换 Mina（micoapi）的 serviceToken：GET serviceLogin(sid=micoapi) → clientSign → 跟随重定向收 serviceToken。
/// 扫码登录与二次验证登录共用这一条；失败信息里的 `fail_prefix` 由调用方决定措辞前缀没有意义，统一返回具体原因。
async fn exchange_pass_token(ua: &str, seed: &str, pass_token: &str, user_id: &str, c_user: &str) -> Result<MinaSession, String> {
    let account = account_base();
    let mut jar2: HashMap<String, String> = HashMap::new();
    jar2.insert("passToken".into(), pass_token.to_string());
    jar2.insert("userId".into(), user_id.to_string());
    jar2.insert("deviceId".into(), seed.to_string());
    jar2.insert("sdkVersion".into(), SDK_VERSION.into());
    if !c_user.is_empty() {
        jar2.insert("cUserId".into(), c_user.to_string());
    }
    let r1 = http()
        .get(format!("{account}/pass/serviceLogin?sid={SID}&_json=true"))
        .header(reqwest::header::USER_AGENT, ua)
        .header(reqwest::header::COOKIE, cookie_header(&jar2))
        .send()
        .await
        .map_err(|e| format!("换取登录凭据失败：{e}"))?;
    collect_cookies(r1.headers(), &mut jar2);
    let raw1 = fetch_json_text(r1, "换取登录凭据").await?;
    let j1: Value = serde_json::from_str(strip_xiaomi_prefix(&raw1)).unwrap_or_else(|_| json!({}));
    let loc1 = j1["location"].as_str().unwrap_or("").trim().to_string();
    let code1 = j1["code"].as_i64().unwrap_or(0);
    if code1 != 0 || loc1.is_empty() {
        return if code1 == 70016 {
            Err("小米拒绝了登录凭据（passToken 已失效），请重新登录".into())
        } else {
            Err(format!("换取登录凭据失败（code={code1}）"))
        };
    }
    let nonce = extract_big_nonce(&raw1)
        .or_else(|| j1["nonce"].as_str().map(|s| s.to_string()))
        .or_else(|| j1["nonce"].as_i64().map(|n| n.to_string()))
        .unwrap_or_default();
    let ssecurity = j1["ssecurity"].as_str().unwrap_or("").to_string();
    if nonce.is_empty() || ssecurity.is_empty() {
        return Err("换取登录凭据缺少 nonce/ssecurity".into());
    }
    let cs = client_sign(&nonce, &ssecurity);
    let sep = if loc1.contains('?') { '&' } else { '?' };
    let final_url = format!("{loc1}{sep}_userIdNeedEncrypt=true&clientSign={}", percent_encode(&cs));
    follow_redirects(ua, &mut jar2, &final_url, 10).await?;
    let service_token = jar2.get("serviceToken").cloned().unwrap_or_default();
    if service_token.is_empty() {
        return Err("未拿到 serviceToken，请重试".into());
    }
    let uid = if !user_id.is_empty() {
        user_id.to_string()
    } else {
        j1["userId"].as_i64().map(|v| v.to_string()).or_else(|| j1["userId"].as_str().map(|s| s.to_string())).unwrap_or_else(|| jar2.get("userId").cloned().unwrap_or_default())
    };
    let pass_token = jar2.get("passToken").cloned().filter(|s| !s.is_empty()).unwrap_or_else(|| pass_token.to_string());
    Ok(MinaSession { user_id: uid, pass_token, service_token, ssecurity, obtained_at: now_ms(), account: String::new() })
}

// ---------------------------------------------------------------- 米家扫码登录

fn qr_magic_ok(b: &[u8]) -> bool {
    b.starts_with(b"\x89PNG\r\n\x1a\n") || b.starts_with(&[0xFF, 0xD8, 0xFF]) || b.starts_with(b"GIF8") || (b.len() > 12 && &b[0..4] == b"RIFF" && &b[8..12] == b"WEBP")
}

/// 生成一张米家扫码登录二维码（并替换掉之前进行中的扫码会话）。
pub async fn start_qr_login(st: &AppState) -> Result<LoginResult, String> {
    let mut g = st.xiaomi.lock().await;
    let seed = g.seed();
    let ua = ua_for(&seed);
    let account = account_base();
    let cookies = base_cookie(&seed);

    // ① 拿 mijia 的登录参数（小米会带 code=70016 一起返回，但 _sign/qs/callback 是有效的）
    let r = http()
        .get(format!("{account}/pass/serviceLogin?sid={QR_SID}&_json=true"))
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, &cookies)
        .send()
        .await
        .map_err(|e| format!("连接小米账号服务失败：{e}"))?;
    let t1 = fetch_json_text(r, "小米扫码登录").await?;
    let j1: Value = serde_json::from_str(strip_xiaomi_prefix(&t1)).unwrap_or_else(|_| json!({}));
    let sign = j1["_sign"].as_str().unwrap_or("").trim().to_string();
    let qs = j1["qs"].as_str().unwrap_or("").trim().to_string();
    let callback = j1["callback"].as_str().unwrap_or("").trim().to_string();
    if sign.is_empty() || qs.is_empty() || callback.is_empty() {
        return Err(format!("小米扫码服务返回异常（code={}）", j1["code"].as_i64().unwrap_or(-1)));
    }

    // ② 申请登录二维码：返回 qr（官方二维码图）、loginUrl、lp（长轮询地址）、timeout（秒）
    let q = format!(
        "_qrsize=240&qs={}&sid={QR_SID}&_sign={}&callback={}&_json=true&_dc={}",
        percent_encode(&qs),
        percent_encode(&sign),
        percent_encode(&callback),
        now_ms()
    );
    let r = http()
        .get(format!("{account}/longPolling/loginUrl?{q}"))
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, &cookies)
        .send()
        .await
        .map_err(|e| format!("获取登录二维码失败：{e}"))?;
    let t2 = fetch_json_text(r, "获取登录二维码").await?;
    let j2: Value = serde_json::from_str(strip_xiaomi_prefix(&t2)).unwrap_or_else(|_| json!({}));
    let code = j2["code"].as_i64().unwrap_or(-1);
    if code != 0 {
        let desc = j2["desc"].as_str().or_else(|| j2["description"].as_str()).unwrap_or("").trim();
        return Err(format!("小米拒绝生成登录二维码（code={code}{}）", if desc.is_empty() { String::new() } else { format!("，{desc}") }));
    }
    let qr_url = j2["qr"].as_str().unwrap_or("").trim().to_string();
    let poll_url = j2["lp"].as_str().unwrap_or("").trim().to_string();
    if poll_url.is_empty() || !poll_url.starts_with("http") || qr_url.is_empty() || !qr_url.starts_with("http") {
        return Err("小米扫码响应缺少二维码地址或轮询地址".into());
    }

    // ③ 拉官方二维码图（PNG），存 base64 供前端直接显示
    let ir = http()
        .get(&qr_url)
        .header(reqwest::header::USER_AGENT, &ua)
        .header(reqwest::header::COOKIE, &cookies)
        .send()
        .await
        .map_err(|e| format!("下载登录二维码失败：{e}"))?;
    if !ir.status().is_success() {
        return Err(format!("下载登录二维码失败：HTTP {}", ir.status().as_u16()));
    }
    let bytes = ir.bytes().await.map_err(|e| format!("下载登录二维码失败：{e}"))?;
    if bytes.is_empty() || !qr_magic_ok(&bytes) {
        return Err("小米返回的二维码图片格式异常，请重试".into());
    }
    let image = base64::engine::general_purpose::STANDARD.encode(&bytes);

    let ttl = j2["timeout"].as_i64().filter(|n| (QR_TTL_MIN..=QR_TTL_MAX).contains(n)).unwrap_or(QR_TTL_DEFAULT);
    let expires_at = now_ms() + ttl * 1000;
    let tips = j2["qrTips"].as_str().map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).unwrap_or_else(|| "请用米家 App 扫码：小米手机可在「设置 → 小米账号 → 扫一扫」，或直接用米家 App 首页扫一扫；在手机上点确认后自动登录".into());
    let message = "请用米家 App 扫描二维码，并在手机上确认登录".to_string();
    let id = uuid::Uuid::new_v4().simple().to_string();
    g.pending_qr = Some(PendingQr { id: id.clone(), poll_url, image: image.clone(), tips: tips.clone(), message: message.clone(), expires_at_ms: expires_at });
    g.qr_polling_until = 0;
    g.pending_captcha = None;
    g.pending_verify = None;
    tracing::info!("小爱音箱：已生成米家扫码登录二维码（{ttl} 秒有效）");
    Ok(LoginResult::Qr { id, image, expires_at, tips, message })
}

/// 当前扫码会话快照：给设置页恢复同一张二维码用（state = qr / none / expired）
pub async fn qr_snapshot(st: &AppState) -> Value {
    let mut g = st.xiaomi.lock().await;
    let Some(p) = g.pending_qr.clone() else { return json!({ "state": "none" }) };
    if now_ms() >= p.expires_at_ms {
        g.pending_qr = None;
        g.qr_polling_until = 0;
        return json!({ "state": "expired" });
    }
    json!({ "state": "qr", "id": p.id, "image": p.image, "expiresAt": p.expires_at_ms, "tips": p.tips, "message": p.message })
}

/// 放弃当前扫码会话
pub async fn cancel_qr_login(st: &AppState) {
    let mut g = st.xiaomi.lock().await;
    g.pending_qr = None;
    g.qr_polling_until = 0;
}

/// 扫码长轮询：没动静时最多挂 QR_POLL_WAIT_SECS 秒再返回 Pending；扫码确认后换令牌、选音箱并返回 Ok。
pub async fn poll_qr_login(st: &AppState) -> Result<QrPoll, String> {
    let (id, poll_url, ua, seed, timeout_hit) = {
        let mut g = st.xiaomi.lock().await;
        let Some(p) = g.pending_qr.clone() else {
            return Ok(QrPoll::Expired { message: "没有进行中的扫码登录，请刷新二维码".into() });
        };
        let now = now_ms();
        if now >= p.expires_at_ms {
            g.pending_qr = None;
            g.qr_polling_until = 0;
            return Ok(QrPoll::Expired { message: "二维码已过期，请点击刷新".into() });
        }
        if now < g.qr_polling_until {
            // 另一个请求正在长轮询（例如同时开了两个页面），让它去等结果
            return Ok(QrPoll::Pending { message: None });
        }
        g.qr_polling_until = now + (QR_POLL_WAIT_SECS as i64 + 3) * 1000;
        let seed = g.seed();
        (p.id, p.poll_url.clone(), ua_for(&seed), seed, p.expires_at_ms)
    };
    let wait = ((QR_POLL_WAIT_SECS as i64) * 1000).min((timeout_hit - now_ms()).max(1000)).max(500) as u64;
    let res = qr_long_poll(&poll_url, &ua, wait).await;

    let mut g = st.xiaomi.lock().await;
    g.qr_polling_until = 0;
    let same = g.pending_qr.as_ref().map(|p| p.id == id).unwrap_or(false);
    if !same {
        return Ok(QrPoll::Expired { message: "扫码会话已失效，请刷新二维码".into() });
    }
    let (user_id, c_user, pass_token) = match res {
        Ok(LongPoll::Pending) => return Ok(QrPoll::Pending { message: None }),
        Ok(LongPoll::Expired) => {
            g.pending_qr = None;
            return Ok(QrPoll::Expired { message: "二维码已过期或被取消，请点击刷新".into() });
        }
        Ok(LongPoll::Done(uid, cuser, pt)) => (uid, cuser, pt),
        Err(e) => return Err(e),
    };

    // 扫码确认：passToken → micoapi serviceToken
    let mut sess = match exchange_pass_token(&ua, &seed, &pass_token, &user_id, &c_user).await {
        Ok(s) => s,
        Err(e) => {
            // 扫码成功了但没换到音箱服务令牌：保留二维码让用户重扫通常没用，直接结束会话并报错
            g.pending_qr = None;
            return Err(format!("扫码成功，但{e}"));
        }
    };
    sess.account = format!("米家扫码 {}", mask_user_id(&sess.user_id));
    let account_label = sess.account.clone();
    g.session = Some(sess);
    g.cfg.login_mode = "qr".into();
    g.cfg.username.clear();
    g.cfg.password.clear();
    // 换了账号：之前选的音箱不再沿用，登录后按在线 L17A → 在线 → 第一台重新挑
    g.cfg.device_id.clear();
    g.cfg.device_name.clear();
    g.cfg.device_model.clear();
    g.pending_qr = None;
    g.pending_captcha = None;
    g.pending_verify = None;
    let _ = g.save_cfg();
    let _ = g.save_session();
    tracing::info!("小爱音箱：米家扫码登录成功（{account_label}）");
    auto_pick_after_login(&mut g).await;
    Ok(QrPoll::Ok)
}

enum LongPoll {
    Pending,
    Expired,
    /// userId, cUserId, passToken
    Done(String, String, String),
}

/// 对小米 lp 地址做一次长轮询：等不到扫码就超时返回 Pending；HTTP 403 = 二维码已失效。
async fn qr_long_poll(poll_url: &str, ua: &str, wait_ms: u64) -> Result<LongPoll, String> {
    let r = match http()
        .get(poll_url)
        .header(reqwest::header::USER_AGENT, ua)
        .timeout(Duration::from_millis(wait_ms))
        .send()
        .await
    {
        Ok(r) => r,
        Err(e) => {
            // 小米把请求挂着等扫码：超时就是「还没扫」，不是错误
            if e.is_timeout() || e.is_connect() {
                return Ok(LongPoll::Pending);
            }
            return Err(format!("查询扫码状态失败：{e}"));
        }
    };
    if r.status().as_u16() == 403 {
        return Ok(LongPoll::Expired);
    }
    if !r.status().is_success() {
        return Err(format!("小米扫码服务返回 HTTP {}", r.status().as_u16()));
    }
    let text = r.text().await.map_err(|e| format!("读取扫码结果失败：{e}"))?;
    let trimmed = strip_xiaomi_prefix(&text).trim().to_string();
    if trimmed.is_empty() {
        return Ok(LongPoll::Pending);
    }
    let Ok(j) = serde_json::from_str::<Value>(&trimmed) else { return Ok(LongPoll::Pending) };
    let code = j["code"].as_i64().unwrap_or(0);
    if code != 0 {
        let desc = j["desc"].as_str().or_else(|| j["description"].as_str()).unwrap_or("").trim();
        return Err(format!("小米扫码服务返回异常（code={code}{}）", if desc.is_empty() { String::new() } else { format!("，{desc}") }));
    }
    let pt = j["passToken"].as_str().unwrap_or("").trim().to_string();
    let uid = j["userId"].as_i64().map(|v| v.to_string()).or_else(|| j["userId"].as_str().map(|s| s.to_string())).unwrap_or_default();
    if pt.is_empty() || uid.is_empty() {
        return Ok(LongPoll::Pending);
    }
    let cuser = j["cUserId"].as_str().unwrap_or("").trim().to_string();
    Ok(LongPoll::Done(uid, cuser, pt))
}

/// 用 passToken 静默续期 serviceToken（持锁版本：登录 / 设备列表路径用；网络调用见 refresh_pass_token_remote）
async fn refresh_with_pass_token(g: &mut XiaomiState, seed: &str, ua: &str) -> bool {
    let Some(sess) = g.session.clone() else { return false };
    let Some(new_sess) = refresh_pass_token_remote(seed, ua, &sess).await else { return false };
    g.session = Some(new_sess);
    let _ = g.save_session();
    tracing::info!("小爱音箱：serviceToken 已通过 passToken 续期");
    true
}

/// 确保有可用的 serviceToken（未过期直接用；过期先 passToken 续期，再不行用保存的账号密码重登）
async fn ensure_token_inner(g: &mut XiaomiState) -> Result<MinaSession, String> {
    if let Some(s) = &g.session {
        if !s.service_token.is_empty() && now_ms() - s.obtained_at < TOKEN_LIFETIME_MS - TOKEN_REFRESH_MARGIN_MS {
            return Ok(s.clone());
        }
    }
    let seed = g.seed();
    let ua = ua_for(&seed);
    if g.session.is_some() && refresh_with_pass_token(g, &seed, &ua).await {
        if let Some(s) = &g.session {
            return Ok(s.clone());
        }
    }
    let user = g.cfg.username.clone();
    let pass = g.cfg.password.clone();
    if user.is_empty() || pass.is_empty() {
        let hint = if g.cfg.login_mode == "qr" { "请到「设置 → 小爱音箱」重新扫码登录" } else { "请到「设置 → 小爱音箱」重新登录" };
        return Err(format!("小米账号登录已失效，{hint}"));
    }
    match login_inner(g, &user, &pass, None).await? {
        LoginResult::Ok => g.session.clone().ok_or_else(|| "小米账号登录失败".to_string()),
        LoginResult::Captcha { .. } => Err("小米账号登录需要图形验证码，请到「设置 → 小爱音箱」重新登录".into()),
        LoginResult::Verify { .. } => Err("小米账号登录需要短信/邮箱二次验证，请到「设置 → 小爱音箱」重新登录".into()),
        LoginResult::Qr { .. } => Err("小米账号登录响应异常，请到「设置 → 小爱音箱」重新登录".into()),
    }
}

/// 解除绑定：清掉账号密码、会话、流转记录
pub async fn unbind(st: &AppState) -> Result<(), String> {
    let mut g = st.xiaomi.lock().await;
    g.session = None;
    g.pending_captcha = None;
    g.pending_verify = None;
    g.pending_qr = None;
    g.qr_polling_until = 0;
    g.cfg.username.clear();
    g.cfg.password.clear();
    g.cfg.login_mode.clear();
    g.cfg.device_id.clear();
    g.cfg.device_name.clear();
    g.cfg.device_model.clear();
    g.media.clear();
    g.last_cast = None;
    g.last_status = None;
    g.cast_owner = None;
    g.save_cfg()?;
    g.save_session()?;
    tracing::info!("小爱音箱：已解除小米账号绑定");
    Ok(())
}

pub async fn set_cast_base(st: &AppState, base: &str) -> Result<String, String> {
    let v = base.trim().trim_end_matches('/').to_string();
    if !v.is_empty() && !(v.starts_with("http://") || v.starts_with("https://")) {
        return Err("访问地址需以 http:// 或 https:// 开头，例如 http://192.168.5.6:58300".into());
    }
    let mut g = st.xiaomi.lock().await;
    g.cfg.cast_base = v.clone();
    g.save_cfg()?;
    Ok(v)
}

// ---------------------------------------------------------------- 设备发现与 UBus

fn api_cookie(sess: &MinaSession) -> String {
    format!("userId={}; serviceToken={}; channel=MI_APP_STORE", sess.user_id, sess.service_token)
}

/// 小米接口返回的错误是不是「登录凭据失效」（需要刷新 serviceToken 重试）
fn is_auth_error(status: u16, msg: &str) -> bool {
    if status == 401 {
        return true;
    }
    let lc = msg.to_lowercase();
    lc.contains("token") || lc.contains("auth") || lc.contains("login") || msg.contains("登录") || lc.contains("session")
}

/// 把会话标记为过期（保留 passToken，下次 ensure_token 先静默续期，不行再用账号密码重登）
fn mark_session_stale(g: &mut XiaomiState) {
    if let Some(s) = &mut g.session {
        s.obtained_at = 0;
        s.service_token.clear();
    }
}

async fn devices_inner(g: &mut XiaomiState) -> Result<Vec<XiaomiDevice>, String> {
    let mut attempt = 0;
    loop {
        attempt += 1;
        let sess = ensure_token_inner(g).await?;
        let seed = g.seed();
        let ua = ua_for(&seed);
        let url = format!("{}/admin/v2/device_list?master=1&requestId={}", api_base(), request_id());
        let r = http()
            .get(&url)
            .header(reqwest::header::USER_AGENT, &ua)
            .header(reqwest::header::COOKIE, api_cookie(&sess))
            .send()
            .await
            .map_err(|e| format!("连接小米设备服务失败：{e}"))?;
        let status = r.status().as_u16();
        if status == 401 {
            if attempt == 1 {
                // token 失效：把会话标记为过期（保留 passToken），下一轮先静默续期、不行再用账号密码重登
                mark_session_stale(g);
                continue;
            }
            return Err("小米设备服务返回 401（登录已失效），请到设置里重新登录".into());
        }
        let body: Value = r.json().await.map_err(|e| format!("设备列表解析失败：{e}"))?;
        if body["code"].as_i64().unwrap_or(-1) != 0 {
            let msg = body["message"].as_str().unwrap_or("");
            if attempt == 1 && is_auth_error(status, msg) {
                mark_session_stale(g);
                continue;
            }
            return Err(format!("设备列表获取失败：{}", if msg.is_empty() { "小米接口返回异常".to_string() } else { msg.to_string() }));
        }
        return Ok(parse_devices(&body));
    }
}

async fn pick_device_inner(g: &mut XiaomiState, persist: bool) -> Result<XiaomiDevice, String> {
    let devices = devices_inner(g).await?;
    let want = g.cfg.device_id.trim().to_string();
    let mut pick: Option<XiaomiDevice> = if want.is_empty() { None } else { devices.iter().find(|d| d.device_id == want).cloned() };
    if pick.is_none() {
        pick = devices
            .iter()
            .find(|d| d.presence == "online" && d.hardware.to_uppercase().contains("L17A"))
            .cloned()
            .or_else(|| devices.iter().find(|d| d.presence == "online").cloned())
            .or_else(|| devices.first().cloned());
    }
    let Some(d) = pick else { return Err("米家账号下没有找到小爱音箱（设备列表为空）".into()) };
    if persist && (g.cfg.device_id != d.device_id || g.cfg.device_name != d.name || g.cfg.device_model != d.hardware) {
        g.cfg.device_id = d.device_id.clone();
        g.cfg.device_name = d.name.clone();
        g.cfg.device_model = d.hardware.clone();
        let _ = g.save_cfg();
    }
    Ok(d)
}

pub async fn list_devices(st: &AppState) -> Result<Vec<XiaomiDevice>, String> {
    {
        let g = st.xiaomi.lock().await;
        if !g.configured() {
            return Err("还没有绑定小米账号".into());
        }
    }
    let _op = CAST_OP.lock().await;
    devices_remote(st).await
}

/// 选择目标音箱（deviceId 必须存在于当前账号的设备列表里）
pub async fn select_device(st: &AppState, device_id: &str) -> Result<XiaomiDevice, String> {
    let device_id = device_id.trim();
    if device_id.is_empty() {
        return Err("缺少 deviceId".into());
    }
    let _op = CAST_OP.lock().await;
    let devices = devices_remote(st).await?;
    let Some(d) = devices.into_iter().find(|d| d.device_id == device_id) else {
        return Err("设备列表里没有这台音箱，请刷新后重试".into());
    };
    let mut g = st.xiaomi.lock().await;
    g.cfg.device_id = d.device_id.clone();
    g.cfg.device_name = d.name.clone();
    g.cfg.device_model = d.hardware.clone();
    g.save_cfg()?;
    Ok(d)
}

fn uses_music_api(hardware: &str) -> bool {
    let h = hardware.trim();
    !h.is_empty() && MUSIC_API_MODELS.iter().any(|m| m.eq_ignore_ascii_case(h))
}

/// 候选推流方式顺序（不局限特定型号，按音箱自动探测学习）：
/// - 非 Music API 型号：仅 `url`（`player_play_url`）；
/// - Music API 型号：优先已学习的健康方式；未学习时按 `music`（`audio_type=""`）→ `music_type`（`audio_type="MUSIC"`）→ `url` 尝试。
///   真机实测 L17A 在 `music` / `url` 下会落入匿名循环播放态（无 `play_song_detail`），自动探测后切到 `music_type` 并永久记忆。
fn push_api_candidates(model: &str, learned: Option<&str>) -> Vec<&'static str> {
    if !uses_music_api(model) {
        return vec!["url"];
    }
    let base = ["music", "music_type", "url"];
    let mut out: Vec<&'static str> = Vec::new();
    if let Some(l) = learned {
        if let Some(b) = base.iter().find(|b| **b == l) {
            out.push(*b);
        }
    }
    for b in base {
        if !out.contains(&b) {
            out.push(b);
        }
    }
    out
}

/// 判断 `player_get_play_status` 的 info 里是否带有正式歌曲详情（区分正式音乐管线 vs 匿名循环播放态）
fn info_has_song_detail(info: &Value) -> bool {
    let detail = &info["play_song_detail"];
    if !detail.is_object() {
        return false;
    }
    detail.get("position").is_some()
        || detail.get("duration").is_some()
        || !detail.get("audio_id").map(value_to_string).unwrap_or_default().is_empty()
}

fn value_i64(v: &Value) -> i64 {
    v.as_i64().or_else(|| v.as_str().and_then(|s| s.parse::<i64>().ok())).unwrap_or(0)
}

fn value_to_string(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        Value::Number(n) => n.to_string(),
        _ => String::new(),
    }
}

// ---------------------------------------------------------------- 锁外网络调用（流转控制热路径）

/// 控制类操作的串行闸门：push / pause / resume / stop / volume / live / check 之间互斥，
/// 但不会阻塞 snapshot / get_media / 占用状态轮询（它们只短暂拿 state 锁）。
static CAST_OP: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

/// 用 passToken 静默续期（纯网络，不碰状态）：成功返回新会话
async fn refresh_pass_token_remote(seed: &str, ua: &str, sess: &MinaSession) -> Option<MinaSession> {
    if sess.pass_token.is_empty() {
        return None;
    }
    let account = account_base();
    let mut jar: HashMap<String, String> = HashMap::new();
    jar.insert("passToken".into(), sess.pass_token.clone());
    jar.insert("userId".into(), sess.user_id.clone());
    jar.insert("deviceId".into(), seed.to_string());
    jar.insert("sdkVersion".into(), SDK_VERSION.into());
    let r1 = http()
        .get(format!("{account}/pass/serviceLogin?sid={SID}&_json=true"))
        .header(reqwest::header::USER_AGENT, ua)
        .header(reqwest::header::COOKIE, cookie_header(&jar))
        .send()
        .await
        .ok()?;
    collect_cookies(r1.headers(), &mut jar);
    let raw1 = r1.text().await.ok()?;
    let j1: Value = serde_json::from_str(strip_xiaomi_prefix(&raw1)).unwrap_or_else(|_| json!({}));
    let loc = j1["location"].as_str().unwrap_or("").trim().to_string();
    if j1["code"].as_i64().unwrap_or(0) != 0 || loc.is_empty() {
        return None;
    }
    let nonce = extract_big_nonce(&raw1)
        .or_else(|| j1["nonce"].as_str().map(|s| s.to_string()))
        .or_else(|| j1["nonce"].as_i64().map(|n| n.to_string()))
        .unwrap_or_default();
    let ssecurity = j1["ssecurity"].as_str().unwrap_or("").to_string();
    if nonce.is_empty() || ssecurity.is_empty() {
        return None;
    }
    let cs = client_sign(&nonce, &ssecurity);
    let sep = if loc.contains('?') { '&' } else { '?' };
    let final_url = format!("{loc}{sep}_userIdNeedEncrypt=true&clientSign={}", percent_encode(&cs));
    follow_redirects(ua, &mut jar, &final_url, 10).await.ok()?;
    let service_token = jar.get("serviceToken").cloned()?;
    if service_token.is_empty() {
        return None;
    }
    Some(MinaSession {
        user_id: if sess.user_id.is_empty() { jar.get("userId").cloned().unwrap_or_default() } else { sess.user_id.clone() },
        pass_token: jar.get("passToken").cloned().filter(|s| !s.is_empty()).unwrap_or(sess.pass_token.clone()),
        service_token,
        ssecurity,
        obtained_at: now_ms(),
        account: sess.account.clone(),
    })
}

/// 确保有可用的 serviceToken：未过期直接用；过期先在锁外做 passToken 续期；再不行才持锁用账号密码重登（极少发生）
async fn ensure_token(st: &AppState) -> Result<MinaSession, String> {
    let (session, seed, user, pass, login_mode) = {
        let mut g = st.xiaomi.lock().await;
        if let Some(s) = &g.session {
            if !s.service_token.is_empty() && now_ms() - s.obtained_at < TOKEN_LIFETIME_MS - TOKEN_REFRESH_MARGIN_MS {
                return Ok(s.clone());
            }
        }
        let seed = g.seed();
        (g.session.clone(), seed, g.cfg.username.clone(), g.cfg.password.clone(), g.cfg.login_mode.clone())
    };
    if let Some(sess) = &session {
        if let Some(new_sess) = refresh_pass_token_remote(&seed, &ua_for(&seed), sess).await {
            let mut g = st.xiaomi.lock().await;
            g.session = Some(new_sess.clone());
            let _ = g.save_session();
            tracing::info!("小爱音箱：serviceToken 已通过 passToken 续期");
            return Ok(new_sess);
        }
    }
    let mut g = st.xiaomi.lock().await;
    // 等锁期间别的请求可能已经续期成功
    if let Some(s) = &g.session {
        if !s.service_token.is_empty() && now_ms() - s.obtained_at < TOKEN_LIFETIME_MS - TOKEN_REFRESH_MARGIN_MS {
            return Ok(s.clone());
        }
    }
    if user.is_empty() || pass.is_empty() {
        let hint = if login_mode == "qr" { "请到「设置 → 小爱音箱」重新扫码登录" } else { "请到「设置 → 小爱音箱」重新登录" };
        return Err(format!("小米账号登录已失效，{hint}"));
    }
    match login_inner(&mut g, &user, &pass, None).await? {
        LoginResult::Ok => g.session.clone().ok_or_else(|| "小米账号登录失败".to_string()),
        LoginResult::Captcha { .. } => Err("小米账号登录需要图形验证码，请到「设置 → 小爱音箱」重新登录".into()),
        LoginResult::Verify { .. } => Err("小米账号登录需要短信/邮箱二次验证，请到「设置 → 小爱音箱」重新登录".into()),
        LoginResult::Qr { .. } => Err("小米账号登录响应异常，请到「设置 → 小爱音箱」重新登录".into()),
    }
}

/// 确保选好了目标音箱（没选过时持锁走一次自动挑选，仅首次绑定后发生）
async fn ensure_device(st: &AppState) -> Result<(), String> {
    let need = {
        let g = st.xiaomi.lock().await;
        g.cfg.device_id.trim().is_empty()
    };
    if need {
        let mut g = st.xiaomi.lock().await;
        if g.cfg.device_id.trim().is_empty() {
            pick_device_inner(&mut g, true).await?;
        }
    }
    Ok(())
}

/// UBus 调用（网络在锁外）：每次只短暂持锁读取凭据 / 设备 ID；凭据失效时续期或重登后重试一次
async fn ubus_remote(st: &AppState, method: &str, ubus_path: &str, message: Value) -> Result<Value, String> {
    let msg_json = message.to_string();
    let mut last_err = String::new();
    for attempt in 0..2 {
        ensure_device(st).await?;
        let sess = ensure_token(st).await?;
        let (seed, device_id) = {
            let g = st.xiaomi.lock().await;
            (g.cfg.device_seed.clone(), g.cfg.device_id.clone())
        };
        let ua = ua_for(&seed);
        let body = format!(
            "deviceId={}&method={}&path={}&message={}&requestId={}",
            percent_encode(&device_id),
            percent_encode(method),
            percent_encode(ubus_path),
            percent_encode(&msg_json),
            percent_encode(&request_id())
        );
        let r = http()
            .post(format!("{}/remote/ubus", api_base()))
            .header(reqwest::header::USER_AGENT, &ua)
            .header(reqwest::header::COOKIE, api_cookie(&sess))
            .header(reqwest::header::CONTENT_TYPE, "application/x-www-form-urlencoded")
            .body(body)
            .send()
            .await
            .map_err(|e| format!("连接小爱云端失败：{e}"))?;
        let status = r.status().as_u16();
        let out: Value = r.json().await.unwrap_or_else(|_| json!({}));
        let code = out["code"].as_i64().unwrap_or(-1);
        if code != 0 {
            let msg = out["message"].as_str().unwrap_or("");
            last_err = format!("ubus {method} 云端未受理：{}", if msg.is_empty() { format!("HTTP {status}") } else { msg.to_string() });
            if attempt == 0 && is_auth_error(status, msg) {
                let mut g = st.xiaomi.lock().await;
                mark_session_stale(&mut g);
                continue;
            }
            return Err(last_err);
        }
        if let Some(dc) = out["data"].get("code").and_then(|v| v.as_i64()) {
            if dc != 0 {
                return Err(format!("ubus {method} 音箱执行失败：code={dc}"));
            }
        }
        return Ok(out["data"].clone());
    }
    Err(last_err)
}

/// 单一推流方式下发（锁外网络）
async fn push_one_api_remote(st: &AppState, api: &str, url: &str) -> Result<(), String> {
    if api == "url" {
        return ubus_remote(st, "player_play_url", "mediaplayer", json!({ "url": url, "type": 2, "media": "app_ios" })).await.map(|_| ());
    }
    let atype = if api == "music_type" { "MUSIC" } else { "" };
    let music = json!({
        "payload": {
            "audio_type": atype,
            "audio_items": [{
                "item_id": {
                    "audio_id": OUR_AUDIO_ID,
                    "cp": { "album_id": "-1", "episode_index": 0, "id": "355454500", "name": "xiaowei" }
                },
                "stream": { "url": url }
            }],
            "list_params": { "listId": "-1", "loadmore_offset": 0, "origin": "xiaowei", "type": "MUSIC" }
        },
        "play_behavior": "REPLACE_ALL"
    })
    .to_string();
    let msg = json!({ "startaudioid": OUR_AUDIO_ID, "music": music });
    ubus_remote(st, "player_play_music", "mediaplayer", msg).await.map(|_| ())
}

/// 推流（锁外网络）：Music API 型号自动探测并记忆能进入正式音乐管线的推流方式；非 Music API 型号走 player_play_url
async fn play_url_remote(st: &AppState, url: &str) -> Result<(), String> {
    ensure_device(st).await?;
    let (model, device_id, learned) = {
        let g = st.xiaomi.lock().await;
        (g.cfg.device_model.clone(), g.cfg.device_id.clone(), g.cfg.play_api_map.get(&g.cfg.device_id).cloned())
    };
    let candidates = push_api_candidates(&model, learned.as_deref());
    let mut last_err = String::new();
    let mut last_ok = false;
    for cand in &candidates {
        match push_one_api_remote(st, cand, url).await {
            Ok(()) => {
                last_ok = true;
                // 已记忆的方式下发成功即直接返回（零额外探测延迟）；url 兜底或纯 URL 型号同样直接返回
                if learned.as_deref() == Some(*cand) || *cand == "url" {
                    return Ok(());
                }
                // 未学习的 Music API 方式：等音箱起播约 1.1s 后验证是否进入正式音乐管线（有歌曲详情且播放中）
                tokio::time::sleep(Duration::from_millis(1100)).await;
                let healthy = match play_info_remote(st).await {
                    Ok(info) => info_has_song_detail(&info) && info["status"].as_i64() == Some(1),
                    Err(_) => false,
                };
                if healthy {
                    tracing::info!("小爱音箱：推流方式 {cand} 验证健康，已记忆到设备 {device_id}");
                    let mut g = st.xiaomi.lock().await;
                    if g.cfg.play_api_map.get(&device_id) != Some(&cand.to_string()) {
                        g.cfg.play_api_map.insert(device_id.clone(), cand.to_string());
                        if let Err(e) = g.save_cfg() {
                            tracing::warn!("小爱音箱：保存推流方式记忆失败：{e}");
                        }
                    }
                    return Ok(());
                }
                tracing::warn!("小爱音箱：推流方式 {cand} 下发成功但音箱未进入正式音乐管线（匿名播放或未起播），自动尝试下一方式");
            }
            Err(e) => {
                tracing::warn!("小爱音箱：推流方式 {cand} 下发失败：{e}");
                last_err = e;
            }
        }
    }
    // 保底：只要有方式 ubus 下发成功，就保留音箱当前最后一次推流不报错（兼容不回详情的特殊固件）；全部失败才报错
    if last_ok { Ok(()) } else { Err(if last_err.is_empty() { "推流失败".into() } else { last_err }) }
}

/// 判断音箱当前播的是不是我们推的流：
/// - 哨兵 audio_id 恒算我们的；
/// - URL 推流型号（非 Music API）不按 audio_id 判（有的型号会回报自己的 audio_id）：推过流且状态是播放/暂停即算我们的；
/// - Music API 型号：audio_id 为空时，推过流且状态是播放/暂停也算我们的（部分型号不回 audio_id）。
fn status_is_ours(audio_id: &str, status: i64, has_last_cast: bool, music_api: bool) -> bool {
    if audio_id == OUR_AUDIO_ID {
        return true;
    }
    if !music_api {
        return has_last_cast && (status == 1 || status == 2);
    }
    audio_id.is_empty() && (status == 1 || status == 2) && has_last_cast
}

async fn play_info_remote(st: &AppState) -> Result<Value, String> {
    let data = ubus_remote(st, "player_get_play_status", "mediaplayer", json!({})).await?;
    Ok(match data.get("info") {
        Some(Value::String(s)) => serde_json::from_str(s).unwrap_or_else(|_| json!({})),
        Some(v) => v.clone(),
        None => json!({}),
    })
}

async fn status_remote(st: &AppState) -> Result<CastStatusInfo, String> {
    let info = play_info_remote(st).await?;
    let detail = &info["play_song_detail"];
    let status = info["status"].as_i64().unwrap_or(0);
    let volume = info["volume"].as_i64().or_else(|| info["volume"].as_f64().map(|f| f as i64)).unwrap_or(-1);
    let audio_id = detail.get("audio_id").map(value_to_string).unwrap_or_default();
    let position_ms = value_i64(&detail["position"]);
    let duration_ms = value_i64(&detail["duration"]);
    // 识别「音箱在播我们的流」（见 status_is_ours）：
    // 需要同时知道是否推过流、以及是否 Music API 型号
    let (has_last_cast, music_api) = {
        let g = st.xiaomi.lock().await;
        (g.last_cast.is_some(), uses_music_api(&g.cfg.device_model))
    };
    let is_ours = status_is_ours(&audio_id, status, has_last_cast, music_api);
    Ok(CastStatusInfo { status, playing: status == 1, volume, audio_id, is_ours, position_ms, duration_ms })
}

async fn player_op_remote(st: &AppState, action: &str) -> Result<Value, String> {
    ubus_remote(st, "player_play_operation", "mediaplayer", json!({ "action": action, "media": "app_ios" })).await
}

/// 解析 device_list 响应里的设备数组（锁内 / 锁外两条路径共用）
fn parse_devices(body: &Value) -> Vec<XiaomiDevice> {
    let mut out = Vec::new();
    for d in body["data"].as_array().cloned().unwrap_or_default() {
        let s = |v: &str| d[v].as_str().unwrap_or("").trim().to_string();
        let device_id = {
            let x = s("deviceID");
            if x.is_empty() { s("deviceId") } else { x }
        };
        if device_id.is_empty() {
            continue;
        }
        let name = {
            let x = s("name");
            if x.is_empty() { s("alias") } else { x }
        };
        let alias = {
            let x = s("alias");
            if x.is_empty() { name.clone() } else { x }
        };
        let hardware = {
            let x = s("hardware");
            if x.is_empty() { s("model") } else { x }
        };
        let mut miot_did = s("miotDID");
        if miot_did.is_empty() {
            miot_did = s("miot_did");
        }
        out.push(XiaomiDevice {
            device_id,
            name: if name.is_empty() { "未知设备".into() } else { name },
            alias,
            model: s("model"),
            hardware,
            miot_did,
            presence: {
                let p = s("presence");
                if p.is_empty() { "unknown".into() } else { p }
            },
            ip: s("ip"),
        });
    }
    out
}

/// 设备列表（锁外网络）：设置页刷新设备 / 选择目标音箱用
async fn devices_remote(st: &AppState) -> Result<Vec<XiaomiDevice>, String> {
    let mut attempt = 0;
    loop {
        attempt += 1;
        let sess = ensure_token(st).await?;
        let seed = {
            let g = st.xiaomi.lock().await;
            g.cfg.device_seed.clone()
        };
        let ua = ua_for(&seed);
        let url = format!("{}/admin/v2/device_list?master=1&requestId={}", api_base(), request_id());
        let r = http()
            .get(&url)
            .header(reqwest::header::USER_AGENT, &ua)
            .header(reqwest::header::COOKIE, api_cookie(&sess))
            .send()
            .await
            .map_err(|e| format!("连接小米设备服务失败：{e}"))?;
        let status = r.status().as_u16();
        if status == 401 {
            if attempt == 1 {
                let mut g = st.xiaomi.lock().await;
                mark_session_stale(&mut g);
                continue;
            }
            return Err("小米设备服务返回 401（登录已失效），请到设置里重新登录".into());
        }
        let body: Value = r.json().await.map_err(|e| format!("设备列表解析失败：{e}"))?;
        if body["code"].as_i64().unwrap_or(-1) != 0 {
            let msg = body["message"].as_str().unwrap_or("");
            if attempt == 1 && is_auth_error(status, msg) {
                let mut g = st.xiaomi.lock().await;
                mark_session_stale(&mut g);
                continue;
            }
            return Err(format!("设备列表获取失败：{}", if msg.is_empty() { "小米接口返回异常".to_string() } else { msg.to_string() }));
        }
        return Ok(parse_devices(&body));
    }
}

// ---------------------------------------------------------------- 流转媒体（签发拉流令牌 / 转码缓存）

pub async fn issue_media(st: &AppState, track_id: &str) -> Result<CastMedia, String> {
    let row: Option<(String, String, String, String, String, i64)> = st
        .db
        .call(|c| {
            use rusqlite::OptionalExtension;
            c.query_row(
                "SELECT path, title, artist_name, format, codec, duration_ms FROM tracks WHERE id = ?1 AND missing = 0",
                [track_id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
            )
            .optional()
        })
        .map_err(|e| e.to_string())?;
    let Some((path, title, artist, format, codec, duration_ms)) = row else {
        return Err("曲目不存在".into());
    };
    let mut ext = format.trim().to_lowercase();
    if ext.is_empty() {
        ext = Path::new(&path).extension().and_then(|e| e.to_str()).unwrap_or("").to_lowercase();
    }
    let plan = plan_playback(&ext, &codec, DIRECT_FORMATS, None, false);
    let media = CastMedia {
        token: new_cast_token(),
        track_id: track_id.to_string(),
        format: plan.play_ext.clone(),
        transcode: plan.transcode,
        content_type: content_type_of(&plan.play_ext).to_string(),
        title,
        artist,
        duration_ms,
        created_at: now_secs(),
        expires_at: now_secs() + CAST_TOKEN_TTL,
        fetched_at: 0,
    };
    let mut g = st.xiaomi.lock().await;
    let now = now_secs();
    g.media.retain(|_, m| m.expires_at > now);
    if g.media.len() >= 800 {
        let mut keys: Vec<(String, i64)> = g.media.iter().map(|(k, m)| (k.clone(), m.created_at)).collect();
        keys.sort_by_key(|x| x.1);
        let drop_n = g.media.len() + 1 - 800;
        for (k, _) in keys.into_iter().take(drop_n) {
            g.media.remove(&k);
        }
    }
    g.media.insert(media.token.clone(), media.clone());
    Ok(media)
}

pub async fn get_media(st: &AppState, token: &str) -> Option<CastMedia> {
    let g = st.xiaomi.lock().await;
    g.media.get(token).filter(|m| m.expires_at > now_secs()).cloned()
}

/// 音箱来拉流时记下「本次流第一次被取走的时刻」（推流 / 重推后只记第一次）。
/// 同时记在媒体表（按 token）与 last_cast 上：音箱可能在 `play_url_remote` 返回前就来取了
/// （那时新推流的 last_cast 还没写入），只记在 last_cast 上会漏掉，导致新流一直被视为「尚未起播」。
pub async fn mark_fetched(st: &AppState, token: &str) {
    let mut g = st.xiaomi.lock().await;
    let now = now_ms();
    if let Some(m) = g.media.get_mut(token) {
        if m.fetched_at == 0 {
            m.fetched_at = now;
        }
    }
    if let Some(lc) = g.last_cast.as_mut() {
        if lc.token == token && lc.fetched_at == 0 {
            lc.fetched_at = now;
        }
    }
}

fn cast_cache_dir(st: &AppState) -> PathBuf {
    st.data_dir.join("cast_cache")
}

async fn prune_cast_cache(dir: &Path, max_bytes: u64, max_files: usize) {
    let mut items: Vec<(PathBuf, std::time::SystemTime, u64)> = Vec::new();
    let Ok(rd) = std::fs::read_dir(dir) else { return };
    for e in rd.flatten() {
        let p = e.path();
        if let Ok(md) = e.metadata() {
            if md.is_file() {
                items.push((p, md.modified().unwrap_or(std::time::UNIX_EPOCH), md.len()));
            }
        }
    }
    let mut total: u64 = items.iter().map(|x| x.2).sum();
    if total <= max_bytes && items.len() <= max_files {
        return;
    }
    items.sort_by_key(|x| x.1); // 旧的先删
    let mut n = items.len();
    for (p, _, len) in items {
        if total <= max_bytes && n <= max_files {
            break;
        }
        if std::fs::remove_file(&p).is_ok() {
            total = total.saturating_sub(len);
            n -= 1;
        }
    }
}

fn cast_cache_file(st: &AppState, media: &CastMedia) -> PathBuf {
    cast_cache_dir(st).join(format!("{}.{}", media.track_id, media.format))
}

/// 非直通格式：转码到 `data_dir/cast_cache/<trackId>.<format>`（已有缓存直接用）
pub async fn ensure_media_ready(st: &AppState, media: &CastMedia) -> Result<(), String> {
    if !media.transcode {
        return Ok(());
    }
    let dir = cast_cache_dir(st);
    tokio::fs::create_dir_all(&dir).await.map_err(|e| format!("无法创建转码缓存目录：{e}"))?;
    let out = cast_cache_file(st, media);
    if tokio::fs::metadata(&out).await.map(|m| m.len() > 1024).unwrap_or(false) {
        return Ok(());
    }
    // 源文件路径从曲库取（CastMedia 不冗余存 path，避免泄漏到接口响应）
    let src: Option<String> = st
        .db
        .call(|c| {
            use rusqlite::OptionalExtension;
            c.query_row("SELECT path FROM tracks WHERE id = ?1", [&media.track_id], |r| r.get(0)).optional()
        })
        .map_err(|e| e.to_string())?;
    let Some(src) = src else { return Err("曲目文件不存在".into()) };
    // 统一校验：源文件必须位于当前音乐目录内（解析符号链接后判断），否则不交给 ffmpeg
    if !crate::library::file_in_music_dirs(st, &src) || !Path::new(&src).is_file() {
        return Err("音频文件不存在".into());
    }
    let mut cmd = tokio::process::Command::new(&st.cfg.ffmpeg);
    cmd.args(["-y", "-v", "error", "-nostdin", "-i", &src, "-vn", "-map", "0:a:0", "-c:a"]);
    if media.format == "flac" {
        cmd.args(["flac", "-f", "flac"]);
    } else {
        cmd.args(["libmp3lame", "-b:a", CAST_MP3_BITRATE, "-f", "mp3"]);
    }
    cmd.arg(&out);
    cmd.stdin(std::process::Stdio::null()).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::piped()).kill_on_drop(true);
    let Some(_permit) = crate::state::ffmpeg_permit(20).await else {
        return Err("转码任务繁忙，请稍后重试".into());
    };
    let fut = cmd.output();
    match tokio::time::timeout(Duration::from_secs(120), fut).await {
        Ok(Ok(o)) if o.status.success() && tokio::fs::metadata(&out).await.map(|m| m.len() > 1024).unwrap_or(false) => {
            prune_cast_cache(&dir, CAST_CACHE_MAX_BYTES, CAST_CACHE_MAX_FILES).await;
            Ok(())
        }
        Ok(Ok(o)) => {
            let _ = tokio::fs::remove_file(&out).await;
            let err = String::from_utf8_lossy(&o.stderr);
            let msg: String = err.trim().chars().take(160).collect();
            Err(format!("转码为 {} 失败：{}", media.format.to_uppercase(), if msg.is_empty() { "ffmpeg 返回错误".into() } else { msg }))
        }
        Ok(Err(e)) => {
            let _ = tokio::fs::remove_file(&out).await;
            Err(format!("无法启动 ffmpeg（{}）：{e}", st.cfg.ffmpeg))
        }
        Err(_) => {
            let _ = tokio::fs::remove_file(&out).await;
            Err("转码超时（120 秒）".into())
        }
    }
}

/// 拉流时解析真实要发送的文件路径：直通 = 曲库原文件；转码 = 缓存文件（缺了就补转）
pub async fn audio_path(st: &AppState, media: &CastMedia) -> Result<PathBuf, String> {
    if media.transcode {
        ensure_media_ready(st, media).await?;
        return Ok(cast_cache_file(st, media));
    }
    let src: Option<String> = st
        .db
        .call(|c| {
            use rusqlite::OptionalExtension;
            c.query_row("SELECT path FROM tracks WHERE id = ?1", [&media.track_id], |r| r.get(0)).optional()
        })
        .map_err(|e| e.to_string())?;
    let Some(src) = src else { return Err("曲目不存在".into()) };
    if !crate::library::file_in_music_dirs(st, &src) || !Path::new(&src).is_file() {
        return Err("音频文件不存在".into());
    }
    Ok(PathBuf::from(src))
}

/// 断点续播片段：按 `from_ms` 从曲目中间起生成可播放文件并缓存在 cast_cache 下。
/// 直通 mp3/flac 用流拷贝（秒出，几乎无损）；无损转码目标（如 ALAC 缓存的 FLAC）用 FLAC 编码；其余（m4a 等）转 MP3 192k。
pub async fn resume_clip_for(st: &AppState, media: &CastMedia, from_ms: i64) -> Result<(PathBuf, String), String> {
    // 偏移量夹到 [0, 时长) 并取整到秒：缓存文件名数量有界（每首最多「时长秒数」个片段），不会被任意毫秒值刷爆
    let from_ms = if media.duration_ms > 0 {
        from_ms.clamp(0, (media.duration_ms - 300).max(0))
    } else {
        from_ms.max(0)
    };
    let from_ms = from_ms / 1000 * 1000;
    let out_fmt = if media.transcode {
        if media.format == "flac" { "flac" } else { "mp3" }
    } else if media.format == "mp3" || media.format == "flac" {
        media.format.as_str()
    } else {
        "mp3"
    };
    let copy = !media.transcode && (media.format == "mp3" || media.format == "flac");
    let dir = cast_cache_dir(st);
    tokio::fs::create_dir_all(&dir).await.map_err(|e| format!("无法创建转码缓存目录：{e}"))?;
    let out = dir.join(format!("resume_{}_{}.{}", media.track_id, from_ms, out_fmt));
    if tokio::fs::metadata(&out).await.map(|m| m.len() > 512).unwrap_or(false) {
        return Ok((out, content_type_of(out_fmt).to_string()));
    }
    // 源文件：直通用原文件；转码目标用已缓存的整首转码结果（push 时已生成）
    let src = audio_path(st, media).await?;
    let src_s = src.to_string_lossy().to_string();
    let out_s = out.to_string_lossy().to_string();
    let mut cmd = tokio::process::Command::new(&st.cfg.ffmpeg);
    cmd.args(["-y", "-v", "error", "-nostdin", "-ss", &format!("{:.3}", from_ms as f64 / 1000.0), "-i", &src_s, "-vn", "-map", "0:a:0"]);
    if copy {
        cmd.args(["-c:a", "copy"]);
        if out_fmt == "flac" { cmd.args(["-f", "flac"]); } else { cmd.args(["-f", "mp3"]); }
    } else if out_fmt == "flac" {
        cmd.args(["-c:a", "flac", "-f", "flac"]);
    } else {
        cmd.args(["-c:a", "libmp3lame", "-b:a", CAST_MP3_BITRATE, "-f", "mp3"]);
    }
    cmd.arg(&out_s);
    cmd.stdin(std::process::Stdio::null()).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::piped()).kill_on_drop(true);
    let Some(_permit) = crate::state::ffmpeg_permit(20).await else {
        return Err("转码任务繁忙，请稍后重试".into());
    };
    let fut = cmd.output();
    match tokio::time::timeout(Duration::from_secs(120), fut).await {
        Ok(Ok(o)) if o.status.success() && tokio::fs::metadata(&out).await.map(|m| m.len() > 512).unwrap_or(false) => {
            prune_cast_cache(&dir, CAST_CACHE_MAX_BYTES, CAST_CACHE_MAX_FILES).await;
            Ok((out, content_type_of(out_fmt).to_string()))
        }
        Ok(Ok(o)) => {
            let _ = tokio::fs::remove_file(&out).await;
            let err = String::from_utf8_lossy(&o.stderr);
            let msg: String = err.trim().chars().take(160).collect();
            Err(format!("生成续播片段失败：{}", if msg.is_empty() { "ffmpeg 返回错误".into() } else { msg }))
        }
        Ok(Err(e)) => {
            let _ = tokio::fs::remove_file(&out).await;
            Err(format!("无法启动 ffmpeg（{}）：{e}", st.cfg.ffmpeg))
        }
        Err(_) => {
            let _ = tokio::fs::remove_file(&out).await;
            Err("生成续播片段超时（120 秒）".into())
        }
    }
}

// ---------------------------------------------------------------- 对外地址（音箱访问本服务用）

/// 音箱拉流地址：手动配置的覆盖地址最高优先；否则用服务端自己枚举出的第一个局域网地址 + 监听端口。
/// 不再取请求 Host（外网用域名打开页面时音箱在局域网里拉公网域名可能绕 NAT 回流不通），也不探测外网（8.8.8.8）。
pub async fn public_base(st: &AppState) -> String {
    let override_base = {
        let g = st.xiaomi.lock().await;
        g.cfg.cast_base.trim().trim_end_matches('/').to_string()
    };
    if !override_base.is_empty() {
        return override_base;
    }
    if let Some(ep) = crate::network::lan_endpoints(st.net.port).into_iter().next() {
        return ep.url;
    }
    let port = st.cfg.bind.rsplit(':').next().unwrap_or("58300").trim().to_string();
    format!("http://127.0.0.1:{port}")
}

// ---------------------------------------------------------------- 控制与状态

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PushOutcome {
    pub device_name: String,
    pub last_cast: LastCast,
    pub status: CastStatusInfo,
}

/// 当前占用小爱音箱的用户：同一时间只允许一个人推送与控制，其他人的推送按钮锁定
#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CastOwner {
    pub user_id: String,
    pub name: String,
    pub since_ms: i64,
    pub last_seen_ms: i64,
}

/// 占用者心跳（流转模式下前端约每秒轮询 /cast/live 即心跳）超过这个时间没更新视为可能已离开；
/// 后台标签被浏览器降频时轮询最慢约每分钟一次，所以留到 90 秒
const CAST_HEARTBEAT_MS: i64 = 90 * 1000;
/// 心跳缺失时占用最多保留到「推送时间 + 时长 + 宽限」，之后自动释放
const CAST_END_GRACE_MS: i64 = 60 * 1000;
/// 新推的流在多久内还没被音箱来取走（`fetched_at == 0`）就视为起播失败：推流没生效或音箱连不上服务端
const CAST_START_GRACE_MS: i64 = 15 * 1000;

fn ensure_control(g: &XiaomiState, user_id: &str, is_admin: bool) -> Result<(), String> {
    if is_admin {
        return Ok(());
    }
    if let Some(o) = g.active_owner() {
        if o.user_id != user_id {
            return Err(format!("小爱音箱正由「{}」推送中，只有对方或管理员可以操作", o.name));
        }
    }
    Ok(())
}

/// 推送前校验：被他人占用时返回占用者名称。本地判定占用已陈旧时实时探测一次音箱，
/// 确认已经没在播/暂停我们的流（占用者页面关了/提前停了）就回收占用并放行。
pub async fn check_cast_available(st: &AppState, user_id: &str) -> Result<(), String> {
    let _op = CAST_OP.lock().await;
    let owner = {
        let mut g = st.xiaomi.lock().await;
        if !g.configured() && !g.logged_in() {
            return Err("还没有绑定小米账号，请到「设置 → 小爱音箱」登录".into());
        }
        let owner = g.active_owner();
        if owner.is_none() {
            g.cast_owner = None;
            return Ok(());
        }
        owner
    };
    let owner = owner.unwrap();
    if owner.user_id == user_id {
        return Ok(());
    }
    if now_ms() - owner.last_seen_ms > CAST_HEARTBEAT_MS {
        // 心跳断了（例如占用者关了页面）：实时看一眼音箱；探测失败时保守一点按仍被占用处理
        let still_ours = match status_remote(st).await {
            Ok(s) => s.is_ours && (s.playing || s.status == 2),
            Err(_) => true,
        };
        if !still_ours {
            let mut g = st.xiaomi.lock().await;
            // 只回收仍是同一个占用者的情况（防止清掉别人刚拿到的占用）
            let same = g.cast_owner.as_ref().map(|o| o.user_id == owner.user_id && o.since_ms == owner.since_ms).unwrap_or(false);
            if same {
                g.cast_owner = None;
            }
            tracing::info!("小爱音箱：占用者「{}」心跳已过期且音箱已空闲，自动释放占用", owner.name);
            return Ok(());
        }
    }
    Err(owner.name)
}

/// 管理员删除占用者账号时清理占用（不访问音箱）
pub async fn release_cast_owner(st: &AppState, user_id: &str) {
    let mut g = st.xiaomi.lock().await;
    if g.queue.as_ref().map(|q| q.user_id == user_id).unwrap_or(false) {
        if let Err(e) = clear_cast_queue_locked(&mut g) { tracing::error!("清理托管队列失败：{e}"); }
    }
    if g.cast_owner.as_ref().map(|o| o.user_id == user_id).unwrap_or(false) {
        g.cast_owner = None;
        tracing::info!("小爱音箱：占用者账号已删除，释放占用");
    }
}

/// 把一首已备好的媒体推给音箱：别人占用时拒绝；成功后 `user_id / user_name` 成为占用者（连续推送沿用原 since）
pub async fn push_cast(st: &AppState, media: &CastMedia, url: &str, user_id: &str, user_name: &str) -> Result<PushOutcome, String> {
    let _op = CAST_OP.lock().await;
    // 普通手动点播必须在同一流转操作锁内先清旧队列，再推新曲，避免 supervisor 夹在中间自动推回旧队列。
    {
        let mut g = st.xiaomi.lock().await;
        if let Some(o) = g.active_owner() {
            if o.user_id != user_id {
                return Err(format!("小爱音箱正由「{}」推送中，等对方结束推送后再试", o.name));
            }
        }
        if g.queue.is_some() {
            clear_cast_queue_locked(&mut g)?;
        }
    }
    push_cast_inner(st, media, url, user_id, user_name).await
}

/// `push_cast` 的内部实现：调用方必须已持有 `CAST_OP`（例如服务端托管队列的后台循环在同一互斥内串行推流，避免重入死锁）
async fn push_cast_inner(st: &AppState, media: &CastMedia, url: &str, user_id: &str, user_name: &str) -> Result<PushOutcome, String> {
    {
        let g = st.xiaomi.lock().await;
        if !g.configured() && !g.logged_in() {
            return Err("还没有绑定小米账号，请到「设置 → 小爱音箱」登录".into());
        }
        if let Some(o) = g.active_owner() {
            if o.user_id != user_id {
                return Err(format!("小爱音箱正由「{}」推送中，等对方结束推送后再试", o.name));
            }
        }
    }
    // 网络推流在锁外进行，期间 snapshot / 占用状态读取不被阻塞；其它控制操作被 CAST_OP 串行化
    play_url_remote(st, url).await?;
    let now = now_ms();
    let mut g = st.xiaomi.lock().await;
    let device_name = if g.cfg.device_name.is_empty() { "小爱音箱".to_string() } else { g.cfg.device_name.clone() };
    // 音箱可能在 play_url_remote 返回前就已经来取过流了（媒体表里按 token 记着），带上这个时刻
    let fetched_at = g.media.get(&media.token).map(|m| m.fetched_at).unwrap_or(0);
    let last = LastCast {
        track_id: media.track_id.clone(),
        title: media.title.clone(),
        artist: media.artist.clone(),
        format: media.format.clone(),
        token: media.token.clone(),
        url: url.to_string(),
        started_at: now,
        duration_ms: media.duration_ms,
        halted: false,
        soft_paused: false,
        paused_ms: 0,
        offset_ms: 0,
        fetched_at,
    };
    g.last_cast = Some(last.clone());
    if g.queue.is_some() {
        reset_queue_clock(&mut g.queue_clock, &last.token, 0, last.duration_ms, last.offset_ms, now);
    }
    let since = g.cast_owner.as_ref().filter(|o| o.user_id == user_id).map(|o| o.since_ms).unwrap_or(now);
    g.cast_owner = Some(CastOwner { user_id: user_id.to_string(), name: user_name.to_string(), since_ms: since, last_seen_ms: now });
    let status = CastStatusInfo { status: 1, playing: true, volume: -1, audio_id: String::new(), is_ours: true, position_ms: 0, duration_ms: media.duration_ms };
    g.last_status = Some(status.clone());
    Ok(PushOutcome { device_name, last_cast: last, status })
}

fn touch_owner(g: &mut XiaomiState, user_id: &str) {
    if let Some(o) = &mut g.cast_owner {
        if o.user_id == user_id {
            o.last_seen_ms = now_ms();
        }
    }
}

/// 各型号把音量设到 0 时实际会落到的最低音量（读数上限，含 ±1 容差）；来源：trackferry hush.go 的米家规格表。
/// 未知型号按 12 保守处理——设 0 后回报 ≤ 12 都算「已静音」。
fn volume_floor(hardware: &str) -> i64 {
    let base = match hardware.trim().to_uppercase().as_str() {
        "OH2P" => 5,
        "OH2" => 4,
        "LX04" | "LX05" => 5,
        "LX06" | "L06A" => 6,
        "LX5A" => 12,
        "X08A" => 5,
        "L7A" => 3,
        "LX01" | "S12" => 1,
        "L05B" | "L05C" | "L15A" | "L16A" | "L17A" => 0,
        _ => return 12,
    };
    base + 1
}

/// 去掉续播时追加的 from= 参数，得到干净的拉流地址
fn strip_from_param(url: &str) -> String {
    match url.split_once('?') {
        Some((base, q)) => {
            let kept: Vec<&str> = q.split('&').filter(|kv| !kv.is_empty() && !kv.starts_with("from=")).collect();
            if kept.is_empty() { base.to_string() } else { format!("{base}?{}", kept.join("&")) }
        }
        None => url.to_string(),
    }
}

fn abs_pos(lc: &LastCast, raw_pos: i64) -> i64 {
    if raw_pos > 0 { raw_pos + lc.offset_ms.max(0) } else { 0 }
}

/// 是否把一次 live 归一化后的状态回写到 `last_cast`：
/// 必须音箱原始回报了非 0 位置（`raw_pos_ms > 0`），避免把 `normalize_status` 按 `offset_ms`
/// 合成的占位位置当成实测位置，导致 `started_at` / `paused_ms` 被反复锁死。
fn should_sync_last_cast_progress(raw_pos_ms: i64, st: &CastStatusInfo, fetched: bool) -> bool {
    fetched && raw_pos_ms > 0 && st.is_ours && st.position_ms > 0
}

/// 把实测到的本曲进度同步回 `last_cast`：
/// `paused_ms` 记最新位置；正在播放时再把 `started_at` 换算成「现在 - 实际位置」（供无位置读数时的估算、
/// 续播偏移换算和占用过期判断使用）。
/// 这样音箱侧暂停 / 语音打断（直接停流）后，App 里点播放时 `resume_cast` 能按真实位置续播，进度不会跳回旧位置。
fn sync_last_cast_progress(lc: &mut LastCast, pos_ms: i64, playing: bool, now: i64) {
    let pos = pos_ms.clamp(0, lc.duration_ms.max(0));
    lc.paused_ms = pos;
    if playing {
        lc.started_at = now - pos;
    }
}

/// 新流还没被音箱取走时的占位状态：还没起播（`playing=false / is_ours=false / status=0`），客户端保持「起播中」不开始走时钟。
fn cast_not_started_status(volume: i64) -> CastStatusInfo {
    CastStatusInfo { status: 0, playing: false, volume, audio_id: String::new(), is_ours: false, position_ms: 0, duration_ms: 0 }
}

/// 判定「新推的流是否已被音箱取走」：
/// - `Ok(())`：已取流，按真实状态走后续归一化；
/// - `Err(true)`：还没取流、仍在起播宽限期内 → 返回「未起播」占位状态；
/// - `Err(false)`：超过宽限期仍未取流 → 视为不是我们的流（客户端回退本机）。
fn cast_fetch_gate(lc: &LastCast, now: i64) -> Result<(), bool> {
    if lc.fetched_at > 0 {
        return Ok(());
    }
    // started_at 记的是「整首位置 0 对应的时刻」，当前这次流的起推时刻 = started_at + offset_ms（续播片段从 offset 起）
    let stream_started = lc.started_at + lc.offset_ms.max(0);
    // true = 还在起播宽限期内（未起播占位）；false = 超时（不是我们的流）
    Err(now - stream_started <= CAST_START_GRACE_MS)
}

/// 把音箱原始状态按我们记录的暂停/切断/偏移状态归一化，供前端同步显示：
/// - fetched_at == 0（新推的流音箱还没来取）：此刻探测到的播放态属于上一首 / 旧流，不能拿来当新曲的进度
///   （旧曲尾的位置会让客户端误判新曲快播完而提前切歌）；宽限期内回报「未起播」，超时则不算我们的流；
/// - halted（暂停时音箱不听话，已把流停掉）：只要音箱没在播别的内容，就回报「已暂停在 paused_ms」；
/// - soft_paused（假暂停：仍报播放但位置不动）：位置没动 → 回报「已暂停」；位置动了说明它自己又放起来了 → 当作播放；
/// - offset_ms > 0（断点续播的片段流）：把音箱回报的片段内位置换算成整首歌的绝对位置，时长用整首时长。
fn normalize_status(g: &mut XiaomiState, raw: CastStatusInfo, music_api: bool) -> CastStatusInfo {
    let Some(lc) = g.last_cast.clone() else { return raw };
    // 音箱在播别的内容（语音点播 / 其它 App，带别的 audio_id）：原样交给前端按「被占用」处理。
    // 只在 Music API 型号上按 audio_id 判（URL 推流型号有些会回报自己的 audio_id，不据此判「别的」）。
    if music_api && raw.playing && !raw.audio_id.is_empty() && raw.audio_id != OUR_AUDIO_ID {
        return raw;
    }
    if let Err(in_grace) = cast_fetch_gate(&lc, now_ms()) {
        if in_grace {
            return cast_not_started_status(raw.volume);
        }
        // 超过宽限期音箱还没来取新流：把当前播放态标成「不是我们的」，让客户端回退本机
        let mut s = raw;
        s.playing = true;
        s.is_ours = false;
        return s;
    }
    if lc.halted {
        let mut s = raw;
        if s.playing {
            // 停流之后又有音频在播：不是我们的流（我们已停），交给前端当「其它内容」
            s.is_ours = false;
            return s;
        }
        s.status = 2;
        s.playing = false;
        s.is_ours = true;
        s.position_ms = lc.paused_ms;
        if s.duration_ms <= 0 {
            s.duration_ms = lc.duration_ms;
        }
        return s;
    }
    if lc.soft_paused && raw.playing && raw.is_ours {
        let abs = abs_pos(&lc, raw.position_ms);
        // 位置为 0（型号不回报位置）时不能拿 offset 合成的位置误判软暂停：
        // 仅当音箱确实回了位置（abs > 0）且位置没动时才维持软暂停
        if raw.position_ms > 0 && abs == lc.paused_ms {
            let mut s = raw;
            s.status = 2;
            s.playing = false;
            s.is_ours = true;
            s.position_ms = lc.paused_ms;
            if s.duration_ms <= 0 {
                s.duration_ms = lc.duration_ms;
            }
            return s;
        }
        // 位置动了：音箱自己又播起来了，清掉软暂停标记
        if let Some(x) = g.last_cast.as_mut() {
            x.soft_paused = false;
        }
    }
    let mut s = raw;
    if lc.offset_ms > 0 && (s.playing || s.status == 2) && (s.is_ours || s.audio_id.is_empty()) {
        let clip_len = lc.duration_ms - lc.offset_ms;
        if s.position_ms > 0 {
            if clip_len > 1000 && s.position_ms > clip_len + 1500 {
                // 超过续播片段长度：是重推前旧流残留的绝对位置，按重推后的经过时间估算
                let elapsed = (now_ms() - lc.started_at).max(0);
                s.position_ms = (lc.offset_ms + elapsed).clamp(0, lc.duration_ms.max(0));
            } else {
                s.position_ms += lc.offset_ms;
            }
        } else if s.playing {
            s.position_ms = lc.offset_ms;
        }
        s.duration_ms = lc.duration_ms;
    }
    s
}

/// 暂停：真机有的型号确认了 pause 却继续放，按 trackferry 的经验做三层确认：
/// ① 发 pause → 350ms 后状态已不是播放中 → 成功；
/// ② 仍报播放但位置「先动过、随后 800ms 不动」→ 判为已暂停（soft_paused，仍回报播放的型号）；
/// ③ 两次都不听话 → 对我们的流直接 pause+stop 把流停掉（halted），恢复时按 paused_ms 带偏移重推。
pub async fn pause_cast(st: &AppState, user_id: &str, is_admin: bool) -> Result<CastStatusInfo, String> {
    let _op = CAST_OP.lock().await;
    let (lc, lc_vol) = {
        let mut g = st.xiaomi.lock().await;
        ensure_control(&g, user_id, is_admin)?;
        touch_owner(&mut g, user_id);
        let Some(lc) = g.last_cast.clone() else {
            return Err("小爱音箱当前没有正在流转的歌曲".into());
        };
        let lc_vol = g.last_status.as_ref().map(|s| s.volume).unwrap_or(-1);
        (lc, lc_vol)
    };
    // 暂停前先读一次：记下位置（有的型号暂停后位置报 0），也用来判断「位置在不在动」
    let before = status_remote(st).await.ok();
    let before_pos = before.as_ref().and_then(|s| { let p = abs_pos(&lc, s.position_ms); if p > 0 { Some(p) } else { None } });
    let before_vol = before.as_ref().map(|s| s.volume).filter(|v| *v >= 0).unwrap_or(lc_vol);
    let estimate_pos = before_pos.unwrap_or_else(|| (now_ms() - lc.started_at).clamp(0, lc.duration_ms.max(0)));

    let mut paused_ok = false;
    let mut soft = false;
    let mut observed: Option<i64> = None;
    for attempt in 0..2 {
        match player_op_remote(st, "pause").await {
            Ok(_) => {
                tokio::time::sleep(Duration::from_millis(350)).await;
                match status_remote(st).await {
                    Ok(s) => {
                        let p = abs_pos(&lc, s.position_ms);
                        if p > 0 { observed = Some(p); }
                        if !s.playing { paused_ok = true; break; }
                        // 位置不动判定（仅第一轮做，少等一次 800ms）
                        if attempt == 0 {
                            if let Some(b) = before_pos {
                                if p > 0 && p != b {
                                    let pa = p;
                                    tokio::time::sleep(Duration::from_millis(800)).await;
                                    match status_remote(st).await {
                                        Ok(s2) => {
                                            let p2 = abs_pos(&lc, s2.position_ms);
                                            if !s2.playing {
                                                paused_ok = true; observed = Some(if p2 > 0 { p2 } else { pa }); break;
                                            }
                                            if p2 > 0 && p2 == pa {
                                                paused_ok = true; soft = true; observed = Some(pa); break;
                                            }
                                            if p2 > 0 { observed = Some(p2); }
                                        }
                                        Err(_) => {}
                                    }
                                }
                            }
                        }
                    }
                    Err(_) => {}
                }
            }
            Err(_) => {}
        }
    }

    if paused_ok {
        let pos = observed.unwrap_or(estimate_pos).clamp(0, lc.duration_ms.max(0));
        let out = CastStatusInfo { status: 2, playing: false, volume: before_vol, audio_id: String::new(), is_ours: true, position_ms: pos, duration_ms: lc.duration_ms };
        let mut g = st.xiaomi.lock().await;
        if let Some(x) = &mut g.last_cast {
            x.paused_ms = pos;
            x.soft_paused = soft;
            x.halted = false;
        }
        g.last_status = Some(out.clone());
        tracing::info!("小爱音箱：已暂停（{}，位置 {} ms）", if soft { "位置不动判定" } else { "状态确认" }, pos);
        return Ok(out);
    }

    // ③ 暂停两次都没生效：直接把我们的流停掉（pause+stop 连发两轮，同 stop_cast 的可靠手法），保留 lastCast 与占用者
    let mut any_ok = false;
    let mut halt_err = String::new();
    let mut stopped = false;
    for round in 0..2 {
        for action in ["pause", "stop"] {
            match player_op_remote(st, action).await {
                Ok(_) => any_ok = true,
                Err(e) => halt_err = e,
            }
        }
        if round == 0 {
            tokio::time::sleep(Duration::from_millis(600)).await;
        } else {
            tokio::time::sleep(Duration::from_millis(200)).await;
        }
        if let Ok(s) = status_remote(st).await {
            if !s.playing { stopped = true; break; }
        }
    }
    if !any_ok && !halt_err.is_empty() {
        return Err(halt_err);
    }
    let pos = observed.unwrap_or(estimate_pos).clamp(0, lc.duration_ms.max(0));
    let out = CastStatusInfo { status: 2, playing: false, volume: before_vol, audio_id: String::new(), is_ours: true, position_ms: pos, duration_ms: lc.duration_ms };
    let mut g = st.xiaomi.lock().await;
    if let Some(x) = &mut g.last_cast {
        x.halted = true;
        x.soft_paused = false;
        x.paused_ms = pos;
    }
    g.last_status = Some(out.clone());
    tracing::info!("小爱音箱：该型号不接受暂停，已停流并记为暂停在 {} ms（{}）", pos, if stopped { "已停住" } else { "已发停止指令" });
    Ok(out)
}

/// 恢复播放：
/// - 正常暂停（未被切断）：先发 play 并确认；
/// - 已切断（暂停时停了流）或 play 没生效：按暂停位置带 `from=<ms>` 重新推流（服务端从该偏移生成缓存片段），
///   并记录 offset_ms，让前端仍按整首歌的绝对进度显示；
/// - 恢复后把 `started_at` 重设为「现在 - 恢复位置」，避免长暂停后预计结束时间/自动续播错乱。
pub async fn resume_cast(st: &AppState, user_id: &str, is_admin: bool) -> Result<CastStatusInfo, String> {
    let _op = CAST_OP.lock().await;
    let (lc, lc_vol) = {
        let mut g = st.xiaomi.lock().await;
        ensure_control(&g, user_id, is_admin)?;
        touch_owner(&mut g, user_id);
        let Some(lc) = g.last_cast.clone() else {
            return Err("小爱音箱当前没有正在流转的歌曲".into());
        };
        let lc_vol = g.last_status.as_ref().map(|s| s.volume).unwrap_or(-1);
        (lc, lc_vol)
    };
    let dur = lc.duration_ms.max(0);
    let resume_pos = lc.paused_ms.clamp(0, dur.saturating_sub(300).max(0));
    let mut played = false;
    let mut play_pos = resume_pos;
    let mut attempted_play = false;
    if !lc.halted {
        if player_op_remote(st, "play").await.is_ok() {
            attempted_play = true;
            tokio::time::sleep(Duration::from_millis(700)).await;
            if let Ok(s1) = status_remote(st).await {
                if s1.playing {
                    let p1 = abs_pos(&lc, s1.position_ms);
                    // 有的型号「确认播放」但实际没动（软暂停后忽略 play / 状态一直报播放但位置冻结）：
                    // 隔 1.1 秒再看一次位置有没有前进，位置不动就不算恢复
                    tokio::time::sleep(Duration::from_millis(1100)).await;
                    if let Ok(s2) = status_remote(st).await {
                        if s2.playing {
                            let p2 = abs_pos(&lc, s2.position_ms);
                            if p1 <= 0 && p2 <= 0 {
                                // 该型号不回报位置：只能相信状态
                                played = true;
                                play_pos = resume_pos;
                            } else if p2 > p1 || p2 > lc.paused_ms {
                                played = true;
                                play_pos = if p2 > 0 { p2 } else { resume_pos }.clamp(0, dur.max(0));
                            }
                        }
                    }
                }
            }
        }
    }
    if !played {
        // 被停流 / play 没生效 / 说在播但位置不动：把旧流停干净，再按暂停位置带偏移重推
        if attempted_play && lc.soft_paused {
            let _ = player_op_remote(st, "pause").await;
            let _ = player_op_remote(st, "stop").await;
            tokio::time::sleep(Duration::from_millis(250)).await;
        }
        let base_url = strip_from_param(&lc.url);
        let sep = if base_url.contains('?') { '&' } else { '?' };
        let push_url = format!("{base_url}{sep}from={resume_pos}");
        // 重推新片段前先清掉取流标记（媒体表 + last_cast），等音箱来取新片段时再记 fetched_at；
        // 推流失败则还原，避免新片段没推出去却把旧流的取流记录抹掉
        let (prev_lc_fetched, prev_media_fetched) = {
            let mut g = st.xiaomi.lock().await;
            let prev_lc = g.last_cast.as_ref().map(|x| x.fetched_at).unwrap_or(0);
            if let Some(x) = &mut g.last_cast {
                x.fetched_at = 0;
            }
            let prev_media = g
                .media
                .get_mut(&lc.token)
                .map(|m| {
                    let p = m.fetched_at;
                    m.fetched_at = 0;
                    p
                })
                .unwrap_or(0);
            (prev_lc, prev_media)
        };
        if let Err(e) = play_url_remote(st, &push_url).await {
            let mut g = st.xiaomi.lock().await;
            if let Some(x) = &mut g.last_cast {
                x.fetched_at = prev_lc_fetched;
            }
            if let Some(m) = g.media.get_mut(&lc.token) {
                m.fetched_at = prev_media_fetched;
            }
            return Err(e);
        }
        play_pos = resume_pos;
        {
            let mut g = st.xiaomi.lock().await;
            if let Some(x) = &mut g.last_cast {
                x.url = push_url;
                x.offset_ms = resume_pos;
            }
        }
        tokio::time::sleep(Duration::from_millis(600)).await;
    }
    let now = now_ms();
    {
        let mut g = st.xiaomi.lock().await;
        if let Some(x) = &mut g.last_cast {
            x.started_at = now - play_pos;
            x.halted = false;
            x.soft_paused = false;
            x.paused_ms = play_pos;
        }
    }
    let mut out = match status_remote(st).await {
        Ok(raw) => {
            let mut g = st.xiaomi.lock().await;
            let music_api = uses_music_api(&g.cfg.device_model);
            normalize_status(&mut g, raw, music_api)
        }
        Err(_) => CastStatusInfo { status: 1, playing: true, volume: lc_vol, audio_id: String::new(), is_ours: true, position_ms: play_pos, duration_ms: dur },
    };
    if !out.playing {
        out.playing = true;
        out.status = 1;
        out.is_ours = true;
    }
    if out.position_ms <= 0 {
        out.position_ms = play_pos;
    }
    if !played {
        // 刚重推续播片段：位置只可能从片段起点（= 暂停位置）稍微往前走；明显超出说明探测到的是旧流残留，按重推后的经过时间估算
        let since = (now_ms() - now).max(0);
        if out.position_ms > play_pos + since + 3500 {
            out.position_ms = play_pos + since;
        }
    }
    out.position_ms = out.position_ms.clamp(0, dur.max(0));
    if out.duration_ms <= 0 {
        out.duration_ms = dur;
    }
    {
        let mut g = st.xiaomi.lock().await;
        g.last_status = Some(out.clone());
    }
    tracing::info!("小爱音箱：已恢复播放（{}，位置 {} ms）", if played { "位置确认继续播放" } else { "带偏移重推" }, play_pos);
    Ok(out)
}

/// 停止：部分型号对单独 stop 无响应，按 TrackFerry 的做法连发两轮 pause + stop（中间 600ms）。
/// 占用者本人取消会释放占用；管理员调用即「强制结束占用」。
pub async fn stop_cast(st: &AppState, user_id: &str, is_admin: bool) -> Result<CastStatusInfo, String> {
    let _op = CAST_OP.lock().await;
    {
        let g = st.xiaomi.lock().await;
        ensure_control(&g, user_id, is_admin)?;
    }
    let mut any_ok = false;
    let mut last_err = String::new();
    for round in 0..2 {
        for action in ["pause", "stop"] {
            match player_op_remote(st, action).await {
                Ok(_) => any_ok = true,
                Err(e) => last_err = e,
            }
        }
        if round == 0 {
            tokio::time::sleep(Duration::from_millis(600)).await;
        }
    }
    // 无论音箱是否全部应答，调用者（占用者/管理员）明确要求结束：释放占用，避免锁死
    let mut g = st.xiaomi.lock().await;
    if let Err(e) = clear_cast_queue_locked(&mut g) { tracing::error!("清理托管队列失败：{e}"); }
    g.last_cast = None;
    g.cast_owner = None;
    if !any_ok && !last_err.is_empty() {
        return Err(last_err);
    }
    let status = CastStatusInfo { status: 0, playing: false, volume: g.last_status.as_ref().map(|s| s.volume).unwrap_or(-1), ..Default::default() };
    g.last_status = Some(status.clone());
    Ok(status)
}

pub async fn set_volume_cast(st: &AppState, volume: i64, user_id: &str, is_admin: bool) -> Result<i64, String> {
    let v = volume.clamp(0, 100);
    let _op = CAST_OP.lock().await;
    {
        let mut g = st.xiaomi.lock().await;
        ensure_control(&g, user_id, is_admin)?;
        touch_owner(&mut g, user_id);
    }
    ubus_remote(st, "player_set_volume", "mediaplayer", json!({ "volume": v, "media": "app_ios" })).await?;
    let mut g = st.xiaomi.lock().await;
    if let Some(s) = &mut g.last_status {
        s.volume = v;
    }
    Ok(v)
}

/// 实时探测音箱状态（云端调用）；同时刷新缓存的 last_status；占用者调用即刷新占用心跳
pub async fn live_status(st: &AppState, viewer_id: &str) -> Result<Value, String> {
    let _op = CAST_OP.lock().await;
    {
        let mut g = st.xiaomi.lock().await;
        if !g.configured() && !g.logged_in() {
            return Err("还没有绑定小米账号".into());
        }
        // 占用者调用即刷新占用心跳（探测失败也算还在线）
        touch_owner(&mut g, viewer_id);
    }
    let raw = status_remote(st).await?;
    let raw_pos = raw.position_ms;
    let now = now_ms();
    let mut g = st.xiaomi.lock().await;
    let music_api = uses_music_api(&g.cfg.device_model);
    let fetched = g.last_cast.as_ref().map(|x| x.fetched_at > 0).unwrap_or(false);
    let status = normalize_status(&mut g, raw, music_api);
    // 把实测进度同步回 last_cast（只在新流确实已开始播放后，避免把起播前的占位状态当真实进度）：
    //  - 必须音箱确实回报了位置（raw_pos > 0）：offset_ms > 0 时 normalize_status 会把 0 位置填成 offset_ms，
    //    若据此回写会把 started_at / paused_ms 永远锁死在 offset_ms，进度再也不前进；
    //  - 音箱侧自己暂停（语音 / 按键）：暂停位置写入 paused_ms；
    //  - 播放中：paused_ms 跟着实际进度走、started_at 换算为「现在 - 实际位置」。
    if should_sync_last_cast_progress(raw_pos, &status, fetched) {
        if let Some(x) = g.last_cast.as_mut() {
            sync_last_cast_progress(x, status.position_ms, status.playing, now);
        }
    }
    g.last_status = Some(status.clone());
    touch_owner(&mut g, viewer_id);
    // serverNow：客户端用它做时间基准（推进歌曲时钟 / 判播完），不再拿本机时钟直接对比服务端时间戳
    Ok(json!({ "status": status, "lastCast": g.last_cast, "queue": g.queue, "serverNow": now }))
}

// ---------------------------------------------------------------- 服务端托管流转队列（1.0.11+）
//
// 设计：客户端「开始流转 / 手动切歌」调用 `POST /api/v1/cast/queue` 上传整份队列并把当前曲推给音箱；
// 此后切歌由服务端后台循环（每 ~1.2s）独立完成——复用 `normalize_status` 与客户端同构的「可冻结歌曲时钟」
// 判定自然播完，再按播放模式选下一首并 `push_cast_inner`。手机息屏、省电限制、杀后台、网页关闭都不影响连播。
// 音箱在播其它内容（`playing && !is_ours`）时只把 `queue.active` 置为 false 并停止自动切歌，绝不抢音箱。

const CAST_QUEUE_MAX_TRACKS: usize = 10_000;
const CAST_QUEUE_FROZEN_MS: i64 = 4000;
const CAST_QUEUE_LOOP_MS: u64 = 1200;

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CastQueue {
    pub track_ids: Vec<String>,
    pub index: usize,
    /// "list"（列表循环）| "one"（单曲循环）| "shuffle"（随机播放）
    pub mode: String,
    pub user_id: String,
    pub user_name: String,
    pub active: bool,
    pub updated_at: i64,
    #[serde(default)]
    pub revision: u64,
}

/// 托管循环用的可冻结歌曲时钟（字段含义与四端 `castSync` 完全对应）
#[derive(Clone, Debug, Default)]
pub struct QueueClock {
    pub token: String,
    /// 当前流的片段偏移（`last_cast.offset_ms`；断点续播重推同 token 片段时用于检测流已换）
    pub offset_ms: i64,
    pub pos_base: i64,
    pub last_tick_ms: i64,
    pub playing: bool,
    pub anchored: bool,
    pub duration_ms: i64,
    pub last_rep_pos: i64,
    pub last_rep_at: i64,
    pub frozen: bool,
    pub ended_token: String,
    pub ended_at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
enum QueueClockStep {
    Continue,
    Ended,
    OccupiedByOther,
}

fn normalize_queue_mode(mode: &str) -> String {
    match mode {
        "one" | "RepeatOne" => "one".into(),
        "shuffle" | "Shuffle" => "shuffle".into(),
        _ => "list".into(),
    }
}

fn reset_queue_clock(clock: &mut QueueClock, token: &str, pos_ms: i64, dur_ms: i64, offset_ms: i64, now: i64) {
    *clock = QueueClock {
        token: token.to_string(),
        offset_ms,
        pos_base: pos_ms.max(0),
        last_tick_ms: now,
        playing: false,
        anchored: false,
        duration_ms: dur_ms.max(0),
        last_rep_pos: 0,
        last_rep_at: 0,
        frozen: false,
        ended_token: String::new(),
        ended_at_ms: 0,
    };
}

/// 纯函数：托管队列的下一首下标（单曲循环回当前首；随机挑一首不同于当前的；列表首尾循环；单曲非单曲循环重复第 0 首）
fn queue_next_index(len: usize, index: usize, mode: &str) -> Option<usize> {
    if len == 0 {
        return None;
    }
    let cur = index.min(len - 1);
    match normalize_queue_mode(mode).as_str() {
        "one" => Some(cur),
        "shuffle" => {
            if len <= 1 {
                return Some(0);
            }
            let bytes = uuid::Uuid::new_v4().into_bytes();
            let r = (u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]) as usize) % (len - 1);
            Some(if r >= cur { r + 1 } else { r })
        }
        _ => Some((cur + 1) % len),
    }
}

/// 纯函数：把一次归一化后的音箱状态套进可冻结歌曲时钟（规则与四端 `castApplyLive` 一致，但不做任何推流动作）。
/// 推进时间用服务端两次调用间的 `now` 差值（服务端本地单调时钟源 `now_ms()`），暂停 / 冻结 / 未起播时时钟不走。
fn queue_clock_step(cs: &mut QueueClock, stt: &CastStatusInfo, dur_hint: i64, now: i64) -> QueueClockStep {
    let elapsed = if cs.last_tick_ms > 0 && now >= cs.last_tick_ms { now - cs.last_tick_ms } else { 0 };
    cs.last_tick_ms = now;
    let spk_dur = stt.duration_ms;
    if spk_dur > 5000 && spk_dur < 10_800_000 {
        cs.duration_ms = spk_dur;
    }
    let dur = if cs.duration_ms > 0 { cs.duration_ms } else { dur_hint };
    let reported_pos = stt.position_ms.max(0);
    let ours = stt.playing && stt.is_ours;
    let clamp = |v: i64| if dur > 0 { v.clamp(0, dur) } else { v.max(0) };
    let pos_usable = reported_pos > 0 && (dur <= 0 || reported_pos <= dur + 5000);
    let cur_pos = if pos_usable { reported_pos } else { 0 };
    let prev_rep_pos = cs.last_rep_pos;
    // 先更新位置读数与冻结标记，再决定是否推进墙上时钟（避免冻结那一拍先多推几秒而越过曲尾）
    if ours && pos_usable {
        if reported_pos != cs.last_rep_pos {
            cs.frozen = false;
            cs.last_rep_pos = reported_pos;
            cs.last_rep_at = now;
        } else if cs.last_rep_pos > 0 && !cs.frozen && cs.last_rep_at > 0 && now - cs.last_rep_at >= CAST_QUEUE_FROZEN_MS {
            cs.frozen = true;
        }
    }
    let frozen = cs.frozen && ours;
    if cs.playing && cs.anchored && !frozen {
        cs.pos_base += elapsed;
    }
    if ours && !frozen {
        if !cs.anchored {
            cs.anchored = true;
            cs.playing = true;
            cs.pos_base = cur_pos;
            cs.last_rep_pos = cur_pos;
            cs.last_rep_at = if cur_pos > 0 { now } else { 0 };
        } else if !cs.playing {
            cs.playing = true;
            cs.frozen = false;
            cs.last_rep_pos = cur_pos;
            cs.last_rep_at = if cur_pos > 0 { now } else { 0 };
            if cur_pos > 0 {
                cs.pos_base = clamp(cur_pos);
            }
        } else if pos_usable && reported_pos != prev_rep_pos {
            // 已锚定播放中：实测位置一变就对齐（不夹到 dur，曲尾外溢用于判播完）
            cs.pos_base = reported_pos;
        }
        // 墙上时钟最多领先实测位置 1.5s：防止位置卡住但 4s 冻结阈值未到期间多走越界误切歌
        if pos_usable && cur_pos > 0 {
            cs.pos_base = cs.pos_base.min(cur_pos + 1500);
        }
        if dur > 0 && cs.pos_base >= dur + 1500 {
            return QueueClockStep::Ended;
        }
    } else if frozen {
        // 位置冻结：直接对齐实测位置再判是否已到曲尾（不叠加冻结期间的墙上时间）
        if cur_pos > 0 {
            cs.pos_base = cur_pos;
        }
        if dur > 0 && cs.pos_base >= dur + 1500 {
            return QueueClockStep::Ended;
        }
        cs.playing = false;
        cs.anchored = true;
    } else if stt.status == 2 {
        cs.playing = false;
        cs.anchored = true;
        if cur_pos > 0 {
            cs.pos_base = clamp(cur_pos);
        }
        cs.last_rep_pos = 0;
        cs.last_rep_at = 0;
        cs.frozen = false;
    } else if stt.playing && !stt.is_ours {
        return QueueClockStep::OccupiedByOther;
    } else if !cs.anchored {
        // 刚推流音箱还没开始：保持乐观播放态，时钟不走，不判播完
    } else if cs.playing {
        let ended = dur > 0 && (cs.pos_base >= dur - 1500 || (reported_pos > 0 && reported_pos >= dur - 1500));
        if ended {
            return QueueClockStep::Ended;
        }
        cs.playing = false;
        cs.last_rep_pos = 0;
        cs.last_rep_at = 0;
        cs.frozen = false;
    } else {
        cs.last_rep_pos = 0;
        cs.last_rep_at = 0;
        cs.frozen = false;
    }
    QueueClockStep::Continue
}

fn save_queue_to_disk(g: &XiaomiState) -> Result<(), String> {
    match &g.queue {
        Some(q) => {
            let text = serde_json::to_string_pretty(q).map_err(|e| format!("序列化托管队列失败：{e}"))?;
            g.save_json("cast-queue.json", &text)
        }
        None => match std::fs::remove_file(g.data_dir.join("cast-queue.json")) {
            Ok(()) => Ok(()),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
            Err(e) => Err(format!("删除托管队列失败：{e}")),
        },
    }
}

fn clear_cast_queue_locked(g: &mut XiaomiState) -> Result<(), String> {
    // 先删除持久化记录，再修改内存状态；删除失败时保留原队列，避免“内存已清、重启又恢复”。
    if let Err(e) = std::fs::remove_file(g.data_dir.join("cast-queue.json")) {
        if e.kind() != std::io::ErrorKind::NotFound {
            return Err(format!("删除托管队列失败：{e}"));
        }
    }
    g.queue = None;
    g.queue_clock = QueueClock::default();
    g.queue_net_fails = 0;
    Ok(())
}

fn queue_user_cast_allowed(st: &AppState, user_id: &str) -> bool {
    use rusqlite::OptionalExtension;
    st.db
        .call(|c| {
            c.query_row("SELECT is_owner, cast_enabled FROM users WHERE id = ?1", [user_id], |r| {
                Ok(r.get::<_, i64>(0)? != 0 || r.get::<_, i64>(1)? != 0)
            })
            .optional()
        })
        .ok()
        .flatten()
        .unwrap_or(false)
}

/// 设置/同步服务端托管队列（`POST /api/v1/cast/queue`）。
/// `play_now = true`：先把 `track_ids[index]` 推给音箱，成功后保存队列并开启自动连播，返回与 `/cast/play` 同构的推流结果 + `queue`；
/// `play_now = false`：只同步队列内容 / 下标 / 播放模式（不打扰正在播放的歌），返回 `{ ok, queue }`。
#[allow(clippy::too_many_arguments)]
pub async fn set_cast_queue(
    st: &AppState,
    user_id: &str,
    user_name: &str,
    raw_track_ids: Vec<String>,
    mut index: usize,
    current_track_id: &str,
    mode: &str,
    play_now: bool,
) -> Result<Value, String> {
    let mut track_ids: Vec<String> = Vec::new();
    for id in raw_track_ids {
        let t = id.trim();
        if !t.is_empty() {
            track_ids.push(t.to_string());
            if track_ids.len() >= CAST_QUEUE_MAX_TRACKS {
                break;
            }
        }
    }
    if track_ids.is_empty() {
        return Err("播放队列为空".into());
    }
    if index >= track_ids.len() {
        index = track_ids.len() - 1;
    }
    if !play_now && !current_track_id.is_empty() {
        if let Some(p) = track_ids.iter().position(|id| id == current_track_id) {
            index = p;
        }
    }
    let mode = normalize_queue_mode(mode);
    check_cast_available(st, user_id).await?;

    if !play_now {
        let _op = CAST_OP.lock().await;
        let mut g = st.xiaomi.lock().await;
        if let Some(o) = g.active_owner() {
            if o.user_id != user_id {
                return Err(format!("小爱音箱正由「{}」推送中，等对方结束推送后再试", o.name));
            }
        }
        let active = g.queue.as_ref().map(|q| q.active).unwrap_or(true);
        let q = CastQueue {
            track_ids,
            index,
            mode,
            user_id: user_id.to_string(),
            user_name: user_name.to_string(),
            active,
            updated_at: now_ms(),
            revision: g.queue.as_ref().map(|q| q.revision.wrapping_add(1)).unwrap_or(1),
        };
        let previous = g.queue.replace(q.clone());
        if let Err(e) = save_queue_to_disk(&g) {
            g.queue = previous;
            return Err(e);
        }
        return Ok(json!({ "ok": true, "queue": q }));
    }

    let track_id = track_ids[index].clone();
    let media = issue_media(st, &track_id).await?;
    if media.transcode {
        ensure_media_ready(st, &media).await?;
    }
    let base = public_base(st).await;
    let url = format!("{base}/api/v1/cast/audio/{}", media.token);
    let out = push_cast(st, &media, &url, user_id, user_name).await?;
    let mut q = CastQueue {
        track_ids,
        index,
        mode,
        user_id: user_id.to_string(),
        user_name: user_name.to_string(),
        active: true,
        updated_at: now_ms(),
        revision: 1,
    };
    {
        let mut g = st.xiaomi.lock().await;
        q.revision = g.queue.as_ref().map(|old| old.revision.wrapping_add(1)).unwrap_or(1);
        let previous = g.queue.replace(q.clone());
        if let Err(e) = save_queue_to_disk(&g) {
            g.queue = previous;
            return Err(e);
        }
        reset_queue_clock(&mut g.queue_clock, &out.last_cast.token, 0, out.last_cast.duration_ms, out.last_cast.offset_ms, now_ms());
        g.queue_net_fails = 0;
        g.queue_last_action_ms = now_ms();
    }
    Ok(json!({
        "ok": true,
        "url": url,
        "format": media.format,
        "transcode": media.transcode,
        "deviceName": out.device_name,
        "lastCast": out.last_cast,
        "status": out.status,
        "queue": q,
    }))
}

/// 只关闭服务端自动切歌并清空托管队列，不停音箱当前播放（`DELETE /api/v1/cast/queue`）
pub async fn clear_cast_queue_api(st: &AppState, user_id: &str, is_admin: bool) -> Result<(), String> {
    let mut g = st.xiaomi.lock().await;
    if let Some(o) = g.active_owner() {
        if o.user_id != user_id && !is_admin {
            return Err(format!("小爱音箱正由「{}」推送中", o.name));
        }
    }
    clear_cast_queue_locked(&mut g)?;
    Ok(())
}

/// 后台托管循环入口（在服务端启动时 spawn 一次）：无活跃队列时仅每 2 秒做一次本地内存检查，不访问小米云。
pub fn spawn_cast_queue_supervisor(st: AppState) {
    tokio::spawn(async move {
        loop {
            let active = st.xiaomi.lock().await.queue.as_ref().map(|q| q.active).unwrap_or(false);
            if !active {
                tokio::time::sleep(Duration::from_millis(2000)).await;
                continue;
            }
            queue_supervisor_tick(&st).await;
            tokio::time::sleep(Duration::from_millis(CAST_QUEUE_LOOP_MS)).await;
        }
    });
}

struct QueuePushJob {
    track_id: String,
    index: usize,
    user_id: String,
    user_name: String,
    revision: u64,
    /// true = 服务重启后 last_cast 丢失时恢复当前曲（不改队列下标）
    resume_current: bool,
}

async fn queue_supervisor_tick(st: &AppState) {
    // 持有 CAST_OP 串行所有流转控制操作（推流 / 暂停 / 继续 / 停止），防止后台自动切歌与用户手动点歌并发交错
    let _op = CAST_OP.lock().await;
    {
        let g = st.xiaomi.lock().await;
        if !g.queue.as_ref().map(|q| q.active).unwrap_or(false) || !g.logged_in() {
            return;
        }
    }
    let raw = match status_remote(st).await {
        Ok(r) => {
            st.xiaomi.lock().await.queue_net_fails = 0;
            r
        }
        Err(e) => {
            let mut g = st.xiaomi.lock().await;
            g.queue_net_fails = g.queue_net_fails.saturating_add(1);
            if g.queue_net_fails % 15 == 1 {
                tracing::warn!("小爱队列托管：读取音箱状态失败（累计 {} 次）：{}", g.queue_net_fails, e);
            }
            return;
        }
    };
    let now = now_ms();
    let job: Option<QueuePushJob> = 'decide: {
        let mut g = st.xiaomi.lock().await;
        let Some(q) = g.queue.clone().filter(|q| q.active) else { break 'decide None };
        if q.track_ids.is_empty() {
            break 'decide None;
        }
        if g.last_cast.is_none() {
            // 服务重启等导致内存会话丢失：音箱空闲时才恢复队列当前曲（不顶掉别人正在放的内容）
            if !raw.playing && now - g.queue_last_action_ms >= 30_000 {
                let idx = q.index.min(q.track_ids.len() - 1);
                g.queue_last_action_ms = now;
                break 'decide Some(QueuePushJob {
                    track_id: q.track_ids[idx].clone(),
                    index: idx,
                    user_id: q.user_id.clone(),
                    user_name: q.user_name.clone(),
                    revision: q.revision,
                    resume_current: true,
                });
            }
            break 'decide None;
        }
        let music_api = uses_music_api(&g.cfg.device_model);
        let raw_pos = raw.position_ms;
        let status = normalize_status(&mut g, raw, music_api);
        let fetched = g.last_cast.as_ref().map(|x| x.fetched_at > 0).unwrap_or(false);
        if should_sync_last_cast_progress(raw_pos, &status, fetched) {
            if let Some(x) = g.last_cast.as_mut() {
                sync_last_cast_progress(x, status.position_ms, status.playing, now);
            }
        }
        g.last_status = Some(status.clone());
        touch_owner(&mut g, &q.user_id);

        let lc = g.last_cast.clone().unwrap();
        // token 或续播偏移变化（含 resume_cast 重推片段、其它端手动推了新曲）：重置时钟基线，跟随服务端实际在播的曲目
        if g.queue_clock.token != lc.token || g.queue_clock.offset_ms != lc.offset_ms {
            let prev_token = g.queue_clock.token.clone();
            reset_queue_clock(&mut g.queue_clock, &lc.token, lc.paused_ms, lc.duration_ms, lc.offset_ms, now);
            if prev_token != lc.token && q.track_ids.get(q.index).map(|id| id != &lc.track_id).unwrap_or(true) {
                if let Some(p) = q.track_ids.iter().position(|id| id == &lc.track_id) {
                    let mut ng = q.clone();
                    ng.index = p;
                    ng.updated_at = now;
                    let prev = g.queue.replace(ng);
                    if let Err(e) = save_queue_to_disk(&g) {
                        g.queue = prev;
                        tracing::error!("托管队列持久化失败，恢复旧队列：{e}");
                    }
                }
            }
        }
        // 新流尚未被音箱取走时 normalize_status 返回「未起播」占位状态，时钟保持不动
        let step = if !fetched && !lc.halted {
            QueueClockStep::Continue
        } else {
            queue_clock_step(&mut g.queue_clock, &status, lc.duration_ms, now)
        };
        match step {
            QueueClockStep::Continue => {}
            QueueClockStep::OccupiedByOther => {
                if let Some(mut cur) = g.queue.clone() {
                    cur.active = false;
                    cur.updated_at = now;
                    let prev = g.queue.replace(cur);
                    if let Err(e) = save_queue_to_disk(&g) {
                        g.queue = prev;
                        tracing::error!("托管队列停用状态持久化失败，恢复旧队列：{e}");
                    } else {
                        tracing::info!("小爱队列托管：音箱开始播放其它内容，已停止自动连播（不抢占音箱）");
                    }
                }
            }
            QueueClockStep::Ended => {
                let cs = &mut g.queue_clock;
                // 同一次推流 20 秒内只触发一次自动切歌（推流失败也有退避，避免反复重推同一首）
                if cs.ended_token != lc.token || now - cs.ended_at_ms >= 20_000 {
                    cs.ended_token = lc.token.clone();
                    cs.ended_at_ms = now;
                    if now - g.queue_last_action_ms >= 3000 {
                        if let Some(next_idx) = queue_next_index(q.track_ids.len(), q.index, &q.mode) {
                            let idx = next_idx.min(q.track_ids.len() - 1);
                            g.queue_last_action_ms = now;
                            break 'decide Some(QueuePushJob {
                                track_id: q.track_ids[idx].clone(),
                                index: idx,
                                user_id: q.user_id.clone(),
                                user_name: q.user_name.clone(),
                                revision: q.revision,
                                resume_current: false,
                            });
                        }
                    }
                }
            }
        }
        break 'decide None;
    };

    let Some(job) = job else { return };
    if !queue_user_cast_allowed(st, &job.user_id) {
        let mut g = st.xiaomi.lock().await;
        if let Some(mut cur) = g.queue.clone() {
            cur.active = false;
            cur.updated_at = now_ms();
            let prev = g.queue.replace(cur);
            if let Err(e) = save_queue_to_disk(&g) {
                g.queue = prev;
                tracing::error!("托管队列停用状态持久化失败，恢复旧队列：{e}");
            }
        }
        return;
    }
    let pushed = async {
        let media = issue_media(st, &job.track_id).await?;
        if media.transcode {
            ensure_media_ready(st, &media).await?;
        }
        let base = public_base(st).await;
        let url = format!("{base}/api/v1/cast/audio/{}", media.token);
        push_cast_inner(st, &media, &url, &job.user_id, &job.user_name).await
    }
    .await;
    match pushed {
        Ok(out) => {
            tracing::info!("小爱队列托管：{} → 推下一首「{}」", if job.resume_current { "恢复会话" } else { "自动切歌" }, out.last_cast.title);
            let mut g = st.xiaomi.lock().await;
            // 推流期间队列可能被 clear（不会，因为 CAST_OP 全程持有）；防御性再确认属主一致
            if g.queue.as_ref().map(|q| q.user_id == job.user_id && q.revision == job.revision).unwrap_or(false) {
                reset_queue_clock(&mut g.queue_clock, &out.last_cast.token, 0, out.last_cast.duration_ms, out.last_cast.offset_ms, now_ms());
                if let Some(mut cur) = g.queue.clone() {
                    if !job.resume_current {
                        cur.index = job.index.min(cur.track_ids.len().saturating_sub(1));
                    }
                    cur.updated_at = now_ms();
                    g.queue = Some(cur);
                    if let Err(e) = save_queue_to_disk(&g) {
                        tracing::error!("托管队列持久化失败：{e}");
                    }
                }
            }
        }
        Err(e) => {
            tracing::warn!("小爱队列托管：自动推流「{}」失败：{}", job.track_id, e);
            let mut g = st.xiaomi.lock().await;
            if e.contains("正由「") || e.contains("推送中") {
                if let Some(mut cur) = g.queue.clone() {
                    cur.active = false;
                    cur.updated_at = now_ms();
                    g.queue = Some(cur);
                    if let Err(e) = save_queue_to_disk(&g) {
                        tracing::error!("托管队列持久化失败：{e}");
                    }
                }
            } else {
                // 失败退避：把上次动作时间往后推 15 秒，避免立即反复重试
                g.queue_last_action_ms = now_ms() + 15_000;
            }
        }
    }
}

/// 本地快照（不访问小米云端）：设置页/弹层首屏/各端占用状态轮询用；`castLock` 告诉前端音箱是否被别人占用
pub async fn snapshot(st: &AppState, viewer_id: &str, viewer_is_admin: bool) -> Value {
    let g = st.xiaomi.lock().await;
    let lock = match g.active_owner() {
        Some(o) => {
            let mine = o.user_id == viewer_id;
            json!({ "busy": true, "mine": mine, "name": o.name, "sinceMs": o.since_ms, "canForce": viewer_is_admin && !mine })
        }
        None => json!({ "busy": false, "mine": false, "name": "", "sinceMs": 0, "canForce": false }),
    };
    json!({
        "configured": g.configured(),
        "loggedIn": g.logged_in(),
        "loginMode": if g.cfg.login_mode == "qr" { "qr" } else { "password" },
        "account": g.account_label(),
        "deviceId": g.cfg.device_id,
        "deviceName": g.cfg.device_name,
        "deviceModel": g.cfg.device_model,
        "volumeFloor": volume_floor(&g.cfg.device_model),
        "castBaseOverride": g.cfg.cast_base,
        "lastCast": g.last_cast,
        "status": g.last_status,
        "castLock": lock,
        "queue": g.queue,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resume_and_volume_helpers() {
        assert_eq!(volume_floor("L17A"), 1);
        assert_eq!(volume_floor("l17a"), 1);
        assert_eq!(volume_floor("LX06"), 7);
        assert_eq!(volume_floor("OH2P"), 6);
        assert_eq!(volume_floor("LX5A"), 13);
        assert_eq!(volume_floor("S12"), 2);
        assert_eq!(volume_floor("UNKNOWN"), 12);
        assert_eq!(strip_from_param("http://h:1/api/v1/cast/audio/abc"), "http://h:1/api/v1/cast/audio/abc");
        assert_eq!(strip_from_param("http://h:1/api/v1/cast/audio/abc?from=1234"), "http://h:1/api/v1/cast/audio/abc");
        assert_eq!(strip_from_param("http://h:1/a?x=1&from=22&y=2"), "http://h:1/a?x=1&y=2");
    }

    #[test]
    fn ours_detection_by_model() {
        // Music API 型号：哨兵 audio_id 或空 audio_id + 推过流
        assert!(status_is_ours(OUR_AUDIO_ID, 1, false, true));
        assert!(status_is_ours("", 1, true, true));
        assert!(status_is_ours("", 2, true, true));
        assert!(!status_is_ours("", 0, true, true));
        assert!(!status_is_ours("other_audio", 1, true, true));
        // URL 推流型号：不按 audio_id 判，只看推过流 + 播放/暂停
        assert!(status_is_ours("", 1, true, false));
        assert!(status_is_ours("own_audio_id", 1, true, false));
        assert!(status_is_ours("own_audio_id", 2, true, false));
        assert!(!status_is_ours("own_audio_id", 0, true, false));
        assert!(!status_is_ours("", 1, false, false));
    }

    #[test]
    fn progress_sync_and_fetch_gate() {
        let mut lc = LastCast {
            track_id: "t".into(),
            title: String::new(),
            artist: String::new(),
            format: "mp3".into(),
            token: "tok".into(),
            url: String::new(),
            started_at: 1_000,
            duration_ms: 200_000,
            halted: false,
            soft_paused: false,
            paused_ms: 0,
            offset_ms: 0,
            fetched_at: 0,
        };
        // 还没来取流：宽限期内为「未起播」（不是超时）
        assert_eq!(cast_fetch_gate(&lc, 5_000), Err(true));
        assert_eq!(cast_fetch_gate(&lc, 1_000 + CAST_START_GRACE_MS), Err(true));
        assert_eq!(cast_fetch_gate(&lc, 1_000 + CAST_START_GRACE_MS + 1), Err(false));
        // 续播片段（offset_ms > 0）：宽限期从这次流的实际起推时刻（started_at + offset_ms）起算，
        // 不能让 offset 把「已过时间」撑大成超时
        lc.offset_ms = 61_234;
        lc.started_at = 100_000 - 61_234; // 刚按暂停位置重推：整首位置 0 对应 38766, 片段从 61234 起
        assert_eq!(cast_fetch_gate(&lc, 100_000 + 5_000), Err(true));
        assert_eq!(cast_fetch_gate(&lc, 100_000 + CAST_START_GRACE_MS), Err(true));
        assert_eq!(cast_fetch_gate(&lc, 100_000 + CAST_START_GRACE_MS + 1), Err(false));
        lc.offset_ms = 0;
        lc.started_at = 1_000;
        lc.fetched_at = 2_000;
        assert_eq!(cast_fetch_gate(&lc, 999_999), Ok(()));
        // 播放中：paused_ms 跟实际位置走，started_at 换算成「现在 - 位置」
        sync_last_cast_progress(&mut lc, 42_500, true, 100_000);
        assert_eq!(lc.paused_ms, 42_500);
        assert_eq!(lc.started_at, 57_500);
        // 暂停（音箱侧 / 语音打断）：只更新暂停位置，不动 started_at
        sync_last_cast_progress(&mut lc, 60_000, false, 200_000);
        assert_eq!(lc.paused_ms, 60_000);
        assert_eq!(lc.started_at, 57_500);
        // 位置越界夹在 [0, 时长]
        sync_last_cast_progress(&mut lc, 999_999, true, 10_000);
        assert_eq!(lc.paused_ms, 200_000);
        sync_last_cast_progress(&mut lc, -5, false, 10_000);
        assert_eq!(lc.paused_ms, 0);
        // 未起播占位：不播放、不算我们的、位置 0（客户端保持乐观界面但不开始走时钟）
        let st = cast_not_started_status(33);
        assert_eq!((st.status, st.playing, st.is_ours, st.position_ms, st.volume), (0, false, false, 0, 33));
    }

    #[test]
    fn adaptive_push_api_candidates_and_synthetic_position_guard() {
        // 非 Music API 型号只用 url；Music API 型号未学习默认 music → music_type → url；学习后记忆优先且不重复
        assert_eq!(push_api_candidates("LX01", None), vec!["url"]);
        assert_eq!(push_api_candidates("LX06", None), vec!["music", "music_type", "url"]);
        assert_eq!(push_api_candidates("L17A", Some("music_type")), vec!["music_type", "music", "url"]);
        assert_eq!(push_api_candidates("L17A", Some("url")), vec!["url", "music", "music_type"]);
        assert_eq!(push_api_candidates("L17A", Some("bogus")), vec!["music", "music_type", "url"]);

        // 歌曲详情判定：匿名循环态只有 status/volume/loop_type 不算有详情
        assert!(!info_has_song_detail(&json!({ "status": 1, "volume": 7, "loop_type": 1 })));
        assert!(!info_has_song_detail(&json!({ "status": 1, "play_song_detail": {} })));
        assert!(info_has_song_detail(&json!({ "status": 1, "play_song_detail": { "audio_id": "1732418460076477549", "position": 299, "duration": 262240 } })));
        assert_eq!(value_i64(&json!("1234")), 1234);
        assert_eq!(value_i64(&json!(1234)), 1234);

        // 音箱未回报原始位置（raw_pos_ms == 0）：即使归一化按 offset_ms 填了 position_ms，也不允许回写 last_cast
        let synth = CastStatusInfo { status: 1, playing: true, is_ours: true, position_ms: 45_225, duration_ms: 586_640, volume: 16, audio_id: String::new() };
        assert!(!should_sync_last_cast_progress(0, &synth, true));
        // 未取流 / 非我们的流 / 位置 0 同样不回写
        assert!(!should_sync_last_cast_progress(46_000, &synth, false));
        let other = CastStatusInfo { is_ours: false, ..synth.clone() };
        assert!(!should_sync_last_cast_progress(46_000, &other, true));
        // 音箱确实回报了位置：正常回写
        assert!(should_sync_last_cast_progress(46_000, &synth, true));
    }

    #[test]
    fn qr_helpers() {
        assert!(qr_magic_ok(b"\x89PNG\r\n\x1a\n\0\0"));
        assert!(qr_magic_ok(&[0xFF, 0xD8, 0xFF, 0xE0, 0]));
        assert!(qr_magic_ok(b"RIFF\0\0\0\0WEBPVP8 "));
        assert!(!qr_magic_ok(b"<html>not an image</html>"));
        assert!(!qr_magic_ok(b""));
        assert_eq!(mask_user_id("33445566"), "33****66");
        assert_eq!(mask_user_id("123"), "****");
    }

    #[test]
    fn crypto_vectors() {
        assert_eq!(md5_upper_hex("123456"), "E10ADC3949BA59ABBE56E057F20F883E");
        assert_eq!(client_sign("1234567890123456789", "ssecurity=abcXYZ"), "iabvYNFAlw+G4ohe6OjfHFin9p8=");
        assert_eq!(percent_encode("a b+c/="), "a%20b%2Bc%2F%3D");
    }

    #[test]
    fn nonce_and_cookie_parsing() {
        let raw = r#"&&&START&&&{"code":0,"nonce":1234567890123456789,"ssecurity":"abcXYZ","location":"https://x"}"#;
        assert_eq!(extract_big_nonce(raw).as_deref(), Some("1234567890123456789"));
        assert_eq!(strip_xiaomi_prefix(raw).chars().take(1).collect::<String>(), "{");
        assert_eq!(parse_set_cookie("serviceToken=abc123; Path=/; HttpOnly"), Some(("serviceToken".into(), "abc123".into())));
        assert_eq!(parse_set_cookie("ick=; Path=/"), None);
        assert_eq!(parse_set_cookie("noequals"), None);
    }

    #[test]
    fn playback_plan_matches_jukebox() {
        let d = DIRECT_FORMATS;
        assert_eq!(plan_playback("MP3", "mp3", d, None, false), PlayPlan { play_ext: "mp3".into(), transcode: false, target: "mp3".into() });
        assert_eq!(plan_playback("FLAC", "flac", d, None, false), PlayPlan { play_ext: "flac".into(), transcode: false, target: "flac".into() });
        assert_eq!(plan_playback("M4A", "aac", d, None, false), PlayPlan { play_ext: "m4a".into(), transcode: false, target: "m4a".into() });
        // ALAC 容器必须转码，且是转无损 FLAC
        assert_eq!(plan_playback("M4A", "alac", d, None, false), PlayPlan { play_ext: "flac".into(), transcode: true, target: "flac".into() });
        assert_eq!(plan_playback("APE", "ape", d, None, false).target, "flac");
        assert_eq!(plan_playback("WAV", "pcm", d, None, false).target, "flac");
        // 有损非直通源 → mp3
        assert_eq!(plan_playback("OGG", "vorbis", d, None, false), PlayPlan { play_ext: "mp3".into(), transcode: true, target: "mp3".into() });
        assert_eq!(plan_playback("AAC", "aac", d, None, false).target, "mp3");
        // 设备拒过 FLAC：无损也退 mp3
        assert_eq!(plan_playback("M4A", "alac", d, None, true).target, "mp3");
        assert_eq!(mask_account("13800138000"), "138****00");
        assert_eq!(mask_account(""), "");
    }

    #[test]
    fn queue_next_index_modes() {
        assert_eq!(queue_next_index(0, 0, "list"), None);
        assert_eq!(queue_next_index(3, 2, "list"), Some(0));
        assert_eq!(queue_next_index(3, 1, "list"), Some(2));
        assert_eq!(queue_next_index(3, 1, "one"), Some(1));
        assert_eq!(queue_next_index(1, 0, "list"), Some(0));
        assert_eq!(queue_next_index(1, 0, "one"), Some(0));
        assert_eq!(queue_next_index(1, 0, "shuffle"), Some(0));
        for _ in 0..100 {
            let i = queue_next_index(5, 2, "shuffle").unwrap();
            assert!((0..5).contains(&i) && i != 2);
        }
        assert_eq!(normalize_queue_mode("RepeatOne"), "one");
        assert_eq!(normalize_queue_mode("Shuffle"), "shuffle");
        assert_eq!(normalize_queue_mode("unknown"), "list");
    }

    #[test]
    fn queue_clock_freeze_resume_and_end() {
        let dur = 20_000;
        let st = |status: i64, playing: bool, ours: bool, pos: i64| CastStatusInfo {
            status,
            playing,
            is_ours: ours,
            position_ms: pos,
            duration_ms: dur,
            volume: 20,
            audio_id: String::new(),
        };
        let mut cs = QueueClock::default();
        reset_queue_clock(&mut cs, "t1", 0, dur, 0, 1000);
        // 1) 未起播（position=0）：经过 10 秒时钟也不走，不判播完
        assert_eq!(queue_clock_step(&mut cs, &st(0, false, false, 0), dur, 11_000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 0);
        // 2) 起播在 10s：首次锚定，pos_base = 10000
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 10_000), dur, 12_000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 10_000);
        assert!(cs.anchored && cs.playing);
        // 3) 位置前进一步：对齐 12s
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 12_000), dur, 14_000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 12_000);
        // 4) 位置卡在 12s 不动：满 4s 判冻结后时钟直接对齐回实测位置 12s（不空走累加）
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 12_000), dur, 17_000), QueueClockStep::Continue);
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 12_000), dur, 18_100), QueueClockStep::Continue);
        assert!(cs.frozen && !cs.playing);
        assert_eq!(cs.pos_base, 12_000);
        // 5) 语音打断 / 冻结持续 30 秒：只停在 12s，绝不切歌
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 12_000), dur, 48_100), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 12_000);
        // 6) 恢复播放（位置从 12s 前进到 12.5s）：从当前位置续走，不补算冻结时长
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 12_500), dur, 49_000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 12_500);
        assert!(cs.playing);
        // 7) 中途突然停止（远未到曲尾）：判为暂停，不切歌
        assert_eq!(queue_clock_step(&mut cs, &st(0, false, false, 0), dur, 50_000), QueueClockStep::Continue);
        assert!(!cs.playing);
        // 8) 显式暂停（status=2）：继续观察
        assert_eq!(queue_clock_step(&mut cs, &st(2, false, true, 12_800), dur, 51_000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 12_800);
        // 9) 音箱开始播别人的内容：上报被占用
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, false, 3000), dur, 52_000), QueueClockStep::OccupiedByOther);
        // 10) 恢复播放第一拍：位置夹到曲长不判播完；下一拍实测位置越过曲尾 + 1.5s（播放中不夹取）判自然播完
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 21_600), dur, 53_000), QueueClockStep::Continue);
        assert_eq!(queue_clock_step(&mut cs, &st(1, true, true, 21_700), dur, 54_000), QueueClockStep::Ended);
    }

    #[test]
    fn queue_clock_freezes_even_if_stuck_from_first_sample() {
        let dur = 5042;
        let st = |status: i64, pos: i64| CastStatusInfo {
            status, playing: status == 1, is_ours: status == 1, position_ms: pos, duration_ms: dur, volume: 20, audio_id: String::new(),
        };
        let mut cs = QueueClock::default();
        reset_queue_clock(&mut cs, "tX", 0, dur, 0, 1000);
        // 第一拍采样到位置就在 2000，随后一直卡在 2000：4 秒后即判冻结，时钟停在 2000 不空走
        assert_eq!(queue_clock_step(&mut cs, &st(1, 2000), dur, 2000), QueueClockStep::Continue);
        assert_eq!(queue_clock_step(&mut cs, &st(1, 2000), dur, 5000), QueueClockStep::Continue);
        assert_eq!(queue_clock_step(&mut cs, &st(1, 2000), dur, 6200), QueueClockStep::Continue);
        assert!(cs.frozen && !cs.playing);
        assert_eq!(cs.pos_base, 2000);
        assert_eq!(queue_clock_step(&mut cs, &st(1, 2000), dur, 20000), QueueClockStep::Continue);
        assert_eq!(cs.pos_base, 2000);
    }

    #[test]
    fn queue_clock_never_false_ends_when_position_stalls_near_end() {
        let dur = 5042;
        let st = |pos: i64| CastStatusInfo {
            status: 1, playing: true, is_ours: true, position_ms: pos, duration_ms: dur, volume: 20, audio_id: String::new(),
        };
        let mut cs = QueueClock::default();
        reset_queue_clock(&mut cs, "tN", 0, dur, 0, 1000);
        // 先正常推进到 4600ms（距 dur+1.5s 仅差 1.94s）
        assert_eq!(queue_clock_step(&mut cs, &st(1000), dur, 2000), QueueClockStep::Continue);
        assert_eq!(queue_clock_step(&mut cs, &st(4600), dur, 5600), QueueClockStep::Continue);
        // 语音打断/假暂停卡在 4600ms：4s 冻结判定生效前的每一拍都不能因墙上时钟多走而误切歌
        for sec in 7..=12 {
            assert_eq!(queue_clock_step(&mut cs, &st(4600), dur, sec * 1000), QueueClockStep::Continue, "stalled at {sec}s must not end");
        }
        assert!(cs.frozen);
        assert_eq!(cs.pos_base, 4600);
    }

    #[test]
    fn queue_clock_stop_near_end_counts_ended() {
        let dur = 30_000;
        let mut cs = QueueClock::default();
        reset_queue_clock(&mut cs, "t9", 29_200, dur, 0, 1000);
        let near_end_play = CastStatusInfo { status: 1, playing: true, is_ours: true, position_ms: 29_200, duration_ms: dur, volume: 10, audio_id: String::new() };
        assert_eq!(queue_clock_step(&mut cs, &near_end_play, dur, 2000), QueueClockStep::Continue);
        // 播放态走到接近曲尾（>= dur - 1500）后音箱回报停止 → 自然播完
        cs.pos_base = dur - 1000;
        let stopped = CastStatusInfo { status: 0, playing: false, is_ours: false, position_ms: dur - 500, duration_ms: dur, volume: 10, audio_id: String::new() };
        assert_eq!(queue_clock_step(&mut cs, &stopped, dur, 3000), QueueClockStep::Ended);
    }
}
