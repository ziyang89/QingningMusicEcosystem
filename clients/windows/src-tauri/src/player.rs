//! 音频播放引擎（rodio 0.19 + symphonia/claxon）：同步下载到本地缓存后由 rodio 解码输出。

use rodio::{Decoder, OutputStream, OutputStreamHandle, Sink, Source};
use std::fs::File;
use std::io::BufReader;
use std::path::{Path, PathBuf};

pub struct Player {
    _stream: OutputStream,
    handle: OutputStreamHandle,
    sink: Option<Sink>,
    pub volume: f32,
    pub duration_ms: i64,
    pub paused: bool,
    pub loaded: bool,
    /// 当前曲目缓存文件路径（用于不支持随机 seek 的格式回退重开）
    path: Option<PathBuf>,
    /// 回退 seek 后 sink 内部从 0 计时，这里记录基偏移
    base_ms: i64,
}

impl Player {
    pub fn new(volume: f32) -> Result<Self, String> {
        let (stream, handle) = OutputStream::try_default().map_err(|e| format!("无法打开音频输出设备：{e}"))?;
        Ok(Self {
            _stream: stream,
            handle,
            sink: None,
            volume: volume.clamp(0.0, 1.0),
            duration_ms: 0,
            paused: false,
            loaded: false,
            path: None,
            base_ms: 0,
        })
    }

    pub fn play_file(&mut self, path: &Path, duration_ms: i64) -> Result<(), String> {
        self.stop();
        let file = File::open(path).map_err(|e| format!("打开音频失败：{e}"))?;
        let source = Decoder::new(BufReader::new(file)).map_err(|e| format!("解码失败：{e}"))?;
        let sink = Sink::try_new(&self.handle).map_err(|e| format!("创建播放器失败：{e}"))?;
        sink.set_volume(self.volume);
        sink.append(source);
        self.sink = Some(sink);
        self.duration_ms = duration_ms;
        self.paused = false;
        self.loaded = true;
        self.path = Some(path.to_path_buf());
        self.base_ms = 0;
        Ok(())
    }

    pub fn stop(&mut self) {
        if let Some(s) = self.sink.take() {
            s.stop();
        }
        self.loaded = false;
        self.paused = false;
        self.path = None;
        self.base_ms = 0;
    }

    pub fn toggle(&mut self) {
        if let Some(s) = &self.sink {
            if self.paused {
                s.play();
                self.paused = false;
            } else {
                s.pause();
                self.paused = true;
            }
        }
    }

    pub fn pause(&mut self) {
        if let Some(s) = &self.sink {
            if !self.paused {
                s.pause();
                self.paused = true;
            }
        }
    }

    pub fn set_volume(&mut self, v: f32) {
        self.volume = v.clamp(0.0, 1.0);
        if let Some(s) = &self.sink {
            s.set_volume(self.volume);
        }
    }

    pub fn position_ms(&self) -> i64 {
        let pos = self
            .sink
            .as_ref()
            .map(|s| s.get_pos().as_millis().min(i64::MAX as u128) as i64)
            .unwrap_or(0);
        (self.base_ms + pos).min(self.duration_ms.max(pos))
    }

    /// 播放源已耗尽（自然播完，队列中已无待播样本）
    pub fn ended(&self) -> bool {
        self.loaded && self.sink.as_ref().map(|s| s.empty()).unwrap_or(true)
    }

    pub fn seek_ms(&mut self, ms: i64) -> Result<(), String> {
        let target = ms.max(0);
        if !self.loaded || self.sink.is_none() {
            return Err("未在播放".to_string());
        }
        // 不使用 rodio 的 Sink::try_seek：它在源已停止/结束时会把 seek 指令留在 controls 里
        // 等输出回调消费，而回调已不会再运行 → 音频线程永久阻塞（界面假死）。
        // 统一改为重新打开文件并解码快进到目标位置（纯 CPU 解码，速度远快于实时）。
        let path = self.path.clone().ok_or_else(|| "未在播放".to_string())?;
        let was_paused = self.paused;
        self.reopen_at(&path, target)?;
        if was_paused {
            self.pause();
        }
        Ok(())
    }

    fn reopen_at(&mut self, path: &Path, ms: i64) -> Result<(), String> {
        let file = File::open(path).map_err(|e| format!("打开音频失败：{e}"))?;
        let mut source = Decoder::new(BufReader::new(file)).map_err(|e| format!("解码失败：{e}"))?;
        let rate = source.sample_rate() as i64;
        let ch = source.channels() as i64;
        let skip = ((ms as f64 / 1000.0) * rate as f64 * ch as f64) as i64;
        for _ in 0..skip {
            if source.next().is_none() {
                break;
            }
        }
        let sink = Sink::try_new(&self.handle).map_err(|e| format!("创建播放器失败：{e}"))?;
        sink.set_volume(self.volume);
        sink.append(source);
        if let Some(old) = self.sink.replace(sink) {
            old.stop();
        }
        self.base_ms = ms;
        self.paused = false;
        Ok(())
    }
}
