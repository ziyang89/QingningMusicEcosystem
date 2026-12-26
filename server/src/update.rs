//! 客户端版本检查的 GitHub Release `versions.json` 兜底（1.0.0 起）
//!
//! `/api/v1/client/version` 优先读管理员维护的 `data_dir/clients.json`（可覆盖 version / url / notes /
//! mandatory / 渠道）；当该文件缺失、损坏或没有对应平台条目时，自动从 GitHub Release 的
//! `versions.json`（与各端更新器同一份数据源，带 gh-proxy 镜像兜底）推导条目 ——
//! 这样每发一版只需按既有流程上传 `versions.json`，不用再到每台服务端的数据目录手工补条目。
//!
//! 可用环境变量：
//! - `QN_VERSIONS_FALLBACK=off|0|false|no` 关闭兜底（只认 clients.json；测试用）
//! - `QN_VERSIONS_URLS` 逗号分隔的 versions.json 地址（覆盖默认的 GitHub / gh-proxy 两个源；测试 / 镜像用）

use serde_json::{json, Value};
use std::sync::OnceLock;
use std::time::{Duration, Instant};
use tokio::sync::Mutex;
use tokio::task::JoinSet;

/// 与各端更新器（Android `AppUpdater.BASES` / Windows `fetch_github_versions`）保持一致的源顺序
pub const DEFAULT_URLS: [&str; 2] = [
    "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/versions.json",
    "https://gh-proxy.com/https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/versions.json",
];
/// `versions.json` 里只有 asset 文件名时的下载前缀（GitHub 直链，始终指向最新 Release）
pub const ASSET_BASE: &str = "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/";

const TTL_OK: Duration = Duration::from_secs(600);
const TTL_FAIL: Duration = Duration::from_secs(30);

struct Cache {
    at: Option<Instant>,
    ok: bool,
    doc: Option<Value>,
}

static CACHE: OnceLock<Mutex<Cache>> = OnceLock::new();
static HTTP: OnceLock<reqwest::Client> = OnceLock::new();

fn cache() -> &'static Mutex<Cache> {
    CACHE.get_or_init(|| Mutex::new(Cache { at: None, ok: false, doc: None }))
}

/// 专用短超时客户端：版本检查是轻量请求，不能被慢网拖住（失败会快速回落 GitHub / available=false）
fn client() -> &'static reqwest::Client {
    HTTP.get_or_init(|| {
        reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(2))
            .timeout(Duration::from_secs(4))
            .user_agent(concat!("QingNingMusic-Server/", env!("CARGO_PKG_VERSION")))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new())
    })
}

/// 兜底开关：默认开启，`QN_VERSIONS_FALLBACK=off|0|false|no` 关闭
pub fn fallback_enabled() -> bool {
    match std::env::var("QN_VERSIONS_FALLBACK") {
        Ok(v) => !matches!(v.trim().to_ascii_lowercase().as_str(), "off" | "0" | "false" | "no"),
        Err(_) => true,
    }
}

fn parse_urls(raw: &str) -> Vec<String> {
    raw.split(',').map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect()
}

fn urls() -> Vec<String> {
    match std::env::var("QN_VERSIONS_URLS") {
        Ok(v) => {
            let list = parse_urls(&v);
            if list.is_empty() {
                DEFAULT_URLS.iter().map(|s| s.to_string()).collect()
            } else {
                list
            }
        }
        Err(_) => DEFAULT_URLS.iter().map(|s| s.to_string()).collect(),
    }
}

/// 规范化平台 / 渠道：对外统一为 platform ∈ phone / pad / car / tv / windows，channel ∈ release / legacy
/// （其他自定义渠道如 beta 原样保留）。兼容旧参数：hd → pad、tvlegacy → tv + legacy、channel=tvlegacy → legacy。
pub fn canonical_platform_channel(platform: &str, channel: &str) -> (String, String) {
    let p = platform.trim().to_ascii_lowercase();
    let c = channel.trim().to_ascii_lowercase();
    let c = if c.is_empty() { "release".to_string() } else { c };
    match p.as_str() {
        "hd" => ("pad".to_string(), c),
        "tvlegacy" => ("tv".to_string(), "legacy".to_string()),
        "tv" if c == "tvlegacy" || c == "legacy" => ("tv".to_string(), "legacy".to_string()),
        _ => (p, c),
    }
}

/// 在 `clients.json` 里按规范平台 / 渠道取条目：
///  - 先按规范键查，再兼容旧键（pad ↔ hd；tv + legacy ↔ tvLegacy / tvlegacy）；
///  - 先在所有候选键里找**精确渠道**（旧键 tvLegacy 下的 release 即视为 legacy），
///    都没有时才回落到各平台键的 release（避免 tv/release 抢在 tvLegacy 之前命中）。
pub fn clients_lookup(doc: &Value, platform: &str, channel: &str) -> Option<Value> {
    let platform_keys: Vec<&str> = match platform {
        "pad" => vec!["pad", "hd"],
        "tv" if channel == "legacy" => vec!["tv", "tvLegacy", "tvlegacy"],
        _ => vec![platform],
    };
    for pk in &platform_keys {
        let Some(p) = doc.get(*pk) else { continue };
        let exact: &[&str] = match (*pk, channel) {
            ("tvLegacy", "legacy") | ("tvlegacy", "legacy") => &["release"],
            _ => std::slice::from_ref(&channel),
        };
        for ch in exact {
            if let Some(e) = p.get(*ch) {
                return Some(e.clone());
            }
        }
    }
    for pk in &platform_keys {
        if let Some(e) = doc.get(*pk).and_then(|p| p.get("release")) {
            return Some(e.clone());
        }
    }
    None
}

/// 平台 / 渠道 → `versions.json` 里的键（Android 端沿用各自 `AppUpdater.CHANNEL`：phone / hd / car / tv / tvLegacy）
pub fn map_platform(platform: &str, channel: &str) -> Option<&'static str> {
    match platform {
        "tv" => {
            if channel == "legacy" || channel == "tvlegacy" {
                Some("tvLegacy")
            } else {
                Some("tv")
            }
        }
        "tvlegacy" => Some("tvLegacy"),
        "pad" | "hd" => Some("hd"),
        "car" => Some("car"),
        "phone" => Some("phone"),
        "windows" => Some("windows"),
        _ => None,
    }
}

/// 从 `versions.json` 文档推导出与 `clients.json` 条目同构的响应片段；不合法返回 None
pub fn entry_from_github(doc: &Value, platform: &str, channel: &str) -> Option<Value> {
    let key = map_platform(platform, channel)?;
    let e = doc.get(key)?;
    let version = e.get("versionName").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let version_code = e.get("versionCode").and_then(|v| v.as_i64()).unwrap_or(0);
    let asset = e.get("asset").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let url = match e.get("url").and_then(|v| v.as_str()).map(|s| s.trim()).filter(|s| !s.is_empty()) {
        Some(u) => u.to_string(),
        None if !asset.is_empty() => format!("{ASSET_BASE}{asset}"),
        None => String::new(),
    };
    if version.is_empty() || version_code <= 0 || url.is_empty() {
        return None;
    }
    let notes = e.get("notes").and_then(|v| v.as_str()).unwrap_or("").to_string();
    let mandatory = e.get("mandatory").and_then(|v| v.as_bool()).unwrap_or(false);
    let sha256 = e.get("sha256").and_then(|v| v.as_str()).unwrap_or("").trim().to_ascii_lowercase();
    let size = e.get("size").and_then(|v| v.as_i64()).unwrap_or(0);
    Some(json!({
        "version": version,
        "versionCode": version_code,
        "url": url,
        "asset": asset,
        "notes": notes,
        "mandatory": mandatory,
        "sha256": sha256,
        "size": size,
    }))
}

/// `versions.json` 里的 `server` 条目（飞牛 NAS 服务端 fpk；1.0.0 起由 make_versions_json.py 写入）
pub fn server_from_github(doc: &Value) -> Option<Value> {
    let e = doc.get("server")?;
    let version = e.get("versionName").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let asset = e.get("asset").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let url = match e.get("url").and_then(|v| v.as_str()).map(|s| s.trim()).filter(|s| !s.is_empty()) {
        Some(u) => u.to_string(),
        None if !asset.is_empty() => format!("{ASSET_BASE}{asset}"),
        None => String::new(),
    };
    if version.is_empty() || url.is_empty() {
        return None;
    }
    let size = e.get("size").and_then(|v| v.as_i64()).unwrap_or(0);
    Some(json!({ "version": version, "asset": asset, "url": url, "size": size }))
}

async fn fetch_one(url: String) -> Option<Value> {
    let resp = client().get(&url).send().await.ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let text = resp.text().await.ok()?;
    let doc: Value = serde_json::from_str(&text).ok()?;
    // 至少含一个已知通道才算合法，避免把错误页 / 空 JSON 当成功缓存
    let known = ["tv", "tvLegacy", "car", "hd", "phone", "windows"];
    if known.iter().any(|k| doc.get(*k).is_some()) {
        Some(doc)
    } else {
        None
    }
}

/// 拉取 GitHub Release `versions.json`（多源并发竞速，谁先返回合法文档用谁；带内存缓存）
/// 返回 None 表示暂时不可用（无网络 / 全部源失败 / 文档不合法），调用方按 available=false 处理。
pub async fn github_versions() -> Option<Value> {
    let list = urls();
    let mut g = cache().lock().await;
    if let Some(at) = g.at {
        let ttl = if g.ok { TTL_OK } else { TTL_FAIL };
        if at.elapsed() < ttl {
            return g.doc.clone();
        }
    }
    let mut set: JoinSet<Option<Value>> = JoinSet::new();
    for u in list {
        set.spawn(fetch_one(u));
    }
    let mut found: Option<Value> = None;
    while let Some(res) = set.join_next().await {
        if let Ok(Some(doc)) = res {
            found = Some(doc);
            break;
        }
    }
    set.abort_all();
    g.at = Some(Instant::now());
    g.ok = found.is_some();
    g.doc = found.clone();
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> Value {
        json!({
            "tv": { "versionCode": 44, "versionName": "1.8.4", "asset": "QingNingMusic-TV-1.8.4-release.apk" },
            "tvLegacy": { "versionCode": 41, "versionName": "1.7.4", "asset": "QingNingMusic-TV-1.7.4-legacy-release.apk" },
            "car": { "versionCode": 49, "versionName": "0.9.33", "asset": "QingNingMusic-Car-0.9.33-release.apk" },
            "hd": { "versionCode": 13, "versionName": "1.0.12", "asset": "QingNingMusic-HD-1.0.12-release.apk" },
            "phone": { "versionCode": 18, "versionName": "1.1.8", "asset": "QingNingMusic-Phone-1.1.8-release.apk" },
            "windows": {
                "versionCode": 102, "versionName": "0.1.2",
                "asset": "QingNingMusic-Windows-0.1.2-x64.msi",
                "sha256": "3328D78B5E15091435D0A4D946531B4DA57E94E01F7D51646D111E7E2BE68008"
            }
        })
    }

    #[test]
    fn platform_mapping() {
        assert_eq!(map_platform("tv", "release"), Some("tv"));
        assert_eq!(map_platform("tv", "legacy"), Some("tvLegacy"));
        assert_eq!(map_platform("tv", "tvlegacy"), Some("tvLegacy"));
        assert_eq!(map_platform("tvlegacy", "release"), Some("tvLegacy"));
        assert_eq!(map_platform("pad", "release"), Some("hd"));
        assert_eq!(map_platform("hd", "release"), Some("hd"));
        assert_eq!(map_platform("car", "release"), Some("car"));
        assert_eq!(map_platform("phone", "release"), Some("phone"));
        assert_eq!(map_platform("windows", "release"), Some("windows"));
        assert_eq!(map_platform("macos", "release"), None);
    }

    #[test]
    fn canonical_platform_channel_aliases() {
        assert_eq!(canonical_platform_channel("TV", "Legacy"), ("tv".into(), "legacy".into()));
        assert_eq!(canonical_platform_channel("tv", "tvlegacy"), ("tv".into(), "legacy".into()));
        assert_eq!(canonical_platform_channel("tvlegacy", "release"), ("tv".into(), "legacy".into()));
        assert_eq!(canonical_platform_channel("hd", ""), ("pad".into(), "release".into()));
        assert_eq!(canonical_platform_channel("pad", "release"), ("pad".into(), "release".into()));
        assert_eq!(canonical_platform_channel("tv", "beta"), ("tv".into(), "beta".into()));
        assert_eq!(canonical_platform_channel("phone", "release"), ("phone".into(), "release".into()));
    }

    #[test]
    fn clients_lookup_supports_alias_keys() {
        let doc = json!({
            "pad": {"release": {"version": "2.0.3"}},
            "tv": {"legacy": {"version": "2.0.1"}},
            "phone": {"release": {"version": "2.0.2"}}
        });
        assert_eq!(clients_lookup(&doc, "pad", "release").unwrap()["version"], "2.0.3");
        assert_eq!(clients_lookup(&doc, "tv", "legacy").unwrap()["version"], "2.0.1");
        assert_eq!(clients_lookup(&doc, "phone", "nightly").unwrap()["version"], "2.0.2");
        assert!(clients_lookup(&doc, "car", "release").is_none());
        // 旧键写法继续生效：hd ↔ pad，tvLegacy / tvlegacy ↔ tv + legacy
        let old = json!({
            "hd": {"release": {"version": "1.0.0"}},
            "tvLegacy": {"release": {"version": "1.0.1"}},
            "tvlegacy": {"release": {"version": "1.0.2"}}
        });
        assert_eq!(clients_lookup(&old, "pad", "release").unwrap()["version"], "1.0.0");
        assert_eq!(clients_lookup(&old, "tv", "legacy").unwrap()["version"], "1.0.1");
        let old2 = json!({ "tvlegacy": {"release": {"version": "1.0.2"}} });
        assert_eq!(clients_lookup(&old2, "tv", "legacy").unwrap()["version"], "1.0.2");
        // 明确渠道优先于回落：tv 只有 release 时，legacy 仍应命中旧键 tvLegacy；两者都没有才回落 tv/release
        let mixed = json!({
            "tv": {"release": {"version": "2.0.0"}},
            "tvLegacy": {"release": {"version": "1.7.4"}}
        });
        assert_eq!(clients_lookup(&mixed, "tv", "legacy").unwrap()["version"], "1.7.4");
        let only_tv = json!({ "tv": {"release": {"version": "2.0.0"}} });
        assert_eq!(clients_lookup(&only_tv, "tv", "legacy").unwrap()["version"], "2.0.0");
    }

    #[test]
    fn entry_windows_has_sha_and_url() {
        let doc = sample();
        let e = entry_from_github(&doc, "windows", "release").expect("windows entry");
        assert_eq!(e["version"], "0.1.2");
        assert_eq!(e["versionCode"], 102);
        assert_eq!(e["asset"], "QingNingMusic-Windows-0.1.2-x64.msi");
        assert_eq!(e["url"], format!("{ASSET_BASE}QingNingMusic-Windows-0.1.2-x64.msi"));
        assert_eq!(e["sha256"], "3328d78b5e15091435d0a4d946531b4da57e94e01f7d51646d111e7e2be68008");
        assert_eq!(e["mandatory"], false);
    }

    #[test]
    fn entry_android_channels() {
        let doc = sample();
        let pad = entry_from_github(&doc, "pad", "release").expect("pad");
        assert_eq!((pad["version"].as_str(), pad["versionCode"].as_i64()), (Some("1.0.12"), Some(13)));
        let legacy = entry_from_github(&doc, "tv", "legacy").expect("tv legacy");
        assert_eq!((legacy["version"].as_str(), legacy["versionCode"].as_i64()), (Some("1.7.4"), Some(41)));
        assert!(legacy["url"].as_str().unwrap().ends_with("QingNingMusic-TV-1.7.4-legacy-release.apk"));
        assert_eq!(entry_from_github(&doc, "phone", "release").unwrap()["version"], "1.1.8");
        assert_eq!(entry_from_github(&doc, "car", "release").unwrap()["version"], "0.9.33");
        assert_eq!(entry_from_github(&doc, "tv", "release").unwrap()["version"], "1.8.4");
    }

    #[test]
    fn entry_rejects_invalid() {
        let doc = sample();
        assert!(entry_from_github(&doc, "macos", "release").is_none());
        assert!(entry_from_github(&doc, "tv", "beta").is_some(), "未知渠道仍回落到该平台条目");
        let bad = json!({ "tv": { "versionCode": 0, "versionName": "", "asset": "" } });
        assert!(entry_from_github(&bad, "tv", "release").is_none());
        let explicit = json!({ "windows": { "versionCode": 5, "versionName": "1.0.0", "url": "https://example.com/a.msi", "notes": "n", "mandatory": true } });
        let e = entry_from_github(&explicit, "windows", "release").unwrap();
        assert_eq!(e["url"], "https://example.com/a.msi");
        assert_eq!(e["mandatory"], true);
    }

    #[test]
    fn server_entry_from_versions_json() {
        let doc = json!({ "server": { "versionName": "1.0.0", "asset": "QingNingMusic_1.0.0_x86.fpk", "size": 7192518 } });
        let s = server_from_github(&doc).expect("server entry");
        assert_eq!(s["version"], "1.0.0");
        assert_eq!(s["url"], format!("{ASSET_BASE}QingNingMusic_1.0.0_x86.fpk"));
        assert_eq!(s["size"], 7192518);
        assert!(server_from_github(&json!({ "tv": {} })).is_none());
        let sized = json!({ "windows": { "versionCode": 102, "versionName": "0.1.2", "asset": "a.msi", "size": 5156864 } });
        assert_eq!(entry_from_github(&sized, "windows", "release").unwrap()["size"], 5156864);
    }

    #[test]
    fn parse_urls_env_format() {
        assert_eq!(parse_urls(" http://a/x.json , ,http://b/y.json "), vec!["http://a/x.json".to_string(), "http://b/y.json".to_string()]);
        assert!(parse_urls("  ").is_empty());
    }
}
