//! Nelah 桌面客户端：管理 mihomo 内核、配置文件、系统代理和托盘。

mod profile;
mod runtime;
mod sysproxy;
mod vpn;

use profile::{Profile, ProfileStore};
use runtime::Settings;
use vpn::{Vpn, VpnStore, VpnView};
use serde::Serialize;
use serde_json::Value as Json;
use std::collections::VecDeque;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::Duration;
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem, Submenu};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, RunEvent, WindowEvent};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt as _};
use tauri_plugin_opener::OpenerExt;
use tauri_plugin_shell::process::{CommandChild, CommandEvent};
use tauri_plugin_shell::ShellExt;

const LOG_LINES: usize = 400;

pub struct Dirs {
    root: PathBuf,
    profiles: PathBuf,
    runtime: PathBuf,
}

impl Dirs {
    fn settings(&self) -> PathBuf {
        self.root.join("settings.json")
    }
    fn store(&self) -> PathBuf {
        self.root.join("profiles.json")
    }
    fn vpns(&self) -> PathBuf {
        self.root.join("openvpn.json")
    }
    fn runtime_cfg(&self) -> PathBuf {
        self.runtime.join("config.yaml")
    }
    fn pid_file(&self) -> PathBuf {
        self.runtime.join("core.pid")
    }
}

/* 上次客户端被强行结束时，内核子进程可能还占着端口；启动前清理掉。 */
fn hidden_cmd(prog: &str) -> std::process::Command {
    #[allow(unused_mut)]
    let mut c = std::process::Command::new(prog);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        c.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    }
    c
}

fn is_mihomo(pid: u32) -> bool {
    #[cfg(windows)]
    {
        hidden_cmd("tasklist")
            .args(["/FI", &format!("PID eq {pid}"), "/NH", "/FO", "CSV"])
            .output()
            .map(|o| String::from_utf8_lossy(&o.stdout).to_ascii_lowercase().contains("mihomo"))
            .unwrap_or(false)
    }
    #[cfg(not(windows))]
    {
        fs::read(format!("/proc/{pid}/cmdline")).map(|b| String::from_utf8_lossy(&b).contains("mihomo")).unwrap_or(false)
    }
}

fn kill_pid(pid: u32) {
    #[cfg(windows)]
    let _ = hidden_cmd("taskkill").args(["/PID", &pid.to_string(), "/F"]).output();
    #[cfg(not(windows))]
    let _ = hidden_cmd("kill").args(["-9", &pid.to_string()]).output();
}

fn kill_stale_core(dirs: &Dirs) {
    let pf = dirs.pid_file();
    if let Some(pid) = fs::read_to_string(&pf).ok().and_then(|t| t.trim().parse::<u32>().ok()) {
        if is_mihomo(pid) {
            kill_pid(pid);
            std::thread::sleep(Duration::from_millis(400));
        }
    }
    let _ = fs::remove_file(pf);
}

#[derive(Default)]
struct Core {
    child: Option<CommandChild>,
    generation: u64,
    running: bool,
    error: Option<String>,
    logs: VecDeque<String>,
}

pub struct AppState {
    dirs: Dirs,
    ctrl_port: u16,
    secret: String,
    settings: Mutex<Settings>,
    store: Mutex<ProfileStore>,
    vpns: Mutex<VpnStore>,
    /// 上次生成运行配置时 OpenVPN 的 (id, 内核里的名字) 和组名
    vpn_rt: Mutex<(Vec<(String, String)>, Option<String>)>,
    core: Mutex<Core>,
    /// 本次运行里系统代理是不是由我们打开的（退出时要关掉）
    proxy_on: Mutex<bool>,
}

type Res<T> = Result<T, String>;
fn es<E: std::fmt::Display>(e: E) -> String {
    format!("{e:#}")
}

fn state(app: &AppHandle) -> tauri::State<'_, AppState> {
    app.state::<AppState>()
}

fn free_port() -> u16 {
    std::net::TcpListener::bind("127.0.0.1:0").and_then(|l| l.local_addr()).map(|a| a.port()).unwrap_or(19090)
}

fn controller() -> reqwest::Client {
    reqwest::Client::builder().no_proxy().timeout(Duration::from_secs(10)).build().expect("http client")
}

fn push_log(app: &AppHandle, line: String) {
    let st = state(app);
    let mut c = st.core.lock().unwrap();
    if c.logs.len() >= LOG_LINES {
        c.logs.pop_front();
    }
    c.logs.push_back(line);
}

/* ---------------- 内核 ---------------- */

/// 内核加载配置后，端口被占用只会写日志；这里核对混合端口是否真的在监听。
async fn check_inbound(app: &AppHandle) -> Result<(), String> {
    let (port, secret, want) = {
        let st = state(app);
        let w = st.settings.lock().unwrap().mixed_port;
        (st.ctrl_port, st.secret.clone(), w)
    };
    let v: Json = controller()
        .get(format!("http://127.0.0.1:{port}/configs"))
        .bearer_auth(&secret)
        .send()
        .await
        .map_err(es)?
        .json()
        .await
        .map_err(es)?;
    if v["mixed-port"].as_u64() == Some(want as u64) {
        Ok(())
    } else {
        Err(format!("混合端口 {want} 被别的程序占用了，在设置里换一个端口"))
    }
}

/// 生成运行配置并写到内核目录。
fn write_runtime(app: &AppHandle) -> Result<PathBuf, String> {
    let st = state(app);
    let s = st.settings.lock().unwrap().clone();
    let text = {
        let store = st.store.lock().unwrap();
        match store.current.as_ref().and_then(|id| store.get(id)) {
            Some(p) => Some(fs::read_to_string(profile::profile_path(&st.dirs.profiles, &p.id)).map_err(|e| format!("读取配置文件失败：{e}"))?),
            None => None,
        }
    };
    let (vpns, ids): (Vec<Json>, Vec<String>) = {
        let v = st.vpns.lock().unwrap();
        (v.runtime_proxies(), v.items.iter().filter(|x| x.enabled).map(|x| x.id.clone()).collect())
    };
    let out = runtime::build(text.as_deref(), &s, st.ctrl_port, &st.secret, &vpns).map_err(es)?;
    *st.vpn_rt.lock().unwrap() = (ids.into_iter().zip(out.vpn_names).collect(), out.vpn_group);
    let path = st.dirs.runtime_cfg();
    profile::write_atomic(&path, out.yaml.as_bytes()).map_err(es)?;
    Ok(path)
}

/// 第一次运行时把自带的 GEO 数据拷进内核目录，避免启动时去 GitHub 下载。
fn seed_geodata(app: &AppHandle) {
    let st = state(app);
    let Ok(res) = app.path().resource_dir() else { return };
    let src = res.join("geo");
    let Ok(rd) = fs::read_dir(&src) else { return };
    for e in rd.flatten() {
        let dst = st.dirs.runtime.join(e.file_name());
        if !dst.exists() {
            let _ = fs::copy(e.path(), dst);
        }
    }
}

async fn wait_ready(app: &AppHandle, gen: u64) -> Result<String, String> {
    let (port, secret) = {
        let st = state(app);
        (st.ctrl_port, st.secret.clone())
    };
    let client = controller();
    for _ in 0..60 {
        {
            let st = state(app);
            let c = st.core.lock().unwrap();
            if c.generation != gen || !c.running {
                let tail: Vec<String> = c.logs.iter().rev().take(6).cloned().collect::<Vec<_>>().into_iter().rev().collect();
                return Err(format!("内核启动后立即退出。{}", if tail.is_empty() { String::new() } else { format!("最后的日志：\n{}", tail.join("\n")) }));
            }
        }
        if let Ok(r) = client.get(format!("http://127.0.0.1:{port}/version")).bearer_auth(&secret).send().await {
            if r.status().is_success() {
                let v: Json = r.json().await.unwrap_or_default();
                return Ok(v["version"].as_str().unwrap_or("").to_string());
            }
        }
        tokio::time::sleep(Duration::from_millis(500)).await;
    }
    Err("等了 30 秒内核还没响应，可能卡在下载 GEO 数据，或者端口被占用。".into())
}

fn stop_core(app: &AppHandle) {
    let st = state(app);
    let mut c = st.core.lock().unwrap();
    c.generation += 1;
    c.running = false;
    if let Some(ch) = c.child.take() {
        let _ = ch.kill();
    }
    let _ = fs::remove_file(st.dirs.pid_file());
}

async fn start_core(app: &AppHandle) -> Res<String> {
    stop_core(app);
    let cfg = write_runtime(app)?;
    let st = state(app);
    let dir = st.dirs.runtime.to_string_lossy().to_string();
    let cmd = app
        .shell()
        .sidecar("mihomo")
        .map_err(es)?
        .args(["-d", &dir, "-f", &cfg.to_string_lossy()]);
    let (mut rx, child) = cmd.spawn().map_err(|e| format!("无法启动内核：{e}"))?;
    let _ = fs::write(st.dirs.pid_file(), child.pid().to_string());
    let gen = {
        let mut c = st.core.lock().unwrap();
        c.generation += 1;
        c.child = Some(child);
        c.running = true;
        c.error = None;
        c.generation
    };
    let h = app.clone();
    tauri::async_runtime::spawn(async move {
        while let Some(ev) = rx.recv().await {
            match ev {
                CommandEvent::Stdout(b) | CommandEvent::Stderr(b) => {
                    for line in String::from_utf8_lossy(&b).lines() {
                        if !line.trim().is_empty() {
                            push_log(&h, line.to_string());
                        }
                    }
                }
                CommandEvent::Terminated(p) => {
                    let st = state(&h);
                    let mut c = st.core.lock().unwrap();
                    if c.generation == gen {
                        c.running = false;
                        c.child = None;
                        c.error = Some(format!("内核已退出（退出码 {:?}）", p.code));
                        drop(c);
                        let _ = h.emit("core-changed", ());
                    }
                    break;
                }
                _ => {}
            }
        }
    });
    match wait_ready(app, gen).await {
        Ok(v) => {
            if let Err(e) = check_inbound(app).await {
                // 内核本身在跑，面板还能用；把端口问题报给用户
                state(app).core.lock().unwrap().error = Some(e.clone());
                let _ = app.emit("toast", e);
            }
            let _ = app.emit("core-changed", ());
            Ok(v)
        }
        Err(e) => {
            stop_core(app);
            state(app).core.lock().unwrap().error = Some(e.clone());
            let _ = app.emit("core-changed", ());
            Err(e)
        }
    }
}

/// 热重载：重新生成运行配置并让内核读取，失败时退回重启。
async fn reload_core(app: &AppHandle) -> Res<()> {
    let running = state(app).core.lock().unwrap().running;
    if !running {
        return start_core(app).await.map(|_| ());
    }
    let cfg = write_runtime(app)?;
    let (port, secret) = {
        let st = state(app);
        (st.ctrl_port, st.secret.clone())
    };
    let r = controller()
        .put(format!("http://127.0.0.1:{port}/configs?force=true"))
        .bearer_auth(&secret)
        .json(&serde_json::json!({ "path": cfg.to_string_lossy(), "payload": "" }))
        .timeout(Duration::from_secs(60))
        .send()
        .await;
    match r {
        Ok(resp) if resp.status().is_success() => {
            let _ = app.emit("core-changed", ());
            check_inbound(app).await
        }
        Ok(resp) => {
            let msg = resp.text().await.unwrap_or_default();
            Err(format!("内核拒绝了新配置：{msg}"))
        }
        Err(_) => start_core(app).await.map(|_| ()),
    }
}

/* ---------------- 系统代理 ---------------- */

fn apply_sysproxy(app: &AppHandle, enable: bool) -> Res<()> {
    let st = state(app);
    let s = st.settings.lock().unwrap().clone();
    sysproxy::set(enable, s.mixed_port, &s.proxy_bypass).map_err(es)?;
    *st.proxy_on.lock().unwrap() = enable;
    Ok(())
}

fn cleanup(app: &AppHandle) {
    let on = *state(app).proxy_on.lock().unwrap();
    if on {
        let port = state(app).settings.lock().unwrap().mixed_port;
        // 只在系统代理仍指向我们时才关，避免误关用户别的代理
        if sysproxy::is_ours(port) {
            let _ = apply_sysproxy(app, false);
        }
    }
    stop_core(app);
}

/* ---------------- 托盘 ---------------- */

fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

fn build_tray_menu(app: &AppHandle) -> tauri::Result<Menu<tauri::Wry>> {
    let s = state(app).settings.lock().unwrap().clone();
    let show = MenuItem::with_id(app, "show", "打开主界面", true, None::<&str>)?;
    let sp = CheckMenuItem::with_id(app, "sysproxy", "系统代理", cfg!(windows), s.system_proxy, None::<&str>)?;
    let tun = CheckMenuItem::with_id(app, "tun", "TUN 模式", true, s.tun, None::<&str>)?;
    let m_rule = CheckMenuItem::with_id(app, "mode_rule", "规则", true, s.mode == "rule", None::<&str>)?;
    let m_global = CheckMenuItem::with_id(app, "mode_global", "全局", true, s.mode == "global", None::<&str>)?;
    let m_direct = CheckMenuItem::with_id(app, "mode_direct", "直连", true, s.mode == "direct", None::<&str>)?;
    let mode = Submenu::with_items(app, "代理模式", true, &[&m_rule, &m_global, &m_direct])?;
    let restart = MenuItem::with_id(app, "restart", "重启内核", true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "退出", true, None::<&str>)?;
    Menu::with_items(app, &[&show, &PredefinedMenuItem::separator(app)?, &sp, &tun, &mode, &PredefinedMenuItem::separator(app)?, &restart, &quit])
}

fn refresh_tray(app: &AppHandle) {
    if let (Some(tray), Ok(menu)) = (app.tray_by_id("main"), build_tray_menu(app)) {
        let _ = tray.set_menu(Some(menu));
    }
}

/// 统一的设置修改入口：保存、刷新托盘、按需重载内核和系统代理。
async fn patch_settings(app: &AppHandle, patch: Json) -> Res<Settings> {
    let (old, new) = {
        let st = state(app);
        let mut s = st.settings.lock().unwrap();
        let old = s.clone();
        let mut merged = serde_json::to_value(&*s).map_err(es)?;
        if let (Some(m), Some(p)) = (merged.as_object_mut(), patch.as_object()) {
            for (k, v) in p {
                m.insert(k.clone(), v.clone());
            }
        }
        let mut next: Settings = serde_json::from_value(merged).map_err(|e| format!("设置格式不对：{e}"))?;
        next.sanitize();
        *s = next.clone();
        next.save(&st.dirs.settings()).map_err(es)?;
        (old, next)
    };
    let core_keys_changed = old.mixed_port != new.mixed_port
        || old.allow_lan != new.allow_lan
        || old.ipv6 != new.ipv6
        || old.log_level != new.log_level
        || old.tun != new.tun
        || old.tun_stack != new.tun_stack;
    if core_keys_changed {
        if let Err(e) = reload_core(app).await {
            // 回滚，免得设置和内核对不上
            {
                let st = state(app);
                *st.settings.lock().unwrap() = old.clone();
                let _ = old.save(&st.dirs.settings());
            }
            let _ = reload_core(app).await;
            refresh_tray(app);
            let _ = app.emit("settings-changed", &old);
            return Err(e);
        }
    } else if old.mode != new.mode {
        let (port, secret) = {
            let st = state(app);
            (st.ctrl_port, st.secret.clone())
        };
        let _ = controller()
            .patch(format!("http://127.0.0.1:{port}/configs"))
            .bearer_auth(&secret)
            .json(&serde_json::json!({ "mode": new.mode }))
            .send()
            .await;
    }
    if old.system_proxy != new.system_proxy || (new.system_proxy && (old.mixed_port != new.mixed_port || old.proxy_bypass != new.proxy_bypass)) {
        if let Err(e) = apply_sysproxy(app, new.system_proxy) {
            let st = state(app);
            st.settings.lock().unwrap().system_proxy = old.system_proxy;
            let _ = st.settings.lock().unwrap().save(&st.dirs.settings());
            refresh_tray(app);
            return Err(e);
        }
    }
    if old.autostart != new.autostart {
        let al = app.autolaunch();
        let r = if new.autostart { al.enable() } else { al.disable() };
        r.map_err(|e| format!("设置开机自启失败：{e}"))?;
    }
    refresh_tray(app);
    let _ = app.emit("settings-changed", &new);
    Ok(new)
}

fn on_tray_menu(app: &AppHandle, id: &str) {
    let app = app.clone();
    let id = id.to_string();
    tauri::async_runtime::spawn(async move {
        let s = state(&app).settings.lock().unwrap().clone();
        let r = match id.as_str() {
            "show" => {
                show_main(&app);
                Ok(())
            }
            "quit" => {
                cleanup(&app);
                app.exit(0);
                Ok(())
            }
            "restart" => start_core(&app).await.map(|_| ()),
            "sysproxy" => patch_settings(&app, serde_json::json!({ "system_proxy": !s.system_proxy })).await.map(|_| ()),
            "tun" => patch_settings(&app, serde_json::json!({ "tun": !s.tun })).await.map(|_| ()),
            m if m.starts_with("mode_") => patch_settings(&app, serde_json::json!({ "mode": &m[5..] })).await.map(|_| ()),
            _ => Ok(()),
        };
        if let Err(e) = r {
            let _ = app.emit("toast", e);
            refresh_tray(&app);
        }
    });
}

/* ---------------- 前端命令 ---------------- */

#[derive(Serialize)]
struct AppInfo {
    controller: String,
    secret: String,
    running: bool,
    error: Option<String>,
    app_version: String,
    platform: String,
    data_dir: String,
}

#[tauri::command]
fn app_info(app: AppHandle) -> AppInfo {
    let st = state(&app);
    let c = st.core.lock().unwrap();
    AppInfo {
        controller: format!("http://127.0.0.1:{}", st.ctrl_port),
        secret: st.secret.clone(),
        running: c.running,
        error: c.error.clone(),
        app_version: app.package_info().version.to_string(),
        platform: std::env::consts::OS.into(),
        data_dir: st.dirs.root.to_string_lossy().into(),
    }
}

#[tauri::command]
async fn core_restart(app: AppHandle) -> Res<String> {
    start_core(&app).await
}

#[tauri::command]
fn core_logs(app: AppHandle) -> Vec<String> {
    state(&app).core.lock().unwrap().logs.iter().cloned().collect()
}

#[tauri::command]
fn settings_get(app: AppHandle) -> Settings {
    state(&app).settings.lock().unwrap().clone()
}

#[tauri::command]
async fn settings_patch(app: AppHandle, patch: Json) -> Res<Settings> {
    patch_settings(&app, patch).await
}

#[tauri::command]
fn profiles_list(app: AppHandle) -> ProfileStore {
    state(&app).store.lock().unwrap().clone()
}

fn save_store(app: &AppHandle) -> Res<()> {
    let st = state(app);
    let s = st.store.lock().unwrap();
    s.save(&st.dirs.store()).map_err(es)
}

/// 下载订阅；直连失败且内核在运行时，再经本机代理试一次。
async fn download(app: &AppHandle, url: &str) -> Res<profile::Fetched> {
    match profile::fetch(url, None).await {
        Ok(f) => Ok(f),
        Err(first) => {
            let (running, port) = {
                let st = state(app);
                let r = st.core.lock().unwrap().running;
                let p = st.settings.lock().unwrap().mixed_port;
                (r, p)
            };
            if running {
                profile::fetch(url, Some(port)).await.map_err(|e| format!("{e:#}（直连也失败：{first:#}）"))
            } else {
                Err(es(first))
            }
        }
    }
}

#[tauri::command]
async fn profile_add_remote(app: AppHandle, name: String, url: String) -> Res<Profile> {
    let url = url.trim().to_string();
    if !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err("链接要以 http:// 或 https:// 开头".into());
    }
    let f = download(&app, &url).await?;
    let id = profile::new_id();
    let st = state(&app);
    profile::write_atomic(&profile::profile_path(&st.dirs.profiles, &id), f.text.as_bytes()).map_err(es)?;
    let name = if !name.trim().is_empty() { name.trim().to_string() } else { f.filename.clone().unwrap_or_else(|| profile::host_of(&url)) };
    let p = Profile {
        id: id.clone(),
        name,
        kind: "remote".into(),
        url: Some(url),
        updated: profile::now(),
        interval_hours: f.interval_hours.unwrap_or(12),
        usage: f.usage,
        last_error: None,
    };
    let first = {
        let mut s = st.store.lock().unwrap();
        s.items.push(p.clone());
        let first = s.current.is_none();
        if first {
            s.current = Some(id);
        }
        first
    };
    save_store(&app)?;
    if first {
        reload_core(&app).await?;
    }
    Ok(p)
}

#[tauri::command]
async fn profile_import(app: AppHandle, name: String, content: String) -> Res<Profile> {
    profile::validate(&content).map_err(es)?;
    let id = profile::new_id();
    let st = state(&app);
    profile::write_atomic(&profile::profile_path(&st.dirs.profiles, &id), content.as_bytes()).map_err(es)?;
    let p = Profile {
        id: id.clone(),
        name: if name.trim().is_empty() { "本地配置".into() } else { name.trim().into() },
        kind: "local".into(),
        url: None,
        updated: profile::now(),
        interval_hours: 0,
        usage: None,
        last_error: None,
    };
    let first = {
        let mut s = st.store.lock().unwrap();
        s.items.push(p.clone());
        let first = s.current.is_none();
        if first {
            s.current = Some(id);
        }
        first
    };
    save_store(&app)?;
    if first {
        reload_core(&app).await?;
    }
    Ok(p)
}

async fn update_one(app: &AppHandle, id: &str) -> Res<Profile> {
    let url = {
        let st = state(app);
        let s = st.store.lock().unwrap();
        let p = s.get(id).ok_or("找不到这个配置")?;
        p.url.clone().ok_or("本地配置不能在线更新")?
    };
    let res = download(app, &url).await;
    let st = state(app);
    let (p, is_current) = {
        let mut s = st.store.lock().unwrap();
        let is_current = s.current.as_deref() == Some(id);
        let p = s.get_mut(id).ok_or("找不到这个配置")?;
        match &res {
            Ok(f) => {
                profile::write_atomic(&profile::profile_path(&st.dirs.profiles, id), f.text.as_bytes()).map_err(es)?;
                p.updated = profile::now();
                if f.usage.is_some() {
                    p.usage = f.usage.clone();
                }
                if let Some(h) = f.interval_hours {
                    p.interval_hours = h;
                }
                p.last_error = None;
            }
            Err(e) => p.last_error = Some(e.clone()),
        }
        (p.clone(), is_current)
    };
    save_store(app)?;
    res?;
    if is_current {
        reload_core(app).await?;
    }
    Ok(p)
}

#[tauri::command]
async fn profile_update(app: AppHandle, id: String) -> Res<Profile> {
    update_one(&app, &id).await
}

#[tauri::command]
async fn profile_select(app: AppHandle, id: String) -> Res<()> {
    let prev = {
        let st = state(&app);
        let mut s = st.store.lock().unwrap();
        if s.get(&id).is_none() {
            return Err("找不到这个配置".into());
        }
        s.current.replace(id)
    };
    save_store(&app)?;
    if let Err(e) = reload_core(&app).await {
        state(&app).store.lock().unwrap().current = prev;
        save_store(&app)?;
        let _ = reload_core(&app).await;
        return Err(e);
    }
    Ok(())
}

#[tauri::command]
async fn profile_delete(app: AppHandle, id: String) -> Res<()> {
    let was_current = {
        let st = state(&app);
        let mut s = st.store.lock().unwrap();
        s.items.retain(|p| p.id != id);
        let was = s.current.as_deref() == Some(id.as_str());
        if was {
            s.current = s.items.first().map(|p| p.id.clone());
        }
        let _ = fs::remove_file(profile::profile_path(&st.dirs.profiles, &id));
        was
    };
    save_store(&app)?;
    if was_current {
        reload_core(&app).await?;
    }
    Ok(())
}

#[tauri::command]
fn profile_read(app: AppHandle, id: String) -> Res<String> {
    let st = state(&app);
    fs::read_to_string(profile::profile_path(&st.dirs.profiles, &id)).map_err(|e| format!("读取失败：{e}"))
}

#[tauri::command]
async fn profile_save(app: AppHandle, id: String, content: String, name: Option<String>, interval_hours: Option<u32>) -> Res<()> {
    profile::validate(&content).map_err(es)?;
    let is_current = {
        let st = state(&app);
        let mut s = st.store.lock().unwrap();
        let cur = s.current.as_deref() == Some(id.as_str());
        let p = s.get_mut(&id).ok_or("找不到这个配置")?;
        if let Some(n) = name.filter(|n| !n.trim().is_empty()) {
            p.name = n.trim().into();
        }
        if let Some(h) = interval_hours {
            p.interval_hours = h;
        }
        profile::write_atomic(&profile::profile_path(&st.dirs.profiles, &id), content.as_bytes()).map_err(es)?;
        cur
    };
    save_store(&app)?;
    if is_current {
        reload_core(&app).await?;
    }
    Ok(())
}

/* ---------------- OpenVPN ---------------- */

#[derive(Serialize)]
struct VpnList {
    items: Vec<VpnView>,
    group: Option<String>,
}

#[tauri::command]
fn vpn_list(app: AppHandle) -> VpnList {
    let st = state(&app);
    let (rt, group) = st.vpn_rt.lock().unwrap().clone();
    let items = st
        .vpns
        .lock()
        .unwrap()
        .items
        .iter()
        .map(|v| {
            let mut w = vpn::view(v);
            w.rt_name = rt.iter().find(|(id, _)| id == &v.id).map(|(_, n)| n.clone());
            w
        })
        .collect();
    VpnList { items, group }
}

/// 保存 OpenVPN 列表并让内核重新加载；内核拒绝时恢复原样。
async fn vpn_commit(app: &AppHandle, prev: VpnStore) -> Res<()> {
    let path = state(app).dirs.vpns();
    let save = |app: &AppHandle| -> Res<()> { state(app).vpns.lock().unwrap().save(&path).map_err(es) };
    save(app)?;
    if let Err(e) = reload_core(app).await {
        *state(app).vpns.lock().unwrap() = prev;
        save(app)?;
        let _ = reload_core(app).await;
        return Err(format!("内核没有接受这个 OpenVPN 配置：{e}"));
    }
    Ok(())
}

fn set_cred(p: &mut Json, username: Option<String>, password: Option<String>) {
    if let Some(m) = p.as_object_mut() {
        if let Some(u) = username {
            m.insert("username".into(), Json::String(u.trim().into()));
        }
        // 密码留空表示不修改
        if let Some(pw) = password.filter(|x| !x.is_empty()) {
            m.insert("password".into(), Json::String(pw));
        }
    }
}

#[tauri::command]
async fn vpn_add(app: AppHandle, name: String, proxy: Json, username: Option<String>, password: Option<String>) -> Res<VpnView> {
    let mut proxy = proxy;
    set_cred(&mut proxy, username, password);
    let proxy = vpn::normalize(&proxy)?;
    let (prev, v) = {
        let st = state(&app);
        let mut s = st.vpns.lock().unwrap();
        let prev = s.clone();
        let v = Vpn { id: profile::new_id(), name: s.unique_name(&name, None), enabled: true, proxy, added: profile::now() };
        s.items.push(v.clone());
        (prev, v)
    };
    vpn_commit(&app, prev).await?;
    Ok(vpn::view(&v))
}

#[tauri::command]
async fn vpn_update(app: AppHandle, id: String, name: Option<String>, enabled: Option<bool>, username: Option<String>, password: Option<String>) -> Res<()> {
    let prev = {
        let st = state(&app);
        let mut s = st.vpns.lock().unwrap();
        let prev = s.clone();
        let uniq = name.as_deref().map(|n| s.unique_name(n, Some(&id)));
        let v = s.get_mut(&id).ok_or("找不到这个 OpenVPN 配置")?;
        if let Some(n) = uniq {
            v.name = n;
        }
        if let Some(e) = enabled {
            v.enabled = e;
        }
        if username.is_some() || password.is_some() {
            let mut p = v.proxy.clone();
            set_cred(&mut p, username, password);
            v.proxy = vpn::normalize(&p)?;
        }
        prev
    };
    vpn_commit(&app, prev).await
}

#[tauri::command]
async fn vpn_delete(app: AppHandle, id: String) -> Res<()> {
    let prev = {
        let st = state(&app);
        let mut s = st.vpns.lock().unwrap();
        let prev = s.clone();
        s.items.retain(|v| v.id != id);
        prev
    };
    vpn_commit(&app, prev).await
}

#[tauri::command]
fn open_data_dir(app: AppHandle) -> Res<()> {
    let dir = state(&app).dirs.root.clone();
    app.opener().open_path(dir.to_string_lossy(), None::<&str>).map_err(es)
}

/// 每 10 分钟检查一次需要自动更新的订阅。
fn spawn_auto_update(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(600)).await;
            let due: Vec<String> = {
                let st = state(&app);
                let s = st.store.lock().unwrap();
                let now = profile::now();
                s.items
                    .iter()
                    .filter(|p| p.kind == "remote" && p.interval_hours > 0 && now.saturating_sub(p.updated) >= p.interval_hours as u64 * 3600)
                    .map(|p| p.id.clone())
                    .collect()
            };
            for id in due {
                let _ = update_one(&app, &id).await;
            }
            let _ = app.emit("profiles-changed", ());
        }
    });
}


/// 改名前叫 NekoBoard（数据在 com.acnekot.nekoboard）。第一次以 Nelah 启动时把配置、订阅和 OpenVPN 复制过来，旧目录原样保留。
fn migrate_from_nekoboard(root: &Path) {
    let Some(old) = root.parent().map(|p| p.join("com.acnekot.nekoboard")) else { return };
    if root.join("settings.json").exists() || !old.join("settings.json").exists() {
        return;
    }
    fn copy_dir(from: &Path, to: &Path) -> std::io::Result<()> {
        fs::create_dir_all(to)?;
        for e in fs::read_dir(from)? {
            let e = e?;
            let dst = to.join(e.file_name());
            if e.file_type()?.is_dir() { copy_dir(&e.path(), &dst)? } else { fs::copy(e.path(), dst).map(|_| ())? }
        }
        Ok(())
    }
    let _ = fs::create_dir_all(root);
    for f in ["settings.json", "profiles.json", "openvpn.json"] {
        let _ = fs::copy(old.join(f), root.join(f));
    }
    let _ = copy_dir(&old.join("profiles"), &root.join("profiles"));
}

pub fn run() {
    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main(app)))
        .plugin(tauri_plugin_shell::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_autostart::init(MacosLauncher::LaunchAgent, Some(vec!["--silent"])))
        .setup(|app| {
            let root = app.path().app_data_dir()?;
            migrate_from_nekoboard(&root);
            let dirs = Dirs { profiles: root.join("profiles"), runtime: root.join("core"), root };
            fs::create_dir_all(&dirs.profiles)?;
            fs::create_dir_all(&dirs.runtime)?;
            kill_stale_core(&dirs);
            let mut settings = Settings::load(&dirs.settings());
            settings.sanitize();
            let store = ProfileStore::load(&dirs.store());
            let secret: String = (0..16).map(|_| format!("{:02x}", rand::random::<u8>())).collect();
            app.manage(AppState {
                ctrl_port: free_port(),
                secret,
                settings: Mutex::new(settings.clone()),
                store: Mutex::new(store),
                vpns: Mutex::new(VpnStore::load(&dirs.vpns())),
                vpn_rt: Mutex::new((vec![], None)),
                core: Mutex::new(Core::default()),
                proxy_on: Mutex::new(false),
                dirs,
            });
            let h = app.handle().clone();
            seed_geodata(&h);

            let menu = build_tray_menu(&h)?;
            TrayIconBuilder::with_id("main")
                .icon(app.default_window_icon().cloned().expect("window icon"))
                .tooltip("Nelah")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, ev| on_tray_menu(app, ev.id().as_ref()))
                .on_tray_icon_event(|tray, ev| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = ev {
                        show_main(tray.app_handle());
                    }
                })
                .build(app)?;

            // 开机自启并勾了静默启动时，只留在托盘
            let silent = std::env::args().any(|a| a == "--silent") && settings.silent_start;
            if silent {
                if let Some(w) = h.get_webview_window("main") {
                    let _ = w.hide();
                }
            }

            let h2 = h.clone();
            tauri::async_runtime::spawn(async move {
                if let Err(e) = start_core(&h2).await {
                    let _ = h2.emit("toast", e);
                }
                if settings.system_proxy {
                    if let Err(e) = apply_sysproxy(&h2, true) {
                        let _ = h2.emit("toast", e);
                    }
                }
                let _ = h2.emit("core-changed", ());
            });
            spawn_auto_update(h);
            Ok(())
        })
        .on_window_event(|w, ev| {
            if let WindowEvent::CloseRequested { api, .. } = ev {
                let close_to_tray = state(w.app_handle()).settings.lock().unwrap().close_to_tray;
                if close_to_tray {
                    let _ = w.hide();
                    api.prevent_close();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            app_info,
            core_restart,
            core_logs,
            settings_get,
            settings_patch,
            profiles_list,
            profile_add_remote,
            profile_import,
            profile_update,
            profile_select,
            profile_delete,
            profile_read,
            profile_save,
            open_data_dir,
            vpn_list,
            vpn_add,
            vpn_update,
            vpn_delete
        ])
        .build(tauri::generate_context!())
        .expect("启动 Nelah 失败");

    app.run(|h, ev| {
        if let RunEvent::Exit = ev {
            cleanup(h);
        }
    });
}
