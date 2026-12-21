//! 可选的 HTTPS 支持：同一个端口同时接受 HTTP 与 HTTPS（通过 TLS ClientHello 首个字节 0x16 识别），
//! 证书/私钥为 PEM（证书链按从站点证书到中间证书顺序拼接）。可在设置页上传或放到 data 目录 cert.pem / key.pem。

use std::path::Path;
use std::sync::{Arc, RwLock};

use base64::Engine;
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs1KeyDer, PrivatePkcs8KeyDer, PrivateSec1KeyDer};
use rustls::ServerConfig;

static TLS_CFG: RwLock<Option<Arc<ServerConfig>>> = RwLock::new(None);

/// 当前生效的 TLS 配置（未启用时为 None）
pub fn current() -> Option<Arc<ServerConfig>> {
    TLS_CFG.read().ok().and_then(|g| g.clone())
}

fn set_cfg(cfg: Option<Arc<ServerConfig>>) {
    if let Ok(mut g) = TLS_CFG.write() {
        *g = cfg;
    }
}

pub fn is_enabled() -> bool {
    current().is_some()
}

/// 简单 PEM 解析：返回 (标签, DER 字节) 列表（证书/私钥通常都足够）
fn pem_blocks(pem: &str) -> Vec<(String, Vec<u8>)> {
    let mut out = Vec::new();
    let mut label: Option<String> = None;
    let mut b64 = String::new();
    for line in pem.lines() {
        let l = line.trim();
        if let Some(rest) = l.strip_prefix("-----BEGIN ") {
            if let Some(lab) = rest.strip_suffix("-----") {
                label = Some(lab.trim().to_string());
                b64.clear();
            }
        } else if l.starts_with("-----END ") {
            if let Some(lab) = label.take() {
                let cleaned: String = b64.chars().filter(|c| !c.is_whitespace()).collect();
                if let Ok(der) = base64::engine::general_purpose::STANDARD.decode(cleaned.as_bytes()) {
                    out.push((lab, der));
                } else {
                    out.push((String::new(), Vec::new()));
                }
            }
        } else if label.is_some() {
            b64.push_str(l);
        }
    }
    out
}

/// 由 PEM 文本构建 TLS 配置（不改变全局状态）
#[allow(deprecated)]
pub fn build_server_config(cert_pem: &str, key_pem: &str) -> Result<ServerConfig, String> {
    let mut certs: Vec<CertificateDer<'static>> = Vec::new();
    for (label, der) in pem_blocks(cert_pem) {
        let u = label.to_ascii_uppercase();
        if u == "CERTIFICATE" || u == "X509 CERTIFICATE" || u == "TRUSTED CERTIFICATE" {
            if !der.is_empty() {
                certs.push(CertificateDer::from(der));
            }
        }
    }
    if certs.is_empty() {
        return Err("证书内容无效：找不到 PEM 证书块（需包含 -----BEGIN CERTIFICATE-----）".into());
    }
    let mut key: Option<PrivateKeyDer<'static>> = None;
    for (label, der) in pem_blocks(key_pem) {
        if der.is_empty() {
            continue;
        }
        match label.as_str() {
            "PRIVATE KEY" => {
                key = Some(PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(der)));
                break;
            }
            "RSA PRIVATE KEY" => {
                key = Some(PrivateKeyDer::Pkcs1(PrivatePkcs1KeyDer::from(der)));
                break;
            }
            "EC PRIVATE KEY" => {
                key = Some(PrivateKeyDer::Sec1(PrivateSec1KeyDer::from(der)));
                break;
            }
            _ => {}
        }
    }
    let key = key.ok_or_else(|| "私钥内容无效：找不到 PEM 私钥块（-----BEGIN PRIVATE KEY----- 等）".to_string())?;
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let mut cfg = ServerConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .map_err(|e| format!("TLS 配置初始化失败：{e}"))?
        .with_no_client_auth()
        .with_single_cert(certs, key)
        .map_err(|e| format!("证书与私钥不匹配或格式无效：{e}"))?;
    cfg.alpn_protocols = vec![b"http/1.1".to_vec()];
    Ok(cfg)
}

/// 从文件加载并启用 HTTPS（失败时保持原状态不变）
pub fn load_from_files(cert: &Path, key: &Path) -> Result<(), String> {
    let cert_pem = std::fs::read_to_string(cert).map_err(|e| format!("读取证书 {} 失败：{e}", cert.display()))?;
    let key_pem = std::fs::read_to_string(key).map_err(|e| format!("读取私钥 {} 失败：{e}", key.display()))?;
    let cfg = build_server_config(&cert_pem, &key_pem)?;
    set_cfg(Some(Arc::new(cfg)));
    Ok(())
}

/// 直接安装已构建的配置（先写文件、再安装，保证重启后仍生效）
pub fn install(cfg: ServerConfig) {
    set_cfg(Some(Arc::new(cfg)));
}

pub fn disable() {
    set_cfg(None);
}

#[cfg(test)]
mod tests {
    use super::*;

    const TEST_CERT: &str = r#"-----BEGIN CERTIFICATE-----
MIIBmTCCAT+gAwIBAgIUfyswXeA0kpE32E89RDUYiLPaMAYwCgYIKoZIzj0EAwIw
FDESMBAGA1UEAwwJbG9jYWxob3N0MB4XDTI2MTIyMTEyMDcyM1oXDTM2MTIxODEy
MDcyM1owFDESMBAGA1UEAwwJbG9jYWxob3N0MFkwEwYHKoZIzj0CAQYIKoZIzj0D
AQcDQgAEwYpXHOUisUXf108f+CvXP7OVjWsfj5QzJeaTqrXV3BqHjQj4Ub2lQnW+
DrrutV+R6Y5SMa8ktXVBwNlzyxmrnKNvMG0wHQYDVR0OBBYEFKvK8vBsE8pBmSFM
AJPPkfviThDsMB8GA1UdIwQYMBaAFKvK8vBsE8pBmSFMAJPPkfviThDsMA8GA1Ud
EwEB/wQFMAMBAf8wGgYDVR0RBBMwEYIJbG9jYWxob3N0hwR/AAABMAoGCCqGSM49
BAMCA0gAMEUCIHOZsdGuyXEFKMIihkg8JWgTJrXidxOX+ulFtk1Ug8XPAiEAj/RZ
KJPJjdKiMUyRM7FO5VYydxWTomDfhHMNlk/SC5o=
-----END CERTIFICATE-----
"#;
    const TEST_KEY: &str = r#"-----BEGIN PRIVATE KEY-----
MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgFo35Z8+5f6OAcjX2
gFwUwfkhoAC4DXZJPJObN9KzjIChRANCAATBilcc5SKxRd/XTx/4K9c/s5WNax+P
lDMl5pOqtdXcGoeNCPhRvaVCdb4Ouu61X5HpjlIxryS1dUHA2XPLGauc
-----END PRIVATE KEY-----
"#;

    #[test]
    fn build_and_parse() {
        let cfg = build_server_config(TEST_CERT, TEST_KEY).expect("build ok");
        assert_eq!(cfg.alpn_protocols.len(), 1);
        assert_eq!(cfg.alpn_protocols[0], b"http/1.1".to_vec());
        assert!(build_server_config("garbage", TEST_KEY).is_err());
        assert!(build_server_config(TEST_CERT, "garbage").is_err());
        // 证书与私钥不配对
        let mut bad = TEST_KEY.to_string();
        bad.push_str("\nnot a key\n");
        assert!(build_server_config("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----", TEST_KEY).is_err());
        assert!(build_server_config(TEST_CERT, &bad).is_ok());
    }
}
