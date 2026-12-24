//! Windows 桌面集成：单实例、开机自启。
//! （全局媒体键 / SMTC 在 media.rs）

/// 单实例：已有实例时唤起它的主窗口并退出当前进程
#[cfg(target_os = "windows")]
pub fn ensure_single_instance() {
    use windows::core::w;
    use windows::Win32::Foundation::{GetLastError, ERROR_ALREADY_EXISTS};
    use windows::Win32::System::Threading::CreateMutexW;
    use windows::Win32::UI::WindowsAndMessaging::{FindWindowW, SetForegroundWindow, ShowWindow, SW_RESTORE, SW_SHOW};
    unsafe {
        // 句柄故意不关闭：随进程存活，保证第二个实例能检测到互斥体
        let _ = CreateMutexW(None, false, w!("Local\\QingNingMusic_SingleInstance"));
        if GetLastError() == ERROR_ALREADY_EXISTS {
            if let Ok(hwnd) = FindWindowW(None, w!("青柠音乐")) {
                if !hwnd.0.is_null() {
                    let _ = ShowWindow(hwnd, SW_SHOW);
                    let _ = ShowWindow(hwnd, SW_RESTORE);
                    let _ = SetForegroundWindow(hwnd);
                }
            }
            std::process::exit(0);
        }
    }
}

#[cfg(not(target_os = "windows"))]
pub fn ensure_single_instance() {}

#[cfg(target_os = "windows")]
fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

/// 是否已设置开机自启（HKCU\...\Run 下的 QingNingMusic 值）
pub fn autostart_get() -> bool {
    #[cfg(target_os = "windows")]
    unsafe {
        use windows::core::PCWSTR;
        use windows::Win32::System::Registry::{RegCloseKey, RegOpenKeyExW, RegQueryValueExW, HKEY, KEY_READ};
        let mut hkey = HKEY::default();
        let path = wide(r"Software\Microsoft\Windows\CurrentVersion\Run");
        if RegOpenKeyExW(windows::Win32::System::Registry::HKEY_CURRENT_USER, PCWSTR(path.as_ptr()), Some(0), KEY_READ, &mut hkey).0 != 0 {
            return false;
        }
        let name = wide("QingNingMusic");
        let mut sz: u32 = 0;
        let r = RegQueryValueExW(hkey, PCWSTR(name.as_ptr()), None, None, None, Some(&mut sz));
        let _ = RegCloseKey(hkey);
        r.0 == 0 && sz > 0
    }
    #[cfg(not(target_os = "windows"))]
    {
        false
    }
}

/// 设置 / 取消开机自启；自启时带 `--autostart` 参数，启动后直接隐藏到托盘
pub fn autostart_set(enabled: bool) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    unsafe {
        use windows::core::PCWSTR;
        use windows::Win32::System::Registry::{
            RegCloseKey, RegCreateKeyExW, RegDeleteValueW, RegSetValueExW, HKEY, KEY_QUERY_VALUE, KEY_SET_VALUE,
            REG_OPTION_NON_VOLATILE, REG_SZ,
        };
        let mut hkey = HKEY::default();
        let path = wide(r"Software\Microsoft\Windows\CurrentVersion\Run");
        let r = RegCreateKeyExW(
            windows::Win32::System::Registry::HKEY_CURRENT_USER,
            PCWSTR(path.as_ptr()),
            Some(0),
            PCWSTR::null(),
            REG_OPTION_NON_VOLATILE,
            KEY_SET_VALUE | KEY_QUERY_VALUE,
            None,
            &mut hkey,
            None,
        );
        if r.0 != 0 {
            return Err(format!("打开注册表失败（错误 {}）", r.0));
        }
        let name = wide("QingNingMusic");
        let res = if enabled {
            let exe = std::env::current_exe().map_err(|e| e.to_string())?;
            let val = format!("\"{}\" --autostart", exe.display());
            let data = wide(&val);
            let bytes: &[u8] = std::slice::from_raw_parts(data.as_ptr() as *const u8, data.len() * 2);
            let r = RegSetValueExW(hkey, PCWSTR(name.as_ptr()), Some(0), REG_SZ, Some(bytes));
            if r.0 != 0 { Err(format!("写入开机自启失败（错误 {}）", r.0)) } else { Ok(()) }
        } else {
            let _ = RegDeleteValueW(hkey, PCWSTR(name.as_ptr()));
            Ok(())
        };
        let _ = RegCloseKey(hkey);
        res
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = enabled;
        Ok(())
    }
}
