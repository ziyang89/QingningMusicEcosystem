use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, RwLock};

use serde::{Deserialize, Serialize};

use crate::config::Config;
use crate::db::Db;
use crate::library::{self, ScanStatus};

fn default_true() -> bool {
    true
}

/// 全局 ffmpeg 并发闸门（/transcode 流、流转整曲转码、续播片段共用）：同一时间最多 2 个 ffmpeg 进程
static FFMPEG_GATE: tokio::sync::Semaphore = tokio::sync::Semaphore::const_new(2);

/// 申请一个 ffmpeg 并发名额（最多等待 wait_secs 秒）；拿不到返回 None（调用方提示稍后重试）
pub async fn ffmpeg_permit(wait_secs: u64) -> Option<tokio::sync::SemaphorePermit<'static>> {
    match tokio::time::timeout(std::time::Duration::from_secs(wait_secs), FFMPEG_GATE.acquire()).await {
        Ok(Ok(p)) => Some(p),
        _ => None,
    }
}

/// 设置页里对音乐目录与在线补全的偏好（持久化到 data_dir/settings.json）
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DirPrefs {
    /// 设置页里手动添加的目录
    #[serde(default)]
    pub extra: Vec<String>,
    /// 被手动移除的初始目录（来自 --music-dirs / QN_MUSIC_DIRS / 飞牛「可访问文件」）
    #[serde(default)]
    pub disabled: Vec<String>,
    /// 自动联网补全缺失的歌词与封面（默认开启）
    #[serde(default = "default_true")]
    pub online_meta: bool,
}

impl Default for DirPrefs {
    fn default() -> Self {
        Self { extra: Vec::new(), disabled: Vec::new(), online_meta: true }
    }
}

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<Config>,
    pub db: Db,
    pub scan: Arc<Mutex<ScanStatus>>,
    /// 用户点击「停止扫描」时置位，扫描线程在各阶段检查后中止
    pub scan_cancel: Arc<AtomicBool>,
    pub data_dir: PathBuf,
    /// 当前生效的音乐目录（初始目录 + 手动添加 − 手动移除），运行中可增删，无需重启
    pub music_dirs: Arc<RwLock<Vec<PathBuf>>>,
    pub dir_prefs: Arc<Mutex<DirPrefs>>,
    /// 访问公开在线接口（歌词 / 封面）用的 HTTP 客户端
    pub http: reqwest::Client,
    /// 在线补全（封面 / 歌词）后台任务状态
    pub enrich: Arc<Mutex<crate::online::EnrichStatus>>,
    /// 用户取消在线补全时置位
    pub enrich_cancel: Arc<AtomicBool>,
    /// 艺术家头像后台补全任务是否在跑（避免重复并发请求公开接口）
    pub artist_enrich: Arc<AtomicBool>,
    /// 正在抓取头像的艺术家 id（run_enrich 与 spawn_artist_enrich 并发时防重复请求）
    pub artist_inflight: Arc<Mutex<HashSet<String>>>,
    /// 登录失败限流：用户名 → (连续失败次数, 本轮首次失败时间戳)
    pub login_fail: Arc<Mutex<std::collections::HashMap<String, (u32, i64)>>>,
    /// 登录失败限流（按来源 IP）：IP → (连续失败次数, 本轮首次失败时间戳)
    pub login_fail_ip: Arc<Mutex<std::collections::HashMap<String, (u32, i64)>>>,
    /// 搜索限流（按来源 IP）：IP → (窗口内请求数, 窗口起始时间戳)
    pub search_rate: Arc<Mutex<std::collections::HashMap<String, (u32, i64)>>>,
    /// 媒体短效令牌签名密钥（启动时从 data_dir/media_secret 读取或生成）
    pub media_secret: String,
    /// 小爱音箱流转：小米账号会话、目标设备、流转媒体令牌与最近一次流转状态
    pub xiaomi: Arc<tokio::sync::Mutex<crate::xiaomi::XiaomiState>>,
    /// 网络发现：serverId、局域网/公网端点、显示名与 UDP 发现端口
    pub net: crate::network::NetState,
    /// 监听控制器（main 里创建并放入；设置页切换「外网访问」时调它重绑监听地址）
    pub bind: Arc<std::sync::OnceLock<Arc<crate::netbind::BindCtl>>>,
    /// 扫码登录一次性登录码会话与生成限流（内存态，重启即清空）
    pub qr_login: Arc<Mutex<crate::qrlogin::QrState>>,
}

fn dir_key(p: &Path) -> String {
    library::path_string(p).trim_end_matches(['/', '\\']).to_string()
}

fn resolve_one(raw: &str) -> PathBuf {
    let p = PathBuf::from(raw);
    std::fs::canonicalize(&p).unwrap_or(p)
}

/// 计算生效目录列表：初始目录 + 手动添加 − 手动移除，按规范路径去重。
/// 所有目录都经过统一的路径安全策略（[`crate::fspolicy`]）：飞牛环境只允许平台授权目录
/// （`TRIM_DATA_ACCESSIBLE_PATHS`）内的路径，其他部署拒绝系统目录；设置页添加（extra）在任何
/// 环境都要过策略校验，防止旧配置或被手改的 settings.json 带入 `/etc`、`/tmp`、`/var/log` 等目录。
pub fn resolve_dirs(base: &[PathBuf], prefs: &DirPrefs) -> Vec<PathBuf> {
    let policy = crate::fspolicy::from_env();
    let disabled: HashSet<String> = prefs.disabled.iter().map(|d| dir_key(&resolve_one(d))).collect();
    let mut out: Vec<PathBuf> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    // 初始目录（启动参数 / 飞牛授权目录）：飞牛环境要求位于平台授权目录内（非飞牛由部署管理员显式指定）
    for raw in base {
        let text = library::path_string(raw);
        let p = resolve_one(&text);
        if policy.fnos_roots.is_some() {
            if let Err(e) = crate::fspolicy::dir_allowed(&p, &text, &policy) {
                tracing::warn!("忽略不在授权范围内的初始音乐目录「{text}」：{e}");
                continue;
            }
        }
        let k = dir_key(&p);
        if k.is_empty() || disabled.contains(&k) || !seen.insert(k) {
            continue;
        }
        out.push(p);
    }
    // 设置页手动添加的目录：任何环境都走统一策略校验
    for raw in &prefs.extra {
        let p = resolve_one(raw);
        if let Err(e) = crate::fspolicy::dir_allowed(&p, raw, &policy) {
            tracing::warn!("忽略不可用的音乐目录「{raw}」：{e}");
            continue;
        }
        let k = dir_key(&p);
        if k.is_empty() || disabled.contains(&k) || !seen.insert(k) {
            continue;
        }
        out.push(p);
    }
    out
}

/// 读取 data_dir/settings.json 里的目录调整；文件不存在或损坏时返回默认值
pub fn load_dir_prefs(data_dir: &Path) -> DirPrefs {
    let p = data_dir.join("settings.json");
    match std::fs::read_to_string(&p) {
        Ok(s) => serde_json::from_str::<DirPrefs>(&s).unwrap_or_default(),
        Err(_) => DirPrefs::default(),
    }
}

impl AppState {
    pub fn covers_dir(&self) -> PathBuf {
        self.data_dir.join("covers")
    }
    pub fn thumbs_dir(&self) -> PathBuf {
        self.data_dir.join("covers").join("thumbs")
    }
    /// 当前生效的音乐目录
    pub fn current_dirs(&self) -> Vec<PathBuf> {
        self.music_dirs.read().map(|v| v.clone()).unwrap_or_default()
    }
    /// 根据初始目录 + 目录调整重新计算生效目录
    pub fn reload_dirs(&self) {
        let prefs = self.dir_prefs.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let dirs = resolve_dirs(&self.cfg.music_dirs, &prefs);
        if let Ok(mut w) = self.music_dirs.write() {
            *w = dirs;
        }
    }
    /// 是否开启在线补全（歌词 / 封面自动获取）
    pub fn online_enabled(&self) -> bool {
        self.dir_prefs.lock().map(|p| p.online_meta).unwrap_or(true)
    }
    pub fn set_online_enabled(&self, enabled: bool) -> Result<(), String> {
        {
            let mut p = self.dir_prefs.lock().unwrap_or_else(|e| e.into_inner());
            p.online_meta = enabled;
        }
        self.save_dir_prefs()
    }
    /// 原子写入 data_dir/settings.json
    pub fn save_dir_prefs(&self) -> Result<(), String> {
        let prefs = self.dir_prefs.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let json = serde_json::to_string_pretty(&prefs).map_err(|e| e.to_string())?;
        let tmp = self.data_dir.join("settings.json.tmp");
        let dst = self.data_dir.join("settings.json");
        std::fs::write(&tmp, json).map_err(|e| format!("写入设置失败：{e}"))?;
        std::fs::rename(&tmp, &dst).map_err(|e| format!("保存设置失败：{e}"))?;
        Ok(())
    }
}
