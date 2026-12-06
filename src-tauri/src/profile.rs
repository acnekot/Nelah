//! 配置文件（订阅）管理：下载、校验、保存、读取流量信息。

use anyhow::{anyhow, bail, Context, Result};
use base64::Engine;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

pub const UA: &str = "clash.meta/v1.19.34 mihomo NekoBoard";

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
pub struct Usage {
    pub upload: u64,
    pub download: u64,
    pub total: u64,
    /// Unix 秒；0 表示长期有效
    pub expire: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Profile {
    pub id: String,
    pub name: String,
    /// "remote" 或 "local"
    pub kind: String,
    #[serde(default)]
    pub url: Option<String>,
    /// 最后一次成功更新的 Unix 秒
    #[serde(default)]
    pub updated: u64,
    /// 自动更新间隔（小时），0 表示不自动更新
    #[serde(default = "default_interval")]
    pub interval_hours: u32,
    #[serde(default)]
    pub usage: Option<Usage>,
    #[serde(default)]
    pub last_error: Option<String>,
}

fn default_interval() -> u32 {
    12
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ProfileStore {
    #[serde(default)]
    pub current: Option<String>,
    #[serde(default)]
    pub items: Vec<Profile>,
}

pub fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

pub fn new_id() -> String {
    format!("{:08x}", rand::random::<u32>())
}

impl ProfileStore {
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path)
            .ok()
            .and_then(|t| serde_json::from_str(&t).ok())
            .unwrap_or_default()
    }

    pub fn save(&self, path: &Path) -> Result<()> {
        write_atomic(path, serde_json::to_string_pretty(self)?.as_bytes())
    }

    pub fn get(&self, id: &str) -> Option<&Profile> {
        self.items.iter().find(|p| p.id == id)
    }

    pub fn get_mut(&mut self, id: &str) -> Option<&mut Profile> {
        self.items.iter_mut().find(|p| p.id == id)
    }
}

pub fn profile_path(dir: &Path, id: &str) -> PathBuf {
    dir.join(format!("{id}.yaml"))
}

/// 先写临时文件再改名，避免写到一半断电留下坏文件。
pub fn write_atomic(path: &Path, data: &[u8]) -> Result<()> {
    if let Some(p) = path.parent() {
        fs::create_dir_all(p)?;
    }
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, data)?;
    fs::rename(&tmp, path)?;
    Ok(())
}

/// 解析 `subscription-userinfo: upload=1; download=2; total=3; expire=4`
pub fn parse_userinfo(v: &str) -> Option<Usage> {
    let mut u = Usage::default();
    let mut seen = false;
    for part in v.split(';') {
        let mut kv = part.trim().splitn(2, '=');
        let (k, val) = match (kv.next(), kv.next()) {
            (Some(k), Some(v)) => (k.trim().to_ascii_lowercase(), v.trim()),
            _ => continue,
        };
        // 有的机场会返回小数或科学计数法
        let n = val.parse::<f64>().ok().map(|f| f.max(0.0) as u64).unwrap_or(0);
        match k.as_str() {
            "upload" => u.upload = n,
            "download" => u.download = n,
            "total" => u.total = n,
            "expire" => u.expire = n,
            _ => continue,
        }
        seen = true;
    }
    seen.then_some(u)
}

/// 从 Content-Disposition 里取文件名，作为默认的配置名。
pub fn parse_filename(cd: &str) -> Option<String> {
    let lower = cd.to_ascii_lowercase();
    if let Some(i) = lower.find("filename*=") {
        let rest = &cd[i + 10..];
        let rest = rest.split(';').next()?.trim().trim_matches('"');
        let enc = rest.rsplit("''").next()?;
        return percent_decode(enc).map(strip_ext);
    }
    if let Some(i) = lower.find("filename=") {
        let rest = &cd[i + 9..];
        let name = rest.split(';').next()?.trim().trim_matches('"').to_string();
        if !name.is_empty() {
            return Some(strip_ext(name));
        }
    }
    None
}

fn strip_ext(s: String) -> String {
    for ext in [".yaml", ".yml", ".txt"] {
        if s.to_ascii_lowercase().ends_with(ext) {
            return s[..s.len() - ext.len()].to_string();
        }
    }
    s
}

fn percent_decode(s: &str) -> Option<String> {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() {
            let h = std::str::from_utf8(&b[i + 1..i + 3]).ok()?;
            out.push(u8::from_str_radix(h, 16).ok()?);
            i += 3;
        } else {
            out.push(b[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok()
}

/// 校验内容是不是能用的 mihomo / Clash 配置，返回中文错误。
pub fn validate(text: &str) -> Result<()> {
    let t = text.trim_start_matches('\u{feff}').trim();
    if t.is_empty() {
        bail!("订阅返回了空内容");
    }
    if t.starts_with('<') {
        bail!("订阅返回的是网页而不是配置，链接可能失效或需要登录");
    }
    let v: serde_yaml::Value = match serde_yaml::from_str(t) {
        Ok(v) => v,
        Err(e) => {
            if looks_like_base64_links(t) {
                bail!("这个链接返回的是 V2Ray / Base64 节点列表，需要 Clash 格式的订阅（很多机场在链接后加 &flag=clash 即可）");
            }
            return Err(anyhow!("配置不是合法的 YAML：{e}"));
        }
    };
    let m = match v.as_mapping() {
        Some(m) => m,
        None => {
            if looks_like_base64_links(t) {
                bail!("这个链接返回的是 V2Ray / Base64 节点列表，需要 Clash 格式的订阅（很多机场在链接后加 &flag=clash 即可）");
            }
            bail!("配置内容不是键值格式");
        }
    };
    let has = |k: &str| m.get(serde_yaml::Value::from(k)).map(|v| !v.is_null()).unwrap_or(false);
    if !has("proxies") && !has("proxy-providers") {
        bail!("配置里没有 proxies 或 proxy-providers，不是可用的代理配置");
    }
    Ok(())
}

fn looks_like_base64_links(t: &str) -> bool {
    if t.contains("://") && (t.starts_with("ss://") || t.starts_with("vmess://") || t.starts_with("trojan://") || t.starts_with("vless://")) {
        return true;
    }
    let compact: String = t.chars().filter(|c| !c.is_whitespace()).collect();
    if compact.len() < 16 || compact.len() > 8_000_000 {
        return false;
    }
    let eng = base64::engine::general_purpose::STANDARD;
    let padded = {
        let mut s = compact.replace('-', "+").replace('_', "/");
        while s.len() % 4 != 0 {
            s.push('=');
        }
        s
    };
    match eng.decode(padded) {
        Ok(bytes) => String::from_utf8_lossy(&bytes).contains("://"),
        Err(_) => false,
    }
}

pub struct Fetched {
    pub text: String,
    pub usage: Option<Usage>,
    pub interval_hours: Option<u32>,
    pub filename: Option<String>,
}

/// 下载订阅。`via` 为 Some(port) 时经本机 mixed 端口代理下载。
pub async fn fetch(url: &str, via: Option<u16>) -> Result<Fetched> {
    let mut b = reqwest::Client::builder()
        .user_agent(UA)
        .timeout(Duration::from_secs(30))
        .connect_timeout(Duration::from_secs(10));
    b = match via {
        Some(port) => b.proxy(reqwest::Proxy::all(format!("http://127.0.0.1:{port}"))?),
        None => b.no_proxy(),
    };
    let client = b.build()?;
    let resp = client.get(url).send().await.context("连接订阅服务器失败")?;
    let status = resp.status();
    if !status.is_success() {
        bail!("订阅服务器返回 {}", status.as_u16());
    }
    let h = resp.headers();
    let hv = |k: &str| h.get(k).and_then(|v| v.to_str().ok()).map(|s| s.to_string());
    let usage = hv("subscription-userinfo").and_then(|v| parse_userinfo(&v));
    let interval_hours = hv("profile-update-interval").and_then(|v| v.trim().parse::<f64>().ok()).map(|f| f.max(1.0) as u32);
    let filename = hv("content-disposition").and_then(|v| parse_filename(&v));
    let text = resp.text().await.context("读取订阅内容失败")?;
    validate(&text)?;
    Ok(Fetched { text, usage, interval_hours, filename })
}

pub fn host_of(url: &str) -> String {
    url.split("://").nth(1).unwrap_or(url).split(['/', '?', '#']).next().unwrap_or("").to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn userinfo() {
        let u = parse_userinfo("upload=2254857830; download=48318382080; total=50037581824; expire=1767196800").unwrap();
        assert_eq!(u.upload, 2254857830);
        assert_eq!(u.total, 50037581824);
        assert_eq!(u.expire, 1767196800);
        assert!(parse_userinfo("nothing").is_none());
        let f = parse_userinfo("upload=1.5e3;download=0;total=10").unwrap();
        assert_eq!(f.upload, 1500);
    }

    #[test]
    fn filename() {
        assert_eq!(parse_filename("attachment; filename*=UTF-8''%E6%B5%8B%E8%AF%95%E6%9C%BA%E5%9C%BA.yaml").as_deref(), Some("测试机场"));
        assert_eq!(parse_filename("attachment; filename=\"Gomami.yaml\"").as_deref(), Some("Gomami"));
    }

    #[test]
    fn validation() {
        assert!(validate("proxies:\n  - {name: a, type: ss, server: 1.1.1.1, port: 1, cipher: aes-128-gcm, password: x}\n").is_ok());
        assert!(validate("proxy-providers:\n  a: {type: http, url: 'https://x'}\n").is_ok());
        assert!(validate("<html></html>").is_err());
        let b64 = base64::engine::general_purpose::STANDARD.encode("ss://YWVzLTEyOC1nY206eA@1.1.1.1:1#a\nvmess://abc");
        let e = validate(&b64).unwrap_err().to_string();
        assert!(e.contains("Base64"), "{e}");
        assert!(validate("mode: rule\n").is_err());
    }

    #[test]
    fn host() {
        assert_eq!(host_of("https://sub.example.com/api?token=1"), "sub.example.com");
    }
}
