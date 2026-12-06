//! 客户端设置 + 生成交给内核的运行配置。

use anyhow::{anyhow, Result};
use serde::{Deserialize, Serialize};
use serde_yaml::{Mapping, Value};
use std::fs;
use std::path::Path;

pub const DEFAULT_BYPASS: &str = "localhost;127.*;10.*;172.16.*;172.17.*;172.18.*;172.19.*;172.20.*;172.21.*;172.22.*;172.23.*;172.24.*;172.25.*;172.26.*;172.27.*;172.28.*;172.29.*;172.30.*;172.31.*;192.168.*;<local>";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub mixed_port: u16,
    pub allow_lan: bool,
    pub ipv6: bool,
    pub log_level: String,
    pub mode: String,
    pub tun: bool,
    pub tun_stack: String,
    pub system_proxy: bool,
    pub proxy_bypass: String,
    pub close_to_tray: bool,
    pub autostart: bool,
    pub silent_start: bool,
    /// 系统代理守卫：被别的软件改掉后自动改回来
    pub proxy_guard: bool,
    pub guard_interval: u32,
    /// PAC 模式：系统代理用 PAC 脚本
    pub pac_mode: bool,
    pub pac_script: String,
    /// 内核交给 nelah-service（系统服务）托管
    pub service_mode: bool,
    /// 全局快捷键：动作 → 组合键（如 "CommandOrControl+Alt+P"）
    pub hotkeys: std::collections::BTreeMap<String, String>,
    pub webdav_url: String,
    pub webdav_user: String,
    pub webdav_pass: String,
    /// 网站测试列表 (名称, 网址)
    pub test_sites: Vec<(String, String)>,
}

pub fn default_sites() -> Vec<(String, String)> {
    [("Google", "https://www.google.com/generate_204"), ("YouTube", "https://www.youtube.com/generate_204"), ("GitHub", "https://github.com"), ("OpenAI", "https://chatgpt.com"), ("Claude", "https://claude.ai"), ("Telegram", "https://web.telegram.org"), ("Netflix", "https://www.netflix.com"), ("哔哩哔哩", "https://www.bilibili.com"), ("百度", "https://www.baidu.com")]
        .into_iter()
        .map(|(a, b)| (a.to_string(), b.to_string()))
        .collect()
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            mixed_port: 7897,
            allow_lan: false,
            ipv6: false,
            log_level: "info".into(),
            mode: "rule".into(),
            tun: false,
            tun_stack: "mixed".into(),
            system_proxy: false,
            proxy_bypass: DEFAULT_BYPASS.into(),
            close_to_tray: true,
            autostart: false,
            silent_start: true,
            proxy_guard: false,
            guard_interval: 30,
            pac_mode: false,
            pac_script: crate::sysproxy::DEFAULT_PAC.into(),
            service_mode: false,
            hotkeys: Default::default(),
            webdav_url: String::new(),
            webdav_user: String::new(),
            webdav_pass: String::new(),
            test_sites: default_sites(),
        }
    }
}

impl Settings {
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }
    pub fn save(&self, path: &Path) -> Result<()> {
        crate::profile::write_atomic(path, serde_json::to_string_pretty(self)?.as_bytes())
    }
    /// 修正越界或不认识的取值
    pub fn sanitize(&mut self) {
        if self.mixed_port < 1024 {
            self.mixed_port = 7897;
        }
        if !["silent", "error", "warning", "info", "debug"].contains(&self.log_level.as_str()) {
            self.log_level = "info".into();
        }
        if !["rule", "global", "direct"].contains(&self.mode.as_str()) {
            self.mode = "rule".into();
        }
        if !["mixed", "gvisor", "system"].contains(&self.tun_stack.as_str()) {
            self.tun_stack = "mixed".into();
        }
        self.guard_interval = self.guard_interval.clamp(5, 600);
        if self.pac_script.trim().is_empty() {
            self.pac_script = crate::sysproxy::DEFAULT_PAC.into();
        }
        self.test_sites.retain(|(n, u)| !n.trim().is_empty() && (u.starts_with("http://") || u.starts_with("https://")));
        if self.proxy_bypass.trim().is_empty() {
            self.proxy_bypass = DEFAULT_BYPASS.into();
        }
    }
}

fn k(s: &str) -> Value {
    Value::String(s.to_string())
}

fn seq(items: &[&str]) -> Value {
    Value::Sequence(items.iter().map(|s| k(s)).collect())
}

/// 没有选配置时用的最小配置：所有流量直连。
pub const EMPTY_PROFILE: &str = "proxies: []\nproxy-groups: []\n";

/// 运行配置，以及 OpenVPN 在内核里实际用的名字（重名时会加序号）
pub struct Built {
    pub yaml: String,
    pub vpn_names: Vec<String>,
    pub vpn_group: Option<String>,
    pub chains: Vec<crate::chain::ChainRt>,
    pub chain_group: Option<String>,
}

/// OpenVPN 和链式代理
#[derive(Default)]
pub struct Extras<'a> {
    pub vpns: &'a [serde_json::Value],
    pub vpn_ids: &'a [String],
    pub chains: &'a [crate::chain::Chain],
}

/// 把配置文件和客户端设置合成内核实际使用的配置。
pub fn build(profile_yaml: Option<&str>, s: &Settings, ctrl_port: u16, secret: &str, ex: &Extras) -> Result<Built> {
    let vpns = ex.vpns;
    let text = profile_yaml.unwrap_or(EMPTY_PROFILE).trim_start_matches('\u{feff}');
    let v: Value = serde_yaml::from_str(text).map_err(|e| anyhow!("配置不是合法的 YAML：{e}"))?;
    let mut root: Mapping = v.as_mapping().cloned().ok_or_else(|| anyhow!("配置内容不是键值格式"))?;

    // 端口统一用 mixed-port，去掉订阅里自带的其他入站端口，避免和别的软件抢端口
    for key in ["port", "socks-port", "redir-port", "tproxy-port", "external-ui", "external-ui-url", "external-ui-name", "external-controller-tls", "external-controller-unix", "external-controller-pipe"] {
        root.remove(k(key));
    }
    root.insert(k("mixed-port"), Value::from(s.mixed_port));
    root.insert(k("allow-lan"), Value::Bool(s.allow_lan));
    if s.allow_lan {
        root.entry(k("bind-address")).or_insert(k("*"));
    }
    root.insert(k("ipv6"), Value::Bool(s.ipv6));
    root.insert(k("log-level"), k(&s.log_level));
    root.insert(k("mode"), k(&s.mode));
    root.insert(k("external-controller"), k(&format!("127.0.0.1:{ctrl_port}")));
    root.insert(k("secret"), k(secret));
    let mut cors = Mapping::new();
    cors.insert(k("allow-origins"), seq(&["*"]));
    cors.insert(k("allow-private-network"), Value::Bool(true));
    root.insert(k("external-controller-cors"), Value::Mapping(cors));
    root.entry(k("unified-delay")).or_insert(Value::Bool(true));
    root.entry(k("tcp-concurrent")).or_insert(Value::Bool(true));

    // 记住手动选择的节点和 fake-ip 映射
    let mut profile = root.get(k("profile")).and_then(|v| v.as_mapping().cloned()).unwrap_or_default();
    profile.insert(k("store-selected"), Value::Bool(true));
    profile.entry(k("store-fake-ip")).or_insert(Value::Bool(true));
    root.insert(k("profile"), Value::Mapping(profile));

    // GEO 数据走 jsDelivr 镜像，国内直连也能下载
    if !root.contains_key(k("geox-url")) {
        let mut g = Mapping::new();
        g.insert(k("geoip"), k("https://testingcf.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/geoip.dat"));
        g.insert(k("geosite"), k("https://testingcf.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/geosite.dat"));
        g.insert(k("mmdb"), k("https://testingcf.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/country.mmdb"));
        g.insert(k("asn"), k("https://testingcf.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/GeoLite2-ASN.mmdb"));
        root.insert(k("geox-url"), Value::Mapping(g));
    }

    // TUN
    let mut tun = root.get(k("tun")).and_then(|v| v.as_mapping().cloned()).unwrap_or_default();
    tun.insert(k("enable"), Value::Bool(s.tun));
    if s.tun {
        tun.insert(k("stack"), k(&s.tun_stack));
        tun.entry(k("auto-route")).or_insert(Value::Bool(true));
        tun.entry(k("auto-detect-interface")).or_insert(Value::Bool(true));
        tun.entry(k("dns-hijack")).or_insert(seq(&["any:53"]));
    }
    root.insert(k("tun"), Value::Mapping(tun));

    // 开 TUN 时必须有可用的 DNS 配置
    if s.tun {
        let mut dns = root.get(k("dns")).and_then(|v| v.as_mapping().cloned()).unwrap_or_default();
        let had = !dns.is_empty();
        dns.insert(k("enable"), Value::Bool(true));
        if !had {
            dns.insert(k("ipv6"), Value::Bool(s.ipv6));
            dns.insert(k("enhanced-mode"), k("fake-ip"));
            dns.insert(k("fake-ip-range"), k("198.18.0.1/16"));
            dns.insert(k("fake-ip-filter"), seq(&["*.lan", "+.local", "+.msftconnecttest.com", "+.msftncsi.com", "localhost.ptlogin2.qq.com"]));
            dns.insert(k("default-nameserver"), seq(&["223.5.5.5", "119.29.29.29"]));
            dns.insert(k("nameserver"), seq(&["https://223.5.5.5/dns-query", "https://doh.pub/dns-query"]));
        }
        root.insert(k("dns"), Value::Mapping(dns));
    }

    // OpenVPN：加进节点列表，单独成一个「OpenVPN」组，并挂到第一个手动选择组里
    let (vpn_names, vpn_group) = if vpns.is_empty() { (vec![], None) } else { let (n, g) = inject_vpns(&mut root, vpns)?; (n, Some(g)) };
    let vmap: Vec<(String, String)> = ex.vpn_ids.iter().cloned().zip(vpn_names.iter().cloned()).collect();
    let (chains, chain_group) = crate::chain::inject(&mut root, ex.chains, &vmap);

    // 保证至少有一条兜底规则；只有 OpenVPN 没有订阅时默认全走 OpenVPN
    let has_rules = root.get(k("rules")).and_then(|v| v.as_sequence()).map(|s| !s.is_empty()).unwrap_or(false);
    if !has_rules {
        let to = if profile_yaml.is_none() { vpn_group.as_deref().unwrap_or("DIRECT") } else { "DIRECT" };
        root.insert(k("rules"), seq(&[&format!("MATCH,{to}")]));
    }

    Ok(Built { yaml: serde_yaml::to_string(&Value::Mapping(root))?, vpn_names, vpn_group, chains, chain_group })
}

/// 主代理组：MATCH 规则指向的手动选择组；没有就用第一个手动选择组。OpenVPN 和链式代理挂在它下面。
pub fn main_select(groups: &[Value], rules: Option<&Value>) -> Option<usize> {
    let is_sel = |g: &Value| g.get("type").and_then(|t| t.as_str()) == Some("select");
    let target = rules.and_then(|r| r.as_sequence()).and_then(|rs| {
        rs.iter().rev().filter_map(|r| r.as_str()).find(|r| r.trim_start().to_ascii_uppercase().starts_with("MATCH,")).map(|r| r.splitn(2, ',').nth(1).unwrap_or("").trim().to_string())
    });
    target
        .and_then(|t| groups.iter().position(|g| is_sel(g) && g.get("name").and_then(|n| n.as_str()) == Some(t.as_str())))
        .or_else(|| groups.iter().position(is_sel))
}

fn names_of(root: &Mapping, key: &str) -> Vec<String> {
    root.get(k(key))
        .and_then(|v| v.as_sequence())
        .map(|a| a.iter().filter_map(|x| x.get("name").and_then(|n| n.as_str()).map(String::from)).collect())
        .unwrap_or_default()
}

/// 把 OpenVPN 出站注入配置，返回 OpenVPN 组名。
fn inject_vpns(root: &mut Mapping, vpns: &[serde_json::Value]) -> Result<(Vec<String>, String)> {
    let mut taken: Vec<String> = names_of(root, "proxies");
    taken.extend(names_of(root, "proxy-groups"));
    taken.extend(["DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL"].map(String::from));
    let free = |want: &str, taken: &Vec<String>| -> String {
        if !taken.iter().any(|t| t == want) {
            return want.to_string();
        }
        (2..).map(|i| format!("{want} ({i})")).find(|n| !taken.iter().any(|t| t == n)).unwrap()
    };
    let mut proxies = root.get(k("proxies")).and_then(|v| v.as_sequence().cloned()).unwrap_or_default();
    let mut names = Vec::new();
    for v in vpns {
        let mut m: Mapping = serde_yaml::to_value(v)?.as_mapping().cloned().ok_or_else(|| anyhow!("OpenVPN 配置格式不对"))?;
        let want = m.get(k("name")).and_then(|n| n.as_str()).unwrap_or("OpenVPN").to_string();
        let name = free(&want, &taken);
        taken.push(name.clone());
        m.insert(k("name"), k(&name));
        proxies.push(Value::Mapping(m));
        names.push(name);
    }
    root.insert(k("proxies"), Value::Sequence(proxies));
    let group = free("OpenVPN", &taken);
    let mut g = Mapping::new();
    g.insert(k("name"), k(&group));
    g.insert(k("type"), k("select"));
    g.insert(k("proxies"), Value::Sequence(names.iter().map(|n| k(n)).chain([k("DIRECT")]).collect()));
    let mut groups = root.get(k("proxy-groups")).and_then(|v| v.as_sequence().cloned()).unwrap_or_default();
    if let Some(first) = main_select(&groups, root.get(k("rules"))).map(|i| &mut groups[i]) {
        if let Some(list) = first.get_mut("proxies").and_then(|l| l.as_sequence_mut()) {
            list.push(k(&group));
        } else if let Some(m) = first.as_mapping_mut() {
            m.insert(k("proxies"), Value::Sequence(vec![k(&group)]));
        }
    }
    groups.push(Value::Mapping(g));
    root.insert(k("proxy-groups"), Value::Sequence(groups));
    Ok((names, group))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn overrides() {
        let src = "port: 7890\nsocks-port: 7891\nexternal-controller: 0.0.0.0:9090\nsecret: old\nmode: global\nproxies:\n  - {name: a, type: ss, server: 1.1.1.1, port: 1, cipher: aes-128-gcm, password: x}\nrules:\n  - MATCH,a\n";
        let mut s = Settings::default();
        s.tun = true;
        let out = build(Some(src), &s, 45678, "abc", &Extras::default()).unwrap().yaml;
        let v: Value = serde_yaml::from_str(&out).unwrap();
        assert!(v.get("port").is_none());
        assert!(v.get("socks-port").is_none());
        assert_eq!(v["mixed-port"].as_u64(), Some(7897));
        assert_eq!(v["external-controller"].as_str(), Some("127.0.0.1:45678"));
        assert_eq!(v["secret"].as_str(), Some("abc"));
        assert_eq!(v["mode"].as_str(), Some("rule"));
        assert_eq!(v["tun"]["enable"].as_bool(), Some(true));
        assert_eq!(v["dns"]["enhanced-mode"].as_str(), Some("fake-ip"));
        assert_eq!(v["rules"][0].as_str(), Some("MATCH,a"));
        assert_eq!(v["profile"]["store-selected"].as_bool(), Some(true));
    }

    #[test]
    fn empty_profile() {
        let out = build(None, &Settings::default(), 1, "s", &Extras::default()).unwrap().yaml;
        let v: Value = serde_yaml::from_str(&out).unwrap();
        assert_eq!(v["rules"][0].as_str(), Some("MATCH,DIRECT"));
        assert_eq!(v["tun"]["enable"].as_bool(), Some(false));
    }

    #[test]
    fn keeps_existing_dns() {
        let src = "proxies: []\ndns:\n  enable: false\n  enhanced-mode: redir-host\n  nameserver: [1.1.1.1]\n";
        let mut s = Settings::default();
        s.tun = true;
        let v: Value = serde_yaml::from_str(&build(Some(src), &s, 1, "s", &Extras::default()).unwrap().yaml).unwrap();
        assert_eq!(v["dns"]["enable"].as_bool(), Some(true));
        assert_eq!(v["dns"]["enhanced-mode"].as_str(), Some("redir-host"));
    }
    #[test]
    fn vpn_injection() {
        let src = "proxies:\n  - {name: 公司, type: ss, server: 1.1.1.1, port: 1, cipher: aes-128-gcm, password: x}\nproxy-groups:\n  - {name: 自动, type: url-test, proxies: [公司]}\n  - {name: 节点选择, type: select, proxies: [自动]}\n  - {name: OpenVPN, type: select, proxies: [DIRECT]}\nrules:\n  - MATCH,节点选择\n";
        let vpns = vec![serde_json::json!({"name":"公司","type":"openvpn","server":"v","port":1194,"ca":"c"}), serde_json::json!({"name":"家里","type":"openvpn","server":"w","port":1194,"ca":"c"})];
        let v: Value = serde_yaml::from_str(&build(Some(src), &Settings::default(), 1, "s", &Extras { vpns: &vpns, ..Default::default() }).unwrap().yaml).unwrap();
        let px = v["proxies"].as_sequence().unwrap();
        assert_eq!(px.len(), 3);
        assert_eq!(px[1]["name"].as_str(), Some("公司 (2)"));
        assert_eq!(px[1]["type"].as_str(), Some("openvpn"));
        let gs = v["proxy-groups"].as_sequence().unwrap();
        let g = gs.last().unwrap();
        assert_eq!(g["name"].as_str(), Some("OpenVPN (2)"));
        assert_eq!(g["proxies"][0].as_str(), Some("公司 (2)"));
        assert_eq!(gs[1]["proxies"][1].as_str(), Some("OpenVPN (2)"));
        assert_eq!(v["rules"][0].as_str(), Some("MATCH,节点选择"));
        // 没有订阅时全走 OpenVPN
        let v: Value = serde_yaml::from_str(&build(None, &Settings::default(), 1, "s", &Extras { vpns: &vpns[1..], ..Default::default() }).unwrap().yaml).unwrap();
        assert_eq!(v["rules"][0].as_str(), Some("MATCH,OpenVPN"));
    }
    #[test]
    fn main_group_follows_match() {
        let gs: Vec<Value> = serde_yaml::from_str("- {name: 我的组, type: select, proxies: [A]}\n- {name: 自动, type: url-test, proxies: [A]}\n- {name: 节点选择, type: select, proxies: [A]}\n").unwrap();
        let rules: Value = serde_yaml::from_str("- DOMAIN,a,DIRECT\n- MATCH,节点选择\n").unwrap();
        assert_eq!(main_select(&gs, Some(&rules)), Some(2));
        let rules: Value = serde_yaml::from_str("- MATCH,DIRECT\n").unwrap();
        assert_eq!(main_select(&gs, Some(&rules)), Some(0));
        assert_eq!(main_select(&gs, None), Some(0));
    }
}
