//! Windows 系统代理（写 Internet 设置并通知系统刷新）。

use anyhow::Result;

#[cfg(windows)]
pub fn set(enable: bool, port: u16, bypass: &str) -> Result<()> {
    let sp = ::sysproxy::Sysproxy {
        enable,
        host: "127.0.0.1".into(),
        port,
        bypass: bypass.to_string(),
    };
    sp.set_system_proxy().map_err(|e| anyhow::anyhow!("设置系统代理失败：{e:?}"))
}

/// 读取当前系统代理，判断是不是指向本客户端。
#[cfg(windows)]
pub fn is_ours(port: u16) -> bool {
    match ::sysproxy::Sysproxy::get_system_proxy() {
        Ok(sp) => sp.enable && sp.port == port && (sp.host == "127.0.0.1" || sp.host == "localhost"),
        Err(_) => false,
    }
}

#[cfg(not(windows))]
pub fn set(_enable: bool, _port: u16, _bypass: &str) -> Result<()> {
    anyhow::bail!("系统代理目前只支持 Windows")
}

#[cfg(not(windows))]
pub fn is_ours(_port: u16) -> bool {
    false
}
