mod api;
mod auth;
mod config;
mod cover;
mod db;
mod error;
mod library;
mod models;
mod state;

use std::sync::{Arc, Mutex};

use axum::extract::Path;
use axum::http::{header, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::Router;
use clap::Parser;
use tower_http::compression::CompressionLayer;
use tower_http::trace::TraceLayer;

use crate::config::Config;
use crate::db::Db;
use crate::library::ScanStatus;
use crate::state::AppState;

const WEB_INDEX: &str = include_str!("../../web/index.html");
const WEB_JS: &str = include_str!("../../web/app.js");
const WEB_CSS: &str = include_str!("../../web/style.css");
const FONT_POPPINS_400: &[u8] = include_bytes!("../../web/fonts/poppins-400.woff2");
const FONT_POPPINS_500: &[u8] = include_bytes!("../../web/fonts/poppins-500.woff2");
const FONT_POPPINS_600: &[u8] = include_bytes!("../../web/fonts/poppins-600.woff2");
const FONT_POPPINS_700: &[u8] = include_bytes!("../../web/fonts/poppins-700.woff2");
const FONT_JB_MONO_400: &[u8] = include_bytes!("../../web/fonts/jetbrains-mono-400.woff2");
const FONT_JB_MONO_500: &[u8] = include_bytes!("../../web/fonts/jetbrains-mono-500.woff2");
const FAVICON_SVG: &str = r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#2A1F24"/><stop offset="1" stop-color="#150F13"/></linearGradient></defs><rect width="64" height="64" rx="16" fill="url(#g)"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#3A2C31" stroke-width="1.5"/><g fill="none" stroke="#FF4D6A" stroke-width="3.4" stroke-linecap="round"><circle cx="32" cy="32" r="18"/><circle cx="32" cy="32" r="5.2"/><path d="M32 10.4v4.6M32 49v4.6"/></g></svg>"##;

fn text_resp(body: &'static str, ctype: &'static str) -> Response {
    let mut resp = body.into_response();
    resp.headers_mut().insert(header::CONTENT_TYPE, HeaderValue::from_static(ctype));
    resp.headers_mut().insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
    resp
}

async fn web_index() -> Response {
    text_resp(WEB_INDEX, "text/html; charset=utf-8")
}
async fn web_js() -> Response {
    text_resp(WEB_JS, "application/javascript; charset=utf-8")
}
async fn web_css() -> Response {
    text_resp(WEB_CSS, "text/css; charset=utf-8")
}
async fn web_font(Path(name): Path<String>) -> Response {
    let data: Option<&'static [u8]> = match name.as_str() {
        "poppins-400.woff2" => Some(FONT_POPPINS_400),
        "poppins-500.woff2" => Some(FONT_POPPINS_500),
        "poppins-600.woff2" => Some(FONT_POPPINS_600),
        "poppins-700.woff2" => Some(FONT_POPPINS_700),
        "jetbrains-mono-400.woff2" => Some(FONT_JB_MONO_400),
        "jetbrains-mono-500.woff2" => Some(FONT_JB_MONO_500),
        _ => None,
    };
    match data {
        Some(bytes) => {
            let mut resp = bytes.into_response();
            resp.headers_mut().insert(header::CONTENT_TYPE, HeaderValue::from_static("font/woff2"));
            resp.headers_mut().insert(header::CACHE_CONTROL, HeaderValue::from_static("public, max-age=31536000, immutable"));
            resp
        }
        None => StatusCode::NOT_FOUND.into_response(),
    }
}

async fn favicon() -> Response {
    text_resp(FAVICON_SVG, "image/svg+xml")
}
async fn favicon_ico() -> StatusCode {
    StatusCode::NO_CONTENT
}

fn random_password() -> String {
    use uuid::Uuid;
    let s = format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple());
    s[..12].to_string()
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info,tower_http=warn".into()),
        )
        .init();

    let cfg = Config::parse();
    let data_dir = cfg.data_dir.clone();
    std::fs::create_dir_all(&data_dir)?;
    std::fs::create_dir_all(data_dir.join("covers").join("thumbs"))?;

    let db = Db::open(&data_dir.join("xiaocheng.db"))?;

    let user_count: i64 = db.call(|c| c.query_row("SELECT COUNT(*) FROM users", [], |r| r.get(0)))?;
    if user_count == 0 {
        let pw = cfg.admin_password.clone().unwrap_or_else(random_password);
        let hash = auth::hash_password(&pw)?;
        let id = uuid::Uuid::new_v4().simple().to_string();
        db.call(|c| {
            c.execute(
                "INSERT INTO users(id, username, password_hash, is_admin, created_at) VALUES (?1, ?2, ?3, 1, ?4)",
                rusqlite::params![id, cfg.admin_user, hash, models::now_secs()],
            )
        })?;
        tracing::info!("首次启动：已创建管理员账号「{}」，密码：{}（请妥善保管）", cfg.admin_user, pw);
    }

    let state = AppState {
        cfg: Arc::new(cfg.clone()),
        db,
        scan: Arc::new(Mutex::new(ScanStatus::default())),
        data_dir: data_dir.clone(),
    };

    if cfg.scan_on_start {
        library::spawn_scan(state.clone());
    }

    let app = Router::new()
        .route("/", get(web_index))
        .route("/index.html", get(web_index))
        .route("/app.js", get(web_js))
        .route("/style.css", get(web_css))
        .route("/fonts/{name}", get(web_font))
        .route("/favicon.ico", get(favicon_ico))
        .route("/favicon.svg", get(favicon))
        .merge(api::router())
        .layer(CompressionLayer::new())
        .layer(TraceLayer::new_for_http())
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(&cfg.bind)
        .await
        .map_err(|e| anyhow::anyhow!("监听 {} 失败: {e}", cfg.bind))?;

    tracing::info!("小橙音乐 已启动：http://{}  （数据目录：{}）", cfg.bind, data_dir.display());
    if cfg.music_dirs.is_empty() {
        tracing::warn!("未配置音乐目录：请用 --music-dirs 或环境变量 XC_MUSIC_DIRS 指定（逗号分隔）");
    }

    axum::serve(listener, app)
        .with_graceful_shutdown(async {
            let _ = tokio::signal::ctrl_c().await;
        })
        .await?;
    Ok(())
}
