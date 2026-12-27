//! Windows 任务栏悬停预览里的播放控制按钮（上一首 / 播放暂停 / 下一首）。
//! 使用 ITaskbarList3::ThumbBarAddButtons 添加按钮，窗口子类化接收 WM_COMMAND(THBN_CLICKED)，
//! 转成 `tray_action` 事件交给前端（与托盘菜单同一套动作，流转模式下同样生效）。

#![cfg(target_os = "windows")]

use std::sync::atomic::{AtomicBool, AtomicIsize, AtomicU32, Ordering};
use std::sync::{Mutex, OnceLock};
use tauri::{AppHandle, Emitter};
use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, WPARAM};
use windows::Win32::Graphics::Dwm::{
    DwmInvalidateIconicBitmaps, DwmSetIconicLivePreviewBitmap, DwmSetIconicThumbnail, DwmSetWindowAttribute,
    DWMWA_BORDER_COLOR, DWMWA_COLOR_NONE, DWMWA_FORCE_ICONIC_REPRESENTATION, DWMWA_HAS_ICONIC_BITMAP,
};
use windows::Win32::Graphics::Gdi::{
    CreateBitmap, CreateDIBSection, DeleteObject, BITMAPINFO, BITMAPINFOHEADER, BI_RGB, DIB_RGB_COLORS, HBITMAP,
};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    RegisterHotKey, MOD_NOREPEAT, VK_MEDIA_NEXT_TRACK, VK_MEDIA_PLAY_PAUSE, VK_MEDIA_PREV_TRACK, VK_MEDIA_STOP,
};
use windows::Win32::UI::Shell::{
    DefSubclassProc, ITaskbarList3, SetWindowSubclass, TaskbarList, THUMBBUTTON, THUMBBUTTONMASK,
    THBF_ENABLED, THB_FLAGS, THB_ICON, THB_TOOLTIP, THBN_CLICKED,
};
use windows::Win32::UI::WindowsAndMessaging::{
    CreateIconIndirect, RegisterWindowMessageW, HICON, ICONINFO, WM_COMMAND, WM_HOTKEY,
    WM_DWMSENDICONICLIVEPREVIEWBITMAP, WM_DWMSENDICONICTHUMBNAIL,
};

const BTN_PREV: u32 = 1;
const BTN_TOGGLE: u32 = 2;
const BTN_NEXT: u32 = 3;

struct Icons {
    prev: HICON,
    play: HICON,
    pause: HICON,
    next: HICON,
}
// HICON 是 GDI 句柄，可跨线程使用
unsafe impl Send for Icons {}
unsafe impl Sync for Icons {}

static ICONS: OnceLock<Icons> = OnceLock::new();
static APP: OnceLock<AppHandle> = OnceLock::new();
static PLAYING: AtomicBool = AtomicBool::new(false);
static ADDED: AtomicBool = AtomicBool::new(false);
static HWND_RAW: AtomicIsize = AtomicIsize::new(0);
/// 资源管理器重启广播消息（RegisterWindowMessage("TaskbarCreated")）
static TASKBAR_MSG: AtomicU32 = AtomicU32::new(0);
/// 任务栏按钮已创建消息（RegisterWindowMessage("TaskbarButtonCreated")）：
/// ThumbBarAddButtons 必须在收到此消息后调用，否则按钮会时有时无
static TASKBAR_BTN_MSG: AtomicU32 = AtomicU32::new(0);
static THUMB_LOGGED: AtomicBool = AtomicBool::new(false);

/// 任务栏悬停缩略图：当前曲目封面（256×256 RGBA）；为空时显示应用 logo
const THUMB_SIDE: usize = 256;
static THUMB: Mutex<Option<Vec<u8>>> = Mutex::new(None);
static LOGO: Mutex<Option<(Vec<u8>, usize, usize)>> = Mutex::new(None);

fn tip(s: &str) -> [u16; 260] {
    let mut buf = [0u16; 260];
    for (i, c) in s.encode_utf16().take(259).enumerate() {
        buf[i] = c;
    }
    buf
}

/// 用 GDI 画 16×16 白色图标（任务栏缩略图工具栏要求 HICON）
unsafe fn make_icon(kind: &str) -> HICON {
    let (w, h) = (16i32, 16i32);
    let mut bmi = BITMAPINFO::default();
    bmi.bmiHeader.biSize = std::mem::size_of::<BITMAPINFOHEADER>() as u32;
    bmi.bmiHeader.biWidth = w;
    bmi.bmiHeader.biHeight = -h; // top-down
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB.0;
    let mut bits: *mut core::ffi::c_void = std::ptr::null_mut();
    let hbm = match CreateDIBSection(None, &bmi, DIB_RGB_COLORS, &mut bits, None, 0) {
        Ok(b) => b,
        Err(_) => return HICON::default(),
    };
    if bits.is_null() {
        let _ = DeleteObject(hbm.into());
        return HICON::default();
    }
    let px = std::slice::from_raw_parts_mut(bits as *mut u32, (w * h) as usize);
    for p in px.iter_mut() {
        *p = 0;
    }
    let mut put = |x: i32, y: i32| {
        if (0..w).contains(&x) && (0..h).contains(&y) {
            px[(y * w + x) as usize] = 0xFFFF_FFFF; // 预乘白色不透明
        }
    };
    match kind {
        "prev" => {
            for y in 4..12 {
                for x in 3..5 {
                    put(x, y);
                }
            }
            for y in 3..=12 {
                let dy = (y as f32 - 7.5).abs();
                let x0 = 7 + (dy * 1.3) as i32;
                for x in x0..=12 {
                    put(x, y);
                }
            }
        }
        "next" => {
            for y in 4..12 {
                for x in 11..13 {
                    put(x, y);
                }
            }
            for y in 3..=12 {
                let dy = (y as f32 - 7.5).abs();
                let x1 = 9 - (dy * 1.3) as i32;
                for x in 3..=x1 {
                    put(x, y);
                }
            }
        }
        "play" => {
            for y in 3..=12 {
                let dy = (y as f32 - 7.5).abs();
                let x1 = 12 - (dy * 1.7) as i32;
                for x in 4..=x1 {
                    put(x, y);
                }
            }
        }
        _ => {
            // pause
            for y in 3..=12 {
                for x in 4..7 {
                    put(x, y);
                }
                for x in 9..12 {
                    put(x, y);
                }
            }
        }
    }
    let mask = CreateBitmap(w, h, 1, 1, None);
    let info = ICONINFO {
        fIcon: true.into(),
        xHotspot: 0,
        yHotspot: 0,
        hbmMask: mask,
        hbmColor: hbm,
    };
    let icon = CreateIconIndirect(&info).unwrap_or_default();
    let _ = DeleteObject(hbm.into());
    let _ = DeleteObject(mask.into());
    icon
}

fn toggle_button(icons: &Icons) -> THUMBBUTTON {
    let playing = PLAYING.load(Ordering::Relaxed);
    let mask: THUMBBUTTONMASK = THB_ICON | THB_TOOLTIP | THB_FLAGS;
    THUMBBUTTON {
        dwMask: mask,
        iId: BTN_TOGGLE,
        iBitmap: 0,
        hIcon: if playing { icons.pause } else { icons.play },
        szTip: tip(if playing { "暂停" } else { "播放" }),
        dwFlags: THBF_ENABLED,
    }
}

unsafe fn taskbar_add(hwnd: HWND) {
    let Some(icons) = ICONS.get() else { return };
    let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
    let tb: Result<ITaskbarList3, _> = CoCreateInstance(&TaskbarList, None, CLSCTX_INPROC_SERVER);
    let Ok(tb) = tb else { return };
    if tb.HrInit().is_err() {
        return;
    }
    let mask: THUMBBUTTONMASK = THB_ICON | THB_TOOLTIP | THB_FLAGS;
    let btns = [
        THUMBBUTTON {
            dwMask: mask,
            iId: BTN_PREV,
            iBitmap: 0,
            hIcon: icons.prev,
            szTip: tip("上一首"),
            dwFlags: THBF_ENABLED,
        },
        toggle_button(icons),
        THUMBBUTTON {
            dwMask: mask,
            iId: BTN_NEXT,
            iBitmap: 0,
            hIcon: icons.next,
            szTip: tip("下一首"),
            dwFlags: THBF_ENABLED,
        },
    ];
    match tb.ThumbBarAddButtons(hwnd, &btns) {
        Ok(()) => {
            ADDED.store(true, Ordering::Relaxed);
            eprintln!("[taskbar] thumb buttons added");
        }
        Err(e) => eprintln!("[taskbar] ThumbBarAddButtons failed: {e}"),
    }
}

unsafe fn taskbar_update(hwnd: HWND) {
    if !ADDED.load(Ordering::Relaxed) {
        return;
    }
    let Some(icons) = ICONS.get() else { return };
    let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
    let tb: Result<ITaskbarList3, _> = CoCreateInstance(&TaskbarList, None, CLSCTX_INPROC_SERVER);
    let Ok(tb) = tb else { return };
    if tb.HrInit().is_err() {
        return;
    }
    let _ = tb.ThumbBarUpdateButtons(hwnd, &[toggle_button(icons)]);
}

unsafe extern "system" fn subclass_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
    _uid: usize,
    _refdata: usize,
) -> LRESULT {
    if msg == WM_DWMSENDICONICTHUMBNAIL || msg == WM_DWMSENDICONICLIVEPREVIEWBITMAP {
        // 任务栏悬停预览：用歌曲封面（或 logo）位图替代窗口截图
        let lp = lparam.0;
        let req_w = (lp & 0xFFFF) as usize;
        let req_h = ((lp >> 16) & 0xFFFF) as usize;
        let side = req_w.min(req_h).clamp(16, THUMB_SIDE);
        if let Ok(bmp) = make_thumb_hbmp(side) {
            if !THUMB_LOGGED.swap(true, Ordering::Relaxed) {
                eprintln!("[taskbar] iconic thumbnail bitmap {}px", side);
            }
            if msg == WM_DWMSENDICONICTHUMBNAIL {
                let _ = DwmSetIconicThumbnail(hwnd, bmp, 0);
            } else {
                let _ = DwmSetIconicLivePreviewBitmap(hwnd, bmp, None, 0);
            }
            let _ = DeleteObject(bmp.into());
        }
        return LRESULT(0);
    }
    if msg == WM_HOTKEY {
        // 全局媒体键（播放/暂停、上一首、下一首、停止）→ 与托盘动作共用前端处理
        let act = match wparam.0 as i32 {
            1 => "toggle",
            2 => "next",
            3 => "prev",
            4 => "stop",
            _ => "",
        };
        if !act.is_empty() {
            if let Some(app) = APP.get() {
                let _ = app.emit("media_key", act);
            }
            return LRESULT(0);
        }
    }
    let btn_msg = TASKBAR_BTN_MSG.load(Ordering::Relaxed);
    if btn_msg != 0 && msg == btn_msg {
        // 任务栏按钮刚创建/重建（首次显示、从托盘重新显示、资源管理器重启）：
        // 这是添加缩略图工具栏按钮的正确时机，之前（窗口尚未注册到任务栏时）添加会失效
        taskbar_add(hwnd);
        return LRESULT(0);
    }
    let tb_msg = TASKBAR_MSG.load(Ordering::Relaxed);
    if tb_msg != 0 && msg == tb_msg {
        // 资源管理器重启：旧按钮已随任务栏销毁，先重置状态；随后 TaskbarButtonCreated 到达时会重新添加
        ADDED.store(false, Ordering::Relaxed);
        taskbar_add(hwnd);
        return LRESULT(0);
    }
    if msg == WM_COMMAND {
        let wp = wparam.0 as u32;
        let code = (wp >> 16) & 0xFFFF;
        if code == THBN_CLICKED {
            let id = wp & 0xFFFF;
            let action = match id {
                BTN_PREV => "prev",
                BTN_TOGGLE => "toggle",
                BTN_NEXT => "next",
                _ => "",
            };
            if !action.is_empty() {
                if let Some(app) = APP.get() {
                    let _ = app.emit("tray_action", action);
                }
                return LRESULT(0);
            }
        }
    }
    DefSubclassProc(hwnd, msg, wparam, lparam)
}

/// 把 RGBA 图缩放到 side×side（最近邻），输出 32bpp BGRA（0xAARRGGBB）像素
fn render_square(src: &[u8], sw: usize, sh: usize, side: usize, bg: Option<[u32; 3]>) -> Vec<u32> {
    let mut out = vec![0u32; side * side];
    if sw == 0 || sh == 0 || src.len() < sw * sh * 4 {
        return out;
    }
    for y in 0..side {
        let sy = (y * sh) / side;
        for x in 0..side {
            let sx = (x * sw) / side;
            let i = (sy * sw + sx) * 4;
            let a = src[i + 3] as u32;
            let (mut r, mut g, mut b) = (src[i] as u32, src[i + 1] as u32, src[i + 2] as u32);
            if let Some(bg) = bg {
                r = (r * a + bg[0] * (255 - a)) / 255;
                g = (g * a + bg[1] * (255 - a)) / 255;
                b = (b * a + bg[2] * (255 - a)) / 255;
            }
            out[y * side + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
        }
    }
    out
}

unsafe fn make_thumb_hbmp(side: usize) -> Result<HBITMAP, ()> {
    let pixels = {
        let cover = THUMB.lock().ok().and_then(|g| g.clone());
        if let Some(rgba) = cover {
            render_square(&rgba, THUMB_SIDE, THUMB_SIDE, side, None)
        } else {
            let logo = LOGO.lock().ok().and_then(|g| g.clone());
            if let Some((rgba, w, h)) = logo {
                render_square(&rgba, w, h, side, Some([0x14, 0x10, 0x14]))
            } else {
                vec![0xFF14_1014u32; side * side]
            }
        }
    };
    let mut bmi = BITMAPINFO::default();
    bmi.bmiHeader.biSize = std::mem::size_of::<BITMAPINFOHEADER>() as u32;
    bmi.bmiHeader.biWidth = side as i32;
    bmi.bmiHeader.biHeight = -(side as i32);
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB.0;
    let mut bits: *mut core::ffi::c_void = std::ptr::null_mut();
    let hbm = CreateDIBSection(None, &bmi, DIB_RGB_COLORS, &mut bits, None, 0).map_err(|_| ())?;
    if bits.is_null() {
        let _ = DeleteObject(hbm.into());
        return Err(());
    }
    std::ptr::copy_nonoverlapping(pixels.as_ptr(), bits as *mut u32, side * side);
    Ok(hbm)
}

/// 设置任务栏缩略图封面（base64 编码的 256×256 RGBA；None = 显示 logo）
pub fn set_thumb(rgba_b64: Option<String>) {
    use base64::Engine;
    let data = rgba_b64
        .and_then(|b| base64::engine::general_purpose::STANDARD.decode(b.as_bytes()).ok())
        .filter(|v| v.len() == THUMB_SIDE * THUMB_SIDE * 4);
    if let Ok(mut g) = THUMB.lock() {
        *g = data;
    }
    let raw = HWND_RAW.load(Ordering::Relaxed);
    if raw != 0 {
        unsafe {
            let _ = DwmInvalidateIconicBitmaps(HWND(raw as *mut core::ffi::c_void));
        }
    }
}

pub fn init(app: &AppHandle, hwnd: HWND, logo: Option<(Vec<u8>, usize, usize)>) {
    let _ = APP.set(app.clone());
    HWND_RAW.store(hwnd.0 as isize, Ordering::Relaxed);
    if let Ok(mut g) = LOGO.lock() {
        *g = logo;
    }
    unsafe {
        // 任务栏缩略图使用应用自绘位图（封面 / logo）
        let force: i32 = 1;
        let _ = DwmSetWindowAttribute(hwnd, DWMWA_FORCE_ICONIC_REPRESENTATION, &force as *const i32 as *const _, 4);
        let _ = DwmSetWindowAttribute(hwnd, DWMWA_HAS_ICONIC_BITMAP, &force as *const i32 as *const _, 4);
        // 去掉 Windows 11 给无边框窗口绘制的系统边框（精简模式/主窗口不再有白边）
        let none: u32 = DWMWA_COLOR_NONE;
        let _ = DwmSetWindowAttribute(hwnd, DWMWA_BORDER_COLOR, &none as *const u32 as *const _, 4);
        // 全局媒体键热键（不依赖 SMTC 会话是否被系统选中）
        for (id, vk, name) in [
            (1, VK_MEDIA_PLAY_PAUSE.0 as u32, "play/pause"),
            (2, VK_MEDIA_NEXT_TRACK.0 as u32, "next"),
            (3, VK_MEDIA_PREV_TRACK.0 as u32, "prev"),
            (4, VK_MEDIA_STOP.0 as u32, "stop"),
        ] {
            match RegisterHotKey(Some(hwnd), id, MOD_NOREPEAT, vk) {
                Ok(()) => {}
                Err(e) => eprintln!("[taskbar] RegisterHotKey {name} failed: {e}"),
            }
        }
        let msg = RegisterWindowMessageW(windows::core::w!("TaskbarCreated"));
        TASKBAR_MSG.store(msg, Ordering::Relaxed);
        let btn_msg = RegisterWindowMessageW(windows::core::w!("TaskbarButtonCreated"));
        TASKBAR_BTN_MSG.store(btn_msg, Ordering::Relaxed);
        let icons = Icons {
            prev: make_icon("prev"),
            play: make_icon("play"),
            pause: make_icon("pause"),
            next: make_icon("next"),
        };
        let _ = ICONS.set(icons);
        let _ = SetWindowSubclass(hwnd, Some(subclass_proc), 0x514E, 0);
        taskbar_add(hwnd);
    }
}

pub fn set_playing(playing: bool) {
    if PLAYING.swap(playing, Ordering::Relaxed) == playing {
        return;
    }
    let raw = HWND_RAW.load(Ordering::Relaxed);
    if raw != 0 {
        unsafe { taskbar_update(HWND(raw as *mut core::ffi::c_void)) };
    }
}
