//! 监听地址管理：按「外网访问」开关决定绑定哪些地址，并支持设置页开关运行时切换。
//!
//!  - **外网访问关闭（默认）**：只监听本机回环（127.0.0.1）与局域网私有地址（私网 IPv4 / ULA IPv6），
//!    不监听 0.0.0.0 / [::]，公网 IPv6 / 公网 IPv4 无法直接连入；同时对非局域网来源的 TCP 连接直接断开
//!    （即使路由器把局域网地址做了端口映射，NAT 后的来源是公网 IP，也会被拒）。
//!  - **外网访问开启**：按 `--bind` 监听（默认 `[::]:58300` 双栈，含公网 IPv6 / IPv4）。
//!
//! 显式给 `--bind` 传非通配地址（如 `127.0.0.1:58311` 测试实例）时，关闭外网也按该地址监听。

use std::net::{IpAddr, Ipv4Addr};

use axum::body::Body;
use axum::http::HeaderValue;
use axum::Router;
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::Mutex;

use crate::tls;

pub struct BindCtl {
    port: u16,
    cfg_bind: String,
    app: Router,
    rt: Mutex<Runtime>,
}

struct Runtime {
    external: bool,
    addrs: Vec<String>,
    tasks: Vec<tokio::task::JoinHandle<()>>,
}

impl BindCtl {
    pub fn new(port: u16, cfg_bind: String, app: Router) -> Self {
        Self {
            port,
            cfg_bind,
            app,
            rt: Mutex::new(Runtime { external: false, addrs: Vec::new(), tasks: Vec::new() }),
        }
    }

    /// 切换外网访问状态（幂等：状态未变且 listener 还在时直接返回）
    pub async fn apply(&self, external: bool) -> Result<Vec<String>, String> {
        let mut rt = self.rt.lock().await;
        if rt.external == external && !rt.tasks.is_empty() {
            return Ok(rt.addrs.clone());
        }
        let prev = rt.external;
        stop_runtime(&mut rt).await;
        match self.start(external).await {
            Ok((addrs, tasks)) => {
                rt.external = external;
                rt.addrs = addrs.clone();
                rt.tasks = tasks;
                Ok(addrs)
            }
            Err(e) => {
                // 新监听失败：尽量按原模式恢复服务，再把错误抛给调用方
                if let Ok((addrs, tasks)) = self.start(prev).await {
                    rt.external = prev;
                    rt.addrs = addrs;
                    rt.tasks = tasks;
                }
                Err(e)
            }
        }
    }

    async fn start(&self, external: bool) -> Result<(Vec<String>, Vec<tokio::task::JoinHandle<()>>), String> {
        let listeners = if external { self.bind_external().await? } else { self.bind_lan().await? };
        let mut addrs = Vec::with_capacity(listeners.len());
        let mut tasks = Vec::with_capacity(listeners.len());
        for (addr, l) in listeners {
            tracing::info!("开始接受连接：{}", addr);
            let app = self.app.clone();
            let h = tokio::spawn(async move { serve_listener(l, app, external).await });
            addrs.push(addr);
            tasks.push(h);
        }
        Ok((addrs, tasks))
    }

    /// 外网访问开启：沿用原逻辑。`[::]` 在 Linux 下为双栈（同时接受 IPv4 与 IPv6），失败退回 `0.0.0.0`；
    /// Windows 下 `[::]` 是纯 IPv6，因此分别监听 `0.0.0.0` 与 `[::]`。
    async fn bind_external(&self) -> Result<Vec<(String, TcpListener)>, String> {
        let cfg = &self.cfg_bind;
        let port = self.port.to_string();
        let mut listeners: Vec<(String, TcpListener)> = Vec::new();
        let want_dual = cfg.starts_with("[::]") || cfg.starts_with("::");
        if want_dual {
            #[cfg(unix)]
            {
                match TcpListener::bind(cfg).await {
                    Ok(l) => listeners.push((cfg.clone(), l)),
                    Err(e) => {
                        let alt = format!("0.0.0.0:{port}");
                        tracing::warn!("监听 {} 失败（{e}），退回 IPv4 监听 {}", cfg, alt);
                        let l = TcpListener::bind(&alt)
                            .await
                            .map_err(|e2| format!("监听 {} / {} 失败: {e2}", cfg, alt))?;
                        listeners.push((alt, l));
                    }
                }
            }
            #[cfg(not(unix))]
            {
                let v4 = format!("0.0.0.0:{port}");
                let l4 = TcpListener::bind(&v4)
                    .await
                    .map_err(|e| format!("监听 {} 失败：{e}", v4))?;
                listeners.push((v4, l4));
                match TcpListener::bind(cfg).await {
                    Ok(l6) => listeners.push((cfg.clone(), l6)),
                    Err(e) => tracing::warn!("监听 {} 失败（{e}），仅 IPv4 可用", cfg),
                }
            }
        } else {
            let l = TcpListener::bind(cfg)
                .await
                .map_err(|e| format!("监听 {} 失败：{e}", cfg))?;
            listeners.push((cfg.clone(), l));
        }
        Ok(listeners)
    }

    /// 外网访问关闭：只绑 127.0.0.1 + 局域网私有地址（通配 --bind 时）；显式非通配地址照旧
    async fn bind_lan(&self) -> Result<Vec<(String, TcpListener)>, String> {
        let targets = lan_targets(&self.cfg_bind, self.port, &lan_bind_hosts());
        let single = targets.len() == 1;
        let mut out: Vec<(String, TcpListener)> = Vec::new();
        let mut errs: Vec<String> = Vec::new();
        for t in targets {
            match TcpListener::bind(&t).await {
                Ok(l) => out.push((t, l)),
                Err(e) => {
                    if single || t.starts_with("127.0.0.1:") {
                        errs.push(format!("{t}：{e}"));
                    } else {
                        tracing::warn!("局域网地址 {} 绑定失败（跳过）：{e}", t);
                    }
                }
            }
        }
        if out.is_empty() {
            let detail = if errs.is_empty() { "无可绑定地址".to_string() } else { errs.join("；") };
            return Err(format!("绑定监听地址失败：{detail}"));
        }
        Ok(out)
    }
}

async fn stop_runtime(rt: &mut Runtime) {
    for h in rt.tasks.drain(..) {
        h.abort();
        let _ = h.await;
    }
    rt.addrs.clear();
}

fn bind_host(bind: &str) -> &str {
    let b = bind.trim();
    if let Some(rest) = b.strip_prefix('[') {
        rest.split(']').next().unwrap_or("")
    } else {
        b.rsplit_once(':').map(|(h, _)| h).unwrap_or(b)
    }
}

/// 通配监听（[::] / :: / 0.0.0.0 / 空）：外网访问关闭时改成只绑回环 + 局域网私有地址
fn is_wildcard_bind(bind: &str) -> bool {
    matches!(bind_host(bind), "" | "::" | "0.0.0.0" | "*")
}

/// 外网访问关闭时要绑定的地址列表：显式非通配地址照旧；否则 127.0.0.1 + 局域网私有地址
fn lan_targets(cfg_bind: &str, port: u16, lan_hosts: &[String]) -> Vec<String> {
    if !is_wildcard_bind(cfg_bind) {
        return vec![cfg_bind.trim().to_string()];
    }
    let mut out = vec![format!("127.0.0.1:{port}")];
    for h in lan_hosts {
        let t = format!("{h}:{port}");
        if !out.contains(&t) {
            out.push(t);
        }
    }
    out
}

/// 本机局域网私有地址（host 形式，IPv6 带方括号）：只取私网 IPv4 与 ULA IPv6，
/// 公网地址（包括公网 IPv6 与拨号拿到的公网 IPv4）一律不绑。
fn lan_bind_hosts() -> Vec<String> {
    let mut out = Vec::new();
    let Ok(ifs) = if_addrs::get_if_addrs() else { return out };
    for it in ifs {
        if crate::network::is_virtual_iface(&it.name) {
            continue;
        }
        match it.addr {
            if_addrs::IfAddr::V4(a) => {
                let ip: Ipv4Addr = a.ip;
                if ip.is_loopback() || ip.is_link_local() || ip.is_unspecified() || ip.is_multicast() || !ip.is_private() {
                    continue;
                }
                out.push(ip.to_string());
            }
            if_addrs::IfAddr::V6(a) => {
                let ip = a.ip;
                if ip.is_loopback() || ip.is_unspecified() || ip.is_multicast() || ip.to_ipv4_mapped().is_some() {
                    continue;
                }
                let seg = ip.segments();
                if (seg[0] & 0xffc0) == 0xfe80 {
                    continue; // 链路本地
                }
                if (seg[0] & 0xfe00) == 0xfc00 {
                    out.push(format!("[{ip}]"));
                }
            }
        }
    }
    out.sort();
    out.dedup();
    out
}

/// 是否局域网 / 本机来源（外网访问关闭时只放行这些来源）
pub(crate) fn ip_is_lan(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => v4.is_loopback() || v4.is_private() || v4.is_link_local(),
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return ip_is_lan(IpAddr::V4(v4));
            }
            if v6.is_loopback() {
                return true;
            }
            let seg = v6.segments();
            (seg[0] & 0xfe00) == 0xfc00 || (seg[0] & 0xffc0) == 0xfe80
        }
    }
}

/// 接受连接并按首字节分流：0x16（TLS ClientHello）且已配置证书 → HTTPS；其余 → 明文 HTTP。
/// 用 hyper 直接驱动单个连接（经 axum Router 服务），这样同一端口可以同时提供 http 与 https。
async fn serve_listener(listener: TcpListener, app: Router, allow_external: bool) {
    loop {
        let (stream, peer) = match listener.accept().await {
            Ok(x) => x,
            Err(e) => {
                tracing::warn!("accept 失败：{e}");
                tokio::time::sleep(std::time::Duration::from_millis(50)).await;
                continue;
            }
        };
        // 外网访问关闭：非局域网来源（公网 IPv6 直连 / 路由器端口映射进来的连接）直接断开
        if !allow_external && !ip_is_lan(peer.ip()) {
            drop(stream);
            tracing::debug!("外网访问已关闭：拒绝非局域网连接 {peer}");
            continue;
        }
        let _ = stream.set_nodelay(true);
        let app = app.clone();
        let peer_ip = peer.ip().to_string();
        tokio::spawn(async move {
            handle_conn(stream, app, peer_ip).await;
        });
    }
}

async fn handle_conn(stream: TcpStream, app: Router, peer_ip: String) {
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
                    serve_io(io, app, true, peer_ip).await;
                }
                Err(e) => tracing::debug!("TLS 握手失败：{e}"),
            }
            return;
        }
    }
    let io = hyper_util::rt::TokioIo::new(stream);
    serve_io(io, app, false, peer_ip).await;
}

async fn serve_io<I>(io: I, app: Router, is_tls: bool, peer_ip: String)
where
    I: hyper::rt::Read + hyper::rt::Write + Unpin + Send + 'static,
{
    use tower::ServiceExt;
    let svc = hyper::service::service_fn(move |req: hyper::Request<hyper::body::Incoming>| {
        let app = app.clone();
        let peer_ip = peer_ip.clone();
        async move {
            let mut req = req.map(Body::new);
            // 连接层事实：是否 TLS。先清掉客户端可能伪造的同名头，再按真实连接写入（网络发现据此学习 https 公网地址）
            req.headers_mut().remove("x-qn-tls");
            if is_tls {
                req.headers_mut().insert("x-qn-tls", HeaderValue::from_static("1"));
            }
            // 连接层事实：真实对端 IP（登录 / 搜索限流按 IP 计数；客户端伪造的同名头一律清掉）
            req.headers_mut().remove("x-qn-peer");
            if let Ok(v) = HeaderValue::from_str(&peer_ip) {
                req.headers_mut().insert("x-qn-peer", v);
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wildcard_bind_detection() {
        assert!(is_wildcard_bind("[::]:58300"));
        assert!(is_wildcard_bind("0.0.0.0:58300"));
        assert!(!is_wildcard_bind("127.0.0.1:58311"));
        assert!(!is_wildcard_bind("192.168.5.17:58300"));
    }

    #[test]
    fn lan_targets_only_loopback_and_private_when_wildcard() {
        let hosts = vec!["192.168.5.17".to_string(), "[fd00::1]".to_string()];
        assert_eq!(
            lan_targets("[::]:58300", 58300, &hosts),
            vec!["127.0.0.1:58300", "192.168.5.17:58300", "[fd00::1]:58300"]
        );
        // 显式指定地址（测试实例）：照旧，不额外加 LAN 地址
        assert_eq!(lan_targets("127.0.0.1:58311", 58311, &hosts), vec!["127.0.0.1:58311"]);
    }

    #[test]
    fn lan_source_check() {
        for ok in [
            "127.0.0.1", "192.168.5.17", "10.0.0.8", "172.16.3.4", "::1", "fd00::1", "fe80::1", "::ffff:192.168.1.2",
        ] {
            assert!(ip_is_lan(ok.parse().unwrap()), "应视为局域网来源：{ok}");
        }
        for no in ["8.8.8.8", "203.0.113.9", "240e:3b7:2f10:1234::1", "2001:db8::1"] {
            assert!(!ip_is_lan(no.parse().unwrap()), "不应放行公网来源：{no}");
        }
    }
}
