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

/// PAC 模式：系统用这个地址的 PAC 脚本决定走不走代理（写 AutoConfigURL 并通知系统刷新）
#[cfg(windows)]
pub fn set_pac(enable: bool, url: &str) -> Result<()> {
    use winapi::shared::ntdef::NULL;
    use winapi::um::wininet::{InternetSetOptionA, INTERNET_OPTION_REFRESH, INTERNET_OPTION_SETTINGS_CHANGED};
    use winreg::{enums, RegKey};
    let key = RegKey::predef(enums::HKEY_CURRENT_USER).open_subkey_with_flags(r"SOFTWARE\Microsoft\Windows\CurrentVersion\Internet Settings", enums::KEY_SET_VALUE)?;
    if enable {
        key.set_value("ProxyEnable", &0u32)?;
        key.set_value("AutoConfigURL", &url)?;
    } else {
        let _ = key.delete_value("AutoConfigURL");
    }
    unsafe {
        InternetSetOptionA(NULL, INTERNET_OPTION_SETTINGS_CHANGED, NULL, 0);
        InternetSetOptionA(NULL, INTERNET_OPTION_REFRESH, NULL, 0);
    }
    Ok(())
}

#[cfg(windows)]
pub fn pac_is_ours(url: &str) -> bool {
    use winreg::{enums, RegKey};
    RegKey::predef(enums::HKEY_CURRENT_USER)
        .open_subkey(r"SOFTWARE\Microsoft\Windows\CurrentVersion\Internet Settings")
        .and_then(|k| k.get_value::<String, _>("AutoConfigURL"))
        .map(|v| v == url)
        .unwrap_or(false)
}

#[cfg(not(windows))]
pub fn set_pac(_enable: bool, _url: &str) -> Result<()> {
    anyhow::bail!("系统代理目前只支持 Windows")
}

#[cfg(not(windows))]
pub fn pac_is_ours(_url: &str) -> bool {
    false
}

/// 默认 PAC：局域网和中国大陆常见域名直连，其他走代理
pub const DEFAULT_PAC: &str = r#"function FindProxyForURL(url, host) {
  if (isPlainHostName(host) ||
      shExpMatch(host, "*.local") ||
      isInNet(dnsResolve(host), "10.0.0.0", "255.0.0.0") ||
      isInNet(dnsResolve(host), "172.16.0.0", "255.240.0.0") ||
      isInNet(dnsResolve(host), "192.168.0.0", "255.255.0.0") ||
      isInNet(dnsResolve(host), "127.0.0.0", "255.0.0.0"))
    return "DIRECT";
  return "PROXY %proxy_host%:%mixed-port%; SOCKS5 %proxy_host%:%mixed-port%; DIRECT";
}
"#;
