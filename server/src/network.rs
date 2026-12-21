//! 网络发现与多地址选路（0.3.0）：
//! - 稳定的 serverId（data_dir/server_id，同一份数据永远不变）：客户端用它确认「局域网地址」和「外网地址」是同一台服务端
//! - 端点清单：本机网卡上的局域网地址（http）+ 管理员配置的公网地址（--public-url 或设置页）
//! - `GET /api/v1/ping`：无鉴权、极小响应体，用于往返时延（RTT）探测与身份核对
//! - `GET /api/v1/network`：无鉴权，返回 serverId / 版本 / 全部可用端点（客户端只需知道任一地址，就能拿到其余地址）
//! - UDP 局域网发现：向 UDP discover_port 发送 `QN_DISCOVER_V1`，服务端单播回一份上述信息（广播 / 指定 IP 均可）

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use crate::state::AppState;

/// UDP 发现请求魔数（字节级精确匹配前缀即可）
pub const DISCOVER_MAGIC: &[u8] = b"QN_DISCOVER_V1";
/// 协议版本（/api/v1/network 的 protocol 字段）
pub const NET_PROTOCOL: u32 = 1;

fn default_true() -> bool {
    true
}

/// 网络设置（持久化到 data_dir/net.json）
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetSettings {
    /// 服务端显示名（发现列表 / 多服务端切换时展示），空则用主机名
    #[serde(default)]
    pub name: String,
    /// 公网访问地址，如 https://nas.zhutihome.cn:58300（空 = 不提供公网端点）
    #[serde(default)]
    pub public_url: String,
    /// 是否开启 UDP 局域网发现
    #[serde(default = "default_true")]
    pub discover: bool,
}

impl Default for NetSettings {
    fn default() -> Self {
        Self { name: String::new(), public_url: String::new(), discover: true }
    }
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Endpoint {
    /// 稳定标识：lan:<ip> / wan:<host>
    pub id: String,
    /// lan | wan
    pub kind: &'static str,
    /// 完整基地址（不含结尾斜杠），如 http://192.168.5.6:58300
    pub url: String,
    /// 网卡名 / 公网
    pub label: String,
}

#[derive(Clone)]
pub struct NetState {
    pub server_id: String,
    /// 本机监听端口（局域网端点用这个端口；TLS 同端口自动识别，所以 LAN 一律给 http）
    pub port: u16,
    /// 默认显示名（主机名 / 启动参数）
    pub default_name: String,
    /// 启动参数给默认公网地址（settings.publicUrl 为空时生效）
    pub default_public_url: String,
    /// UDP 发现端口（0 = 关闭）
    pub discover_port: u16,
    pub settings: std::sync::Arc<Mutex<NetSettings>>,
}

// ---------------------------------------------------------------- serverId / 设置

/// 读取或生成稳定的 serverId（data_dir/server_id）
pub fn load_or_create_server_id(data_dir: &Path) -> String {
    let p = data_dir.join("server_id");
    if let Ok(s) = std::fs::read_to_string(&p) {
        let s = s.trim().to_string();
        if !s.is_empty() {
            return s;
        }
    }
    let id = uuid::Uuid::new_v4().simple().to_string();
    if let Err(e) = std::fs::write(&p, &id) {
        tracing::warn!("写入 server_id 失败（仅本次运行有效）：{e}");
    }
    id
}

fn settings_path(data_dir: &Path) -> PathBuf {
    data_dir.join("net.json")
}

fn load_settings(data_dir: &Path) -> NetSettings {
    match std::fs::read_to_string(settings_path(data_dir)) {
        Ok(s) => serde_json::from_str::<NetSettings>(&s).unwrap_or_default(),
        Err(_) => NetSettings::default(),
    }
}

pub fn save_settings(data_dir: &Path, s: &NetSettings) -> Result<(), String> {
    let json = serde_json::to_string_pretty(s).map_err(|e| e.to_string())?;
    let tmp = data_dir.join("net.json.tmp");
    let dst = settings_path(data_dir);
    std::fs::write(&tmp, json).map_err(|e| format!("写入网络设置失败：{e}"))?;
    std::fs::rename(&tmp, &dst).map_err(|e| format!("保存网络设置失败：{e}"))?;
    Ok(())
}

fn hostname() -> String {
    for k in ["HOSTNAME", "COMPUTERNAME"] {
        if let Ok(v) = std::env::var(k) {
            let v = v.trim().to_string();
            if !v.is_empty() {
                return v;
            }
        }
    }
    std::fs::read_to_string("/etc/hostname")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "青柠音乐".to_string())
}

/// 规范化公网地址：去空白 / 去结尾斜杠，缺协议时补 https://
pub fn normalize_public_url(raw: &str) -> Result<String, String> {
    let mut s = raw.trim().trim_end_matches('/').to_string();
    if s.is_empty() {
        return Ok(String::new());
    }
    if !s.starts_with("http://") && !s.starts_with("https://") {
        s = format!("https://{s}");
    }
    let rest = s.split_once("://").map(|(_, r)| r).unwrap_or("");
    if rest.is_empty() || rest.contains(char::is_whitespace) || rest.contains('/') {
        return Err("公网地址格式不正确，应类似 https://nas.example.com:58300".to_string());
    }
    Ok(s)
}

impl NetState {
    pub fn new(data_dir: &Path, port: u16, cfg_name: Option<&str>, cfg_public_url: Option<&str>, discover_port: u16) -> Self {
        let settings = load_settings(data_dir);
        let default_name = cfg_name
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(hostname);
        let default_public_url = cfg_public_url
            .map(|s| normalize_public_url(s).unwrap_or_default())
            .unwrap_or_default();
        Self {
            server_id: load_or_create_server_id(data_dir),
            port,
            default_name,
            default_public_url,
            discover_port,
            settings: std::sync::Arc::new(Mutex::new(settings)),
        }
    }

    pub fn settings(&self) -> NetSettings {
        self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn name(&self) -> String {
        let s = self.settings();
        if !s.name.trim().is_empty() {
            return s.name.trim().to_string();
        }
        self.default_name.clone()
    }

    pub fn public_url(&self) -> String {
        let s = self.settings();
        let u = s.public_url.trim().trim_end_matches('/');
        if u.is_empty() {
            self.default_public_url.clone()
        } else {
            u.to_string()
        }
    }

    pub fn discover_enabled(&self) -> bool {
        self.discover_port > 0 && self.settings().discover
    }

    /// 当前全部可用端点：局域网地址（本机网卡）在前，公网地址在后
    pub fn endpoints(&self) -> Vec<Endpoint> {
        let mut out = lan_endpoints(self.port);
        let wan = self.public_url();
        if !wan.is_empty() {
            let host = wan.split_once("://").map(|(_, r)| r).unwrap_or(&wan);
            let host = host.split('/').next().unwrap_or(host);
            out.push(Endpoint {
                id: format!("wan:{host}"),
                kind: "wan",
                url: wan,
                label: "公网".to_string(),
            });
        }
        out
    }

    /// `/api/v1/network` 与发现应答共用的数据结构
    pub fn info_json(&self) -> Value {
        let endpoints: Vec<Value> = self
            .endpoints()
            .into_iter()
            .map(|e| json!({ "id": e.id, "kind": e.kind, "url": e.url, "label": e.label }))
            .collect();
        json!({
            "serverId": self.server_id,
            "name": self.name(),
            "version": env!("CARGO_PKG_VERSION"),
            "protocol": NET_PROTOCOL,
            "tls": crate::tls::is_enabled(),
            "port": self.port,
            "discoverPort": if self.discover_enabled() { self.discover_port } else { 0 },
            "endpoints": endpoints,
            "ping": "/api/v1/ping",
            "features": ["tls", "bearer-auth", "cors", "discover-v1"],
            "ts": now_ms(),
        })
    }
}

pub fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

// ---------------------------------------------------------------- 网卡枚举

fn is_virtual_iface(name: &str) -> bool {
    let n = name.to_ascii_lowercase();
    const PREFIXES: &[&str] = &[
        "lo", "docker", "veth", "br-", "virbr", "vmnet", "vethernet", "tailscale", "tun", "tap", "wg", "zt", "utun",
        "awdl", "llw", "bridge",
    ];
    PREFIXES.iter().any(|p| n == *p || n.starts_with(p))
}

fn ip_rank_v4(ip: Ipv4Addr) -> u8 {
    let o = ip.octets();
    if o[0] == 192 && o[1] == 168 {
        0
    } else if o[0] == 10 {
        1
    } else if o[0] == 172 && (16..=31).contains(&o[1]) {
        2
    } else {
        3
    }
}

fn is_ula_v6(ip: Ipv6Addr) -> bool {
    (ip.segments()[0] & 0xfe00) == 0xfc00
}

fn is_global_v6(ip: Ipv6Addr) -> bool {
    (ip.segments()[0] & 0xe000) == 0x2000
}

/// 枚举本机可被局域网访问的地址（过滤回环 / 链路本地 / 常见虚拟网卡），按「越像主局域网越靠前」排序
pub fn lan_endpoints(port: u16) -> Vec<Endpoint> {
    let mut v4: Vec<(u8, Ipv4Addr, String)> = Vec::new();
    let mut v6: Vec<(u8, Ipv6Addr, String)> = Vec::new();
    let ifs = match if_addrs::get_if_addrs() {
        Ok(v) => v,
        Err(e) => {
            tracing::debug!("枚举网卡失败：{e}");
            return Vec::new();
        }
    };
    for it in ifs {
        if is_virtual_iface(&it.name) {
            continue;
        }
        match it.addr {
            if_addrs::IfAddr::V4(a) => {
                let ip = a.ip;
                if ip.is_loopback() || ip.is_link_local() || ip.is_unspecified() || ip.is_multicast() {
                    continue;
                }
                v4.push((ip_rank_v4(ip), ip, it.name.clone()));
            }
            if_addrs::IfAddr::V6(a) => {
                let ip = a.ip;
                if ip.is_loopback() || ip.is_unspecified() || ip.is_multicast() {
                    continue;
                }
                let seg = ip.segments();
                // 跳过链路本地 fe80::/10 与 IPv4 映射地址
                if (seg[0] & 0xffc0) == 0xfe80 || ip.to_ipv4_mapped().is_some() {
                    continue;
                }
                let rank = if is_ula_v6(ip) {
                    4
                } else if is_global_v6(ip) {
                    5
                } else {
                    continue;
                };
                v6.push((rank, ip, it.name.clone()));
            }
        }
    }
    v4.sort_by_key(|(r, ip, _)| (*r, *ip));
    v6.sort_by_key(|(r, ip, _)| (*r, *ip));
    let mut out = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for (_, ip, label) in v4
        .into_iter()
        .map(|(r, ip, l)| (r, IpAddr::V4(ip), l))
        .chain(v6.into_iter().map(|(r, ip, l)| (r, IpAddr::V6(ip), l)))
    {
        if !seen.insert(ip) {
            continue;
        }
        let host = match ip {
            IpAddr::V4(a) => a.to_string(),
            IpAddr::V6(a) => format!("[{a}]"),
        };
        out.push(Endpoint {
            id: format!("lan:{ip}"),
            kind: "lan",
            url: format!("http://{host}:{port}"),
            label,
        });
    }
    out
}

// ---------------------------------------------------------------- UDP 发现

fn bind_udp(port: u16) -> std::io::Result<tokio::net::UdpSocket> {
    let sock = socket2::Socket::new(socket2::Domain::IPV4, socket2::Type::DGRAM, Some(socket2::Protocol::UDP))?;
    // 同一台机器跑多个实例（测试）时允许共用端口；收到广播的每个实例都会应答，客户端按 serverId 区分
    let _ = sock.set_reuse_address(true);
    sock.bind(&SocketAddr::from(([0, 0, 0, 0], port)).into())?;
    sock.set_nonblocking(true)?;
    let std_sock: std::net::UdpSocket = sock.into();
    tokio::net::UdpSocket::from_std(std_sock)
}

/// 启动 UDP 局域网发现应答（失败只记日志，不影响主服务）
pub fn spawn_beacon(st: AppState) {
    let port = st.net.discover_port;
    if port == 0 {
        tracing::info!("UDP 局域网发现已关闭（discover-port=0）");
        return;
    }
    tokio::spawn(async move {
        let sock = match bind_udp(port) {
            Ok(s) => s,
            Err(e) => {
                tracing::warn!("UDP 局域网发现端口 {port} 绑定失败（已跳过发现）：{e}");
                return;
            }
        };
        tracing::info!("UDP 局域网发现已开启：0.0.0.0:{port}（发送 QN_DISCOVER_V1 即应答本机端点）");
        let mut buf = [0u8; 512];
        loop {
            let (n, peer) = match sock.recv_from(&mut buf).await {
                Ok(x) => x,
                Err(e) => {
                    tracing::debug!("UDP 发现 recv 失败：{e}");
                    tokio::time::sleep(Duration::from_millis(200)).await;
                    continue;
                }
            };
            if n < DISCOVER_MAGIC.len() || &buf[..DISCOVER_MAGIC.len()] != DISCOVER_MAGIC {
                continue;
            }
            if !st.net.settings().discover {
                continue;
            }
            let mut info = st.net.info_json();
            if let Some(obj) = info.as_object_mut() {
                obj.insert("qn".into(), json!(1));
                obj.insert("type".into(), json!("reply"));
            }
            let body = info.to_string();
            if body.len() > 1200 {
                // 极端多网卡时截断端点列表，保证回包不超过常见 MTU
                let mut slim = info.clone();
                if let Some(obj) = slim.as_object_mut() {
                    if let Some(arr) = obj.get_mut("endpoints").and_then(|v| v.as_array_mut()) {
                        arr.truncate(4);
                    }
                }
                let _ = sock.send_to(slim.to_string().as_bytes(), peer).await;
            } else {
                let _ = sock.send_to(body.as_bytes(), peer).await;
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn public_url_normalize() {
        assert_eq!(normalize_public_url("nas.zhutihome.cn:58300").unwrap(), "https://nas.zhutihome.cn:58300");
        assert_eq!(normalize_public_url(" http://1.2.3.4:58300/ ").unwrap(), "http://1.2.3.4:58300");
        assert_eq!(normalize_public_url("").unwrap(), "");
        assert!(normalize_public_url("https://nas.example.com/path").is_err());
        assert!(normalize_public_url("not a url").is_err());
    }

    #[test]
    fn virtual_iface_filter() {
        assert!(is_virtual_iface("lo"));
        assert!(is_virtual_iface("docker0"));
        assert!(is_virtual_iface("vEthernet (WSL)"));
        assert!(is_virtual_iface("veth1a2b3c"));
        assert!(!is_virtual_iface("eth0"));
        assert!(!is_virtual_iface("enp3s0"));
        assert!(!is_virtual_iface("wlan0"));
    }
}
