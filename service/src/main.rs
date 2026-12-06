//! nelah-service：给 Nelah 托管 mihomo 内核的后台服务。
//!
//! - Windows 上作为系统服务运行（SYSTEM 权限），这样客户端不用以管理员身份运行也能开 TUN。
//! - 只监听 127.0.0.1，请求要带上令牌（令牌文件只在本机可读）。
//! - 只启动和自己放在同一目录的 mihomo，不接受客户端传来的程序路径。
//!
//! 用法：
//!   nelah-service install     安装并启动服务（需要管理员）
//!   nelah-service uninstall   停止并删除服务（需要管理员）
//!   nelah-service run         在前台运行（调试用，Linux 上也能跑）

use serde::{Deserialize, Serialize};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::Duration;

#[cfg_attr(not(windows), allow(dead_code))]
const SERVICE_NAME: &str = "NelahService";
const VERSION: &str = env!("CARGO_PKG_VERSION");

fn port() -> u16 {
    std::env::var("NELAH_SERVICE_PORT").ok().and_then(|p| p.parse().ok()).unwrap_or(33211)
}

/// 令牌和日志放的地方：Windows 是 %ProgramData%\Nelah，其他系统可用 NELAH_SERVICE_HOME 指定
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

fn core_exe() -> PathBuf {
    let dir = std::env::current_exe().ok().and_then(|p| p.parent().map(Path::to_path_buf)).unwrap_or_default();
    let name = if cfg!(windows) { "mihomo.exe" } else { "mihomo" };
    dir.join(name)
}

#[derive(Default)]
struct Core {
    child: Option<Child>,
    dir: String,
    config: String,
}

impl Core {
    fn running(&mut self) -> bool {
        match self.child.as_mut().map(|c| c.try_wait()) {
            Some(Ok(None)) => true,
            _ => false,
        }
    }
    fn stop(&mut self) {
        if let Some(mut c) = self.child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
    }
}

#[derive(Serialize)]
struct Status {
    version: &'static str,
    running: bool,
    pid: Option<u32>,
    dir: String,
    config: String,
    core: String,
}

#[derive(Deserialize)]
struct StartReq {
    dir: String,
    config: String,
}

fn status(core: &mut Core) -> Status {
    let running = core.running();
    Status { version: VERSION, running, pid: if running { core.child.as_ref().map(|c| c.id()) } else { None }, dir: core.dir.clone(), config: core.config.clone(), core: core_exe().to_string_lossy().into() }
}

fn start(core: &mut Core, req: StartReq) -> Result<Status, String> {
    let exe = core_exe();
    if !exe.exists() {
        return Err(format!("服务目录里没有内核：{}", exe.display()));
    }
    let dir = PathBuf::from(&req.dir);
    let cfg = PathBuf::from(&req.config);
    if !dir.is_dir() || !cfg.is_file() {
        return Err("内核目录或配置文件不存在".into());
    }
    core.stop();
    let log = std::fs::File::create(dir.join("service-core.log")).map_err(|e| format!("无法写日志：{e}"))?;
    let mut cmd = Command::new(&exe);
    cmd.args(["-d", &req.dir, "-f", &req.config]).stdin(Stdio::null()).stdout(log.try_clone().map_err(|e| e.to_string())?).stderr(log);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    }
    let child = cmd.spawn().map_err(|e| format!("无法启动内核：{e}"))?;
    core.child = Some(child);
    core.dir = req.dir;
    core.config = req.config;
    std::thread::sleep(Duration::from_millis(300));
    if !core.running() {
        let tail = std::fs::read_to_string(dir.join("service-core.log")).unwrap_or_default();
        let tail: Vec<&str> = tail.lines().rev().take(5).collect();
        return Err(format!("内核启动后马上退出了：{}", tail.into_iter().rev().collect::<Vec<_>>().join(" / ")));
    }
    Ok(status(core))
}

fn token() -> String {
    let h = home();
    let _ = std::fs::create_dir_all(&h);
    let p = h.join("service.token");
    if let Ok(t) = std::fs::read_to_string(&p) {
        if t.trim().len() >= 32 {
            return t.trim().to_string();
        }
    }
    use rand::Rng;
    let t: String = rand::thread_rng().sample_iter(&rand::distributions::Alphanumeric).take(40).map(char::from).collect();
    let _ = std::fs::write(&p, &t);
    t
}

fn respond(s: &mut TcpStream, code: u16, body: &str) {
    let reason = match code {
        200 => "OK",
        401 => "Unauthorized",
        404 => "Not Found",
        _ => "Error",
    };
    let _ = write!(s, "HTTP/1.1 {code} {reason}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len());
}

fn handle(mut s: TcpStream, core: &Arc<Mutex<Core>>, tok: &str) {
    let _ = s.set_read_timeout(Some(Duration::from_secs(5)));
    let mut r = BufReader::new(s.try_clone().unwrap());
    let mut line = String::new();
    if r.read_line(&mut line).is_err() {
        return;
    }
    let mut parts = line.split_whitespace();
    let (method, path) = (parts.next().unwrap_or("").to_string(), parts.next().unwrap_or("").to_string());
    let (mut len, mut auth) = (0usize, String::new());
    loop {
        let mut h = String::new();
        if r.read_line(&mut h).is_err() || h.trim().is_empty() {
            break;
        }
        let (k, v) = h.split_once(':').unwrap_or((&h, ""));
        match k.trim().to_ascii_lowercase().as_str() {
            "content-length" => len = v.trim().parse().unwrap_or(0).min(1 << 16),
            "x-token" => auth = v.trim().to_string(),
            _ => {}
        }
    }
    let mut body = vec![0u8; len];
    if len > 0 && r.read_exact(&mut body).is_err() {
        return;
    }
    // 令牌比较不提前返回，避免按时间猜令牌
    let ok = auth.len() == tok.len() && auth.bytes().zip(tok.bytes()).fold(0u8, |a, (x, y)| a | (x ^ y)) == 0;
    if !ok {
        return respond(&mut s, 401, r#"{"error":"令牌不对"}"#);
    }
    let mut c = core.lock().unwrap();
    let out = match (method.as_str(), path.as_str()) {
        ("GET", "/status") => Ok(serde_json::to_string(&status(&mut c)).unwrap()),
        ("POST", "/start") => serde_json::from_slice::<StartReq>(&body).map_err(|e| format!("请求格式不对：{e}")).and_then(|q| start(&mut c, q)).map(|st| serde_json::to_string(&st).unwrap()),
        ("POST", "/stop") => {
            c.stop();
            Ok(serde_json::to_string(&status(&mut c)).unwrap())
        }
        _ => return respond(&mut s, 404, r#"{"error":"没有这个接口"}"#),
    };
    match out {
        Ok(b) => respond(&mut s, 200, &b),
        Err(e) => respond(&mut s, 500, &serde_json::json!({ "error": e }).to_string()),
    }
}

/// 服务主循环；stop 返回 true 时退出并停掉内核
fn serve(stop: impl Fn() -> bool) -> std::io::Result<()> {
    let tok = token();
    let l = TcpListener::bind(("127.0.0.1", port()))?;
    l.set_nonblocking(true)?;
    let core = Arc::new(Mutex::new(Core::default()));
    loop {
        if stop() {
            core.lock().unwrap().stop();
            return Ok(());
        }
        match l.accept() {
            Ok((s, _)) => {
                let _ = s.set_nonblocking(false);
                let (c, t) = (core.clone(), tok.clone());
                std::thread::spawn(move || handle(s, &c, &t));
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => std::thread::sleep(Duration::from_millis(100)),
            Err(_) => std::thread::sleep(Duration::from_millis(100)),
        }
    }
}

#[cfg(windows)]
mod win {
    use super::*;
    use std::ffi::OsString;
    use std::sync::atomic::{AtomicBool, Ordering};
    use windows_service::service::{ServiceAccess, ServiceControl, ServiceControlAccept, ServiceErrorControl, ServiceExitCode, ServiceInfo, ServiceStartType, ServiceState, ServiceStatus, ServiceType};
    use windows_service::service_control_handler::{self, ServiceControlHandlerResult};
    use windows_service::service_manager::{ServiceManager, ServiceManagerAccess};
    use windows_service::{define_windows_service, service_dispatcher};

    static STOP: AtomicBool = AtomicBool::new(false);
    define_windows_service!(ffi_main, service_main);

    fn service_main(_args: Vec<OsString>) {
        let handler = |c| match c {
            ServiceControl::Stop | ServiceControl::Shutdown => {
                STOP.store(true, Ordering::SeqCst);
                ServiceControlHandlerResult::NoError
            }
            ServiceControl::Interrogate => ServiceControlHandlerResult::NoError,
            _ => ServiceControlHandlerResult::NotImplemented,
        };
        let Ok(h) = service_control_handler::register(SERVICE_NAME, handler) else { return };
        let status = |state, accept| ServiceStatus { service_type: ServiceType::OWN_PROCESS, current_state: state, controls_accepted: accept, exit_code: ServiceExitCode::Win32(0), checkpoint: 0, wait_hint: Duration::from_secs(5), process_id: None };
        let _ = h.set_service_status(status(ServiceState::Running, ServiceControlAccept::STOP | ServiceControlAccept::SHUTDOWN));
        let _ = serve(|| STOP.load(Ordering::SeqCst));
        let _ = h.set_service_status(status(ServiceState::Stopped, ServiceControlAccept::empty()));
    }

    pub fn dispatch() -> Result<(), String> {
        service_dispatcher::start(SERVICE_NAME, ffi_main).map_err(|e| e.to_string())
    }

    pub fn install() -> Result<(), String> {
        let m = ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT | ServiceManagerAccess::CREATE_SERVICE).map_err(|e| format!("打开服务管理器失败（需要管理员）：{e}"))?;
        let _ = uninstall();
        let info = ServiceInfo {
            name: SERVICE_NAME.into(),
            display_name: "Nelah 内核服务".into(),
            service_type: ServiceType::OWN_PROCESS,
            start_type: ServiceStartType::AutoStart,
            error_control: ServiceErrorControl::Normal,
            executable_path: std::env::current_exe().map_err(|e| e.to_string())?,
            launch_arguments: vec!["service".into()],
            dependencies: vec![],
            account_name: None,
            account_password: None,
        };
        let s = m.create_service(&info, ServiceAccess::CHANGE_CONFIG | ServiceAccess::START).map_err(|e| format!("创建服务失败：{e}"))?;
        let _ = s.set_description("为 Nelah 托管 mihomo 内核，让 TUN 模式不需要以管理员身份运行客户端。");
        s.start::<&str>(&[]).map_err(|e| format!("启动服务失败：{e}"))
    }

    pub fn uninstall() -> Result<(), String> {
        let m = ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT).map_err(|e| e.to_string())?;
        let s = m.open_service(SERVICE_NAME, ServiceAccess::STOP | ServiceAccess::DELETE | ServiceAccess::QUERY_STATUS).map_err(|e| e.to_string())?;
        let _ = s.stop();
        for _ in 0..50 {
            match s.query_status() {
                Ok(st) if st.current_state == ServiceState::Stopped => break,
                _ => std::thread::sleep(Duration::from_millis(100)),
            }
        }
        s.delete().map_err(|e| e.to_string())
    }
}

fn main() {
    let arg = std::env::args().nth(1).unwrap_or_default();
    let r: Result<(), String> = match arg.as_str() {
        "run" => serve(|| false).map_err(|e| e.to_string()),
        #[cfg(windows)]
        "service" => win::dispatch(),
        #[cfg(windows)]
        "install" => win::install(),
        #[cfg(windows)]
        "uninstall" => win::uninstall(),
        "version" => {
            println!("{VERSION}");
            Ok(())
        }
        _ => Err("用法：nelah-service install | uninstall | run".into()),
    };
    if let Err(e) = r {
        eprintln!("{e}");
        std::process::exit(1);
    }
}
