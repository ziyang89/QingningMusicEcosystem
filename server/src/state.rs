use std::sync::Arc;

use crate::config::Config;
use crate::db::Db;
use crate::library::ScanStatus;

use std::sync::Mutex;

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<Config>,
    pub db: Db,
    pub scan: Arc<Mutex<ScanStatus>>,
    pub data_dir: std::path::PathBuf,
}

impl AppState {
    pub fn covers_dir(&self) -> std::path::PathBuf {
        self.data_dir.join("covers")
    }
    pub fn thumbs_dir(&self) -> std::path::PathBuf {
        self.data_dir.join("covers").join("thumbs")
    }
}
