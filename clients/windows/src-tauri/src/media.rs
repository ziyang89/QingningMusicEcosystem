//! 系统媒体控制（SMTC）：让 Windows 媒体键 / 锁屏媒体面板 / 音量键弹出卡片显示当前歌曲，
//! 并把 播放暂停 / 上一首 / 下一首 / 停止 通过 `media_key` 事件发回前端执行。

use std::sync::Mutex;
use tauri::{AppHandle, Emitter};
use windows::Foundation::{TimeSpan, TypedEventHandler};
use windows::Media::Playback::MediaPlayer;
use windows::Media::{
    MediaPlaybackStatus, MediaPlaybackType, SystemMediaTransportControls, SystemMediaTransportControlsButton,
    SystemMediaTransportControlsButtonPressedEventArgs, SystemMediaTransportControlsTimelineProperties,
};
use windows::Win32::System::WinRT::{RoInitialize, RO_INIT_MULTITHREADED};

struct State {
    _player: MediaPlayer,
    smtc: SystemMediaTransportControls,
    _handler: TypedEventHandler<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>,
}
// WinRT 对象由 Windows 保证线程安全（agile），这里仅持有引用
unsafe impl Send for State {}

static STATE: Mutex<Option<State>> = Mutex::new(None);

pub fn init(app: &AppHandle) {
    let app = app.clone();
    std::thread::spawn(move || {
        unsafe {
            let _ = RoInitialize(RO_INIT_MULTITHREADED);
        }
        let player = match MediaPlayer::new() {
            Ok(p) => p,
            Err(e) => {
                eprintln!("[media] MediaPlayer::new failed: {e}");
                return;
            }
        };
        let smtc = match player.SystemMediaTransportControls() {
            Ok(s) => s,
            Err(e) => {
                eprintln!("[media] smtc failed: {e}");
                return;
            }
        };
        let _ = smtc.SetIsEnabled(true);
        let _ = smtc.SetIsPlayEnabled(true);
        let _ = smtc.SetIsPauseEnabled(true);
        let _ = smtc.SetIsNextEnabled(true);
        let _ = smtc.SetIsPreviousEnabled(true);
        let _ = smtc.SetIsStopEnabled(true);
        let _ = smtc.SetPlaybackStatus(MediaPlaybackStatus::Paused);
        let emit_app = app.clone();
        let handler = TypedEventHandler::<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>::new(
            move |_sender, args| {
                let args = args.ok()?;
                let btn = args.Button()?;
                let act = if btn == SystemMediaTransportControlsButton::Play {
                    "play"
                } else if btn == SystemMediaTransportControlsButton::Pause {
                    "pause"
                } else if btn == SystemMediaTransportControlsButton::Next {
                    "next"
                } else if btn == SystemMediaTransportControlsButton::Previous {
                    "prev"
                } else if btn == SystemMediaTransportControlsButton::Stop {
                    "stop"
                } else {
                    return Ok(());
                };
                let _ = emit_app.emit("media_key", act);
                Ok(())
            },
        );
        if let Err(e) = smtc.ButtonPressed(&handler) {
            eprintln!("[media] ButtonPressed hook failed: {e}");
        }
        if let Ok(mut g) = STATE.lock() {
            *g = Some(State { _player: player, smtc, _handler: handler });
        }
        eprintln!("[media] smtc ready");
    });
}

/// 更新 SMTC 卡片上的曲目信息、播放状态与时间轴
pub fn set_meta(title: &str, artist: &str, album: &str, playing: bool, duration_ms: i64, position_ms: i64) {
    let g = match STATE.lock() {
        Ok(g) => g,
        Err(_) => return,
    };
    let Some(st) = g.as_ref() else { return };
    let _ = st.smtc.SetPlaybackStatus(if playing { MediaPlaybackStatus::Playing } else { MediaPlaybackStatus::Paused });
    if let Ok(up) = st.smtc.DisplayUpdater() {
        let _ = up.SetType(MediaPlaybackType::Music);
        if let Ok(props) = up.MusicProperties() {
            let _ = props.SetTitle(&windows::core::HSTRING::from(title));
            let _ = props.SetArtist(&windows::core::HSTRING::from(artist));
            let _ = props.SetAlbumTitle(&windows::core::HSTRING::from(album));
        }
        let _ = up.Update();
    }
    if duration_ms > 0 {
        if let Ok(tl) = SystemMediaTransportControlsTimelineProperties::new() {
            let ticks = |ms: i64| TimeSpan { Duration: ms.max(0) * 10_000 };
            let _ = tl.SetStartTime(ticks(0));
            let _ = tl.SetEndTime(ticks(duration_ms));
            let _ = tl.SetMinSeekTime(ticks(0));
            let _ = tl.SetMaxSeekTime(ticks(duration_ms));
            let _ = tl.SetPosition(ticks(position_ms.clamp(0, duration_ms)));
            let _ = st.smtc.UpdateTimelineProperties(&tl);
        }
    }
}
