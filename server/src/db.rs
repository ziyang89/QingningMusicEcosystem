use std::sync::{Arc, Mutex};

use rusqlite::Connection;

/// 极简 SQLite 封装：单连接 + 互斥锁（WAL 模式下读写并发足够青柠这种个人 NAS 场景）
#[derive(Clone)]
pub struct Db {
    conn: Arc<Mutex<Connection>>,
}

const SCHEMA: &str = r#"
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA foreign_keys=ON;
PRAGMA busy_timeout=5000;

CREATE TABLE IF NOT EXISTS users (
  id TEXT PRIMARY KEY,
  username TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  is_admin INTEGER NOT NULL DEFAULT 0,
  is_owner INTEGER NOT NULL DEFAULT 0,
  display_name TEXT NOT NULL DEFAULT '',
  avatar TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sessions (
  token TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  device_id TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);

CREATE TABLE IF NOT EXISTS artists (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  avatar_id TEXT,
  avatar_done INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS albums (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  artist_id TEXT,
  artist_name TEXT NOT NULL DEFAULT '',
  year INTEGER NOT NULL DEFAULT 0,
  cover_id TEXT,
  created_at INTEGER NOT NULL,
  UNIQUE(name, artist_name)
);

CREATE TABLE IF NOT EXISTS covers (
  id TEXT PRIMARY KEY,
  mime TEXT NOT NULL,
  size INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS tracks (
  id TEXT PRIMARY KEY,
  path TEXT NOT NULL UNIQUE,
  pid TEXT NOT NULL DEFAULT '',
  title TEXT NOT NULL DEFAULT '',
  artist_id TEXT,
  artist_name TEXT NOT NULL DEFAULT '',
  album_id TEXT,
  album_name TEXT NOT NULL DEFAULT '',
  track_no INTEGER NOT NULL DEFAULT 0,
  disc_no INTEGER NOT NULL DEFAULT 0,
  year INTEGER NOT NULL DEFAULT 0,
  genre TEXT NOT NULL DEFAULT '',
  duration_ms INTEGER NOT NULL DEFAULT 0,
  format TEXT NOT NULL DEFAULT '',
  codec TEXT NOT NULL DEFAULT '',
  bitrate_bps INTEGER NOT NULL DEFAULT 0,
  sample_rate_hz INTEGER NOT NULL DEFAULT 0,
  channels INTEGER NOT NULL DEFAULT 0,
  bit_depth INTEGER NOT NULL DEFAULT 0,
  size_bytes INTEGER NOT NULL DEFAULT 0,
  mtime INTEGER NOT NULL DEFAULT 0,
  cover_id TEXT,
  missing INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_tracks_album ON tracks(album_id);
CREATE INDEX IF NOT EXISTS idx_tracks_artist ON tracks(artist_id);
CREATE INDEX IF NOT EXISTS idx_tracks_pid ON tracks(pid);
CREATE INDEX IF NOT EXISTS idx_tracks_missing ON tracks(missing);
CREATE INDEX IF NOT EXISTS idx_tracks_created ON tracks(created_at DESC);

CREATE TABLE IF NOT EXISTS online_meta (
  track_id TEXT PRIMARY KEY,
  source TEXT NOT NULL DEFAULT '',
  matched_id TEXT NOT NULL DEFAULT '',
  cover_done INTEGER NOT NULL DEFAULT 0,
  lyric_done INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS favorites (
  user_id TEXT NOT NULL,
  track_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, track_id)
);

CREATE TABLE IF NOT EXISTS play_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL,
  track_id TEXT NOT NULL,
  played_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_history_user ON play_history(user_id, played_at DESC);
CREATE INDEX IF NOT EXISTS idx_history_track ON play_history(track_id);
"#;

fn has_column(conn: &Connection, table: &str, column: &str) -> bool {
    let sql = format!("PRAGMA table_info({table})");
    let Ok(mut stmt) = conn.prepare(&sql) else { return false };
    let Ok(rows) = stmt.query_map([], |r| r.get::<_, String>(1)) else { return false };
    let mut found = false;
    for name in rows.flatten() {
        if name == column {
            found = true;
        }
    }
    found
}

/// 老库增量迁移：CREATE TABLE IF NOT EXISTS 不会给已有表补列，这里逐列检查后 ALTER
fn migrate(conn: &Connection) {
    for (table, col, ddl) in [
        ("users", "is_owner", "ALTER TABLE users ADD COLUMN is_owner INTEGER NOT NULL DEFAULT 0"),
        ("users", "display_name", "ALTER TABLE users ADD COLUMN display_name TEXT NOT NULL DEFAULT ''"),
        ("users", "avatar", "ALTER TABLE users ADD COLUMN avatar TEXT NOT NULL DEFAULT ''"),
        ("artists", "avatar_id", "ALTER TABLE artists ADD COLUMN avatar_id TEXT"),
        ("artists", "avatar_done", "ALTER TABLE artists ADD COLUMN avatar_done INTEGER NOT NULL DEFAULT 0"),
    ] {
        if !has_column(conn, table, col) {
            let _ = conn.execute(ddl, []);
        }
    }
    // 最高权限管理员 = 最早创建的那个账号（老库升级后自动补标记；只在没有任何 owner 时执行一次）
    let has_owner: i64 = conn.query_row("SELECT COUNT(*) FROM users WHERE is_owner = 1", [], |r| r.get(0)).unwrap_or(0);
    if has_owner == 0 {
        let _ = conn.execute(
            "UPDATE users SET is_owner = 1 WHERE id = (SELECT id FROM users ORDER BY created_at ASC, rowid ASC LIMIT 1)",
            [],
        );
    }
}

impl Db {
    pub fn open(path: &std::path::Path) -> anyhow::Result<Self> {
        let conn = Connection::open(path)?;
        conn.execute_batch(SCHEMA)?;
        migrate(&conn);
        Ok(Self { conn: Arc::new(Mutex::new(conn)) })
    }

    /// 同步访问数据库（在 async 中只做很快的单条/小批查询；扫描等大活在阻塞线程里做）
    pub fn call<T>(&self, f: impl FnOnce(&mut Connection) -> rusqlite::Result<T>) -> rusqlite::Result<T> {
        let mut c = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        f(&mut c)
    }
}
