use std::path::PathBuf;

use clap::Parser;

/// 青柠音乐 · 自建 NAS 音乐服务端（开发代号，与青柠音乐隔离）
#[derive(Parser, Debug, Clone)]
#[command(name = "qingning-music", version, about = "青柠音乐 · 自建 NAS 音乐服务端")]
pub struct Config {
    /// 监听地址，例如 [::]:58300（双栈：同时接受 IPv4 与 IPv6；IPv6 不可用时自动退回 0.0.0.0:58300）
    #[arg(long, env = "QN_BIND", default_value = "[::]:58300")]
    pub bind: String,

    /// 数据目录（SQLite、封面缓存、转码缓存）
    #[arg(long, env = "QN_DATA_DIR", default_value = "./data")]
    pub data_dir: PathBuf,

    /// 音乐目录，可多个（逗号分隔）；文件只读访问，不会被改动
    #[arg(long, env = "QN_MUSIC_DIRS", value_delimiter = ',')]
    pub music_dirs: Vec<PathBuf>,

    /// 首次启动时创建的管理员用户名
    #[arg(long, env = "QN_ADMIN_USER", default_value = "admin")]
    pub admin_user: String,

    /// 管理员密码（不提供则首次启动随机生成并打印到日志）
    #[arg(long, env = "QN_ADMIN_PASSWORD")]
    pub admin_password: Option<String>,

    /// 启动后立即扫描一次曲库
    #[arg(long, env = "QN_SCAN_ON_START", default_value_t = false)]
    pub scan_on_start: bool,

    /// ffmpeg 可执行文件（转码用）
    #[arg(long, env = "QN_FFMPEG", default_value = "ffmpeg")]
    pub ffmpeg: String,

    /// ffprobe 可执行文件（lofty 解析失败时的兜底探测）
    #[arg(long, env = "QN_FFPROBE", default_value = "ffprobe")]
    pub ffprobe: String,

    /// 是否启用 /api/v1/transcode 转码接口
    #[arg(long, env = "QN_TRANSCODE", default_value_t = true)]
    pub transcode_enabled: bool,

    /// HTTPS 证书链 PEM 路径（可选；默认读取 data 目录 cert.pem；与私钥同时存在时同端口自动识别 http/https）
    #[arg(long, env = "QN_TLS_CERT")]
    pub tls_cert: Option<PathBuf>,

    /// HTTPS 私钥 PEM 路径（可选；默认读取 data 目录 key.pem）
    #[arg(long, env = "QN_TLS_KEY")]
    pub tls_key: Option<PathBuf>,
}
