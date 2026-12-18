# TunClash · mihomo 透明代理

[![CI](https://github.com/De4869/tunclash/actions/workflows/ci.yml/badge.svg)](https://github.com/De4869/tunclash/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/De4869/tunclash)](https://github.com/De4869/tunclash/releases)
![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84)
![License](https://img.shields.io/badge/license-MIT-blue)

面向 **已 Root 安卓设备**（KernelSU / Magisk / APatch / SukiSU）的 mihomo 透明代理方案：
**原生 Compose 控制面板 + mihomo（Clash.Meta）内核 + Root 级 TUN 全局接管**。不占用系统 VPN 槽位，状态栏不出现 VPN 图标，也不会触发多数应用的 VPN 检测。

> **设计初衷**：借鉴了 [MagicNet](https://github.com/LIghtJUNction/MagicNet) 与 [NetProxy-Magisk](https://github.com/Fanju6/NetProxy-Magisk) 的 Root 级 TUN 思路，直接采用 **mihomo（Clash.Meta）内核** 原生解析 Clash 订阅与主流分享链接，并将订阅聚合、节点测速、规则中心、连接排查、切网恢复与独立模块 WebUI 整合到同一套轻量运行时中。

---

## 界面预览

| 首页总览 | 节点与测速 | 活跃连接 | 规则中心 |
| :---: | :---: | :---: | :---: |
| <img src="docs/img/home.png" width="210" alt="首页：连接状态、实时流量、节点与快捷操作"> | <img src="docs/img/nodes.png" width="210" alt="节点：策略组、延迟排序与测速"> | <img src="docs/img/connections.png" width="210" alt="活跃连接：分流筛选、规则命中与单条断开"> | <img src="docs/img/rules.png" width="210" alt="规则中心：最终生效规则与自定义规则"> |

| 平台检测 | 内核日志 | 运行诊断 | 模块 WebUI |
| :---: | :---: | :---: | :---: |
| <img src="docs/img/platform-test.png" width="210" alt="平台检测：出口 IP 脱敏与 10 个常用服务探测"> | <img src="docs/img/logs.png" width="210" alt="内核日志：实时流、级别筛选与搜索"> | <img src="docs/img/diagnostics.png" width="210" alt="运行诊断：网卡绑定、策略路由与冲突检测"> | <img src="docs/img/webui.png" width="210" alt="模块 WebUI：独立运行、深浅双色"> |

> 以上截图基于 `v1.6.1` 实机采集，已裁去系统状态栏并对节点名、订阅名及 ASN 做了脱敏处理，不含任何订阅地址与真实出口 IP。

---

## 1. 核心特性

| 能力 | 说明 |
|---|---|
| **mihomo 内核** | arm64 内核随构建拉取最新 release（当前 v1.19.x），支持 VMess / VLESS / Trojan / SS / Hysteria2 / TUIC / AnyTLS / WireGuard 等主流协议，可在 App 或 WebUI 内一键在线升级并支持失败自动回滚 |
| **无 VPN 槽位** | 直接通过 `/dev/net/tun` + Linux 策略路由（table 2022）接管流量，不创建 `VpnService`，不显示系统 VPN 图标 |
| **切网无感恢复** | 优先采用零延迟标记出站路由（`routing-mark` + `pref 8920` 跳过代理表直达系统默认路由，特殊 ROM 自动回退显式绑定网卡），搭配 `netwatch` 与 `NetworkCallback` 双向联动：Wi-Fi ⇄ 5G / 基站切换瞬间零延迟跟随新网卡并清理旧连接，有状态协议（Hysteria2 / TUIC / AnyTLS / WireGuard / SSH）定向软重载；同时放行系统备选网卡连通性探测，支持 Android 16+ 原生灵动岛 / 实时胶囊（澎湃超级岛、ColorOS 流体云等）与旧版跨应用悬浮胶囊 |
| **订阅导入与定时更新** | 支持 Clash 订阅链接（http / https，自动识别 YAML / base64 分享链接）、多行粘贴节点链接、本地 YAML；支持自签名 / 内网 HTTPS 证书跳过校验；内置原生 `JobScheduler` 定时静默更新订阅（默认每 24 小时，内容未变不热重载不断流，重启续期），下载与生成配置前均经 `mihomo -t` 预校验，防止异常配置弄挂代理 |
| **节点整合** | 多个订阅一键合并，按 `类型+服务器+端口+凭据` 去重、重名自动消歧，自动按地区分组（港/台/日/新/美…）；支持关键词过滤（内置过滤「剩余流量 / 官网 / 试用」等非节点条目预设） |
| **自动选优与异常自切** | 并发逐个测试叶子节点延迟（可取消、带实时进度），兼容第三方自定义主策略组名；提供 ♻️自动选择 / 🔯故障转移 / ⚖️负载均衡 策略组；内置「节点异常自动切换」，仅在检测到当前代理节点连续拨号失败且二次探测确认失效时，自动过滤信息假节点并优先切换同地区最快节点（仅断开坏节点连接，不打断国内直连），全节点失效且直连正常时自动联动拉取最新订阅 |
| **平台检测** | 一键并行探测 Google / YouTube / ChatGPT / GitHub / Netflix / Telegram / X / Spotify / Instagram / 百度（直连），展示出口信息（支持隐私遮罩）与各平台延迟 |
| **热点 / USB 共享** | 开启代理后自动识别手机热点、USB 与蓝牙共享网卡，默认将下挂设备流量透明接入代理（含 DNS 防污染与 IPv6 快速回退），也可在「设置 → 网络」切换为绕过直连或关闭 |
| **在线广告规则** | 内置 `GEOSITE,category-ads-all`，支持导入任意 mihomo `rule-provider`（内置 AWAvenue 秋风 / anti-AD / ACL4SSR 预设），支持定时更新；同时兼容开源 Root 去广告模块 [ADBlocker](https://github.com/lihenggui/ADBlocker) 共存运行 |
| **不重启启停与热重载** | 暂停 / 恢复仅通过 `PATCH /configs` 切换运行模式，内核不退出；换订阅、改 DNS、改分应用名单、改规则与 IPv6 开关均通过 `PUT /configs` 热重载生效 |
| **场景策略** | 按 Wi-Fi 名称（SSID）自动切换模式（Android 12+ 位置信息 + Root 兜底读取，支持一键把当前 Wi-Fi 加入白/黑名单）：黑名单走直连、白名单走代理；非 Wi-Fi 支持规则 / 全局 / 直连三选一；修改策略不断流 |
| **自动化** | 在设置中开启「允许外部控制」后，支持 `tunclash://start|stop|pause|resume|switch?mode=` 深链与 `com.mihomo.tproxy.action.AUTOMATION` 广播，便于 Tasker / MacroDroid 联动（默认关闭） |
| **连接管理** | 实时连接支持全部 / 代理 / 直连切换以及按应用、UID、域名、IP、规则关键字搜索，支持单条或全部断开，展开后可一键「应用走代理」或「域名加规则」 |
| **规则中心** | 可从「设置 → 代理 → 规则中心」或「活跃连接右上角」进入，查看最终生效规则、来源与匹配顺序，支持手动新增、置顶/置底与删除自定义规则，修改前先 `mihomo -t` 校验再热重载 |
| **运行诊断** | 一键采集应用与内核版本、Android 当前网络与内核出站路由模式、TUN 协议栈、table 2022 策略规则数、冲突 TUN 设备、`ADBlocker` 共存范围、`ctl.sh` 校验值与回滚备份状态，支持一键复制不含订阅与凭据的排查报告 |
| **分流与业务分组** | 内置 GEOSITE / GEOIP 智能分流、全局代理、全局直连；可视化分应用黑白名单（TUN 层 `include-uid` / `exclude-uid`）；内置 AI / 流媒体 / Telegram / 游戏 / Apple / Microsoft 业务分组 |
| **Google Play 兼容** | Play 下载 CDN（`xn--ngstr-lra8j.com` / `gvt1.com` / `gvt2.com` / `dl.google.com`）自动适配当前订阅主策略组；IPv6 关闭时 TUN 保持双栈，仅在 TUN 出口定向拒绝 IPv6，不影响电话与短信（VoLTE / IMS） |
| **开机自启与后台保活** | 写入 `/data/adb/service.d/99-mihomo-tproxy.sh`，等待默认路由就绪后拉起内核（最多重试 3 次）；支持一键开启后台电池无限制与通知栏快捷磁贴启停 |
| **模块化 + WebUI** | 附带 KernelSU / Magisk 模块（可选），与 App 共用 `/data/adb/mihomo_tproxy` 运行时；模块自带独立 WebUI（概览 / 节点 / 订阅 / 日志），与 App 双向同步运行与暂停状态 |
| **外观与日志** | Material 3 Expressive 动态配色，跟随系统 / 深色 / 浅色三档，配备自适应矢量图标（支持 Android 13+ 单色主题图标）；实时日志流支持级别筛选、关键字搜索与一键复制 |

---

## 2. 目录结构

```text
tunclash/
├─ Android/       App 源码（Kotlin + Jetpack Compose + Material 3）
├─ module/        KernelSU / Magisk 模块（含独立 WebUI：webroot/index.html）
├─ scripts/       fetch-deps.sh（拉取内核与 geo）、set-repo.sh、check-docs.sh、bench-net-switch.ps1
├─ docs/          测试记录与演示截图
└─ .github/       CI、Release、Issue 模板、Dependabot
```

---

## 3. 安装与上手

### 3.1 下载

发布产物位于 [Releases](https://github.com/De4869/tunclash/releases) 页面：

| 文件 | 用途 |
|---|---|
| `TunClash-v1.6.8.apk` | Android 控制面板 App（内置一键安装内核与脚本） |
| `TunClash-Module-v1.6.8.zip` | KernelSU / Magisk 模块（可选，含独立 WebUI，可脱离 App 运行） |

### 3.2 只装 App（推荐）

```bash
adb install -r TunClash-v1.6.8.apk
```

1. 打开 App，在 KernelSU / Magisk 弹窗中授予 Root 权限（勾选记住）。
2. 首次启动会自动将内核、geo 数据库与控制脚本释放到 `/data/adb/mihomo_tproxy`（约 5 秒）。
3. 进入「订阅」→ 右上角 **+** → 粘贴订阅链接或节点分享链接 → 添加。
4. 回到首页 → 点击大圆环开关 → 代理立即生效。

### 3.3 安装模块（可选）

```bash
adb push TunClash-Module-v1.6.8.zip /data/local/tmp/
adb shell su -c "ksud module install /data/local/tmp/TunClash-Module-v1.6.8.zip"
```

模块负责释放内核 / geo / `ctl.sh` 脚本、按 `/data/adb/mihomo_tproxy/auto_start` 开机拉起内核并提供 KernelSU WebUI；与 App 共用同一套运行时目录，状态双向同步。

> **IPv6 与 Google Play 说明**：
> - 「IPv6」开关关闭时（默认），TUN 仍保持双栈（含 IPv6 地址与路由），但内核规则 `IP-CIDR6,::/0,REJECT` 与仅针对 TUN 出口（`-o mihomo0`）的定向 `ip6tables` 拒绝规则会让应用快速回落至 IPv4，**不在系统层全局封锁 IPv6**，蜂窝网卡上的 VoLTE / IMS 通话与短信完全不受影响；热重载切换 IPv6 开关时会自动同步。
> - 开启 IPv6 走代理需确保所选节点本身支持 IPv6；若节点不支持，Google Play 等应用可能一直停在「等待中」。
> - 内置规则已将 `xn--ngstr-lra8j.com`、`gvt1.com`、`gvt2.com`、`dl.google.com` 置前并自动指向当前订阅主策略组，避免 Google Play 下载卡在 0%。

---

## 4. 使用要点

- **大圆环开关**：启动 / 暂停代理。暂停时内核保持运行（状态为「已暂停」），系统路由与流量恢复直连；再次点击即可秒级恢复。
- **首页模式条**：规则 / 全局 / 直连，通过 `PATCH /configs` 即时生效，不重启内核。
- **节点页与测速**：节点页「全部测速」并发测试当前策略组所有叶子节点且不改变当前选中项；首页「一键测速」会自动切换到最快可用节点；点击任意延迟徽章可单测该节点。
- **订阅整合**：「订阅 → 整合全部节点」将多个订阅合并去重并按地区分组，生成一份独立的「聚合节点」配置。
- **分应用代理**：「设置 → 分应用代理」支持黑名单（选中应用直连）与白名单（仅选中应用走代理），通过 TUN 层 `include-uid` / `exclude-uid` 生效并热重载。
- **平台检测**：「首页 → 平台检测」并行探测 10 个常用平台连通性与延迟，支持一键遮罩出口 IP。
- **场景策略**：「设置 → 场景策略」按 Wi-Fi SSID 自动切换模式，支持一键加入当前 Wi-Fi 到名单；非 Wi-Fi 支持规则 / 全局 / 直连三选一。修改策略实时生效且不断流，手动在首页切换模式会临时优先，待切换网络或更新策略后恢复自动。
- **连接管理**：首页点击「活跃连接」进入，可按全部 / 代理 / 直连及关键词筛选，展开任意连接后支持「应用走代理」或「域名加规则」。
- **规则中心**：可从「设置 → 代理 → 规则中心」或「活跃连接右上角」进入，查看最终生效规则与来源，支持手动新增自定义规则并置顶 / 置底。
- **运行诊断**：「设置 → 诊断」一键核对内核绑定网卡、策略路由数量与冲突 TUN，并可复制脱敏后的排查报告。
- **外部控制**：「设置 → 允许外部控制」默认关闭；开启后可供 Tasker / MacroDroid 等自动化工具通过深链或广播控制代理。
- **开机自启**：「设置 → 开机自启」写入 `/data/adb/service.d/99-mihomo-tproxy.sh`，等待系统默认路由就绪后再拉起内核。

---

## 5. 技术方案

```text
App（普通 uid） ──su──▶ /data/adb/mihomo_tproxy/ctl.sh（root 守护 + netwatch）
                                  │
              /data/adb/mihomo_tproxy/bin/mihomo -d ... -f data/config.yaml
                                  │
         ┌────────────────────────┴─────────────────────────────┐
         │ TUN 网卡 mihomo0（198.18.0.1/30，Mixed 栈）           │
         │ auto-route：ip rule pref 9000/9001 → table 2022      │
         │ DNS：dns-hijack any:53 → fake-ip 198.18.0.0/16       │
         │ 切网恢复：routing-mark 零延迟路由 + 旧连接清理 + 软重载 │
         └────────────────────────┬─────────────────────────────┘
                                  │ 规则（GEOSITE / GEOIP / RULE-SET）+ UID 分应用
                            代理节点 / DIRECT
```

核心机制：

1. **不占 VPN 槽位**：root 进程直接操作 `/dev/net/tun`，mihomo 通过 sing-tun `auto-route` 在优先级 9000/9001（早于 Android 默认路由规则）插入策略路由，将新建连接导入 table 2022 → `default dev mihomo0`。
2. **防回环、零延迟切网与自动兜底**：关闭内核内置 `auto-detect-interface: false` 以避免 Android VoLTE / IMS 专网网卡变动劫持出站；为内核出站打标 `routing-mark: 16777216`（`0x1000000`）并在内核策略路由表前置 `pref 8920 goto 9010`，使内核自身出站与 DNS 查询直接跳过 `table 2022`、零延迟跟随 Android Netd 实时默认网络（Android 12+ `pref 31000` / Android 8–11 `pref 22000`），彻底消除切网瞬间的 `SO_BINDTODEVICE` 失联窗口（极少数定制系统无标准 Netd 路由时自动回退显式 `interface-name` 绑定）。同时由 `ctl.sh netwatch` 与 App `NetworkCallback` 在切网后清理旧连接、放行系统备选网卡探测，并在使用 Hysteria2 / TUIC / AnyTLS / WireGuard / SSH 等有状态协议时定向触发 `PUT /configs?force=false` 软重载重建传输池。
3. **DNS 防泄漏**：`dns-hijack: any:53` + Fake-IP，统一接管应用与 netd 发起的 DNS 查询；`direct-nameserver-follow-policy: false` 确保直连域名解析不受代理策略干扰。
4. **安全校验与热重载**：App 合成配置与模块 `gen.sh` 均先通过 `mihomo -t` 校验配置合法性，再写入 `/data/adb/mihomo_tproxy/data/config.yaml` 并调用 `PUT /configs` 热重载，失败时自动保留原配置不中断现有代理。
5. **异常退出兜底**：`ctl.sh` 守护内核进程退出状态，意外崩溃后自动执行策略路由与 `ip6tables` 清理，避免设备断网。

---

## 6. 从源码构建

```bash
bash scripts/fetch-deps.sh          # 下载 mihomo 内核与 geo 数据库
cd Android && ./gradlew assembleDebug
```

构建依赖：JDK 17（或 JDK 21）、Android SDK（`compileSdk 36` / `minSdk 26`），并在 `Android/local.properties` 中通过 `sdk.dir` 指定本机 Android SDK 路径。

---

## 7. 常见问题

**Q：切 Wi-Fi / 5G 后状态显示已连接，但网页转圈或没流量？**
`v1.6.8` 已升级为零延迟标记出站路由并配合底层切网监听与有状态协议软重载，通常切网瞬间即可恢复连通。若持续不通，请进入「设置 → 诊断」核对「内核出站路由」与「TUN 协议栈」（推荐 `Mixed`）、是否存在其它冲突 TUN 设备，或在节点页测速确认上游节点本身可用。

**Q：节点列表空白或内核启动失败？**
常见于订阅内包含非法 YAML 转义（如双引号内的 `\_`）或重名节点。TunClash 在合成配置时会统一规范节点名称与策略组引用，并在切换配置前先用 `mihomo -t` 预校验；校验不通过会保留旧配置并在界面给出报错，不会弄挂当前代理。

**Q：连不上 / 打开网页转圈怎么排查？**
1. 打开「日志」页查看是否存在报错或节点拨号超时。
2. 进入「节点」页点击「全部测速」，确认所选节点本身可达。
3. 进入「设置 → 诊断」检查策略路由数量、绑定网卡与其它 TUN 设备冲突。

**Q：内网 / 自签名证书订阅导入失败？**
- `http://` 订阅已直接支持，`https://` 正常证书无需额外配置。
- 自签名证书的 `https://` 订阅：可在「设置 → 网络 → 跳过订阅证书校验」或 WebUI 订阅页对应开关中开启（仅作用于订阅下载，不影响节点 TLS 校验，默认关闭）。

**Q：想更彻底地拦截应用内 / 开屏广告，可以搭配 ADBlocker 吗？**
可以。TunClash 内置广告拦截（默认关闭）负责轻量的域名级拦截；如需更深度的 HTTP/HTTPS 级应用去广告，推荐搭配开源 Root 模块 **[ADBlocker](https://github.com/lihenggui/ADBlocker)**（作者 [@lihenggui](https://github.com/lihenggui)）使用。两者机制互补、可直接共存，TunClash 已自动识别 `ADBlocker`（`abd_dns`）并在「设置 → 诊断」中展示共存状态。**共存建议**：由于 ADBlocker 的 HTTPS 过滤会触发强证书校验（SSL Pinning）应用的连接拒绝，建议在 ADBlocker 中设为「仅对自选应用生效」，或在黑名单中排除微信、抖音、银行类应用及 TunClash 本身，避免图片加载失败或偶发断流。

**Q：与其它 VPN / 代理 App 冲突吗？**
本方案不占系统 VPN 槽位，但其它 VPN 开启后会抢占系统路由导致流量无法进入 `mihomo0`。使用前请关闭其它代理 / VPN 类应用。

**Q：App 被杀后台后代理还会运行吗？**
会。内核运行在独立的 root 进程中，不受 App 生命周期影响；重新打开 App 或模块 WebUI 会实时同步当前运行状态。

**Q：如何彻底卸载？**
在 App 内点击「设置 → 停止内核」，执行：

```bash
adb shell su -c "rm -rf /data/adb/mihomo_tproxy /data/adb/service.d/99-mihomo-tproxy.sh"
```

随后正常卸载 App（如安装了 KernelSU / Magisk 模块，在管理器中一并移除即可）。

---

## 8. 已知限制

- 仅打包 **arm64-v8a** 内核（覆盖绝大多数现役安卓设备）。
- IPv6 默认关闭（TUN 双栈 + 定向拒绝应用 IPv6，不影响电话 / IMS）；如需代理 IPv6 可在设置中手动开启（前提是节点支持 IPv6）。
- UDP / QUIC 代理能力取决于上游节点是否开启 UDP 转发。
- 需要 Root 权限；未 Root 设备请使用 ClashMetaForAndroid 等基于 `VpnService` 的客户端。

---

## 9. 不装 App 也能用：模块 + WebUI

模块自带独立 WebUI（在 KernelSU / SukiSU 管理器「模块」页中点击 TunClash 卡片上的 WebUI 入口打开），与 App 共用 `/data/adb/mihomo_tproxy` 运行时，运行与暂停状态双向同步。

WebUI 能力：

- **概览**：运行状态、零延迟出站路由与 TUN 协议栈展示、上下行速率与累计流量、模式切换（规则 / 全局 / 直连）、启动 / 暂停 / 重启 / 刷新网络 / 在线更新内核，以及与 App 双向同步的**节点异常自切**、**订阅定时更新**与**热点 / USB 共享**开关；支持一键进入**活跃连接**与**运行诊断**
- **活跃连接**：查看实时活跃连接、按全部 / 代理 / 直连及域名 / IP / 应用 / 规则关键字筛选、显示应用进程名与出站链路，支持单条或全部断开
- **运行诊断**：采集模块与内核版本、出站路由模式、TUN 协议栈、热点共享、IPv6 隧道拦截、table 2022 策略规则数、冲突 TUN、ADBlocker 共存范围提醒与最近配置校验结果，支持一键复制脱敏排查报告
- **节点**：策略组切换、节点搜索、按延迟排序、点选切换、整组并发测速（HTTPS 8 秒超时）
- **订阅**：支持 Clash YAML 与主流分享链接订阅（`vless://` / `vmess://` / `trojan://` / `ss://` / `hysteria2://` / `tuic://` / `anytls://`），支持后台定时自动更新与内容未变免重载，校验失败时展示具体报错并保留原配置，支持多订阅 provider 汇总、自签名证书跳过校验、单条删除与全部更新
- **日志**：实时查看内核日志，每 3 秒自动刷新
- **主题**：右上角 ☾ / ☀ 切换深色与浅色主题并持久化记忆

模块独立运行时核心文件：

```text
/data/adb/mihomo_tproxy/
├─ subs.list          # 订阅列表：名称|URL
├─ secret             # 外部控制 API 密钥
├─ gen.sh             # 从 subs.list + data/subN.yaml 生成并校验 config.yaml
├─ ctl.sh             # 启停、状态查询、零延迟切网守护、纯模块节点自切与定时更新
├─ update_core.sh     # 在线升级内核（带自动回滚）
└─ data/subN.yaml     # 各订阅下载后的 provider 配置
```

### 能力边界：WebUI 与 App 对比

WebUI 基于「网页 + Shell + REST API」，轻量且无需安装客户端；涉及安卓系统权限或深度交互的能力由 App 提供：

| 功能 | WebUI | App |
|---|---|---|
| 启停 / 暂停、切模式、切节点、测速、刷新网络 | ✅ | ✅ |
| 实时状态、零延迟出站路由展示、上下行速率与累计流量、内核日志 | ✅ | ✅ |
| Clash YAML / 分享链接订阅管理、定时自动更新、校验报错提示与内核在线更新 | ✅ | ✅ |
| **热点 / USB 共享策略切换与节点异常自动切换** | ✅ | ✅ |
| **活跃连接查看、筛选、应用识别与单条 / 全部断开** | ✅ | ✅（另支持一键应用走代理 / 域名加规则） |
| **运行诊断与脱敏排查报告一键复制** | ✅ | ✅（另含电池策略与切网通道检测） |
| **多订阅聚合去重与地区自动分组** | ❌（按 provider 汇总） | ✅ |
| **规则中心与可视化分应用黑白名单（UID 级）** | ❌ | ✅ |
| **在线广告规则源管理（条数 / 更新时间 / 定时更新）** | ❌ | ✅ |
| **平台检测与场景策略（按 Wi-Fi SSID 自动切换模式）** | ❌ | ✅ |
| **开机自启、后台电池无限制、上岛 / 悬浮切网提醒与快捷磁贴** | ❌ | ✅ |

**搭配建议**：

1. 需要聚合节点、分应用代理、规则中心、场景策略等功能时，用 App 完成配置（App 会写出完整的 `config.yaml`）。
2. 如后续希望极简驻留，也可以只保留模块与 WebUI 进行日常启停、切节点与看日志；两者共用同一套运行时目录。

说明：
1. WebUI 通过 `gen.sh` 生成 **proxy-providers 结构** 配置，并在写入 `config.yaml` 前自动执行 `mihomo -t` 校验；如果用 App 切换订阅，App 会写入其生成的 `config.yaml`，两者择一作为订阅管理入口即可。
2. 模块刷入或升级时不会覆盖已经在线升级过的更高版本内核（仅首次安装或内置版本更新时按需释放）。
3. 升级内核的三种方式（均支持镜像回退与启动失败自动回滚）：
   - App：「设置 → 检查更新 → 立即更新」；
   - WebUI：「概览 → 更新内核」（调用 `update_core.sh`）；
   - 终端：`su -c 'sh /data/adb/mihomo_tproxy/update_core.sh'`。

---

## 10. 致谢

- **[mihomo / Clash.Meta](https://github.com/MetaCubeX/mihomo)** —— 核心代理内核
- **[meta-rules-dat](https://github.com/MetaCubeX/meta-rules-dat)** —— `geoip.metadb` 与 `geosite.dat` 规则数据
- **[MagicNet](https://github.com/LIghtJUNction/MagicNet)** —— Root 级 TUN 不占 VPN 槽位的早期实践参考
- **[NetProxy-Magisk](https://github.com/Fanju6/NetProxy-Magisk)** —— 同类透明代理方案参考
- **[KernelSU](https://github.com/tiann/KernelSU)** / **[SukiSU Ultra](https://github.com/SukiSU-Ultra/SukiSU-Ultra)** —— 模块与 WebUI 运行环境
- **[ADBlocker](https://github.com/lihenggui/ADBlocker)**（[@lihenggui](https://github.com/lihenggui)）—— 开源 Root 级应用去广告模块（兼容共存推荐）
- **[AWAvenue-Ads-Rule](https://github.com/TG-Twilight/AWAvenue-Ads-Rule)** / **[anti-AD](https://github.com/privacy-protection-tools/anti-AD)** —— 内置在线广告规则预设来源
- **[Jetpack Compose](https://developer.android.com/jetpack/compose)** —— Android 客户端 UI 框架
- 以及所有提交 issue、参与测试与反馈建议的用户与开发者。
