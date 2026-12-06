//! 和 nelah-service 通信（本机 HTTP + 令牌），以及安装/卸载服务。

use serde::Deserialize;
use serde_json::Value as Json;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::path::PathBuf;
use std::time::Duration;

#[derive(Deserialize, serde::Serialize, Clone, Debug, Default)]
pub struct Status {
    pub version: String,
    pub running: bool,
    pub pid: Option<u32>,
    pub dir: String,
    pub config: String,
}

fn port() -> u16 {
    std::env::var("NELAH_SERVICE_PORT").ok().and_then(|p| p.parse().ok()).unwrap_or(33211)
}

fn home() -> PathBuf {
    if let Ok(h) = std::env::var("NELAH_SERVICE_HOME") {
        return PathBuf::from(h);
    }
    #[cfg(windows)]
    {
        PathBuf::from(std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".into())).join("Nelah")
    }
    #[cfg(not(windows))]
    {
        std::env::temp_dir().join("nelah-service")
    }
}

fn call(method: &str, path: &str, body: Option<&Json>, timeout: Duration) -> Result<Json, String> {
    let tok = std::fs::read_to_string(home().join("service.token")).map_err(|_| "服务没有安装或没有运行".to_string())?;
    let addr = ("127.0.0.1", port());
    let mut s = TcpStream::connect_timeout(&std::net::SocketAddr::from(([127, 0, 0, 1], addr.1)), Duration::from_millis(800)).map_err(|_| "服务没有安装或没有运行".to_string())?;
    s.set_read_timeout(Some(timeout)).ok();
    let b = body.map(|b| b.to_string()).unwrap_or_default();
    write!(s, "{method} {path} HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Token: {}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{b}", tok.trim(), b.len()).map_err(|e| e.to_string())?;
    let mut out = String::new();
    s.read_to_string(&mut out).map_err(|e| format!("服务没有回应：{e}"))?;
    let (head, body) = out.split_once("\r\n\r\n").ok_or("服务回应格式不对")?;
    let code: u16 = head.split_whitespace().nth(1).and_then(|c| c.parse().ok()).unwrap_or(0);
    let v: Json = serde_json::from_str(body).unwrap_or(Json::Null);
    if code == 200 {
        Ok(v)
    } else {
        Err(v.get("error").and_then(|e| e.as_str()).unwrap_or("服务出错").to_string())
    }
}

pub fn status() -> Result<Status, String> {
    serde_json::from_value(call("GET", "/status", None, Duration::from_secs(2))?).map_err(|e| e.to_string())
}

pub fn start(dir: &str, config: &str) -> Result<Status, String> {
    serde_json::from_value(call("POST", "/start", Some(&serde_json::json!({ "dir": dir, "config": config })), Duration::from_secs(10))?).map_err(|e| e.to_string())
}

pub fn stop() -> Result<(), String> {
    call("POST", "/stop", None, Duration::from_secs(5)).map(|_| ())
}

/// 和客户端放在一起的服务程序
pub fn exe() -> PathBuf {
    let dir = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_path_buf())).unwrap_or_default();
    dir.join(if cfg!(windows) { "nelah-service.exe" } else { "nelah-service" })
}

/// 以管理员身份运行 `nelah-service install/uninstall`，会弹出一次 UAC 确认。
#[cfg(windows)]
pub fn elevated(action: &str) -> Result<(), String> {
    use std::os::windows::process::CommandExt;
    let exe = exe();
    if !exe.exists() {
        return Err(format!("找不到服务程序：{}", exe.display()));
    }
    let ps = format!("$p = Start-Process -FilePath '{}' -ArgumentList '{}' -Verb RunAs -Wait -PassThru -WindowStyle Hidden; exit $p.ExitCode", exe.display().to_string().replace('\'', "''"), action);
    let out = std::process::Command::new("powershell").args(["-NoProfile", "-NonInteractive", "-Command", &ps]).creation_flags(0x0800_0000).output().map_err(|e| e.to_string())?;
    if out.status.success() {
        Ok(())
    } else {
        let e = String::from_utf8_lossy(&out.stderr);
        Err(if e.contains("canceled") || e.contains("取消") { "你取消了管理员授权".into() } else { format!("{}失败：{}", if action == "install" { "安装" } else { "卸载" }, e.trim()) })
    }
}

#[cfg(not(windows))]
pub fn elevated(_action: &str) -> Result<(), String> {
    Err("服务模式只支持 Windows".into())
}
