<p align="center"><img src="app-icon.png" width="96" alt=""></p>

<h1 align="center">Nelah</h1>

<p align="center">基于 mihomo（Clash Meta）的代理客户端：Windows 桌面版 + Android 版。订阅聚合、覆写、链式代理、OpenVPN、连接拓扑。</p>


## 技术栈

| 部分 | 用的是 |
| --- | --- |
| 界面 | 单个 HTML 文件，原生 JavaScript，图表手写 SVG / Canvas，不依赖前端框架 |
| 桌面外壳 | [Tauri 2](https://tauri.app/)（Rust），界面跑在系统自带的 WebView2 |
| 代理内核 | [mihomo](https://github.com/MetaCubeX/mihomo)（Go），客户端通过它的 REST / WebSocket API 控制 |
| 内核服务 | `service/`，Rust 写的 Windows 服务，以系统权限托管内核（TUN 服务模式） |
| Android | `android/`，Kotlin + Jetpack Compose；内核是 Android 版 mihomo 可执行文件，经 C 写的小启动器把 VpnService 的 tun fd 交给它；Root TUN 模式用 su 运行 |
| 打包 | NSIS / MSI / APK，GitHub Actions 自动构建 |

## 功能

- **自带内核**：打包 mihomo，启动、重启、热重载都由客户端管理；控制端口和密钥每次启动随机生成，只监听 127.0.0.1。
- **配置文件**：添加订阅链接或导入本地 YAML；读取 `subscription-userinfo` 显示已用、总量和到期时间；按订阅给的 `profile-update-interval`（默认 12 小时）自动更新；直连下载失败时经本机代理再试一次。
- **OpenVPN**：导入 `.ovpn` 文件，由内置 mihomo 的 `openvpn` 出站直接连接，不用另装 OpenVPN 客户端。支持证书登录、账号密码登录（或两者都要）、UDP / TCP、tls-auth / tls-crypt / tls-crypt-v2、AES-GCM / AES-CBC / CHACHA20-POLY1305。启用的配置会放进「OpenVPN」组并挂到第一个手动选择组里；和订阅节点重名时自动加序号。内核拒绝时自动回滚。
- **覆写（Merge / Script）**：和 Clash Verge Rev 一样的用法。Merge 支持 `prepend-/append-/delete-` 加 `rules`、`proxies`、`proxy-groups`，其余字段深合并；Script 写 `function main(config, profileName)`，在内置 QuickJS 里运行（限时 3 秒）。可以作用于全局或某一个订阅，能调顺序、单独停用；某一条出错只跳过它，错误写进日志。能查看最终交给内核的运行配置。
- **可视化编辑**：每个订阅的「节点与规则」：加规则（类型 / 值 / 策略 / 放最前或最后）、删订阅里的规则；贴分享链接（ss / trojan / vless 含 reality / vmess / hysteria2 / socks5 / http）加节点；勾选成员建代理组。存成这个订阅专属的一条 Merge，订阅更新后依然有效。
- **链式代理**：自定义多跳顺序（OpenVPN、订阅节点、代理组都能当第 1 跳），用 mihomo 的 `dialer-proxy` 生成，放进「链式代理」组并挂到 MATCH 规则指向的主代理组；连接拓扑把每一跳画出来。
- **TUN 服务模式**：装一次 `nelah-service`（需要确认一次管理员授权），之后内核以系统权限运行，开 TUN 不用再以管理员身份打开客户端；服务里的内核退出时界面会提示。
- **系统代理守卫 / PAC**：系统代理被别的软件改掉后按间隔自动恢复；可改用 PAC 脚本（本机 33331 端口提供，可自定义）。
- **WebDAV 备份**：设置、订阅、覆写、链式代理、OpenVPN 一键备份到坚果云 / Nextcloud 等，列表里一键恢复或删除；恢复时保留本机的 WebDAV 账号。
- **全局快捷键**：打开 / 隐藏窗口、开关系统代理、开关 TUN、切换规则 / 全局 / 直连模式。
- **节点国旗**：按节点名里的地区自动加国旗（Windows 自带字体没有国旗，内置了 Twemoji 国旗字体）。
- **网站测试 / 出口 IP**：首页测 Google、YouTube、GitHub、OpenAI、Claude 等（按规则分流），显示出口 IP、地区、运营商（IP 默认打码）。
- **系统代理**：一键开关 Windows 系统代理，可改绕过列表；退出客户端时自动恢复（只在系统代理仍指向本客户端时才关）。
- **TUN 模式**：开关后自动补全 DNS 配置。需要以管理员身份运行客户端。
- **托盘**：系统代理、TUN、代理模式、重启内核、退出；左键单击打开主界面；关闭窗口时默认缩到托盘。
- **开机自启**：可选自启时只留在托盘。
- **面板**：首页卡片（订阅用量环形图、当前节点、网络设置、代理模式、流量统计）、代理组（可折叠）和测速、订阅流量汇总、节点按地区合并、多订阅合成一份配置、连接（详情、已关闭、断开、统计）、连接拓扑（来源 → 进程 → 规则 → 代理组 → 出站）、规则和规则集、日志、DNS 查询。
- **性能**：连接列表虚拟滚动（几千个连接也只画可见的几十行），日志增量插入，窗口隐藏时停止渲染，自带 Inter 字体不依赖外网。
- **GEO 数据**：安装包自带 geoip / geosite / mmdb，首次启动不用去 GitHub 下载；之后走 jsDelivr 镜像更新。

## 构建（GitHub Actions）

1. 推送到 `main` 后，Actions 里的「构建 Windows 安装包」会自动运行：下载 mihomo（版本见 workflow 里的 `MIHOMO_VERSION`）和 GEO 数据，跑单元测试，打出 NSIS（`.exe`）和 MSI 两种安装包。
2. 在这次运行的 Artifacts 里下载 `Nelah-windows-x64`。
3. 推送 `v0.1.8` 这样的标签时，安装包会自动发到 Releases。

## Android 版

- 界面和桌面版同一套设计：灰色暗色 / 浅色跟随系统、主色 #1A4BE0、直角、Inter 字体。
- 首页：左侧大字时钟 + 导航；大卡片显示实时上下行、出口 IP（打码）；下面是当前节点（自动识别国旗）、延迟和模式切换；图片可以换成自己的，默认是原创图案。
- 连接：活动连接列表（可单独断开）和连接拓扑（规则 → 代理组 → 出站，可加上应用）。
- 两种接管方式：**VPN**（不需要 root）和 **Root TUN**（su 运行内核，内核自建 TUN，可开自动路由 / 严格路由 / 自动重定向、改接口名、分应用不走代理）。
- 网络设置：绕过私有网络、DNS 劫持、IPv6、协议栈、MTU、不走代理的应用、局域网连接。
- **HyperOS 超级岛**：小米 HyperOS 3 上显示代理状态和实时流量；点超级岛回到退出前的页面，点普通代理通知直达首页。不支持的手机自动只用普通通知。
- 下拉快捷开关、`clash://install-config?url=` 一键导入订阅。
- 只打包 arm64-v8a；最低 Android 8.0。

构建：先把 Android 版 mihomo 编成 `android/app/src/main/jniLibs/arm64-v8a/libmihomo.so`（见 workflow），再 `cd android && ./gradlew assembleRelease`。`./gradlew testDebugUnitTest` 会跑逻辑测试并在 `app/build/shots/` 生成界面截图。

## 本地开发（Windows）

需要 Rust（stable）、Node.js 20+，Windows 10/11 自带 WebView2。

```powershell
npm install
# 把 mihomo 放到 src-tauri/binaries/mihomo-x86_64-pc-windows-msvc.exe
# （可选）把 geoip.dat、geosite.dat、country.mmdb、GeoLite2-ASN.mmdb 放到 src-tauri/resources/geo/
npx tauri dev
```

## 文件位置

数据目录：`%APPDATA%\com.acnekot.nelah\`（从旧版 NekoBoard 升级时，第一次启动会自动把配置、订阅和 OpenVPN 复制过来）

| 路径 | 内容 |
| --- | --- |
| `settings.json` | 客户端设置 |
| `profiles.json` / `profiles/*.yaml` | 配置文件列表和内容 |
| `openvpn.json` | OpenVPN 配置（含证书、私钥和密码，请勿外传） |
| `overrides.json` | 覆写（含可视化编辑） |
| `chains.json` | 链式代理 |
| `core/config.yaml` | 实际交给内核的配置（由配置文件 + 客户端设置生成，每次都会覆盖） |
| `core/` | 内核工作目录（GEO 数据、provider 缓存、cache.db） |

客户端会改写配置文件里的这些字段：`mixed-port`、`allow-lan`、`ipv6`、`log-level`、`mode`、`external-controller`、`secret`、`tun`；并去掉 `port`、`socks-port`、`redir-port`、`tproxy-port`、`external-ui`，统一走混合端口（默认 7897）。

## 已知限制

- TUN 需要管理员权限，或者装一次内核服务（设置 → 服务模式）。
- 链式代理后面几跳要是具体节点；来自 proxy-providers 的节点暂时不能当中间跳。
- 国旗字体：Twemoji Country Flags（图案 CC-BY 4.0，代码 MIT），Inter 字体：OFL。
- Android 版暂时没有覆写、链式代理和 OpenVPN，这几样只在桌面版。
- OpenVPN 只支持 `dev tun`；证书必须内嵌在 `.ovpn` 里（不支持引用外部文件和 pkcs12）；`compress` 只支持 stub / lzo；服务器推送的路由不会改系统路由表，流量按规则走。
- 只打包了 x64；内核用的是 `compatible` 版本，老 CPU 也能跑。
- 订阅必须是 Clash / mihomo 格式；返回 V2Ray / Base64 节点列表时会提示换链接。

## 许可

内置的 Inter 字体使用 SIL Open Font License 1.1，见 `src/fonts/Inter-OFL.txt`。mihomo 使用 GPL-3.0，构建时从官方 Releases 下载。
