<p align="center"><img src="app-icon.png" width="96" alt=""></p>

<h1 align="center">Nelah</h1>

<p align="center">一个 Windows 上的 mihomo（Clash Meta）桌面客户端：订阅聚合、节点合并、OpenVPN、连接拓扑。</p>


## 技术栈

| 部分 | 用的是 |
| --- | --- |
| 界面 | 单个 HTML 文件，原生 JavaScript，图表手写 SVG / Canvas，不依赖前端框架 |
| 桌面外壳 | [Tauri 2](https://tauri.app/)（Rust），界面跑在系统自带的 WebView2 |
| 代理内核 | [mihomo](https://github.com/MetaCubeX/mihomo)（Go），客户端通过它的 REST / WebSocket API 控制 |
| 打包 | NSIS / MSI，GitHub Actions 自动构建 |

## 功能

- **自带内核**：打包 mihomo，启动、重启、热重载都由客户端管理；控制端口和密钥每次启动随机生成，只监听 127.0.0.1。
- **配置文件**：添加订阅链接或导入本地 YAML；读取 `subscription-userinfo` 显示已用、总量和到期时间；按订阅给的 `profile-update-interval`（默认 12 小时）自动更新；直连下载失败时经本机代理再试一次。
- **OpenVPN**：导入 `.ovpn` 文件，由内置 mihomo 的 `openvpn` 出站直接连接，不用另装 OpenVPN 客户端。支持证书登录、账号密码登录（或两者都要）、UDP / TCP、tls-auth / tls-crypt / tls-crypt-v2、AES-GCM / AES-CBC / CHACHA20-POLY1305。启用的配置会放进「OpenVPN」组并挂到第一个手动选择组里；和订阅节点重名时自动加序号。内核拒绝时自动回滚。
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
| `core/config.yaml` | 实际交给内核的配置（由配置文件 + 客户端设置生成，每次都会覆盖） |
| `core/` | 内核工作目录（GEO 数据、provider 缓存、cache.db） |

客户端会改写配置文件里的这些字段：`mixed-port`、`allow-lan`、`ipv6`、`log-level`、`mode`、`external-controller`、`secret`、`tun`；并去掉 `port`、`socks-port`、`redir-port`、`tproxy-port`、`external-ui`，统一走混合端口（默认 7897）。

## 已知限制

- TUN 需要管理员权限，暂时没有做后台服务模式。
- OpenVPN 只支持 `dev tun`；证书必须内嵌在 `.ovpn` 里（不支持引用外部文件和 pkcs12）；`compress` 只支持 stub / lzo；服务器推送的路由不会改系统路由表，流量按规则走。
- 只打包了 x64；内核用的是 `compatible` 版本，老 CPU 也能跑。
- 订阅必须是 Clash / mihomo 格式；返回 V2Ray / Base64 节点列表时会提示换链接。

## 许可

内置的 Inter 字体使用 SIL Open Font License 1.1，见 `src/fonts/Inter-OFL.txt`。mihomo 使用 GPL-3.0，构建时从官方 Releases 下载。
