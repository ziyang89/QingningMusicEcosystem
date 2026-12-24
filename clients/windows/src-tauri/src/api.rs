//! 青柠音乐服务端 HTTP 客户端（`/api/v1`，端口 58300，Bearer token，自签 HTTPS 容忍）。

use crate::models::*;
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use std::path::Path;
use std::time::Duration;

#[derive(Debug, Clone)]
pub struct ApiErr {
    pub msg: String,
    pub unauthorized: bool,
}

impl ApiErr {
    pub fn new(msg: impl Into<String>) -> Self {
        Self { msg: msg.into(), unauthorized: false }
    }
    fn network(e: &reqwest::Error) -> Self {
        let msg = if e.is_timeout() {
            "连接超时，请检查服务器地址与网络".to_string()
        } else if e.is_connect() {
            "连不上服务器，请检查地址、端口与网络".to_string()
        } else {
            format!("网络错误：{e}")
        };
        Self { msg, unauthorized: false }
    }
}

pub fn normalize_host(input: &str) -> String {
    let mut s = input.trim().trim_end_matches('/').to_string();
    if s.is_empty() {
        return String::new();
    }
    if !s.starts_with("http://") && !s.starts_with("https://") {
        s = format!("http://{s}");
    }
    let Some((scheme, rest)) = s.split_once("://") else {
        return String::new();
    };
    let (authority, path) = match rest.find('/') {
        Some(i) => (&rest[..i], &rest[i..]),
        None => (rest, ""),
    };
    if authority.is_empty() {
        return String::new();
    }
    let has_port = if authority.starts_with('[') {
        authority.contains("]:")
    } else {
        authority.contains(':')
    };
    let authority = if has_port {
        authority.to_string()
    } else {
        format!("{authority}:58300")
    };
    format!("{scheme}://{authority}{path}")
}

fn build_client(timeout_secs: u64) -> reqwest::blocking::Client {
    reqwest::blocking::Client::builder()
        .danger_accept_invalid_certs(true)
        .connect_timeout(Duration::from_secs(7))
        .timeout(Duration::from_secs(timeout_secs))
        .user_agent(format!("QingNingMusic-Windows/{}", env!("CARGO_PKG_VERSION")))
        .build()
        .unwrap_or_else(|_| reqwest::blocking::Client::new())
}

#[derive(Clone)]
pub struct Api {
    pub base: String,
    pub token: Option<String>,
    client: reqwest::blocking::Client,
    media: reqwest::blocking::Client,
}

impl Default for Api {
    fn default() -> Self {
        Self {
            base: String::new(),
            token: None,
            client: build_client(20),
            media: build_client(900),
        }
    }
}

impl Api {
    pub fn with_base(base: &str, token: Option<String>) -> Self {
        let mut a = Self::default();
        a.base = base.trim_end_matches('/').to_string();
        a.token = token;
        a
    }

    fn full_url(base: &str, path: &str) -> String {
        if path.starts_with("http://") || path.starts_with("https://") {
            path.to_string()
        } else if path.starts_with('/') {
            format!("{}{}", base.trim_end_matches('/'), path)
        } else {
            format!("{}/{}", base.trim_end_matches('/'), path)
        }
    }

    fn with_auth(&self, rb: reqwest::blocking::RequestBuilder) -> reqwest::blocking::RequestBuilder {
        match &self.token {
            Some(t) if !t.is_empty() => rb.bearer_auth(t),
            _ => rb,
        }
    }

    fn parse_envelope<T: DeserializeOwned>(status: u16, text: &str) -> Result<T, ApiErr> {
        let v: Value = serde_json::from_str(text).map_err(|_| ApiErr {
            msg: format!("服务器返回异常（HTTP {status}，不是青柠音乐服务端？）"),
            unauthorized: status == 401,
        })?;
        if let Some(code) = v.get("code").and_then(|c| c.as_i64()) {
            if code != 0 {
                let msg = v
                    .get("msg")
                    .and_then(|m| m.as_str())
                    .filter(|m| !m.is_empty())
                    .unwrap_or("请求失败")
                    .to_string();
                return Err(ApiErr {
                    msg,
                    unauthorized: status == 401 || code == 40100,
                });
            }
            let data = v.get("data").cloned().unwrap_or(Value::Null);
            return serde_json::from_value::<T>(data).map_err(|e| ApiErr::new(format!("响应解析失败：{e}")));
        }
        serde_json::from_value::<T>(v).map_err(|e| ApiErr::new(format!("响应解析失败：{e}")))
    }

    fn finish<T: DeserializeOwned>(resp: Result<reqwest::blocking::Response, reqwest::Error>) -> Result<T, ApiErr> {
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        Self::parse_envelope::<T>(status, &text)
    }

    // ---------- 通用请求 ----------

    pub fn get<T: DeserializeOwned>(&self, path: &str) -> Result<T, ApiErr> {
        let rb = self.with_auth(self.client.get(Self::full_url(&self.base, path)));
        Self::finish(rb.send())
    }

    pub fn post<T: DeserializeOwned>(&self, path: &str, body: Value) -> Result<T, ApiErr> {
        let rb = self.with_auth(self.client.post(Self::full_url(&self.base, path)).json(&body));
        Self::finish(rb.send())
    }

    /// 长耗时 POST（如流转到小爱音箱：服务端可能需要先转码准备音频，最长等 15 分钟）
    pub fn post_long<T: DeserializeOwned>(&self, path: &str, body: Value) -> Result<T, ApiErr> {
        let rb = self.with_auth(self.media.post(Self::full_url(&self.base, path)).json(&body));
        Self::finish(rb.send())
    }

    pub fn delete<T: DeserializeOwned>(&self, path: &str) -> Result<T, ApiErr> {
        let rb = self.with_auth(self.client.delete(Self::full_url(&self.base, path)));
        Self::finish(rb.send())
    }

    /// 拉取二进制（封面 / 音频）；失败时尽量把 JSON 信封里的 msg 带出来
    pub fn get_bytes(&self, path: &str) -> Result<Vec<u8>, ApiErr> {
        let rb = self.with_auth(self.media.get(Self::full_url(&self.base, path)));
        let resp = rb.send().map_err(|e| ApiErr::network(&e))?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().unwrap_or_default();
            return Err(Self::parse_envelope::<Value>(status.as_u16(), &text)
                .err()
                .unwrap_or_else(|| ApiErr::new(format!("下载失败（HTTP {}）", status.as_u16()))));
        }
        resp.bytes().map(|b| b.to_vec()).map_err(|e| ApiErr::network(&e))
    }

    /// 下载到本地文件（先写 `.part` 再改名）；返回文件字节数
    pub fn download_to(&self, path: &str, dest: &Path) -> Result<u64, ApiErr> {
        let rb = self.with_auth(self.media.get(Self::full_url(&self.base, path)));
        let mut resp = rb.send().map_err(|e| ApiErr::network(&e))?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().unwrap_or_default();
            return Err(Self::parse_envelope::<Value>(status.as_u16(), &text)
                .err()
                .unwrap_or_else(|| ApiErr::new(format!("下载失败（HTTP {}）", status.as_u16()))));
        }
        if let Some(parent) = dest.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let part = dest.with_extension("part");
        let mut file = std::fs::File::create(&part).map_err(|e| ApiErr::new(format!("写入缓存失败：{e}")))?;
        let n = std::io::copy(&mut resp, &mut file).map_err(|e| ApiErr::new(format!("下载中断：{e}")))?;
        drop(file);
        if n == 0 {
            let _ = std::fs::remove_file(&part);
            return Err(ApiErr::new("下载内容为空"));
        }
        if dest.exists() {
            let _ = std::fs::remove_file(dest);
        }
        std::fs::rename(&part, dest).map_err(|e| ApiErr::new(format!("保存缓存失败：{e}")))?;
        Ok(n)
    }

    // ---------- 登录前（公开接口，不用 token） ----------

    pub fn health(base: &str) -> Result<HealthInfo, ApiErr> {
        let c = build_client(8);
        let resp = c.get(Self::full_url(base, "/api/v1/health")).send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        if status >= 400 {
            return Err(ApiErr::new(format!("服务端返回 HTTP {status}")));
        }
        Self::parse_envelope::<HealthInfo>(status, &text).map_err(|_| ApiErr::new("不是青柠音乐服务端（health 响应异常）"))
    }

    pub fn network(base: &str) -> Result<NetworkInfo, ApiErr> {
        let c = build_client(10);
        let resp = c.get(Self::full_url(base, "/api/v1/network")).send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        if status >= 400 {
            return Err(ApiErr::new(format!("获取服务端信息失败（HTTP {status}）")));
        }
        Self::parse_envelope::<NetworkInfo>(status, &text).map_err(|e| ApiErr::new(format!("服务端信息解析失败：{}", e.msg)))
    }

    pub fn login(base: &str, username: &str, password: &str, device_id: &str) -> Result<LoginData, ApiErr> {
        let c = build_client(15);
        let resp = c
            .post(Self::full_url(base, "/api/v1/auth/login"))
            .json(&json!({ "username": username, "password": password, "deviceId": device_id }))
            .send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        Self::parse_envelope::<LoginData>(status, &text)
    }

    pub fn qr_create(base: &str, kind: &str, device: &str) -> Result<QrLoginCreate, ApiErr> {
        let c = build_client(12);
        let resp = c
            .post(Self::full_url(base, "/api/v1/auth/qr"))
            .json(&json!({ "kind": kind, "device": device }))
            .send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        Self::parse_envelope::<QrLoginCreate>(status, &text)
    }

    pub fn qr_poll(base: &str, code: &str) -> Result<QrLoginPoll, ApiErr> {
        let c = build_client(10);
        let resp = c.get(Self::full_url(base, &format!("/api/v1/auth/qr/{code}"))).send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        Self::parse_envelope::<QrLoginPoll>(status, &text)
    }

    pub fn qr_revoke(base: &str, code: &str) {
        if code.is_empty() {
            return;
        }
        let c = build_client(6);
        let _ = c.delete(Self::full_url(base, &format!("/api/v1/auth/qr/{code}"))).send();
    }

    pub fn client_version(base: &str, platform: &str, channel: &str) -> Result<ClientVersionInfo, ApiErr> {
        let c = build_client(12);
        let url = Self::full_url(base, &format!("/api/v1/client/version?platform={platform}&channel={channel}"));
        let resp = c.get(url).send();
        let resp = resp.map_err(|e| ApiErr::network(&e))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| ApiErr::network(&e))?;
        Self::parse_envelope::<ClientVersionInfo>(status, &text)
    }

    /// 局域网 UDP 发现（服务端 58309 端口）：返回 `(url, name)`
    pub fn udp_discover() -> Option<(String, String)> {
        use std::net::UdpSocket;
        let sock = UdpSocket::bind("0.0.0.0:0").ok()?;
        let _ = sock.set_broadcast(true);
        let _ = sock.set_read_timeout(Some(Duration::from_millis(1500)));
        let _ = sock.send_to(b"QN_DISCOVER_V1", "255.255.255.255:58309");
        let mut buf = [0u8; 1500];
        let deadline = std::time::Instant::now() + Duration::from_millis(1600);
        while std::time::Instant::now() < deadline {
            let Ok((n, _)) = sock.recv_from(&mut buf) else { break };
            let Ok(v) = serde_json::from_slice::<Value>(&buf[..n]) else { continue };
            if v.get("type").and_then(|t| t.as_str()) != Some("reply") {
                continue;
            }
            let name = v.get("name").and_then(|n| n.as_str()).unwrap_or("青柠音乐").to_string();
            let eps = v.get("endpoints").and_then(|e| e.as_array()).cloned().unwrap_or_default();
            let pick = eps
                .iter()
                .find(|e| e.get("kind").and_then(|k| k.as_str()) == Some("lan"))
                .or_else(|| eps.first())
                .and_then(|e| e.get("url").and_then(|u| u.as_str()))
                .map(|s| s.to_string());
            if let Some(url) = pick {
                return Some((url, name));
            }
            if let Some(port) = v.get("port").and_then(|p| p.as_i64()) {
                return Some((format!("http://127.0.0.1:{port}"), name));
            }
        }
        None
    }

    // ---------- 业务接口 ----------

    pub fn change_password(&self, old_password: &str, new_password: &str) -> Result<ChangePasswordResult, ApiErr> {
        self.post("/api/v1/me/password", json!({ "oldPassword": old_password, "newPassword": new_password }))
    }

    pub fn logout(&self) -> Result<Value, ApiErr> {
        self.post("/api/v1/auth/logout", json!({}))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_host_variants() {
        assert_eq!(normalize_host("192.168.5.6"), "http://192.168.5.6:58300");
        assert_eq!(normalize_host(" 192.168.5.6:58300/ "), "http://192.168.5.6:58300");
        assert_eq!(normalize_host("https://nas.example.com"), "https://nas.example.com:58300");
        assert_eq!(normalize_host("https://nas.example.com:58300/"), "https://nas.example.com:58300");
        assert_eq!(normalize_host("http://[2409::1]:58300"), "http://[2409::1]:58300");
        assert_eq!(normalize_host(""), "");
    }
}
