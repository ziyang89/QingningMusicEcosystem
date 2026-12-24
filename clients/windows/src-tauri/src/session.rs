//! 会话与本地路径：`%APPDATA%/QingNingMusic/session.json`（不落盘密码）；音频/封面缓存放 `%LOCALAPPDATA%/QingNingMusic/cache`。

use crate::models::EndpointInfo;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Session {
    #[serde(default)]
    pub host: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub token: Option<String>,
    #[serde(default)]
    pub server_id: String,
    #[serde(default)]
    pub server_name: String,
    #[serde(default)]
    pub endpoints: Vec<EndpointInfo>,
    #[serde(default)]
    pub current_url: String,
    #[serde(default)]
    pub device_id: String,
    #[serde(default = "default_volume")]
    pub volume: f32,
}

fn default_volume() -> f32 {
    0.8
}

impl Default for Session {
    fn default() -> Self {
        Self {
            host: String::new(),
            username: String::new(),
            token: None,
            server_id: String::new(),
            server_name: String::new(),
            endpoints: Vec::new(),
            current_url: String::new(),
            device_id: String::new(),
            volume: 0.8,
        }
    }
}

impl Session {
    pub fn ensure_device_id(&mut self) -> String {
        if self.device_id.trim().is_empty() {
            self.device_id = format!("win-{}", uuid::Uuid::new_v4().simple());
        }
        self.device_id.clone()
    }
}

pub fn data_dir() -> PathBuf {
    if let Ok(appdata) = std::env::var("APPDATA") {
        let p = PathBuf::from(appdata).join("QingNingMusic");
        if std::fs::create_dir_all(&p).is_ok() {
            return p;
        }
    }
    let p = std::env::temp_dir().join("QingNingMusic");
    let _ = std::fs::create_dir_all(&p);
    p
}

pub fn cache_dir() -> PathBuf {
    let base = std::env::var("LOCALAPPDATA")
        .map(PathBuf::from)
        .unwrap_or_else(|_| std::env::temp_dir());
    let p = base.join("QingNingMusic").join("cache");
    let _ = std::fs::create_dir_all(p.join("audio"));
    p
}

pub fn audio_cache_dir() -> PathBuf {
    let p = cache_dir().join("audio");
    let _ = std::fs::create_dir_all(&p);
    p
}

fn session_path() -> PathBuf {
    data_dir().join("session.json")
}

pub fn load_session() -> Option<Session> {
    let text = std::fs::read_to_string(session_path()).ok()?;
    serde_json::from_str::<Session>(&text).ok()
}

pub fn save_session(s: &Session) {
    let path = session_path();
    if let Ok(text) = serde_json::to_string_pretty(s) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, text).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

pub fn clear_session() {
    let _ = std::fs::remove_file(session_path());
}
