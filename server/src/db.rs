use std::sync::{Arc, Mutex};

use rusqlite::{params, Connection, OptionalExtension};

/// SQLite 封装：多连接池（WAL 模式下读并发；写由 SQLite 单写者 + busy_timeout 排队）
const POOL_IDLE_MAX: usize = 4;

#[derive(Clone)]
pub struct Db {
    path: Arc<std::path::PathBuf>,
    idle: Arc<Mutex<Vec<Connection>>>,
}

const SCHEMA: &str = r#"
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA foreign_keys=ON;
PRAGMA busy_timeout=15000;

CREATE TABLE IF NOT EXISTS users (
  id TEXT PRIMARY KEY,
  username TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  is_admin INTEGER NOT NULL DEFAULT 0,
  is_owner INTEGER NOT NULL DEFAULT 0,
  display_name TEXT NOT NULL DEFAULT '',
  avatar TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  cast_enabled INTEGER NOT NULL DEFAULT 1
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
  avatar_done INTEGER NOT NULL DEFAULT 0,
  name_py TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS albums (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  artist_id TEXT,
  artist_name TEXT NOT NULL DEFAULT '',
  year INTEGER NOT NULL DEFAULT 0,
  cover_id TEXT,
  created_at INTEGER NOT NULL,
  name_py TEXT NOT NULL DEFAULT '',
  artist_py TEXT NOT NULL DEFAULT '',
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
  title_py TEXT NOT NULL DEFAULT '',
  artist_py TEXT NOT NULL DEFAULT '',
  album_py TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_tracks_album ON tracks(album_id);
CREATE INDEX IF NOT EXISTS idx_tracks_artist ON tracks(artist_id);
CREATE INDEX IF NOT EXISTS idx_tracks_pid ON tracks(pid);
CREATE INDEX IF NOT EXISTS idx_tracks_missing ON tracks(missing);
CREATE INDEX IF NOT EXISTS idx_tracks_created ON tracks(created_at DESC);

CREATE TABLE IF NOT EXISTS track_artists (
  track_id TEXT NOT NULL,
  artist_id TEXT NOT NULL,
  position INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (track_id, artist_id)
);
CREATE INDEX IF NOT EXISTS idx_track_artists_artist ON track_artists(artist_id, track_id);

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

CREATE TABLE IF NOT EXISTS track_plays (
  track_id TEXT PRIMARY KEY,
  plays INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS playlists (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  name TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_playlists_user ON playlists(user_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS playlist_tracks (
  playlist_id TEXT NOT NULL,
  track_id TEXT NOT NULL,
  position INTEGER NOT NULL DEFAULT 0,
  added_at INTEGER NOT NULL,
  PRIMARY KEY (playlist_id, track_id)
);
CREATE INDEX IF NOT EXISTS idx_playlist_tracks_pl ON playlist_tracks(playlist_id, position, added_at);

-- 0.3.13：移除跨端播放进度同步（手机端「继续聆听」已下线），旧库里遗留的表直接清理
DROP TABLE IF EXISTS play_progress;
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
        ("users", "cast_enabled", "ALTER TABLE users ADD COLUMN cast_enabled INTEGER NOT NULL DEFAULT 1"),
        ("artists", "avatar_id", "ALTER TABLE artists ADD COLUMN avatar_id TEXT"),
        ("artists", "avatar_done", "ALTER TABLE artists ADD COLUMN avatar_done INTEGER NOT NULL DEFAULT 0"),
        ("artists", "name_py", "ALTER TABLE artists ADD COLUMN name_py TEXT NOT NULL DEFAULT ''"),
        ("albums", "name_py", "ALTER TABLE albums ADD COLUMN name_py TEXT NOT NULL DEFAULT ''"),
        ("albums", "artist_py", "ALTER TABLE albums ADD COLUMN artist_py TEXT NOT NULL DEFAULT ''"),
        ("tracks", "title_py", "ALTER TABLE tracks ADD COLUMN title_py TEXT NOT NULL DEFAULT ''"),
        ("tracks", "artist_py", "ALTER TABLE tracks ADD COLUMN artist_py TEXT NOT NULL DEFAULT ''"),
        ("tracks", "album_py", "ALTER TABLE tracks ADD COLUMN album_py TEXT NOT NULL DEFAULT ''"),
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
    // v2：多艺术家拆分（曲目 ↔ 艺术家 多对多），老库启动时一次性重建
    let ver: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap_or(0);
    if ver < 2 {
        rebuild_track_artist_links(conn);
        let _ = conn.execute_batch("PRAGMA user_version = 2;");
    }
    // v3：播放次数计数表（老库用 play_history 现有记录回填）
    let ver: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap_or(0);
    if ver < 3 {
        let _ = conn.execute_batch(
            "INSERT INTO track_plays(track_id, plays) SELECT track_id, COUNT(*) FROM play_history GROUP BY track_id \
             ON CONFLICT(track_id) DO UPDATE SET plays = MAX(track_plays.plays, excluded.plays); \
             DELETE FROM track_plays WHERE plays <= 0; \
             PRAGMA user_version = 3;",
        );
    }
    // v4：拼音 / 首字母检索键（0.3.6），老库启动时一次性回填
    let ver: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap_or(0);
    if ver < 4 {
        backfill_pinyin(conn);
        let _ = conn.execute_batch("PRAGMA user_version = 4;");
    }
    // v5（0.3.10）：歌单 / 播放进度 / 推荐（新表由 SCHEMA 的 CREATE TABLE IF NOT EXISTS 创建，这里只更新版本标记）
    let ver: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap_or(0);
    if ver < 5 {
        let _ = conn.execute_batch("PRAGMA user_version = 5;");
    }
    // v6：账号流转到小爱音箱开关（users.cast_enabled，老库补列在函数开头的增量迁移里）
    let ver: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap_or(0);
    if ver < 6 {
        let _ = conn.execute_batch("PRAGMA user_version = 6;");
    }
}

/// v4 迁移：给旧库的曲目 / 艺术家 / 专辑回填 `search_key` 检索键（幂等，已填过的不再动）
fn backfill_pinyin(conn: &Connection) {
    use crate::pinyin::search_key;
    let tx = match conn.unchecked_transaction() {
        Ok(t) => t,
        Err(_) => return,
    };
    let tracks: Vec<(String, String, String, String)> = tx
        .prepare("SELECT id, title, artist_name, album_name FROM tracks WHERE title_py = '' OR artist_py = '' OR album_py = ''")
        .and_then(|mut stmt| {
            let v: Vec<(String, String, String, String)> = stmt
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)))?
                .flatten()
                .collect();
            Ok(v)
        })
        .unwrap_or_default();
    for (id, title, artist, album) in &tracks {
        let _ = tx.execute(
            "UPDATE tracks SET title_py = ?2, artist_py = ?3, album_py = ?4 WHERE id = ?1",
            params![id, search_key(title), search_key(artist), search_key(album)],
        );
    }
    let artists: Vec<(String, String)> = tx
        .prepare("SELECT id, name FROM artists WHERE name_py = ''")
        .and_then(|mut stmt| {
            let v: Vec<(String, String)> = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.flatten().collect();
            Ok(v)
        })
        .unwrap_or_default();
    for (id, name) in &artists {
        let _ = tx.execute("UPDATE artists SET name_py = ?2 WHERE id = ?1", params![id, search_key(name)]);
    }
    let albums: Vec<(String, String, String)> = tx
        .prepare("SELECT id, name, artist_name FROM albums WHERE name_py = '' OR artist_py = ''")
        .and_then(|mut stmt| {
            let v: Vec<(String, String, String)> = stmt
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
                .flatten()
                .collect();
            Ok(v)
        })
        .unwrap_or_default();
    for (id, name, artist) in &albums {
        let _ = tx.execute(
            "UPDATE albums SET name_py = ?2, artist_py = ?3 WHERE id = ?1",
            params![id, search_key(name), search_key(artist)],
        );
    }
    if !tracks.is_empty() || !artists.is_empty() || !albums.is_empty() {
        tracing::info!("拼音检索键回填：曲目 {} / 艺术家 {} / 专辑 {}", tracks.len(), artists.len(), albums.len());
    }
    let _ = tx.commit();
}

/// v2 迁移：把每首歌的 artist_name 拆成多位独立艺术家写入 track_artists（如「张学友/周慧敏」拆成张学友、周慧敏，
/// 同一首歌同时出现在两位艺术家名下）；tracks.artist_name 保留原文用于列表/播放页显示；tracks.artist_id 指向第一位主艺术家。
fn rebuild_track_artist_links(conn: &Connection) {
    let rows: Vec<(String, String)> = match conn
        .prepare("SELECT id, artist_name FROM tracks")
        .and_then(|mut stmt| {
            let v: Vec<(String, String)> = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?.flatten().collect();
            Ok(v)
        }) {
        Ok(v) => v,
        Err(_) => return,
    };
    let now = crate::models::now_secs();
    let _ = conn.execute("DELETE FROM track_artists", []);
    for (tid, raw) in rows {
        let raw = if raw.trim().is_empty() { "未知歌手".to_string() } else { raw };
        let mut names = crate::tidy::split_artists(&raw);
        if names.is_empty() {
            names = vec![raw.clone()];
        }
        let mut ids: Vec<String> = Vec::new();
        for nm in &names {
            let existing: Option<String> = conn.query_row("SELECT id FROM artists WHERE name = ?1", [nm], |r| r.get(0)).optional().unwrap_or(None);
            let aid = match existing {
                Some(x) => x,
                None => {
                    let id = uuid::Uuid::new_v4().simple().to_string();
                    if conn.execute("INSERT INTO artists(id, name, created_at) VALUES (?1, ?2, ?3)", params![id, nm, now]).is_err() {
                        continue;
                    }
                    id
                }
            };
            if !ids.contains(&aid) {
                ids.push(aid);
            }
        }
        if ids.is_empty() {
            continue;
        }
        let _ = conn.execute("UPDATE tracks SET artist_id = ?2 WHERE id = ?1", params![tid, ids[0]]);
        for (pos, aid) in ids.iter().enumerate() {
            let _ = conn.execute(
                "INSERT OR IGNORE INTO track_artists(track_id, artist_id, position) VALUES (?1, ?2, ?3)",
                params![tid, aid, pos as i64],
            );
        }
    }
    // 专辑的主艺术家跟随第一首曲目（专辑 artist_name 仍保留原文）
    let _ = conn.execute(
        "UPDATE albums SET artist_id = COALESCE((SELECT t.artist_id FROM tracks t WHERE t.album_id = albums.id AND t.missing = 0 ORDER BY t.disc_no, t.track_no, t.id LIMIT 1), artist_id)",
        [],
    );
    // 清理不再被任何曲目/专辑引用的旧「组合名」艺术家实体
    let _ = conn.execute(
        "DELETE FROM artists WHERE id NOT IN (SELECT artist_id FROM track_artists) \
         AND id NOT IN (SELECT artist_id FROM tracks WHERE artist_id IS NOT NULL) \
         AND id NOT IN (SELECT artist_id FROM albums WHERE artist_id IS NOT NULL)",
        [],
    );
}

impl Db {
    pub fn open(path: &std::path::Path) -> anyhow::Result<Self> {
        let conn = Connection::open(path)?;
        conn.execute_batch(SCHEMA)?;
        migrate(&conn);
        Ok(Self { path: Arc::new(path.to_path_buf()), idle: Arc::new(Mutex::new(vec![conn])) })
    }

    /// 池里没有空闲连接时按需新建一条（每连接都要设置自己的 busy_timeout / foreign_keys / synchronous）
    fn open_conn(&self) -> rusqlite::Result<Connection> {
        let c = Connection::open(self.path.as_path())?;
        c.busy_timeout(std::time::Duration::from_secs(15))?;
        c.execute_batch("PRAGMA foreign_keys=ON; PRAGMA synchronous=NORMAL;")?;
        Ok(c)
    }

    /// 访问数据库：从连接池取一条连接，用完（含出错 / panic）自动归还；闲置最多保留 4 条。
    /// 在 tokio 多线程运行时的工作线程上调用时用 `block_in_place` 让出工作线程（运行时会补新线程继续调度其它 async 任务），
    /// 避免同步 SQLite 调用（含等写锁最长 15 秒）占住调度线程；阻塞线程池 / 测试 / 启动阶段直接执行。
    pub fn call<T>(&self, f: impl FnOnce(&mut Connection) -> rusqlite::Result<T>) -> rusqlite::Result<T> {
        let on_mt_runtime = tokio::runtime::Handle::try_current()
            .map(|h| h.runtime_flavor() == tokio::runtime::RuntimeFlavor::MultiThread)
            .unwrap_or(false);
        if on_mt_runtime {
            tokio::task::block_in_place(|| self.call_inner(f))
        } else {
            self.call_inner(f)
        }
    }

    fn call_inner<T>(&self, f: impl FnOnce(&mut Connection) -> rusqlite::Result<T>) -> rusqlite::Result<T> {
        struct Guard {
            conn: Option<Connection>,
            idle: Arc<Mutex<Vec<Connection>>>,
        }
        impl Drop for Guard {
            fn drop(&mut self) {
                if let Some(c) = self.conn.take() {
                    let mut idle = self.idle.lock().unwrap_or_else(|e| e.into_inner());
                    if idle.len() < POOL_IDLE_MAX {
                        idle.push(c);
                    }
                }
            }
        }
        let pooled = { self.idle.lock().unwrap_or_else(|e| e.into_inner()).pop() };
        let conn = match pooled {
            Some(c) => c,
            None => self.open_conn()?,
        };
        let mut g = Guard { conn: Some(conn), idle: self.idle.clone() };
        f(g.conn.as_mut().unwrap())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn migration_v4_backfills_pinyin_keys() {
        let path = std::env::temp_dir().join(format!("qn_db_test_{}.db", uuid::Uuid::new_v4().simple()));
        let now = crate::models::now_secs();
        {
            let db = Db::open(&path).unwrap();
            db.call(|c| {
                c.execute(
                    "INSERT INTO tracks(id, path, title, artist_name, album_name, created_at, updated_at) VALUES ('t1','/m/a.flac','晴天','周杰伦','叶惠美',?1,?1)",
                    [now],
                )?;
                c.execute("INSERT INTO artists(id, name, created_at) VALUES ('a1','周杰伦',?1)", [now])?;
                c.execute("INSERT INTO albums(id, name, artist_name, created_at) VALUES ('al1','叶惠美','周杰伦',?1)", [now])?;
                // 模拟老库：清空检索键并把 user_version 降回 3
                c.execute_batch(
                    "UPDATE tracks SET title_py='', artist_py='', album_py=''; UPDATE artists SET name_py=''; \
                     UPDATE albums SET name_py='', artist_py=''; PRAGMA user_version = 3;",
                )?;
                Ok(())
            })
            .unwrap();
        }
        let db = Db::open(&path).unwrap();
        let (tp, ap, alp, np, anp, aap, ver): (String, String, String, String, String, String, i64) = db
            .call(|c| {
                let row = c.query_row(
                    "SELECT t.title_py, t.artist_py, t.album_py, ar.name_py, al.name_py, al.artist_py \
                     FROM tracks t, artists ar, albums al WHERE t.id='t1' AND ar.id='a1' AND al.id='al1'",
                    [],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
                )?;
                let ver: i64 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
                Ok((row.0, row.1, row.2, row.3, row.4, row.5, ver))
            })
            .unwrap();
        assert_eq!((tp.as_str(), ap.as_str(), alp.as_str()), ("qingtian qt", "zhoujielun zjl", "yehuimei yhm"));
        assert_eq!((np.as_str(), anp.as_str(), aap.as_str()), ("zhoujielun zjl", "yehuimei yhm", "zhoujielun zjl"));
        assert_eq!(ver, 6);
        drop(db);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(path.with_extension("db-wal"));
        let _ = std::fs::remove_file(path.with_extension("db-shm"));
    }

    #[test]
    fn migration_adds_cast_enabled_default_on() {
        // 老库 users 表没有 cast_enabled：启动迁移自动补列，已有账号默认允许流转
        let path = std::env::temp_dir().join(format!("qn_db_cast_test_{}.db", uuid::Uuid::new_v4().simple()));
        {
            let conn = rusqlite::Connection::open(&path).unwrap();
            conn.execute_batch(
                "CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, \
                 is_admin INTEGER NOT NULL DEFAULT 0, display_name TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL); \
                 INSERT INTO users(id, username, password_hash, created_at) VALUES ('u1', 'old', 'h', 1);",
            )
            .unwrap();
        }
        let db = Db::open(&path).unwrap();
        let (enabled, is_owner, ver): (i64, i64, i64) = db
            .call(|c| {
                let row = c.query_row("SELECT cast_enabled, is_owner FROM users WHERE id = 'u1'", [], |r| Ok((r.get(0)?, r.get(1)?)))?;
                let ver: i64 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
                Ok((row.0, row.1, ver))
            })
            .unwrap();
        assert_eq!(enabled, 1);
        assert_eq!(is_owner, 1, "最早创建的账号自动成为最高权限管理员");
        assert_eq!(ver, 6);
        drop(db);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(path.with_extension("db-wal"));
        let _ = std::fs::remove_file(path.with_extension("db-shm"));
    }
}
