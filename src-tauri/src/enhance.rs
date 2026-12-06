//! 覆写（增强）配置：和 Clash Verge Rev 的 Merge / Script 用法一致。
//!
//! 应用顺序：订阅原文 → 这个订阅自己的覆写（含可视化编辑）→ 全局覆写 → 客户端强制字段（端口、控制器等）。
//!
//! Merge 支持的特殊键：
//! - `prepend-rules` / `append-rules` / `delete-rules`
//! - `prepend-proxies` / `append-proxies` / `delete-proxies`（按名字删，同时从代理组里去掉）
//! - `prepend-proxy-groups` / `append-proxy-groups` / `delete-proxy-groups`
//! 其余键做深合并：对象递归合并，数组和标量直接替换。
//!
//! Script 写一个 `function main(config, profileName) { ...; return config }`，在 QuickJS 里运行，限时 3 秒、内存 64 MB。

use anyhow::Result;
use serde::{Deserialize, Serialize};
use serde_yaml::{Mapping, Value};
use std::fs;
use std::path::Path;
use std::time::{Duration, Instant};

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Override {
    pub id: String,
    pub name: String,
    /// "merge" 或 "script"
    pub kind: String,
    /// "global" 或某个订阅的 id
    pub scope: String,
    pub enabled: bool,
    pub content: String,
    #[serde(default)]
    pub updated: u64,
    /// 可视化编辑生成的那一份（每个订阅最多一份）
    #[serde(default)]
    pub visual: bool,
}

#[derive(Serialize, Deserialize, Default, Clone)]
pub struct OverrideStore {
    pub items: Vec<Override>,
}

impl OverrideStore {
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }
    pub fn save(&self, path: &Path) -> Result<()> {
        crate::profile::write_atomic(path, serde_json::to_string_pretty(self)?.as_bytes())
    }
    /// 某个订阅生效的覆写：先订阅自己的，再全局的；同一层里按列表顺序。
    pub fn active_for(&self, profile_id: Option<&str>) -> Vec<&Override> {
        let own = self.items.iter().filter(|o| o.enabled && Some(o.scope.as_str()) == profile_id);
        let global = self.items.iter().filter(|o| o.enabled && o.scope == "global");
        own.collect::<Vec<_>>().into_iter().chain(global).collect()
    }
}

fn k(s: &str) -> Value {
    Value::String(s.into())
}

fn deep_merge(base: &mut Mapping, patch: &Mapping) {
    for (key, pv) in patch {
        match (base.get_mut(key), pv) {
            (Some(Value::Mapping(bm)), Value::Mapping(pm)) => deep_merge(bm, pm),
            _ => {
                base.insert(key.clone(), pv.clone());
            }
        }
    }
}

fn name_of(v: &Value) -> Option<&str> {
    v.get("name").and_then(|n| n.as_str())
}

fn as_names(v: &Value) -> Vec<String> {
    match v {
        Value::Sequence(s) => s.iter().filter_map(|x| x.as_str().map(String::from).or_else(|| name_of(x).map(String::from))).collect(),
        Value::String(s) => vec![s.clone()],
        _ => vec![],
    }
}

/// 从所有代理组的 proxies 里去掉这些名字
fn unref(root: &mut Mapping, names: &[String]) {
    if let Some(Value::Sequence(groups)) = root.get_mut(k("proxy-groups")) {
        for g in groups.iter_mut() {
            if let Some(Value::Sequence(list)) = g.get_mut("proxies") {
                list.retain(|x| !x.as_str().map(|s| names.iter().any(|n| n == s)).unwrap_or(false));
            }
        }
    }
}

pub fn apply_merge(root: &mut Mapping, patch_text: &str) -> Result<(), String> {
    let patch: Value = serde_yaml::from_str(patch_text).map_err(|e| format!("YAML 格式错误：{e}"))?;
    let patch = match patch {
        Value::Null => return Ok(()),
        Value::Mapping(m) => m,
        _ => return Err("Merge 内容必须是键值格式".into()),
    };
    let mut rest = Mapping::new();
    for (key, val) in &patch {
        let Some(key_s) = key.as_str() else { continue };
        let special = ["rules", "proxies", "proxy-groups"].iter().find_map(|t| {
            for op in ["prepend", "append", "delete"] {
                if key_s == format!("{op}-{t}") {
                    return Some((op, *t));
                }
            }
            None
        });
        let Some((op, target)) = special else {
            rest.insert(key.clone(), val.clone());
            continue;
        };
        let mut list = root.get(k(target)).and_then(|v| v.as_sequence().cloned()).unwrap_or_default();
        match op {
            "delete" => {
                let names = as_names(val);
                if target == "rules" {
                    list.retain(|r| !r.as_str().map(|s| names.iter().any(|n| n.trim() == s.trim())).unwrap_or(false));
                } else {
                    list.retain(|x| !name_of(x).map(|s| names.iter().any(|n| n == s)).unwrap_or(false));
                }
                root.insert(k(target), Value::Sequence(list));
                if target != "rules" {
                    unref(root, &names);
                }
                continue;
            }
            _ => {
                let add = match val {
                    Value::Sequence(s) => s.clone(),
                    Value::Null => vec![],
                    other => vec![other.clone()],
                };
                // 同名节点/组：新的替换旧的
                if target != "rules" {
                    let names: Vec<&str> = add.iter().filter_map(name_of).collect();
                    list.retain(|x| !name_of(x).map(|n| names.contains(&n)).unwrap_or(false));
                }
                if op == "prepend" {
                    let mut v = add;
                    v.extend(list);
                    list = v;
                } else {
                    list.extend(add);
                }
            }
        }
        root.insert(k(target), Value::Sequence(list));
    }
    deep_merge(root, &rest);
    Ok(())
}

pub fn apply_script(root: &mut Mapping, code: &str, profile_name: &str) -> Result<(), String> {
    use rquickjs::{Context, Runtime};
    let input = serde_json::to_string(&serde_json::to_value(Value::Mapping(root.clone())).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
    let rt = Runtime::new().map_err(|e| e.to_string())?;
    rt.set_memory_limit(64 << 20);
    rt.set_max_stack_size(1 << 20);
    let start = Instant::now();
    rt.set_interrupt_handler(Some(Box::new(move || start.elapsed() > Duration::from_secs(3))));
    let ctx = Context::full(&rt).map_err(|e| e.to_string())?;
    let out: Result<String, String> = ctx.with(|ctx| {
        let src = format!(
            "{code}\n;(function(){{ if (typeof main !== 'function') throw new Error('脚本里没有 main(config, profileName) 函数'); const r = main(JSON.parse({inp}), {name}); if (r == null || typeof r !== 'object' || Array.isArray(r)) throw new Error('main 必须返回配置对象'); return JSON.stringify(r); }})()",
            inp = serde_json::to_string(&input).unwrap(),
            name = serde_json::to_string(profile_name).unwrap()
        );
        ctx.eval::<String, _>(src).map_err(|e| {
            if start.elapsed() > Duration::from_secs(3) {
                return "脚本运行超过 3 秒，已停止".to_string();
            }
            let ex = ctx.catch();
            ex.as_exception().and_then(|x| x.message()).unwrap_or_else(|| e.to_string())
        })
    });
    let json: serde_json::Value = serde_json::from_str(&out?).map_err(|e| e.to_string())?;
    match serde_yaml::to_value(json).map_err(|e| e.to_string())? {
        Value::Mapping(m) => {
            *root = m;
            Ok(())
        }
        _ => Err("main 必须返回配置对象".into()),
    }
}

/// 依次应用覆写。返回处理后的 YAML 和每个失败项的说明（失败的跳过，不影响其他）。
pub fn apply_all(profile_yaml: &str, list: &[&Override], profile_name: &str) -> Result<(String, Vec<String>), String> {
    let v: Value = serde_yaml::from_str(profile_yaml.trim_start_matches('\u{feff}')).map_err(|e| format!("配置不是合法的 YAML：{e}"))?;
    let mut root = match v {
        Value::Mapping(m) => m,
        Value::Null => Mapping::new(),
        _ => return Err("配置内容不是键值格式".into()),
    };
    let mut warns = vec![];
    for o in list {
        let mut trial = root.clone();
        let r = if o.kind == "script" { apply_script(&mut trial, &o.content, profile_name) } else { apply_merge(&mut trial, &o.content) };
        match r {
            Ok(()) => root = trial,
            Err(e) => warns.push(format!("覆写「{}」没有生效：{e}", o.name)),
        }
    }
    Ok((serde_yaml::to_string(&Value::Mapping(root)).map_err(|e| e.to_string())?, warns))
}

#[cfg(test)]
mod tests {
    use super::*;
    const SRC: &str = "proxies:\n  - {name: A, type: ss, server: a, port: 1, cipher: aes-128-gcm, password: x}\n  - {name: B, type: ss, server: b, port: 1, cipher: aes-128-gcm, password: x}\nproxy-groups:\n  - {name: G, type: select, proxies: [A, B]}\nrules:\n  - MATCH,G\ndns:\n  enable: true\n  nameserver: [1.1.1.1]\n";
    fn ov(kind: &str, content: &str) -> Override {
        Override { id: "1".into(), name: "t".into(), kind: kind.into(), scope: "global".into(), enabled: true, content: content.into(), updated: 0, visual: false }
    }
    fn run(o: &Override) -> (Value, Vec<String>) {
        let (y, w) = apply_all(SRC, &[o], "订阅").unwrap();
        (serde_yaml::from_str(&y).unwrap(), w)
    }

    #[test]
    fn merge_rules_and_deep() {
        let (v, w) = run(&ov("merge", "prepend-rules:\n  - DOMAIN,a.com,DIRECT\nappend-rules: ['IP-CIDR,1.0.0.0/8,G']\ndns:\n  ipv6: false\n  nameserver: [223.5.5.5]\nmode: global\n"));
        assert!(w.is_empty());
        assert_eq!(v["rules"][0].as_str(), Some("DOMAIN,a.com,DIRECT"));
        assert_eq!(v["rules"][1].as_str(), Some("MATCH,G"));
        assert_eq!(v["rules"][2].as_str(), Some("IP-CIDR,1.0.0.0/8,G"));
        assert_eq!(v["dns"]["enable"].as_bool(), Some(true));
        assert_eq!(v["dns"]["ipv6"].as_bool(), Some(false));
        assert_eq!(v["dns"]["nameserver"][0].as_str(), Some("223.5.5.5"));
        assert_eq!(v["mode"].as_str(), Some("global"));
    }

    #[test]
    fn merge_proxies_delete_and_replace() {
        let (v, _) = run(&ov("merge", "delete-proxies: [B]\nprepend-proxies:\n  - {name: A, type: socks5, server: s, port: 2}\nappend-proxy-groups:\n  - {name: H, type: select, proxies: [A]}\n"));
        let px = v["proxies"].as_sequence().unwrap();
        assert_eq!(px.len(), 1);
        assert_eq!(px[0]["type"].as_str(), Some("socks5"));
        assert_eq!(v["proxy-groups"][0]["proxies"].as_sequence().unwrap().len(), 1);
        assert_eq!(v["proxy-groups"][1]["name"].as_str(), Some("H"));
    }

    #[test]
    fn script_runs_and_errors_are_isolated() {
        let (v, w) = run(&ov("script", "function main(c, n){ c.rules.unshift('DOMAIN,'+ (n==='订阅'?'ok':'no') +'.com,DIRECT'); c['log-level']='debug'; return c }"));
        assert!(w.is_empty(), "{w:?}");
        assert_eq!(v["rules"][0].as_str(), Some("DOMAIN,ok.com,DIRECT"));
        let (v, w) = run(&ov("script", "function main(c){ throw new Error('坏了') }"));
        assert!(w[0].contains("坏了"), "{w:?}");
        assert_eq!(v["rules"][0].as_str(), Some("MATCH,G"));
        let (_, w) = run(&ov("script", "function main(c){ while(true){} }"));
        assert!(w[0].contains("3 秒"), "{w:?}");
        let (_, w) = run(&ov("merge", "rules: [a"));
        assert!(w[0].contains("YAML"));
    }

    #[test]
    fn order_profile_then_global() {
        let mut st = OverrideStore::default();
        let mut a = ov("merge", "mode: global");
        a.id = "g".into();
        let mut b = ov("merge", "mode: direct");
        b.id = "p".into();
        b.scope = "P1".into();
        st.items = vec![a, b];
        let ids: Vec<_> = st.active_for(Some("P1")).iter().map(|o| o.id.clone()).collect();
        assert_eq!(ids, ["p", "g"]);
        assert_eq!(st.active_for(Some("P2")).len(), 1);
    }
}
