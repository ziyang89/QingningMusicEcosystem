//! 音乐目录与文件读取的路径安全策略（飞牛应用上架审核要求）。
//!
//! 所有接受用户路径的接口都必须在后端校验，只允许平台授权给应用的存储目录；
//! 不能只做 `startsWith` 判断，需防范 `../` 穿越、目录前缀伪装（`/vol1/share` 与
//! `/vol1/share-other`）与符号链接绕过。统一做法：先 `canonicalize`（解析 `..` 与
//! 符号链接），再按路径组件边界判断是否位于允许的根目录内。
//!
//! 两种运行环境：
//! - **飞牛 fnOS 应用环境**（检测到 `TRIM_*` 环境变量 / 平台网关 socket）：只允许
//!   `TRIM_DATA_ACCESSIBLE_PATHS` 里的平台授权目录（管理员在应用中心「青柠音乐 →
//!   应用设置 → 可访问文件」授权）及其子目录，且必须位于存储卷 `/vol<数字>/...` 内；
//!   未授权目录、系统目录（`/etc`、`/tmp`、`/proc`、`/var/log` 等）一律拒绝。
//! - **其他部署**（Docker / 手动启动 / 开发环境）：允许绝对路径目录，但拒绝系统目录与根目录。
//!
//! 文件读取（播放 / 转码 / 本地歌词 / 目录封面）同样在服务端校验：实际路径必须位于
//! 当前生效的音乐目录内（或服务端自己的流转缓存目录 `cast_cache` 内）。

use std::path::{Path, PathBuf};

/// 目录策略（由运行环境决定）
#[derive(Clone, Debug, Default)]
pub struct DirPolicy {
    /// 飞牛环境：`Some(roots)` 为平台授权目录（已规范化；空 `Vec` 表示尚未授权任何目录）；
    /// `None` 表示非飞牛部署（此时只拒绝系统目录）。
    pub fnos_roots: Option<Vec<PathBuf>>,
    /// 是否强制要求存储卷路径（`/vol<数字>/...`）：飞牛 Linux 环境启用
    pub require_vol: bool,
}

/// 非飞牛部署拒绝的系统目录（含其子目录）
const SYSTEM_PATHS: &[&str] = &[
    "/etc", "/proc", "/sys", "/dev", "/run", "/boot", "/bin", "/sbin", "/usr", "/lib", "/lib32", "/lib64",
    "/libx32", "/root", "/tmp", "/lost+found", "/snap", "/var/log", "/var/lib", "/var/run", "/var/cache",
    "/var/tmp", "/var/spool", "/var/mail", "/var/lock", "/var/crash",
];

/// 规范化的路径字符串：统一 `/`、去掉 Windows `\\?\` 前缀与末尾 `/`；Windows 下忽略大小写
fn norm(p: &Path) -> String {
    let mut s = p.to_string_lossy().replace('\\', "/");
    if let Some(rest) = s.strip_prefix("//?/") {
        s = rest.to_string();
    }
    while s.len() > 1 && s.ends_with('/') {
        s.pop();
    }
    if cfg!(windows) {
        s.to_ascii_lowercase()
    } else {
        s
    }
}

/// 按完整目录边界判断 `p` 是否等于 `root` 或位于 `root` 之下（`root` 为根目录时恒为 false）
fn within_str(p: &str, root: &str) -> bool {
    if root.is_empty() || root == "/" {
        return false;
    }
    p == root || (p.len() > root.len() && p.starts_with(root) && p.as_bytes()[root.len()] == b'/')
}

/// `path` 是否位于 `root` 之内（含等于）；按路径组件边界比较
pub fn within(path: &Path, root: &Path) -> bool {
    within_str(&norm(path), &norm(root))
}

/// 是否存储卷路径：`/vol<数字>` 或 `/vol<数字>/...`（拒绝 `/volume-fake` 之类）
pub fn is_vol_path(p: &Path) -> bool {
    let s = p.to_string_lossy();
    let Some(rest) = s.strip_prefix("/vol") else {
        return false;
    };
    let n = rest.chars().take_while(|c| c.is_ascii_digit()).count();
    if n == 0 {
        return false;
    }
    let after = &rest[n..];
    after.is_empty() || after.starts_with('/')
}

/// 是否系统目录（非飞牛部署时拒绝；飞牛部署由授权目录兜底，也会被忽略的授权目录过滤）
pub fn is_system_dir(canon: &Path) -> bool {
    let s = norm(canon);
    if SYSTEM_PATHS.iter().any(|d| within_str(&s, d)) {
        return true;
    }
    #[cfg(windows)]
    {
        for k in ["SystemRoot", "ProgramFiles", "ProgramFiles(x86)", "ProgramData", "LOCALAPPDATA"] {
            if let Ok(v) = std::env::var(k) {
                if !v.is_empty() && within_str(&s, &norm(Path::new(&v))) {
                    return true;
                }
            }
        }
    }
    false
}

/// 当前进程是否运行在飞牛 fnOS 应用环境
pub fn is_fnos_env() -> bool {
    ["TRIM_APPDEST", "TRIM_PKGVAR", "TRIM_DATA_ACCESSIBLE_PATHS", "TRIM_DATA_SHARE_PATHS"]
        .iter()
        .any(|k| std::env::var_os(k).is_some_and(|v| !v.is_empty()))
        || Path::new("/var/run/trim_open_gateway_apiscope.socket").exists()
}

/// 平台授权目录（`TRIM_DATA_ACCESSIBLE_PATHS`，Linux 下冒号分隔；Windows 仅测试模拟用分号）
fn fnos_accessible_list() -> Vec<String> {
    let raw = std::env::var("TRIM_DATA_ACCESSIBLE_PATHS").unwrap_or_default();
    let sep = if cfg!(windows) { ';' } else { ':' };
    raw.split(sep).map(str::trim).filter(|s| !s.is_empty()).map(str::to_string).collect()
}

/// 读取运行环境得出目录策略
pub fn from_env() -> DirPolicy {
    if !is_fnos_env() {
        return DirPolicy::default();
    }
    let mut roots: Vec<PathBuf> = Vec::new();
    for part in fnos_accessible_list() {
        let p = PathBuf::from(&part);
        if !p.is_absolute() {
            tracing::warn!("忽略非绝对路径的平台授权目录：{part}");
            continue;
        }
        let Ok(canon) = std::fs::canonicalize(&p) else {
            tracing::warn!("平台授权目录不存在或无法访问，忽略：{part}");
            continue;
        };
        if !canon.is_dir() {
            tracing::warn!("平台授权目录不是文件夹，忽略：{part}");
            continue;
        }
        if cfg!(unix) && !is_vol_path(&canon) {
            tracing::warn!("平台授权目录不在存储卷（/vol…）内，忽略：{part} → {}", canon.display());
            continue;
        }
        if is_system_dir(&canon) {
            tracing::warn!("平台授权目录是系统目录，忽略：{part}");
            continue;
        }
        if !roots.iter().any(|r| r == &canon) {
            roots.push(canon);
        }
    }
    DirPolicy { fnos_roots: Some(roots), require_vol: cfg!(unix) }
}

/// 规范路径是否允许作为音乐目录（不做存在性 / 目录 / 可读检查）
pub fn dir_allowed(canon: &Path, raw: &str, policy: &DirPolicy) -> Result<(), String> {
    if canon.parent().is_none() {
        return Err("不能把根目录当作音乐目录".into());
    }
    match &policy.fnos_roots {
        Some(roots) => {
            if policy.require_vol && !is_vol_path(canon) {
                return Err("只能使用存储卷（/vol…）内已授权的目录作为音乐目录".into());
            }
            if !roots.iter().any(|r| within(canon, r)) {
                return Err(
                    "该文件夹不在已授权的存储目录内：请在飞牛应用中心「青柠音乐 → 应用设置 → 可访问文件」授权该文件夹（刚修改过授权可重启一次应用使其生效）后再试"
                        .into(),
                );
            }
            Ok(())
        }
        None => {
            if is_system_dir(canon) {
                Err(format!("不允许使用系统目录作为音乐目录：{raw}"))
            } else {
                Ok(())
            }
        }
    }
}

/// 校验并规范化一个用户提交的音乐目录：绝对路径 → 存在且为目录 → 策略检查（飞牛仅授权存储目录／
/// 其他部署拒绝系统目录）→ 可读。
pub fn validate_music_dir(raw: &str, policy: &DirPolicy) -> Result<PathBuf, String> {
    let raw = raw.trim();
    if raw.is_empty() {
        return Err("请输入文件夹路径".into());
    }
    if raw.contains('\0') {
        return Err("路径包含非法字符".into());
    }
    let p = PathBuf::from(raw);
    if !p.is_absolute() {
        return Err("请填写完整的绝对路径，例如 /vol1/1000/音乐".into());
    }
    // 规范化：解析 `..` 与符号链接；后续检查与使用都以真实路径为准
    let canon = std::fs::canonicalize(&p).map_err(|_| format!("目录不存在或无法访问：{raw}"))?;
    dir_allowed(&canon, raw, policy)?;
    if !canon.is_dir() {
        return Err(format!("这不是文件夹：{raw}"));
    }
    if let Err(e) = std::fs::read_dir(&canon) {
        return Err(format!("应用没有权限读取这个目录：{raw}（{e}）"));
    }
    Ok(canon)
}

/// 文件是否位于给定目录集合之一内（规范化解析 `..` 与符号链接后判断）
pub fn file_within_dirs(path: &Path, dirs: &[PathBuf]) -> bool {
    match std::fs::canonicalize(path) {
        Ok(c) => dirs.iter().any(|d| d.parent().is_some() && within(&c, d)),
        Err(_) => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_root(tag: &str) -> PathBuf {
        let p = std::env::temp_dir().join(format!("qn_fspolicy_{}_{}", tag, std::process::id()));
        let _ = std::fs::remove_dir_all(&p);
        std::fs::create_dir_all(&p).unwrap();
        p
    }

    fn fnos_policy(root: &Path) -> DirPolicy {
        DirPolicy { fnos_roots: Some(vec![std::fs::canonicalize(root).unwrap()]), require_vol: false }
    }

    #[test]
    fn within_respects_component_boundary() {
        assert!(within(Path::new("/vol1/share"), Path::new("/vol1/share")));
        assert!(within(Path::new("/vol1/share/music/a.mp3"), Path::new("/vol1/share")));
        assert!(!within(Path::new("/vol1/share-other/a.mp3"), Path::new("/vol1/share")));
        assert!(!within(Path::new("/etc/passwd"), Path::new("/vol1/share")));
        assert!(!within(Path::new("/vol1/1000"), Path::new("/")));
    }

    #[test]
    fn vol_path_rejects_lookalikes() {
        assert!(is_vol_path(Path::new("/vol1/1000/music")));
        assert!(is_vol_path(Path::new("/vol12")));
        assert!(!is_vol_path(Path::new("/volume-fake/music")));
        assert!(!is_vol_path(Path::new("/vol/1000")));
        assert!(!is_vol_path(Path::new("/etc")));
        assert!(!is_vol_path(Path::new("/vol1abc")));
    }

    #[test]
    fn system_dirs_rejected_in_generic_mode() {
        let policy = DirPolicy::default();
        assert!(dir_allowed(Path::new("/etc"), "/etc", &policy).is_err());
        assert!(dir_allowed(Path::new("/etc/passwd"), "/etc/passwd", &policy).is_err());
        assert!(dir_allowed(Path::new("/tmp"), "/tmp", &policy).is_err());
        assert!(dir_allowed(Path::new("/proc"), "/proc", &policy).is_err());
        assert!(dir_allowed(Path::new("/var/log"), "/var/log", &policy).is_err());
        assert!(dir_allowed(Path::new("/"), "/", &policy).is_err());
        assert!(dir_allowed(Path::new("/mnt/music"), "/mnt/music", &policy).is_ok());
        assert!(dir_allowed(Path::new("/vol1/1000/music"), "/vol1/1000/music", &policy).is_ok());
    }

    #[test]
    fn fnos_mode_only_allows_authorized_roots() {
        let base = temp_root("fnos");
        let auth = base.join("auth");
        let sub = auth.join("sub");
        let other = base.join("other");
        std::fs::create_dir_all(&sub).unwrap();
        std::fs::create_dir_all(&other).unwrap();
        let policy = fnos_policy(&auth);

        // 授权目录本身与子目录都可以
        assert!(validate_music_dir(auth.to_str().unwrap(), &policy).is_ok());
        assert!(validate_music_dir(sub.to_str().unwrap(), &policy).is_ok());
        // 授权之外（含同级前缀伪装）、根目录、不存在的目录都被拒绝
        assert!(validate_music_dir(other.to_str().unwrap(), &policy).is_err());
        assert!(validate_music_dir(base.to_str().unwrap(), &policy).is_err());
        #[cfg(unix)]
        {
            assert!(validate_music_dir("/etc", &policy).is_err());
            assert!(validate_music_dir("/tmp", &policy).is_err());
            assert!(validate_music_dir("/proc", &policy).is_err());
            assert!(validate_music_dir("/var/log", &policy).is_err());
            // `..` 穿越：规范化后落到授权目录外
            let escape = format!("{}/../other", auth.display());
            assert!(validate_music_dir(&escape, &policy).is_err());
        }
        // 未授权任何目录时全部拒绝
        let empty = DirPolicy { fnos_roots: Some(vec![]), require_vol: false };
        assert!(validate_music_dir(auth.to_str().unwrap(), &empty).is_err());
        let _ = std::fs::remove_dir_all(&base);
    }

    #[cfg(unix)]
    #[test]
    fn symlink_escape_rejected() {
        use std::os::unix::fs::symlink;
        let base = temp_root("symlink");
        let auth = base.join("auth");
        let other = base.join("other");
        std::fs::create_dir_all(&auth).unwrap();
        std::fs::create_dir_all(&other).unwrap();
        let link = auth.join("link");
        symlink(&other, &link).unwrap();
        let f = other.join("secret.lrc");
        std::fs::write(&f, "x").unwrap();
        let lf = auth.join("secret.lrc");
        symlink(&f, &lf).unwrap();

        let policy = fnos_policy(&auth);
        // 授权目录里的符号链接目录指向外部 → 拒绝
        assert!(validate_music_dir(link.to_str().unwrap(), &policy).is_err());
        // 文件读取同样按真实路径判断 → 符号链接指向外部文件被拒
        let dirs = vec![std::fs::canonicalize(&auth).unwrap()];
        assert!(!file_within_dirs(&lf, &dirs));
        let ok = auth.join("ok.mp3");
        std::fs::write(&ok, "x").unwrap();
        assert!(file_within_dirs(&ok, &dirs));
        let _ = std::fs::remove_dir_all(&base);
    }
}
