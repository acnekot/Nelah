//! OpenVPN 配置：前端把 .ovpn 解析成 mihomo 的 openvpn 出站，这里负责校验、保存，
//! 生成运行配置时再注入到当前配置文件里。

use anyhow::Result;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value as Json};
use std::fs;
use std::path::Path;

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Vpn {
    pub id: String,
    pub name: String,
    pub enabled: bool,
    /// mihomo openvpn 出站字段（不含 name），含证书和账号
    pub proxy: Json,
    pub added: u64,
}

#[derive(Serialize, Deserialize, Default, Clone)]
pub struct VpnStore {
    pub items: Vec<Vpn>,
}

/// 给前端看的摘要，不带证书私钥和密码。
#[derive(Serialize)]
pub struct VpnView {
    pub id: String,
    pub name: String,
    pub enabled: bool,
    pub server: String,
    pub port: u64,
    pub proto: String,
    pub auth: &'static str,
    pub username: Option<String>,
    pub has_password: bool,
    pub cipher: Option<String>,
    pub tls: Option<&'static str>,
    pub added: u64,
    /// 内核里实际的节点名（没启用时为空）
    pub rt_name: Option<String>,
}

impl VpnStore {
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }
    pub fn save(&self, path: &Path) -> Result<()> {
        crate::profile::write_atomic(path, serde_json::to_string_pretty(self)?.as_bytes())
    }
    pub fn get_mut(&mut self, id: &str) -> Option<&mut Vpn> {
        self.items.iter_mut().find(|v| v.id == id)
    }
    /// 名字重复时自动加序号
    pub fn unique_name(&self, want: &str, skip: Option<&str>) -> String {
        let base = want.trim();
        let base = if base.is_empty() { "OpenVPN" } else { base };
        let taken = |n: &str| self.items.iter().any(|v| v.name == n && Some(v.id.as_str()) != skip);
        if !taken(base) {
            return base.to_string();
        }
        (2..).map(|i| format!("{base} {i}")).find(|n| !taken(n)).unwrap()
    }
    /// 启用的条目，转换成带 name 的出站
    pub fn runtime_proxies(&self) -> Vec<Json> {
        self.items
            .iter()
            .filter(|v| v.enabled)
            .map(|v| {
                let mut m = v.proxy.as_object().cloned().unwrap_or_default();
                m.insert("name".into(), Json::String(v.name.clone()));
                Json::Object(m)
            })
            .collect()
    }
}

fn s<'a>(m: &'a Map<String, Json>, k: &str) -> Option<&'a str> {
    m.get(k).and_then(|v| v.as_str()).map(str::trim).filter(|v| !v.is_empty())
}

/// 校验并整理出站字段；出错时返回给用户看的中文说明。
pub fn normalize(proxy: &Json) -> Result<Json, String> {
    let mut m = proxy.as_object().cloned().ok_or("OpenVPN 配置格式不对")?;
    m.remove("name");
    m.insert("type".into(), Json::String("openvpn".into()));
    let server = s(&m, "server").ok_or("缺少服务器地址")?.to_string();
    m.insert("server".into(), Json::String(server));
    let port = m.get("port").and_then(|v| v.as_u64().or_else(|| v.as_str().and_then(|x| x.parse().ok()))).unwrap_or(1194);
    if !(1..=65535).contains(&port) {
        return Err(format!("端口 {port} 不对"));
    }
    m.insert("port".into(), Json::from(port));
    let proto = s(&m, "proto").unwrap_or("udp").to_ascii_lowercase();
    m.insert("proto".into(), Json::String(if proto.starts_with("tcp") { "tcp" } else { "udp" }.into()));
    if !s(&m, "ca").map(|c| c.contains("-----BEGIN")).unwrap_or(false) {
        return Err("缺少 CA 证书".into());
    }
    let cert = s(&m, "cert").is_some();
    let key = s(&m, "key").is_some();
    if cert != key {
        return Err("客户端证书和私钥要成对提供".into());
    }
    for k in ["username", "password"] {
        if s(&m, k).is_none() {
            m.remove(k);
        }
    }
    let user = s(&m, "username").is_some();
    let pass = s(&m, "password").is_some();
    if user != pass {
        return Err("用户名和密码要一起填".into());
    }
    if !cert && !user {
        return Err("这个配置要用账号登录，请填写用户名和密码".into());
    }
    let tls = ["tls-auth", "tls-crypt", "tls-crypt-v2"].iter().filter(|k| s(&m, k).is_some()).count();
    if tls > 1 {
        return Err("tls-auth / tls-crypt / tls-crypt-v2 只能有一个".into());
    }
    m.insert("udp".into(), Json::Bool(true));
    Ok(Json::Object(m))
}

pub fn view(v: &Vpn) -> VpnView {
    let m = v.proxy.as_object().cloned().unwrap_or_default();
    VpnView {
        id: v.id.clone(),
        name: v.name.clone(),
        enabled: v.enabled,
        server: s(&m, "server").unwrap_or("").into(),
        port: m.get("port").and_then(|x| x.as_u64()).unwrap_or(1194),
        proto: s(&m, "proto").unwrap_or("udp").into(),
        auth: if s(&m, "cert").is_some() { if s(&m, "username").is_some() { "both" } else { "cert" } } else { "pass" },
        username: s(&m, "username").map(Into::into),
        has_password: s(&m, "password").is_some(),
        cipher: s(&m, "cipher").map(Into::into).or_else(|| m.get("data-ciphers").and_then(|x| x.as_array()).and_then(|a| a.first()).and_then(|x| x.as_str()).map(Into::into)),
        tls: ["tls-crypt-v2", "tls-crypt", "tls-auth"].into_iter().find(|k| s(&m, k).is_some()),
        added: v.added,
        rt_name: None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    const CA: &str = "-----BEGIN CERTIFICATE-----\nAAA\n-----END CERTIFICATE-----\n";

    #[test]
    fn needs_auth() {
        let e = normalize(&json!({"server":"a","port":1194,"ca":CA})).unwrap_err();
        assert!(e.contains("用户名"));
        let ok = normalize(&json!({"server":"a","port":"443","proto":"tcp-client","ca":CA,"username":"u","password":"p","name":"x"})).unwrap();
        assert_eq!(ok["port"], 443);
        assert_eq!(ok["proto"], "tcp");
        assert_eq!(ok["type"], "openvpn");
        assert!(ok.get("name").is_none());
    }

    #[test]
    fn cert_pairs() {
        assert!(normalize(&json!({"server":"a","ca":CA,"cert":CA})).is_err());
        assert!(normalize(&json!({"server":"a","ca":CA,"cert":CA,"key":"k","tls-auth":"x","tls-crypt":"y"})).is_err());
        let v = normalize(&json!({"server":"a","ca":CA,"cert":CA,"key":"k","username":""})).unwrap();
        assert!(v.get("username").is_none());
    }

    #[test]
    fn names() {
        let mut st = VpnStore::default();
        st.items.push(Vpn { id: "1".into(), name: "公司".into(), enabled: true, proxy: json!({"server":"a"}), added: 0 });
        assert_eq!(st.unique_name("公司", None), "公司 2");
        assert_eq!(st.unique_name("公司", Some("1")), "公司");
        assert_eq!(st.runtime_proxies()[0]["name"], "公司");
    }
}
