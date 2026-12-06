//! 链式代理：本机 → 第 1 跳 → 第 2 跳 → … → 出口 → 目标网站。
//!
//! 用 mihomo 的 `dialer-proxy` 实现：从第 2 跳开始，每一跳复制一份节点并让它经由上一跳拨号。
//! 第 1 跳可以是节点、代理组或 OpenVPN；后面的跳必须是具体节点（订阅里的节点或 OpenVPN），
//! 因为要复制它的配置。生成的链以「链名」作为一个节点放进「链式代理」组。

use serde::{Deserialize, Serialize};
use serde_yaml::{Mapping, Value};
use std::fs;
use std::path::Path;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Hop {
    /// "proxy"（订阅里的节点）、"group"（代理组，只能当第 1 跳）、"vpn"（OpenVPN，按 id）
    pub kind: String,
    /// 节点或组名；vpn 时是 OpenVPN 的 id
    pub r#ref: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Chain {
    pub id: String,
    pub name: String,
    pub enabled: bool,
    pub hops: Vec<Hop>,
}

#[derive(Serialize, Deserialize, Default, Clone)]
pub struct ChainStore {
    pub items: Vec<Chain>,
}

impl ChainStore {
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }
    pub fn save(&self, path: &Path) -> anyhow::Result<()> {
        crate::profile::write_atomic(path, serde_json::to_string_pretty(self)?.as_bytes())
    }
}

/// 生成后在内核里的样子，给界面和拓扑用
#[derive(Serialize, Clone, Debug, Default)]
pub struct ChainRt {
    pub id: String,
    /// 内核里的节点名（= 出口）
    pub name: String,
    /// 每一跳在内核里的名字，按流量顺序
    pub hops: Vec<String>,
    /// 每一跳显示用的原始名字
    pub labels: Vec<String>,
    pub error: Option<String>,
}

fn k(s: &str) -> Value {
    Value::String(s.into())
}

fn names(root: &Mapping, key: &str) -> Vec<String> {
    root.get(k(key)).and_then(|v| v.as_sequence()).map(|a| a.iter().filter_map(|x| x.get("name").and_then(|n| n.as_str()).map(String::from)).collect()).unwrap_or_default()
}

fn free(want: &str, taken: &[String]) -> String {
    if !taken.iter().any(|t| t == want) {
        return want.into();
    }
    (2..).map(|i| format!("{want} ({i})")).find(|n| !taken.iter().any(|t| t == n)).unwrap()
}

/// 把启用的链写进配置。`vpn_names` 是 OpenVPN id → 内核里的名字。返回每条链的结果和链式代理组名。
pub fn inject(root: &mut Mapping, chains: &[Chain], vpn_names: &[(String, String)]) -> (Vec<ChainRt>, Option<String>) {
    let mut out = vec![];
    let enabled: Vec<&Chain> = chains.iter().filter(|c| c.enabled).collect();
    if enabled.is_empty() {
        return (out, None);
    }
    let mut proxies = root.get(k("proxies")).and_then(|v| v.as_sequence().cloned()).unwrap_or_default();
    let groups = names(root, "proxy-groups");
    let mut taken = names(root, "proxies");
    taken.extend(groups.iter().cloned());
    taken.extend(["DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL"].map(String::from));
    let find = |proxies: &Vec<Value>, n: &str| proxies.iter().find(|p| p.get("name").and_then(|x| x.as_str()) == Some(n)).cloned();
    let mut made = vec![];
    for c in enabled {
        let mut rt = ChainRt { id: c.id.clone(), ..Default::default() };
        // 先把每一跳解析成内核里的名字
        let resolved: Result<Vec<(String, String)>, String> = c
            .hops
            .iter()
            .enumerate()
            .map(|(i, h)| match h.kind.as_str() {
                "vpn" => vpn_names.iter().find(|(id, _)| id == &h.r#ref).map(|(_, n)| (n.clone(), n.clone())).ok_or_else(|| format!("第 {} 跳的 OpenVPN 没有启用或已删除", i + 1)),
                "group" if i == 0 => groups.iter().find(|g| *g == &h.r#ref).map(|g| (g.clone(), g.clone())).ok_or_else(|| format!("第 1 跳的代理组「{}」不在当前配置里", h.r#ref)),
                "group" => Err(format!("第 {} 跳是代理组，只有第 1 跳可以用代理组", i + 1)),
                _ => find(&proxies, &h.r#ref).map(|_| (h.r#ref.clone(), h.r#ref.clone())).ok_or_else(|| format!("第 {} 跳的节点「{}」不在当前配置里（订阅更新后改名了？）", i + 1, h.r#ref)),
            })
            .collect();
        let resolved = match resolved {
            Ok(r) if r.len() >= 2 => Ok(r),
            Ok(_) => Err("链式代理至少要两跳".to_string()),
            Err(e) => Err(e),
        };
        let resolved = match resolved {
            Ok(r) => r,
            Err(e) => {
                rt.name = c.name.clone();
                rt.error = Some(e);
                out.push(rt);
                continue;
            }
        };
        let mut prev = resolved[0].0.clone();
        rt.hops.push(prev.clone());
        rt.labels.push(resolved[0].1.clone());
        let last = resolved.len() - 1;
        let mut ok = true;
        for (i, (rn, label)) in resolved.iter().enumerate().skip(1) {
            let Some(mut p) = find(&proxies, rn).and_then(|v| v.as_mapping().cloned()) else {
                ok = false;
                rt.error = Some(format!("找不到节点「{rn}」"));
                break;
            };
            let name = if i == last { free(&c.name, &taken) } else { free(&format!("{} · {}", c.name, label), &taken) };
            taken.push(name.clone());
            p.insert(k("name"), k(&name));
            p.insert(k("dialer-proxy"), k(&prev));
            proxies.push(Value::Mapping(p));
            rt.hops.push(name.clone());
            rt.labels.push(label.clone());
            prev = name;
        }
        rt.name = prev.clone();
        if ok {
            made.push(prev);
        }
        out.push(rt);
    }
    root.insert(k("proxies"), Value::Sequence(proxies));
    if made.is_empty() {
        return (out, None);
    }
    let group = free("链式代理", &taken);
    let mut g = Mapping::new();
    g.insert(k("name"), k(&group));
    g.insert(k("type"), k("select"));
    g.insert(k("proxies"), Value::Sequence(made.iter().map(|n| k(n)).collect()));
    let mut gs = root.get(k("proxy-groups")).and_then(|v| v.as_sequence().cloned()).unwrap_or_default();
    if let Some(first) = crate::runtime::main_select(&gs, root.get(k("rules"))).map(|i| &mut gs[i]) {
        if let Some(list) = first.get_mut("proxies").and_then(|l| l.as_sequence_mut()) {
            list.push(k(&group));
        }
    }
    gs.push(Value::Mapping(g));
    root.insert(k("proxy-groups"), Value::Sequence(gs));
    (out, Some(group))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn hop(kind: &str, r: &str) -> Hop {
        Hop { kind: kind.into(), r#ref: r.into() }
    }
    #[test]
    fn builds_dialer_chain() {
        let src = "proxies:\n  - {name: A, type: socks5, server: a, port: 1}\n  - {name: B, type: socks5, server: b, port: 2}\n  - {name: 公司VPN, type: openvpn, server: v, port: 1194}\nproxy-groups:\n  - {name: 节点选择, type: select, proxies: [A, B]}\nrules:\n  - MATCH,节点选择\n";
        let mut root: Mapping = serde_yaml::from_str(src).unwrap();
        let chains = vec![
            Chain { id: "c1".into(), name: "VPN 中转".into(), enabled: true, hops: vec![hop("vpn", "v1"), hop("proxy", "A"), hop("proxy", "B")] },
            Chain { id: "c2".into(), name: "坏链".into(), enabled: true, hops: vec![hop("proxy", "A"), hop("group", "节点选择")] },
        ];
        let (rt, g) = inject(&mut root, &chains, &[("v1".into(), "公司VPN".into())]);
        assert_eq!(g.as_deref(), Some("链式代理"));
        assert_eq!(rt[0].hops, ["公司VPN", "VPN 中转 · A", "VPN 中转"]);
        assert!(rt[0].error.is_none());
        assert!(rt[1].error.as_deref().unwrap().contains("只有第 1 跳"));
        let px = root["proxies"].as_sequence().unwrap();
        let a2 = px.iter().find(|p| p["name"].as_str() == Some("VPN 中转 · A")).unwrap();
        assert_eq!(a2["dialer-proxy"].as_str(), Some("公司VPN"));
        assert_eq!(a2["server"].as_str(), Some("a"));
        let exit = px.iter().find(|p| p["name"].as_str() == Some("VPN 中转")).unwrap();
        assert_eq!(exit["dialer-proxy"].as_str(), Some("VPN 中转 · A"));
        assert_eq!(exit["server"].as_str(), Some("b"));
        assert_eq!(root["proxy-groups"][0]["proxies"][2].as_str(), Some("链式代理"));
        assert_eq!(root["proxy-groups"][1]["proxies"][0].as_str(), Some("VPN 中转"));
    }
}
