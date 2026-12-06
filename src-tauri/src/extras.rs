//! WebDAV 备份、网站测试、IP 信息、全局快捷键。

use serde::{Deserialize, Serialize};
use serde_json::Value as Json;
use std::path::Path;
use std::time::{Duration, Instant};

/* ---------------- WebDAV 备份 ---------------- */

/// 备份内容：设置 + 订阅 + 覆写 + 链式代理 + OpenVPN，打成一个 JSON 文件
#[derive(Serialize, Deserialize)]
pub struct Backup {
    pub app: String,
    pub version: String,
    pub created: u64,
    pub files: std::collections::BTreeMap<String, String>,
}

const BACKUP_FILES: [&str; 5] = ["settings.json", "profiles.json", "overrides.json", "chains.json", "openvpn.json"];

pub fn make_backup(root: &Path, version: &str) -> Backup {
    let mut files = std::collections::BTreeMap::new();
    for f in BACKUP_FILES {
        if let Ok(t) = std::fs::read_to_string(root.join(f)) {
            files.insert(f.to_string(), t);
        }
    }
    if let Ok(rd) = std::fs::read_dir(root.join("profiles")) {
        for e in rd.flatten() {
            let name = e.file_name().to_string_lossy().to_string();
            if name.ends_with(".yaml") {
                if let Ok(t) = std::fs::read_to_string(e.path()) {
                    files.insert(format!("profiles/{name}"), t);
                }
            }
        }
    }
    Backup { app: "Nelah".into(), version: version.into(), created: crate::profile::now(), files }
}

/// 恢复：只写白名单里的文件。WebDAV 账号保留本机的，免得恢复后连不上。
pub fn restore_backup(root: &Path, b: &Backup) -> Result<usize, String> {
    if b.app != "Nelah" {
        return Err("这不是 Nelah 的备份文件".into());
    }
    let mut n = 0;
    for (name, text) in &b.files {
        let ok = BACKUP_FILES.contains(&name.as_str()) || (name.starts_with("profiles/") && name.ends_with(".yaml") && !name[9..].contains(['/', '\\']) && !name.contains(".."));
        if !ok {
            continue;
        }
        let mut text = text.clone();
        if name == "settings.json" {
            if let (Ok(mut incoming), Ok(local)) = (serde_json::from_str::<Json>(&text), std::fs::read_to_string(root.join(name)).and_then(|t| serde_json::from_str::<Json>(&t).map_err(std::io::Error::other))) {
                for k in ["webdav_url", "webdav_user", "webdav_pass"] {
                    if let Some(v) = local.get(k) {
                        incoming[k] = v.clone();
                    }
                }
                text = serde_json::to_string_pretty(&incoming).unwrap_or(text);
            }
        }
        let p = root.join(name);
        if let Some(d) = p.parent() {
            let _ = std::fs::create_dir_all(d);
        }
        crate::profile::write_atomic(&p, text.as_bytes()).map_err(|e| e.to_string())?;
        n += 1;
    }
    Ok(n)
}

#[derive(Clone)]
pub struct Dav {
    pub url: String,
    pub user: String,
    pub pass: String,
}

#[derive(Serialize, Debug, PartialEq)]
pub struct DavFile {
    pub name: String,
    pub size: u64,
    pub modified: String,
}

impl Dav {
    fn base(&self) -> String {
        format!("{}/nelah/", self.url.trim_end_matches('/'))
    }
    fn client() -> reqwest::Client {
        reqwest::Client::builder().timeout(Duration::from_secs(30)).no_proxy().build().unwrap()
    }
    fn req(&self, m: &str, url: &str) -> reqwest::RequestBuilder {
        let c = Self::client().request(reqwest::Method::from_bytes(m.as_bytes()).unwrap(), url);
        if self.user.is_empty() {
            c
        } else {
            c.basic_auth(&self.user, Some(&self.pass))
        }
    }
    fn check(r: reqwest::Response, what: &str) -> Result<reqwest::Response, String> {
        let c = r.status().as_u16();
        match c {
            200..=299 => Ok(r),
            401 | 403 => Err("WebDAV 账号或密码不对".into()),
            404 => Err(format!("{what}：地址不存在，检查 WebDAV 地址")),
            _ => Err(format!("{what}：服务器返回 {c}")),
        }
    }
    pub async fn upload(&self, name: &str, body: String) -> Result<(), String> {
        if !(self.url.starts_with("http://") || self.url.starts_with("https://")) {
            return Err("先在设置里填 WebDAV 地址".into());
        }
        // 目录已存在时 MKCOL 会返回 405，不算错
        let _ = self.req("MKCOL", &self.base()).send().await;
        let r = self.req("PUT", &format!("{}{}", self.base(), name)).header("Content-Type", "application/json").body(body).send().await.map_err(|e| format!("连不上 WebDAV：{e}"))?;
        Self::check(r, "上传失败").map(|_| ())
    }
    pub async fn list(&self) -> Result<Vec<DavFile>, String> {
        let body = r#"<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"#;
        let r = self.req("PROPFIND", &self.base()).header("Depth", "1").header("Content-Type", "application/xml").body(body).send().await.map_err(|e| format!("连不上 WebDAV：{e}"))?;
        if r.status().as_u16() == 404 {
            return Ok(vec![]);
        }
        let t = Self::check(r, "读取备份列表失败")?.text().await.map_err(|e| e.to_string())?;
        Ok(parse_propfind(&t))
    }
    pub async fn download(&self, name: &str) -> Result<String, String> {
        let r = self.req("GET", &format!("{}{}", self.base(), name)).send().await.map_err(|e| format!("连不上 WebDAV：{e}"))?;
        Self::check(r, "下载失败")?.text().await.map_err(|e| e.to_string())
    }
    pub async fn delete(&self, name: &str) -> Result<(), String> {
        let r = self.req("DELETE", &format!("{}{}", self.base(), name)).send().await.map_err(|e| format!("连不上 WebDAV：{e}"))?;
        Self::check(r, "删除失败").map(|_| ())
    }
}

/// 从 PROPFIND 回应里取出 nelah-*.json 文件（不依赖 XML 库，按标签名找，忽略命名空间前缀）
pub fn parse_propfind(xml: &str) -> Vec<DavFile> {
    let tag = |block: &str, name: &str| -> Option<String> {
        let lower = block.to_ascii_lowercase();
        let i = lower.find(&format!(":{name}>")).or_else(|| lower.find(&format!("<{name}>")))?;
        let start = block[i..].find('>')? + i + 1;
        let end = block[start..].find('<')? + start;
        Some(block[start..end].trim().to_string())
    };
    let lower = xml.to_ascii_lowercase();
    let mut out = vec![];
    let mut pos = 0;
    while let Some(i) = lower[pos..].find(":response>").or_else(|| lower[pos..].find("<response>")) {
        let s = pos + i;
        let e = lower[s + 10..].find(":response>").or_else(|| lower[s + 10..].find("</response>")).map(|x| x + s + 10).unwrap_or(xml.len());
        let block = &xml[s..e];
        if let Some(href) = tag(block, "href") {
            let name = href.trim_end_matches('/').rsplit('/').next().unwrap_or("").to_string();
            let name = percent_decode(&name);
            if name.starts_with("nelah-") && name.ends_with(".json") {
                out.push(DavFile { name, size: tag(block, "getcontentlength").and_then(|x| x.parse().ok()).unwrap_or(0), modified: tag(block, "getlastmodified").unwrap_or_default() });
            }
        }
        pos = e.max(s + 10);
    }
    out.sort_by(|a, b| b.name.cmp(&a.name));
    out
}

fn percent_decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() {
            if let Ok(v) = u8::from_str_radix(&s[i + 1..i + 3], 16) {
                out.push(v);
                i += 3;
                continue;
            }
        }
        out.push(b[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into()
}

/* ---------------- 网站测试 / IP 信息 ---------------- */

#[derive(Serialize)]
pub struct SiteResult {
    pub ok: bool,
    pub ms: u64,
    pub status: u16,
    pub error: Option<String>,
}

fn via_proxy(port: u16, timeout: u64) -> reqwest::Client {
    let p = reqwest::Proxy::all(format!("http://127.0.0.1:{port}")).unwrap();
    reqwest::Client::builder().proxy(p).timeout(Duration::from_secs(timeout)).danger_accept_invalid_certs(false).redirect(reqwest::redirect::Policy::none()).user_agent("Mozilla/5.0 Nelah").build().unwrap()
}

/// 经本机代理访问网站，按规则分流，量的是从发请求到收到响应头的时间
pub async fn site_test(port: u16, url: &str) -> SiteResult {
    let t = Instant::now();
    // 用 GET：有的网站不接受 HEAD；拿到响应头就算完，不读正文
    match via_proxy(port, 8).get(url).send().await {
        Ok(r) => SiteResult { ok: r.status().as_u16() < 500, ms: t.elapsed().as_millis() as u64, status: r.status().as_u16(), error: None },
        Err(e) => SiteResult { ok: false, ms: t.elapsed().as_millis() as u64, status: 0, error: Some(if e.is_timeout() { "超时".into() } else if e.is_connect() { "连不上".into() } else { "失败".into() }) },
    }
}

/// 出口 IP 信息：依次试几个服务，返回统一格式
pub async fn ip_info(port: u16, urls: &[&str]) -> Result<Json, String> {
    let c = via_proxy(port, 8);
    let mut last = String::new();
    for u in urls {
        match c.get(*u).send().await {
            Ok(r) if r.status().is_success() => {
                let Ok(j) = r.json::<Json>().await else { continue };
                let g = |ks: &[&str]| ks.iter().find_map(|k| j.pointer(k).and_then(|v| v.as_str().map(String::from).or_else(|| v.as_i64().map(|n| n.to_string())))).unwrap_or_default();
                let ip = g(&["/ip", "/query"]);
                if ip.is_empty() {
                    continue;
                }
                return Ok(serde_json::json!({
                    "ip": ip,
                    "country": g(&["/country", "/country_name"]),
                    "country_code": g(&["/country_code", "/countryCode"]),
                    "region": g(&["/region", "/regionName"]),
                    "city": g(&["/city"]),
                    "isp": g(&["/connection/isp", "/isp", "/org", "/organization"]),
                    "asn": g(&["/connection/asn", "/asn", "/as"]),
                    "timezone": g(&["/timezone/id", "/timezone"]),
                    "source": u,
                }));
            }
            Ok(r) => last = format!("{} 返回 {}", u, r.status()),
            Err(e) => last = format!("{u}：{}", if e.is_timeout() { "超时".to_string() } else { e.to_string() }),
        }
    }
    Err(format!("查不到出口 IP（{last}）"))
}

pub const IP_APIS: [&str; 3] = ["https://ipwho.is/", "https://api.ip.sb/geoip", "https://ipinfo.io/json"];

/* ---------------- 全局快捷键 ---------------- */

pub const HOTKEY_ACTIONS: [(&str, &str); 7] = [
    ("show", "打开 / 隐藏主窗口"),
    ("sysproxy", "开关系统代理"),
    ("tun", "开关 TUN"),
    ("mode_rule", "切到规则模式"),
    ("mode_global", "切到全局模式"),
    ("mode_direct", "切到直连模式"),
    ("mode_cycle", "在三种模式间切换"),
];

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn propfind_parse() {
        let x = r#"<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav/nelah/</D:href><D:propstat><D:prop/></D:propstat></D:response><D:response><D:href>/dav/nelah/nelah-20261207-0100.json</D:href><D:propstat><D:prop><D:getcontentlength>1234</D:getcontentlength><D:getlastmodified>Mon, 07 Dec 2026 01:00:00 GMT</D:getlastmodified></D:prop></D:propstat></D:response><D:response><D:href>/dav/nelah/nelah-20261208-0100.json</D:href><D:propstat><D:prop><D:getcontentlength>9</D:getcontentlength></D:prop></D:propstat></D:response><D:response><D:href>/dav/nelah/other.txt</D:href></D:response></D:multistatus>"#;
        let v = parse_propfind(x);
        assert_eq!(v.len(), 2);
        assert_eq!(v[0].name, "nelah-20261208-0100.json");
        assert_eq!(v[1].size, 1234);
    }
    #[test]
    fn restore_whitelist() {
        let d = std::env::temp_dir().join(format!("nelah-rt-{}", rand::random::<u32>()));
        std::fs::create_dir_all(&d).unwrap();
        std::fs::write(d.join("settings.json"), r#"{"webdav_url":"https://mine","mixed_port":1}"#).unwrap();
        let mut files = std::collections::BTreeMap::new();
        files.insert("settings.json".into(), r#"{"webdav_url":"https://other","mixed_port":7897}"#.into());
        files.insert("profiles/a.yaml".into(), "proxies: []".into());
        files.insert("../evil.txt".into(), "x".into());
        files.insert("profiles/../../evil.yaml".into(), "x".into());
        let n = restore_backup(&d, &Backup { app: "Nelah".into(), version: "1".into(), created: 0, files }).unwrap();
        assert_eq!(n, 2);
        let s: Json = serde_json::from_str(&std::fs::read_to_string(d.join("settings.json")).unwrap()).unwrap();
        assert_eq!(s["webdav_url"], "https://mine");
        assert_eq!(s["mixed_port"], 7897);
        assert!(!d.parent().unwrap().join("evil.txt").exists());
    }
}
