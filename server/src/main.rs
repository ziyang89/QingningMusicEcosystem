mod api;
mod auth;
mod config;
mod cover;
mod db;
mod error;
mod library;
mod models;
mod network;
mod pinyin;
mod state;
mod tidy;
mod tls;
mod online;
mod xiaomi;

use std::sync::{Arc, Mutex};

use axum::body::Body;
use axum::extract::Path;
use axum::http::{header, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::Router;
use clap::Parser;
use sha2::Digest;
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
const FAVICON_SVG: &str = r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><defs><radialGradient id="g" cx=".72" cy=".1" r=".95"><stop offset="0" stop-color="#F22C46"/><stop offset=".45" stop-color="#E2132F"/><stop offset="1" stop-color="#B60920"/></radialGradient></defs><circle cx="32" cy="32" r="32" fill="url(#g)"/><g transform="scale(.125)"><path fill="#FFF7F8" d="M99.49 346.00 a106.51 106.51 0 1 0 213.02 0 a106.51 106.51 0 1 0 -213.02 0 Z M160.51 346.00 a45.49 45.49 0 1 1 90.98 0 a45.49 45.49 0 1 1 -90.98 0 Z M251.49 172.00 L251.49 346.00 L312.51 346.00 L312.51 172.00 Z M312.51 172.27 L312.53 169.34 L312.60 166.76 L312.72 164.26 L312.88 161.84 L313.08 159.49 L313.32 157.23 L313.60 155.04 L313.92 152.94 L314.27 150.92 L314.66 148.98 L315.08 147.12 L315.52 145.34 L315.99 143.64 L316.49 142.02 L317.01 140.48 L317.55 139.02 L318.11 137.64 L318.68 136.33 L319.27 135.10 L319.87 133.94 L320.48 132.85 L321.09 131.82 L321.71 130.86 L322.34 129.97 L322.98 129.12 L323.62 128.34 L324.26 127.60 L324.91 126.91 L325.57 126.27 L326.23 125.66 L326.91 125.09 L327.60 124.55 L328.31 124.04 L329.04 123.56 L329.79 123.10 L330.57 122.67 L331.38 122.26 L332.23 121.87 L333.11 121.50 L334.04 121.15 L335.01 120.83 L336.03 120.53 L337.10 120.25 L338.23 120.00 L339.42 119.78 L340.66 119.59 L341.97 119.43 L343.33 119.31 L344.76 119.23 L346.25 119.19 L347.80 119.19 L349.42 119.23 L351.10 119.32 L352.85 119.46 L354.65 119.65 L356.52 119.90 L358.45 120.20 L360.43 120.55 L362.48 120.97 L364.58 121.44 L366.74 121.97 L368.96 122.57 L371.51 123.31 L388.49 64.69 L385.36 63.79 L381.96 62.88 L378.58 62.04 L375.20 61.29 L371.84 60.61 L368.49 60.01 L365.16 59.49 L361.83 59.06 L358.51 58.71 L355.21 58.44 L351.92 58.26 L348.63 58.17 L345.37 58.17 L342.11 58.27 L338.87 58.46 L335.64 58.74 L332.44 59.13 L329.25 59.61 L326.08 60.20 L322.94 60.90 L319.82 61.70 L316.74 62.61 L313.69 63.62 L310.67 64.75 L307.70 65.99 L304.78 67.34 L301.91 68.80 L299.09 70.36 L296.34 72.04 L293.65 73.82 L291.03 75.71 L288.48 77.69 L286.01 79.77 L283.62 81.95 L281.32 84.22 L279.10 86.57 L276.97 89.00 L274.93 91.51 L272.98 94.10 L271.12 96.76 L269.35 99.48 L267.67 102.26 L266.09 105.11 L264.59 108.01 L263.18 110.97 L261.86 113.98 L260.63 117.04 L259.48 120.14 L258.42 123.30 L257.43 126.49 L256.53 129.74 L255.70 133.03 L254.96 136.36 L254.29 139.73 L253.69 143.14 L253.17 146.60 L252.72 150.10 L252.34 153.65 L252.03 157.23 L251.79 160.86 L251.62 164.53 L251.52 168.24 L251.49 171.73 Z M251.49 172.00 a30.51 30.51 0 1 0 61.02 0 a30.51 30.51 0 1 0 -61.02 0 Z M349.49 94.00 a30.51 30.51 0 1 0 61.02 0 a30.51 30.51 0 1 0 -61.02 0 Z M251.49 235.00 L251.46 235.78 L251.37 236.56 L251.21 237.33 L251.00 238.09 L250.73 238.82 L250.40 239.54 L250.02 240.22 L249.59 240.88 L249.10 241.49 L248.57 242.07 L247.99 242.60 L247.38 243.09 L246.73 243.53 L246.04 243.91 L245.33 244.25 L244.60 244.52 L243.84 244.73 L243.07 244.89 L242.29 244.99 L241.51 245.02 L240.73 244.99 L239.95 244.90 L239.18 244.75 L238.42 244.54 L236.00 252.00 L245.00 275.00 L265.00 275.00 L265.00 227.00 Z"/></g></svg>"##;

/// 只读 JSON 接口的 ETag 校验：响应加 `ETag` + `Cache-Control: no-cache`，请求带 `If-None-Match` 且数据未变时返回 304（配合 gzip 压缩）
async fn etag_revalidate(req: axum::extract::Request, next: axum::middleware::Next) -> Response {
    let cacheable = req.method() == axum::http::Method::GET
        && [
            "/api/v1/tracks", "/api/v1/albums", "/api/v1/artists", "/api/v1/search",
            "/api/v1/library/stats", "/api/v1/library/dirs", "/api/v1/history", "/api/v1/favorites",
            "/api/v1/me", "/api/v1/users", "/api/v1/lyrics",
        ]
        .iter()
        .any(|p| req.uri().path().starts_with(p))
        && !req.uri().path().ends_with("/enrich");
    let inm = req.headers().get(header::IF_NONE_MATCH).and_then(|v| v.to_str().ok()).map(|s| s.to_string());
    let resp = next.run(req).await;
    if !cacheable || resp.status() != StatusCode::OK {
        return resp;
    }
    let (mut parts, body) = resp.into_parts();
    let Ok(bytes) = axum::body::to_bytes(body, 32 * 1024 * 1024).await else {
        return Response::from_parts(parts, Body::empty());
    };
    let digest = sha2::Sha256::digest(&bytes);
    let etag = format!("\"{}\"", &hex::encode(&digest)[..24]);
    if let Ok(hv) = HeaderValue::from_str(&etag) {
        parts.headers.insert(header::ETAG, hv);
    }
    parts.headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
    parts.headers.insert(header::VARY, HeaderValue::from_static("Authorization, Cookie"));
    let matched = inm.map(|v| v.split(',').any(|x| x.trim().trim_start_matches("W/") == etag)).unwrap_or(false);
    if matched {
        parts.status = StatusCode::NOT_MODIFIED;
        parts.headers.remove(header::CONTENT_LENGTH);
        parts.headers.remove(header::CONTENT_TYPE);
        return Response::from_parts(parts, Body::empty());
    }
    if let Ok(hv) = HeaderValue::from_str(&bytes.len().to_string()) {
        parts.headers.insert(header::CONTENT_LENGTH, hv);
    }
    Response::from_parts(parts, Body::from(bytes))
}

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

    // 空的 QN_MUSIC_DIRS（启动脚本在尚未授权任何音乐目录时可能传空值）会被 clap 当成「有参数但缺值」报错，
    // 这里先把它当成未设置处理
    let empty_music_env = std::env::var_os("QN_MUSIC_DIRS")
        .map(|v| v.to_string_lossy().trim().trim_matches(',').trim().is_empty())
        .unwrap_or(false);
    if empty_music_env {
        std::env::remove_var("QN_MUSIC_DIRS");
    }

    let cfg = Config::parse();
    let data_dir = cfg.data_dir.clone();
    std::fs::create_dir_all(&data_dir)?;
    std::fs::create_dir_all(data_dir.join("covers").join("thumbs"))?;
    std::fs::create_dir_all(data_dir.join("lyrics"))?;

    // HTTPS（可选）：--tls-cert/--tls-key，或 data 目录下放 cert.pem / key.pem；同端口自动识别 HTTP / HTTPS
    let (tls_cert_path, tls_key_path) = match (&cfg.tls_cert, &cfg.tls_key) {
        (Some(c), Some(k)) => (c.clone(), k.clone()),
        _ => (data_dir.join("cert.pem"), data_dir.join("key.pem")),
    };
    if tls_cert_path.is_file() && tls_key_path.is_file() {
        match tls::load_from_files(&tls_cert_path, &tls_key_path) {
            Ok(()) => tracing::info!("HTTPS 已启用（同一端口自动识别 http / https）：{}", tls_cert_path.display()),
            Err(e) => tracing::warn!("HTTPS 证书加载失败（仅提供 HTTP）：{e}"),
        }
    } else if cfg.tls_cert.is_some() || cfg.tls_key.is_some() {
        tracing::warn!(
            "已指定 --tls-cert / --tls-key 但文件不存在：{} / {}（仅提供 HTTP）",
            tls_cert_path.display(),
            tls_key_path.display()
        );
    } else {
        tracing::info!("未配置 HTTPS（可在网页「设置 → HTTPS 访问」上传证书，或把 cert.pem / key.pem 放进 data 目录后重启）");
    }

    let db = Db::open(&data_dir.join("qingning.db"))?;

    let user_count: i64 = db.call(|c| c.query_row("SELECT COUNT(*) FROM users", [], |r| r.get(0)))?;
    if user_count == 0 {
        let pw = cfg.admin_password.clone().unwrap_or_else(random_password);
        let hash = auth::hash_password(&pw)?;
        let id = uuid::Uuid::new_v4().simple().to_string();
        db.call(|c| {
            c.execute(
                "INSERT INTO users(id, username, password_hash, is_admin, is_owner, created_at) VALUES (?1, ?2, ?3, 1, 1, ?4)",
                rusqlite::params![id, cfg.admin_user, hash, models::now_secs()],
            )
        })?;
        tracing::info!("首次启动：已创建管理员账号「{}」，密码：{}（请妥善保管）", cfg.admin_user, pw);
    }

    // 本机监听端口（局域网端点用；TLS 与 HTTP 同端口自动识别，LAN 一律给 http）
    let listen_port: u16 = cfg.bind.rsplit(':').next().and_then(|p| p.trim().parse().ok()).unwrap_or(58300);
    let net = network::NetState::new(
        &data_dir,
        listen_port,
        cfg.server_name.as_deref(),
        cfg.public_url.as_deref(),
        cfg.discover_port,
    );
    tracing::info!("服务端标识 serverId={}，显示名「{}」", net.server_id, net.name());

    // 音乐目录 = 启动参数/环境变量给的初始目录 + 设置页里添加的目录 − 设置页里移除的目录
    let dir_prefs = crate::state::load_dir_prefs(&data_dir);
    let dirs = crate::state::resolve_dirs(&cfg.music_dirs, &dir_prefs);
    let state = AppState {
        cfg: Arc::new(cfg.clone()),
        db,
        scan: Arc::new(Mutex::new(ScanStatus::default())),
        scan_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        data_dir: data_dir.clone(),
        music_dirs: Arc::new(std::sync::RwLock::new(dirs.clone())),
        dir_prefs: Arc::new(Mutex::new(dir_prefs)),
        http: online::make_client(),
        enrich: Arc::new(Mutex::new(online::EnrichStatus::default())),
        enrich_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        artist_enrich: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        artist_inflight: Arc::new(Mutex::new(std::collections::HashSet::new())),
        login_fail: Arc::new(Mutex::new(std::collections::HashMap::new())),
        xiaomi: Arc::new(tokio::sync::Mutex::new(crate::xiaomi::XiaomiState::load(&data_dir))),
        net,
    };
    network::spawn_beacon(state.clone());

    if cfg.scan_on_start {
        library::spawn_scan(state.clone());
    } else {
        // 启动后在后台检查一遍缺失的歌词 / 封面并自动补齐（无缺失时立刻结束）
        online::spawn_enrich(state.clone());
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
        .layer(axum::middleware::from_fn(etag_revalidate))
        .layer(CompressionLayer::new())
        .layer(axum::middleware::from_fn(cors_mw))
        .layer(TraceLayer::new_for_http())
        .with_state(state);

    // 默认监听 [::]：Linux 下为双栈（同时接受 IPv4 与 IPv6 连接），系统没启用 IPv6 时退回只监听 0.0.0.0；
    // Windows 下 [::] 是纯 IPv6，因此分别监听 0.0.0.0 与 [::]。
    let mut listeners: Vec<(String, tokio::net::TcpListener)> = Vec::new();
    let want_dual = cfg.bind.starts_with("[::]") || cfg.bind.starts_with("::");
    if want_dual {
        let port = cfg.bind.rsplit(':').next().unwrap_or("58300").trim().to_string();
        #[cfg(unix)]
        {
            match tokio::net::TcpListener::bind(&cfg.bind).await {
                Ok(l) => listeners.push((cfg.bind.clone(), l)),
                Err(e) => {
                    let alt = format!("0.0.0.0:{port}");
                    tracing::warn!("监听 {} 失败（{e}），退回 IPv4 监听 {}", cfg.bind, alt);
                    let l = tokio::net::TcpListener::bind(&alt)
                        .await
                        .map_err(|e2| anyhow::anyhow!("监听 {} / {} 失败: {e2}", cfg.bind, alt))?;
                    listeners.push((alt, l));
                }
            }
        }
        #[cfg(not(unix))]
        {
            let v4 = format!("0.0.0.0:{port}");
            let l4 = tokio::net::TcpListener::bind(&v4)
                .await
                .map_err(|e| anyhow::anyhow!("监听 {} 失败: {e}", v4))?;
            listeners.push((v4, l4));
            match tokio::net::TcpListener::bind(&cfg.bind).await {
                Ok(l6) => listeners.push((cfg.bind.clone(), l6)),
                Err(e) => tracing::warn!("监听 {} 失败（{e}），仅 IPv4 可用", cfg.bind),
            }
        }
    } else {
        let l = tokio::net::TcpListener::bind(&cfg.bind)
            .await
            .map_err(|e| anyhow::anyhow!("监听 {} 失败: {e}", cfg.bind))?;
        listeners.push((cfg.bind.clone(), l));
    }

    tracing::info!(
        "青柠音乐 已启动：{}  （数据目录：{}）",
        listeners.iter().map(|(a, _)| a.clone()).collect::<Vec<_>>().join(" / "),
        data_dir.display()
    );
    if dirs.is_empty() {
        tracing::warn!("未配置音乐目录：请用 --music-dirs 或环境变量 QN_MUSIC_DIRS 指定，或在网页「设置 → 曲库」里添加文件夹");
    }

    for (addr, l) in listeners {
        let app_each = app.clone();
        tracing::info!("开始接受连接：{}", addr);
        tokio::spawn(async move {
            serve_listener(l, app_each).await;
        });
    }
    let _ = tokio::signal::ctrl_c().await;
    Ok(())
}

/// 允许任意来源的网页跨域访问 /api/*（Bearer token 鉴权，不依赖 Cookie）：
/// 这样从局域网地址打开的 Web 端在外网也能直接请求公网端点（或反之），用于多地址回退/选路；同时处理 OPTIONS 预检。
async fn cors_mw(req: axum::extract::Request, next: axum::middleware::Next) -> Response {
    let is_api = req.uri().path().starts_with("/api/");
    let preflight = is_api && req.method() == axum::http::Method::OPTIONS;
    let mut resp = if preflight {
        StatusCode::NO_CONTENT.into_response()
    } else {
        next.run(req).await
    };
    if is_api {
        let h = resp.headers_mut();
        h.insert(header::ACCESS_CONTROL_ALLOW_ORIGIN, HeaderValue::from_static("*"));
        h.insert(
            header::ACCESS_CONTROL_ALLOW_METHODS,
            HeaderValue::from_static("GET, POST, PUT, DELETE, OPTIONS"),
        );
        h.insert(
            header::ACCESS_CONTROL_ALLOW_HEADERS,
            HeaderValue::from_static("Authorization, Content-Type, Range, If-None-Match"),
        );
        h.insert(
            header::ACCESS_CONTROL_EXPOSE_HEADERS,
            HeaderValue::from_static("Content-Length, Content-Range, Accept-Ranges, ETag"),
        );
        h.insert(header::ACCESS_CONTROL_MAX_AGE, HeaderValue::from_static("600"));
    }
    resp
}

/// 接受连接并按首字节分流：0x16（TLS ClientHello）且已配置证书 → HTTPS；其余 → 明文 HTTP。
/// 用 hyper 直接驱动单个连接（经 axum Router 服务），这样同一端口可以同时提供 http 与 https。
async fn serve_listener(listener: tokio::net::TcpListener, app: Router) {
    loop {
        let (stream, _peer) = match listener.accept().await {
            Ok(x) => x,
            Err(e) => {
                tracing::warn!("accept 失败：{e}");
                tokio::time::sleep(std::time::Duration::from_millis(50)).await;
                continue;
            }
        };
        let _ = stream.set_nodelay(true);
        let app = app.clone();
        tokio::spawn(async move {
            handle_conn(stream, app).await;
        });
    }
}

async fn handle_conn(stream: tokio::net::TcpStream, app: Router) {
    let mut first = [0u8; 1];
    match stream.peek(&mut first).await {
        Ok(0) => return,
        Ok(_) => {}
        Err(_) => return,
    }
    if first[0] == 0x16 {
        if let Some(cfg) = tls::current() {
            let acceptor = tokio_rustls::TlsAcceptor::from(cfg);
            match acceptor.accept(stream).await {
                Ok(tls_stream) => {
                    let io = hyper_util::rt::TokioIo::new(tls_stream);
                    serve_io(io, app, true).await;
                }
                Err(e) => tracing::debug!("TLS 握手失败：{e}"),
            }
            return;
        }
    }
    let io = hyper_util::rt::TokioIo::new(stream);
    serve_io(io, app, false).await;
}

async fn serve_io<I>(io: I, app: Router, is_tls: bool)
where
    I: hyper::rt::Read + hyper::rt::Write + Unpin + Send + 'static,
{
    use tower::ServiceExt;
    let svc = hyper::service::service_fn(move |req: hyper::Request<hyper::body::Incoming>| {
        let app = app.clone();
        async move {
            let mut req = req.map(axum::body::Body::new);
            // 连接层事实：是否 TLS。先清掉客户端可能伪造的同名头，再按真实连接写入（网络发现据此学习 https 公网地址）
            req.headers_mut().remove("x-qn-tls");
            if is_tls {
                req.headers_mut().insert("x-qn-tls", HeaderValue::from_static("1"));
            }
            app.oneshot(req).await
        }
    });
    if let Err(e) = hyper::server::conn::http1::Builder::new().serve_connection(io, svc).await {
        let msg = e.to_string();
        // 客户端提前断开很常见，不刷日志
        if !msg.contains("closed") && !msg.contains("reset") && !msg.contains("broken pipe") {
            tracing::debug!("连接结束：{e}");
        }
    }
}
