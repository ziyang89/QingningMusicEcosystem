//! 首次安装引导（1.0.2 起）。
//!
//! - 首次启动（`users` 表为空）且没有显式提供 `--admin-password` / `QN_ADMIN_PASSWORD` 时，
//!   不再自动创建管理员账号，而是等用户在浏览器里完成引导第 1 步
//!   `POST /api/v1/setup/account` 设置管理员用户名与密码；
//! - 引导第 2 步「绑定小爱音箱」可以完成也可以跳过，状态记在 `data_dir/setup.json`：
//!   `{ "pendingCast": true, "completedAt": 0 }`。
//! - 老安装（已有账号 / 没有 `setup.json`）不会被引导打扰；
//!   显式给了管理员密码（脚本、测试、CLI）时仍按旧行为直接建号并视为已完成引导。

use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SetupState {
    /// 通过首次引导创建了账号、但第 2 步（小爱音箱流转）还没完成或跳过
    #[serde(default)]
    pub pending_cast: bool,
    /// 引导完成时间戳（秒；0 = 未完成）
    #[serde(default)]
    pub completed_at: i64,
}

fn path(data_dir: &Path) -> PathBuf {
    data_dir.join("setup.json")
}

/// 读取引导状态；文件不存在或损坏时返回默认值（视为无需引导）
pub fn load(data_dir: &Path) -> SetupState {
    match std::fs::read_to_string(path(data_dir)) {
        Ok(s) => serde_json::from_str::<SetupState>(&s).unwrap_or_default(),
        Err(_) => SetupState::default(),
    }
}

/// 原子写入 `data_dir/setup.json`
pub fn save(data_dir: &Path, st: &SetupState) -> Result<(), String> {
    let json = serde_json::to_string_pretty(st).map_err(|e| e.to_string())?;
    let tmp = data_dir.join("setup.json.tmp");
    let dst = path(data_dir);
    std::fs::write(&tmp, json).map_err(|e| format!("写入引导状态失败：{e}"))?;
    std::fs::rename(&tmp, &dst).map_err(|e| format!("保存引导状态失败：{e}"))?;
    Ok(())
}

/// 首次引导创建的账号是否还在等第 2 步（小爱音箱）；老安装（无 setup.json）为 false
pub fn pending_cast(data_dir: &Path) -> bool {
    load(data_dir).pending_cast
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_and_default() {
        let dir = std::env::temp_dir().join(format!("qn_setup_test_{}", uuid::Uuid::new_v4().simple()));
        std::fs::create_dir_all(&dir).unwrap();
        assert!(!pending_cast(&dir));
        assert_eq!(load(&dir).completed_at, 0);
        save(&dir, &SetupState { pending_cast: true, completed_at: 0 }).unwrap();
        assert!(pending_cast(&dir));
        let st = load(&dir);
        assert!(st.pending_cast && st.completed_at == 0);
        save(&dir, &SetupState { pending_cast: false, completed_at: 123 }).unwrap();
        assert!(!pending_cast(&dir));
        assert_eq!(load(&dir).completed_at, 123);
        // 损坏文件按默认值处理
        std::fs::write(dir.join("setup.json"), b"not json").unwrap();
        assert!(!pending_cast(&dir));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
