#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod api;
mod audio;
mod core;
mod lyrics;
mod media;
mod models;
mod player;
mod session;
mod syswin;
mod taskbar;

use core::AppCtx;
use models::*;
use serde_json::Value;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{Emitter, Manager, State};

/// 用户从托盘选择「退出」时置位，允许窗口真正关闭
static QUITTING: AtomicBool = AtomicBool::new(false);
/// 进入精简模式前保存的普通窗口状态：(x, y, w, h, maximized)，均为逻辑像素
static MINI_SAVED: std::sync::Mutex<Option<(i32, i32, u32, u32, bool)>> = std::sync::Mutex::new(None);

async fn run<T: Send + 'static>(f: impl FnOnce() -> T + Send + 'static) -> Result<T, String> {
    tauri::async_runtime::spawn_blocking(f).await.map_err(|e| format!("内部错误：{e}"))
}

// ---------------------------------------------------------------- 启动 / 登录

#[tauri::command]
async fn app_boot(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.boot()).await
}

#[tauri::command]
fn app_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

#[tauri::command]
async fn discover_lan(ctx: State<'_, Arc<AppCtx>>) -> Result<Vec<EndpointInfo>, String> {
    let c = ctx.inner().clone();
    run(move || c.discover()).await
}

#[tauri::command]
async fn login_password(ctx: State<'_, Arc<AppCtx>>, base: String, username: String, password: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.login_password(&base, &username, &password)).await?
}

#[tauri::command]
async fn qr_start(ctx: State<'_, Arc<AppCtx>>, base: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.qr_start(&base)).await?
}

#[tauri::command]
async fn qr_poll(ctx: State<'_, Arc<AppCtx>>, code: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.qr_poll(&code)).await?
}

#[tauri::command]
async fn qr_cancel(ctx: State<'_, Arc<AppCtx>>, code: String) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.qr_cancel(&code)).await
}

#[tauri::command]
async fn logout(ctx: State<'_, Arc<AppCtx>>) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.logout()).await
}

// ---------------------------------------------------------------- 曲库 / 详情 / 搜索

#[tauri::command]
async fn library_load(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.load_library()).await?
}

#[tauri::command]
async fn playlists_list(ctx: State<'_, Arc<AppCtx>>) -> Result<Vec<Playlist>, String> {
    let c = ctx.inner().clone();
    run(move || c.playlists()).await?
}

#[tauri::command]
async fn search(ctx: State<'_, Arc<AppCtx>>, q: String) -> Result<SearchResult, String> {
    let c = ctx.inner().clone();
    run(move || c.search(&q)).await?
}

#[tauri::command]
async fn album_detail(ctx: State<'_, Arc<AppCtx>>, id: String) -> Result<AlbumDetail, String> {
    let c = ctx.inner().clone();
    run(move || c.album_detail(&id)).await?
}

#[tauri::command]
async fn artist_tracks(ctx: State<'_, Arc<AppCtx>>, id: String) -> Result<Vec<Track>, String> {
    let c = ctx.inner().clone();
    run(move || c.artist_tracks(&id)).await?
}

#[tauri::command]
async fn playlist_detail(ctx: State<'_, Arc<AppCtx>>, id: String) -> Result<PlaylistDetail, String> {
    let c = ctx.inner().clone();
    run(move || c.playlist_detail(&id)).await?
}

// ---------------------------------------------------------------- 收藏 / 歌单操作

#[tauri::command]
async fn favorite_toggle(ctx: State<'_, Arc<AppCtx>>, track_id: String) -> Result<bool, String> {
    let c = ctx.inner().clone();
    run(move || c.toggle_favorite(&track_id)).await?
}

#[tauri::command]
async fn playlist_create(ctx: State<'_, Arc<AppCtx>>, name: String, desc: String) -> Result<Playlist, String> {
    let c = ctx.inner().clone();
    run(move || c.playlist_create(&name, &desc)).await?
}

#[tauri::command]
async fn playlist_add(ctx: State<'_, Arc<AppCtx>>, playlist_id: String, track_id: String) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.playlist_add(&playlist_id, &track_id)).await?
}

#[tauri::command]
async fn playlist_delete(ctx: State<'_, Arc<AppCtx>>, id: String) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.playlist_delete(&id)).await?
}

#[tauri::command]
async fn playlist_remove_track(ctx: State<'_, Arc<AppCtx>>, playlist_id: String, track_id: String) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.playlist_remove_track(&playlist_id, &track_id)).await?
}

// ---------------------------------------------------------------- 播放控制

// 播放相关命令统一放到阻塞线程池执行：它们内部会同步等待音频线程（seek 解码快进可达数秒），
// 若作为同步命令运行在窗口主线程上，会把整个界面卡住（表现为切歌/拖进度时假死）。
#[tauri::command]
async fn play_list(ctx: State<'_, Arc<AppCtx>>, tracks: Vec<Track>, start: usize) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.play_list(tracks, start)).await
}

#[tauri::command]
async fn play_list_from(ctx: State<'_, Arc<AppCtx>>, tracks: Vec<Track>, start: usize, pos_ms: i64) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.play_list_from(tracks, start, pos_ms)).await
}

#[tauri::command]
async fn play_shuffled(ctx: State<'_, Arc<AppCtx>>, tracks: Vec<Track>) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.play_shuffled(tracks)).await
}

#[tauri::command]
async fn player_toggle(ctx: State<'_, Arc<AppCtx>>) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_toggle()).await
}

#[tauri::command]
async fn player_next(ctx: State<'_, Arc<AppCtx>>) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_next()).await
}

#[tauri::command]
async fn player_prev(ctx: State<'_, Arc<AppCtx>>) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_prev()).await
}

#[tauri::command]
async fn player_jump(ctx: State<'_, Arc<AppCtx>>, idx: usize) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_jump(idx)).await
}

#[tauri::command]
async fn player_seek(ctx: State<'_, Arc<AppCtx>>, ms: i64) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_seek(ms)).await?
}

#[tauri::command]
async fn player_volume(ctx: State<'_, Arc<AppCtx>>, volume: f32) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.player_volume(volume)).await
}

#[tauri::command]
async fn player_state(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.player_state()).await
}

#[tauri::command]
async fn queue_get(ctx: State<'_, Arc<AppCtx>>) -> Result<Vec<Track>, String> {
    let c = ctx.inner().clone();
    run(move || c.queue_get()).await
}

#[tauri::command]
async fn queue_reorder(ctx: State<'_, Arc<AppCtx>>, from: usize, to: usize) -> Result<(), String> {
    let c = ctx.inner().clone();
    run(move || c.queue_reorder(from, to)).await
}

// ---------------------------------------------------------------- 歌词 / 封面

#[tauri::command]
async fn lyric_get(ctx: State<'_, Arc<AppCtx>>, track_id: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.lyric_get(&track_id)).await
}

#[tauri::command]
async fn enrich_track(ctx: State<'_, Arc<AppCtx>>, track_id: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.enrich_track(&track_id)).await?
}

#[tauri::command]
async fn cover_get(ctx: State<'_, Arc<AppCtx>>, uri: String) -> Result<String, String> {
    let c = ctx.inner().clone();
    run(move || c.cover_get(&uri)).await?
}

// ---------------------------------------------------------------- 账号 / 更新 / 外链

#[tauri::command]
async fn change_password(ctx: State<'_, Arc<AppCtx>>, old_password: String, new_password: String) -> Result<i64, String> {
    let c = ctx.inner().clone();
    run(move || c.change_password(&old_password, &new_password)).await?
}

#[tauri::command]
async fn check_update(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.check_update()).await?
}

#[tauri::command]
async fn update_download(app: tauri::AppHandle, ctx: State<'_, Arc<AppCtx>>, url: String, version: String, sha256: String) -> Result<String, String> {
    let c = ctx.inner().clone();
    run(move || c.update_download(&app, &url, &version, &sha256)).await?
}

#[tauri::command]
async fn update_install(app: tauri::AppHandle, path: String) -> Result<(), String> {
    core::AppCtx::update_install(&app, &path)
}

#[tauri::command]
fn autostart_get() -> bool {
    syswin::autostart_get()
}

#[tauri::command]
fn autostart_set(enabled: bool) -> Result<(), String> {
    syswin::autostart_set(enabled)
}

/// 同步系统媒体控制（SMTC）卡片信息
#[tauri::command]
fn media_set_meta(title: String, artist: String, album: String, playing: bool, duration_ms: i64, position_ms: i64) {
    #[cfg(target_os = "windows")]
    media::set_meta(&title, &artist, &album, playing, duration_ms, position_ms);
    #[cfg(not(target_os = "windows"))]
    let _ = (title, artist, album, playing, duration_ms, position_ms);
}

// ---------------------------------------------------------------- 无边框窗口控制

#[tauri::command]
async fn cast_status(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_status()).await?
}

#[tauri::command]
async fn cast_devices(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_devices()).await?
}

#[tauri::command]
async fn cast_select_device(ctx: State<'_, Arc<AppCtx>>, device_id: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_select_device(&device_id)).await?
}

#[tauri::command]
async fn cast_play(ctx: State<'_, Arc<AppCtx>>, track_id: String) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_play(&track_id)).await?
}

#[tauri::command]
async fn cast_queue(ctx: State<'_, Arc<AppCtx>>, track_ids: Vec<String>, index: usize, current_track_id: String, mode: String, play_now: bool) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_queue(track_ids, index, &current_track_id, &mode, play_now)).await?
}

#[tauri::command]
async fn cast_stop(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_stop()).await?
}

#[tauri::command]
async fn cast_live(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_live()).await?
}

#[tauri::command]
async fn cast_pause(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_pause()).await?
}

#[tauri::command]
async fn cast_resume(ctx: State<'_, Arc<AppCtx>>) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_resume()).await?
}

#[tauri::command]
async fn cast_volume(ctx: State<'_, Arc<AppCtx>>, volume: i64) -> Result<Value, String> {
    let c = ctx.inner().clone();
    run(move || c.cast_volume(volume)).await?
}

#[tauri::command]
fn win_minimize(window: tauri::Window) {
    let _ = window.minimize();
}

#[tauri::command]
fn win_toggle_maximize(window: tauri::Window) {
    if window.is_maximized().unwrap_or(false) {
        let _ = window.unmaximize();
    } else {
        let _ = window.maximize();
    }
}

/// 关闭按钮不退出程序：隐藏到右下角托盘继续播放
#[tauri::command]
fn win_close(window: tauri::Window) {
    let _ = window.hide();
}

/// 同步播放状态给任务栏缩略图工具栏（切换 播放/暂停 图标）
#[tauri::command]
fn taskbar_set_playing(playing: bool) {
    #[cfg(target_os = "windows")]
    taskbar::set_playing(playing);
    #[cfg(not(target_os = "windows"))]
    let _ = playing;
}

/// 设置任务栏悬停缩略图（歌曲封面 base64 RGBA 256×256；None 显示 logo）
#[tauri::command]
fn taskbar_set_thumb(data: Option<String>) {
    #[cfg(target_os = "windows")]
    taskbar::set_thumb(data);
    #[cfg(not(target_os = "windows"))]
    let _ = data;
}

/// 显示桌面歌词浮窗（透明无边框置顶、不占任务栏，首次打开定位在屏幕底部居中）
#[tauri::command]
async fn lyrics_show(app: tauri::AppHandle) -> Result<(), String> {
    if let Some(w) = app.get_webview_window("lyrics") {
        let _ = w.set_ignore_cursor_events(false);
        let _ = w.show();
        let _ = w.set_focus();
        return Ok(());
    }
    let mut builder = tauri::WebviewWindowBuilder::new(&app, "lyrics", tauri::WebviewUrl::App("lyrics.html".into()))
        .title("桌面歌词")
        .inner_size(860.0, 184.0)
        .decorations(false)
        .transparent(true)
        .background_color(tauri::window::Color(0, 0, 0, 0))
        .shadow(false)
        .always_on_top(true)
        .skip_taskbar(true)
        .resizable(false)
        .maximizable(false)
        .minimizable(false)
        .focused(false)
        .visible(false);
    // WebView2 要求同一 user data 目录下的多个 webview 使用完全一致的浏览器参数（否则 0x8007139F）
    if let Some(args) = app.config().app.windows.first().and_then(|w| w.additional_browser_args.clone()) {
        builder = builder.additional_browser_args(&args);
    }
    let w = builder.build().map_err(|e| e.to_string())?;
    if let Ok(Some(m)) = w.primary_monitor() {
        let s = m.scale_factor();
        let mw = m.size().width as f64 / s;
        let mh = m.size().height as f64 / s;
        let x = ((mw - 860.0) / 2.0).max(0.0);
        let y = (mh - 184.0 - 150.0).max(0.0);
        let _ = w.set_position(tauri::LogicalPosition::new(x, y));
    }
    let _ = w.show();
    Ok(())
}

#[tauri::command]
fn lyrics_hide(app: tauri::AppHandle) {
    if let Some(w) = app.get_webview_window("lyrics") {
        let _ = w.set_ignore_cursor_events(false);
        let _ = w.hide();
    }
}

/// 锁定桌面歌词：鼠标穿透到下层窗口（解锁由主界面底栏「词」按钮关闭/重开或托盘菜单完成）
#[tauri::command]
fn lyrics_set_locked(app: tauri::AppHandle, locked: bool) -> Result<(), String> {
    if let Some(w) = app.get_webview_window("lyrics") {
        w.set_ignore_cursor_events(locked).map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// 精简模式（迷你播放条）：窗口缩成右下角小条并置顶，退出时还原原尺寸与位置
#[tauri::command]
fn win_set_mini(window: tauri::Window, on: bool) -> Result<(), String> {
    use tauri::{LogicalPosition, LogicalSize};
    const MW: f64 = 320.0;
    const MH: f64 = 64.0;
    const MIN_W: f64 = 1000.0;
    const MIN_H: f64 = 640.0;
    if on {
        let scale = window.scale_factor().map_err(|e| e.to_string())?;
        let maximized = window.is_maximized().unwrap_or(false);
        if maximized {
            if let Ok(mut g) = MINI_SAVED.lock() {
                *g = Some((0, 0, 0, 0, true));
            }
            let _ = window.unmaximize();
        } else {
            let pos = window.outer_position().map_err(|e| e.to_string())?;
            let size = window.inner_size().map_err(|e| e.to_string())?;
            let (x, y) = ((pos.x as f64 / scale) as i32, (pos.y as f64 / scale) as i32);
            let (w, h) = ((size.width as f64 / scale) as u32, (size.height as f64 / scale) as u32);
            if let Ok(mut g) = MINI_SAVED.lock() {
                *g = Some((x, y, w, h, false));
            }
        }
        let (mw, mh) = window
            .current_monitor()
            .ok()
            .flatten()
            .map(|m| {
                let s = m.scale_factor();
                ((m.size().width as f64 / s) as i32, (m.size().height as f64 / s) as i32)
            })
            .unwrap_or((1920, 1080));
        // 不用 set_resizable(false)：禁用缩放样式后 Windows 会在无边框窗口外侧画出白色系统边框
        let _ = window.set_min_size(Some(LogicalSize::new(MW, MH)));
        let _ = window.set_max_size(Some(LogicalSize::new(MW, MH)));
        let _ = window.set_size(LogicalSize::new(MW, MH));
        let x = (mw - MW as i32 - 24).max(0);
        let y = (mh - MH as i32 - 88).max(0);
        let _ = window.set_position(LogicalPosition::new(x, y));
        let _ = window.set_always_on_top(true);
    } else {
        let saved = MINI_SAVED.lock().ok().and_then(|mut g| g.take());
        let _ = window.set_always_on_top(false);
        let _ = window.set_min_size(Some(LogicalSize::new(MIN_W, MIN_H)));
        let _ = window.set_max_size(None::<LogicalSize<f64>>);
        match saved {
            Some((_, _, _, _, true)) => {
                let _ = window.set_size(LogicalSize::new(1360.0, 900.0));
                let _ = window.maximize();
            }
            Some((x, y, w, h, false)) if w >= 400 && h >= 300 => {
                let _ = window.set_size(LogicalSize::new(w as f64, h as f64));
                let _ = window.set_position(LogicalPosition::new(x, y));
            }
            _ => {
                let _ = window.set_size(LogicalSize::new(1360.0, 900.0));
                let _ = window.center();
            }
        }
    }
    Ok(())
}

fn show_main(app: &tauri::AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
    let _ = app.emit("tray_action", "show");
}

fn setup_tray(app: &tauri::App) -> tauri::Result<()> {
    let show_i = MenuItem::with_id(app, "show", "显示主界面", true, None::<&str>)?;
    let toggle_i = MenuItem::with_id(app, "toggle", "播放 / 暂停", true, None::<&str>)?;
    let prev_i = MenuItem::with_id(app, "prev", "上一首", true, None::<&str>)?;
    let next_i = MenuItem::with_id(app, "next", "下一首", true, None::<&str>)?;
    let lyrics_i = MenuItem::with_id(app, "lyrics", "桌面歌词", true, None::<&str>)?;
    let sep = PredefinedMenuItem::separator(app)?;
    let quit_i = MenuItem::with_id(app, "quit", "退出青柠音乐", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show_i, &toggle_i, &prev_i, &next_i, &lyrics_i, &sep, &quit_i])?;
    let mut builder = TrayIconBuilder::with_id("qn-tray")
        .tooltip("青柠音乐")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id.as_ref() {
            "show" => show_main(app),
            "toggle" | "prev" | "next" | "lyrics" => {
                let _ = app.emit("tray_action", event.id.as_ref());
            }
            "quit" => {
                QUITTING.store(true, Ordering::SeqCst);
                app.exit(0);
            }
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
                show_main(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        builder = builder.icon(icon.clone());
    }
    builder.build(app)?;
    Ok(())
}

#[tauri::command]
fn open_url(url: String) -> Result<(), String> {
    if !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err("仅支持 http/https 链接".into());
    }
    std::process::Command::new("cmd")
        .args(["/C", "start", "", &url])
        .spawn()
        .map(|_| ())
        .map_err(|e| e.to_string())
}

#[cfg(target_os = "windows")]
fn enable_dpi_awareness() {
    #[link(name = "user32")]
    extern "system" {
        fn SetProcessDpiAwarenessContext(value: isize) -> i32;
        fn SetProcessDPIAware() -> i32;
    }
    unsafe {
        // PER_MONITOR_AWARE_V2：让窗口/WebView2 按真实缩放比布局，而不是被系统虚拟化拉伸
        if SetProcessDpiAwarenessContext(-4) == 0 {
            let _ = SetProcessDPIAware();
        }
    }
}

fn main() {
    #[cfg(target_os = "windows")]
    enable_dpi_awareness();
    syswin::ensure_single_instance();
    eprintln!("[boot] starting");
    let autostart_launch = std::env::args().any(|a| a == "--autostart");
    tauri::Builder::default()
        .setup(move |app| {
            eprintln!("[boot] setup start");
            let ctx = AppCtx::new(app.handle().clone());
            app.manage(ctx);
            if let Some(w) = app.get_webview_window("main") {
                if std::env::var("QN_DEVTOOLS").is_ok() {
                    w.open_devtools();
                }
                #[cfg(target_os = "windows")]
                {
                    if let Ok(hwnd) = w.hwnd() {
                        let logo = app
                            .default_window_icon()
                            .map(|img| (img.rgba().to_vec(), img.width() as usize, img.height() as usize));
                        taskbar::init(app.handle(), hwnd, logo);
                    }
                }
                if autostart_launch {
                    let _ = w.hide();
                }
            }
            if let Err(e) = setup_tray(app) {
                eprintln!("[boot] tray setup failed: {e}");
            }
            #[cfg(target_os = "windows")]
            media::init(app.handle());
            eprintln!("[boot] setup done");
            Ok(())
        })
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                // 只有主窗口关闭 = 隐藏到托盘继续播放；桌面歌词等辅助窗口正常关闭
                if window.label() == "main" && !QUITTING.load(Ordering::SeqCst) {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            app_boot,
            app_version,
            discover_lan,
            login_password,
            qr_start,
            qr_poll,
            qr_cancel,
            logout,
            library_load,
            playlists_list,
            search,
            album_detail,
            artist_tracks,
            playlist_detail,
            favorite_toggle,
            playlist_create,
            playlist_add,
            playlist_delete,
            playlist_remove_track,
            play_list,
            play_list_from,
            play_shuffled,
            player_toggle,
            player_next,
            player_prev,
            player_jump,
            player_seek,
            player_volume,
            player_state,
            queue_get,
            queue_reorder,
            lyric_get,
            enrich_track,
            cover_get,
            change_password,
            check_update,
            update_download,
            update_install,
            autostart_get,
            autostart_set,
            media_set_meta,
            cast_status,
            cast_devices,
            cast_select_device,
            cast_play,
            cast_queue,
            cast_stop,
            cast_live,
            cast_pause,
            cast_resume,
            cast_volume,
            win_minimize,
            win_toggle_maximize,
            win_close,
            win_set_mini,
            taskbar_set_playing,
            taskbar_set_thumb,
            lyrics_show,
            lyrics_hide,
            lyrics_set_locked,
            open_url,
        ])
        .run(tauri::generate_context!())
        .expect("error while running QingNingMusic");
}
