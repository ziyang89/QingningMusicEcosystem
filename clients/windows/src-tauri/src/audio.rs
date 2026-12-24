//! 音频线程：rodio 的 `OutputStream` 非 Send，统一放在独立线程里持有；
//! 其它线程通过 `AudioHandle` 发命令并同步拿回结果。

use crate::player::Player;
use std::path::PathBuf;
use std::sync::mpsc::{self, Sender, SyncSender};
use std::thread;

pub enum AudioCmd {
    PlayFile { path: PathBuf, duration_ms: i64, reply: SyncSender<Result<(), String>> },
    /// 切换暂停/继续；未加载或已播完返回 None
    Toggle { reply: SyncSender<Option<bool>> },
    /// 暂停（已暂停或未加载时无操作）
    Pause,
    Stop,
    SetVolume(f32),
    Seek { ms: i64, reply: SyncSender<Result<(), String>> },
    State { reply: SyncSender<AudioState> },
}

#[derive(Debug, Clone, Copy, Default)]
pub struct AudioState {
    pub loaded: bool,
    pub paused: bool,
    pub ended: bool,
    pub pos_ms: i64,
}

#[derive(Clone)]
pub struct AudioHandle {
    tx: Sender<AudioCmd>,
}

impl AudioHandle {
    pub fn spawn(volume: f32) -> Self {
        let (tx, rx) = mpsc::channel::<AudioCmd>();
        thread::Builder::new()
            .name("qn-audio".into())
            .spawn(move || {
                let mut player: Option<Player> = None;
                let mut want_volume = volume.clamp(0.0, 1.0);
                while let Ok(cmd) = rx.recv() {
                    match cmd {
                        AudioCmd::PlayFile { path, duration_ms, reply } => {
                            if player.is_none() {
                                match Player::new(want_volume) {
                                    Ok(p) => player = Some(p),
                                    Err(e) => {
                                        let _ = reply.send(Err(e));
                                        continue;
                                    }
                                }
                            }
                            let p = player.as_mut().unwrap();
                            // rodio 的 symphonia 解码器遇到异常文件可能 panic（SeekError → unreachable），兜住避免线程崩溃
                            let res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                                p.play_file(&path, duration_ms)
                            }))
                            .unwrap_or_else(|_| Err("解码器异常".to_string()));
                            let _ = reply.send(res);
                        }
                        AudioCmd::Toggle { reply } => {
                            let out = match player.as_mut() {
                                Some(p) if p.loaded && !p.ended() => {
                                    p.toggle();
                                    Some(p.paused)
                                }
                                _ => None,
                            };
                            let _ = reply.send(out);
                        }
                        AudioCmd::Pause => {
                            if let Some(p) = player.as_mut() {
                                if p.loaded && !p.ended() {
                                    p.pause();
                                }
                            }
                        }
                        AudioCmd::Stop => {
                            if let Some(p) = player.as_mut() {
                                p.stop();
                            }
                        }
                        AudioCmd::SetVolume(v) => {
                            want_volume = v.clamp(0.0, 1.0);
                            if let Some(p) = player.as_mut() {
                                p.set_volume(want_volume);
                            }
                        }
                        AudioCmd::Seek { ms, reply } => {
                            let res = match player.as_mut() {
                                Some(p) if p.loaded => p.seek_ms(ms),
                                _ => Err("未在播放".to_string()),
                            };
                            let _ = reply.send(res);
                        }
                        AudioCmd::State { reply } => {
                            let st = match player.as_ref() {
                                Some(p) => AudioState {
                                    loaded: p.loaded,
                                    paused: p.paused,
                                    ended: p.ended(),
                                    pos_ms: if p.loaded { p.position_ms() } else { 0 },
                                },
                                None => AudioState::default(),
                            };
                            let _ = reply.send(st);
                        }
                    }
                }
            })
            .expect("spawn audio thread");
        Self { tx }
    }

    pub fn play_file(&self, path: PathBuf, duration_ms: i64) -> Result<(), String> {
        let (rtx, rrx) = mpsc::sync_channel(1);
        if self.tx.send(AudioCmd::PlayFile { path, duration_ms, reply: rtx }).is_err() {
            return Err("音频线程已退出".into());
        }
        rrx.recv_timeout(std::time::Duration::from_secs(20)).unwrap_or_else(|_| Err("音频线程无响应".into()))
    }

    pub fn toggle(&self) -> Option<bool> {
        let (rtx, rrx) = mpsc::sync_channel(1);
        self.tx.send(AudioCmd::Toggle { reply: rtx }).ok()?;
        rrx.recv_timeout(std::time::Duration::from_secs(2)).ok().flatten()
    }

    pub fn pause(&self) {
        let _ = self.tx.send(AudioCmd::Pause);
    }

    pub fn stop(&self) {
        let _ = self.tx.send(AudioCmd::Stop);
    }

    pub fn set_volume(&self, v: f32) {
        let _ = self.tx.send(AudioCmd::SetVolume(v));
    }

    pub fn seek(&self, ms: i64) -> Result<(), String> {
        let (rtx, rrx) = mpsc::sync_channel(1);
        self.tx.send(AudioCmd::Seek { ms, reply: rtx }).map_err(|_| "音频线程已退出".to_string())?;
        // 回退 seek（重开+快进解码）可能耗时到秒级，给足等待时间
        // 重新打开 + 解码快进，长曲目/高码率可能需要数秒，给足等待时间
        rrx.recv_timeout(std::time::Duration::from_secs(30)).unwrap_or_else(|_| Err("音频线程无响应".into()))
    }

    pub fn state(&self) -> AudioState {
        let (rtx, rrx) = mpsc::sync_channel(1);
        if self.tx.send(AudioCmd::State { reply: rtx }).is_err() {
            return AudioState::default();
        }
        rrx.recv_timeout(std::time::Duration::from_secs(1)).unwrap_or_default()
    }
}
