<p align="center"><img src="docs/assets/synohub.png" width="80" height="80" alt="SynoHub Connect"></p>

# SynoHub

**简体中文** · [English](README.en.md)　 |　[下载安装包](https://github.com/PIXY-Y/SynoHub/releases/latest) · [安装教程](#保姆级安装教程) · [问题反馈](https://github.com/PIXY-Y/SynoHub/issues)

**一台群晖，一个 App。看照片、看视频、管文件、聊消息、控 NAS，不用来回切。**

这是一个没了解清楚 NAS 功能、就盲目下单了群晖的用户捣鼓出来的玩意。想要的其实很简单：手机上用一个轻巧的 App，就能把照片、文件和家里的消息都管起来。

为日常高频使用群晖而做的极简第三方安卓客户端——在家直连局域网，出门通过内置 EasyTier 自动穿透或中转直达，不用为了用一台 NAS 在手机上装一排 App，也不必先连系统 VPN 或向公网开放 DSM 端口。

## 界面预览

| NAS 状态 | 文件管理 | 相册时间轴 |
| :---: | :---: | :---: |
| <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/dashboard.png"><img src="docs/screenshots/dashboard.png" alt="首页的 NAS 状态与电源入口"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/files.png"><img src="docs/screenshots/files.png" alt="文件页中的演示文件与文件夹"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/photos.png"><img src="docs/screenshots/photos.png" alt="相册时间轴中的示例图片"></a> |
| [查看原图](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/dashboard.png) | [查看原图](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/files.png) | [查看原图](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/photos.png) |

截图来自 Android 正式版，使用演示文件和图片。点图片或下方的「查看原图」，即可打开原始 PNG。

## 为什么内置打洞穿透？

在我家，群晖 QuickConnect 确实省心，但有时也确实**太！慢！了！**

出门想给朋友翻张家里 NAS 里的原图，进度条能转到手机自动息屏；点开一段视频，画面还没缓冲出来，耐心先播完了。折腾 DDNS 怕没公网 IP，开端口怕扫爆，装一堆组网软件每次看照片前还得先切去点一下「连接 VPN」，久而久之 NAS 就只剩在家吃灰。

所以 SynoHub 干脆把 **EasyTier 打洞穿透**塞进了 App 里面：在家老老实实走局域网，出门自动尝试 P2P 直连（直连不通再走中转），速度尽可能吃满你家上行带宽，不用切 VPN，也不用在路由器上开公网端口——让外网访问尽量接近「就在家里连 Wi-Fi」的手感。

## 核心功能

- **相册与分享**：个人 / 共享空间一键切换；时间轴日历按月直达、文件夹视图支持缩略图网格与列表切换；支持照片上划查看 EXIF 详情与评级、右上角收藏夹、人物/主题/地点分类，以及相册与单张照片快捷分享。接收方在外网需能访问同一 EasyTier 网络；只用 SynoHub 的家人可以在聊天中点开收到的链接。
- **内置视频播放器**：相册与文件中的视频可直接播放，支持横屏全屏、倍速、手势调节、断点续播与外挂字幕（`.srt` / `.ass` / `.ssa` / `.vtt`，支持自动匹配或手动选 NAS/本地字幕及多音轨切换），也保留直接调用外部播放器的入口。
- **文件管理与传输队列**：共享文件夹分层浏览、当前目录搜索、上传/下载/重命名及批量移动/复制，传输进度可随时在顶部传输队列查看。
- **原生家庭聊天**：频道与私聊消息同步，支持发送照片与原文件、点开预览大图，不用先保存到下载目录，并可在 App 内直接裁剪上传或恢复个人聊天头像。
- **NAS 状态与电源控制**：实时查看 CPU、内存、硬盘温度、存储空间与上下行速率，支持一键进入网页工作台、网络调度、带二次确认的远程重启与关机，以及 **DSM 定时开关机计划**（新加入功能，作者暂未完整真机实测，欢迎使用反馈）。NAS 关机后，在同一局域网还可用 **Wake-on-LAN** 手动唤醒；要先在 DSM 开启网卡唤醒，并保持 NAS 接电、接网线。已关机的 NAS 不会响应 EasyTier。
- **极简视觉与多语言**：纯黑白灰 Material 3 界面，支持浅色 / 深色 / 跟随系统切换，以及跟随系统 / 中文 / English 即时语言切换。
- **无感内外网切换（穿透可选）**：在家优先走局域网；离家后由内置 EasyTier 尝试 P2P 直连并在受限网络下自动走中转，安全收敛在配对的 DSM HTTPS 服务内；不需要打洞穿透时，也可直接当作本地轻量 NAS 管理器使用。

## 保姆级安装教程

> [!NOTE]
> 非群晖官方应用。安卓端要求 **Android 8.0+**；如需远程穿透，群晖端配套套件要求 **DSM 7.2-64570 及以上（仅限 Intel / AMD 64 位 x86_64 机型，不支持 ARM）**。

### 第一步：先下载安装包

| 文件名 | 装在哪里 | 是否必装 |
| --- | --- | --- |
| [`SynoHub-0.1.8.apk`](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.8/SynoHub-0.1.8.apk) | 安卓手机 | **必装** |
| [`SynoHubConnect-x86_64-0.1.0-2.spk`](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.8/SynoHubConnect-x86_64-0.1.0-2.spk) | 群晖 NAS | **可选**（需要出门免 VPN 自动穿透才装；只在家里用可跳过） |

安装包和 `SHA256SUMS` 均在 [SynoHub 0.1.8 正式版](https://github.com/PIXY-Y/SynoHub/releases/tag/v0.1.8)。内置 EasyTier 的 Android 二进制支持 `arm64-v8a` 和 `x86_64`。

### 第二步：按你的需求二选一

#### 方式 A：只在家连 Wi-Fi 用（或已有自己的 VPN）——最简单，不用装 NAS 套件

1. 把下载好的 `SynoHub-0.1.8.apk` 发到手机并点击安装（如系统提示「未知来源应用」，允许安装即可）。
2. 打开手机上的 **SynoHub**，在登录页直接输入你家群晖的局域网地址（例如 `https://<NAS局域网IP>:5001`，或在受信任局域网使用 `http://<NAS局域网IP>:5000`）。
3. 输入你的 DSM 用户名和密码点登录，即可直接把它当作**本地轻量 NAS 管理器**使用。

#### 方式 B：想出门用流量也无感连回家（完整安装 + 一次配对）

1. **在群晖上安装配套套件**：
   - 电脑或手机连家里 Wi-Fi，用**管理员账号**通过浏览器打开群晖**局域网 HTTPS 地址**（使用 DSM 实际 HTTPS 端口）。
   - 打开 **套件中心** → 点击右上角 **手动安装** → 选择刚下载的 `SynoHubConnect-x86_64-0.1.0-2.spk` → 一路点「下一步 / 同意 / 应用」直到显示「已运行」。
2. **导出手机配对文件**：
   - 在 DSM 左上角主菜单里打开刚刚装好的 **SynoHub Connect**。
   - 点击 **下载手机配对文件**，把生成的 `synohub-pairing.json` 保存下来，并传到你的安卓手机里（例如通过微信文件传输助手、数据线或局域网共享）。
3. **手机装 APK 并导入配对文件**：
   - 在安卓手机上安装 `SynoHub-0.1.8.apk` 并打开。
   - 在登录页点开 **高级设置** → 点 **导入文件** → 选中手机里的 `synohub-pairing.json`。
   - 回到登录页，输入你自己的 **DSM 用户名和密码**登录即可。
4. **测试出门能不能连上**：
   - 关掉手机 Wi-Fi，切到手机 4G/5G 流量，在 SynoHub 里随便点开一张照片或一个文件——能正常打开说明远程访问成功。要区分直连和中转，看网络状态里的 P2P 或 Relay，别光凭网速猜。

#### 可选：开 IPv6，多一种异地直连的机会

**已经显示 P2P 就不用为此改设置。** 只有 IPv4 时，只要两端网络允许打洞，也能直连；开 IPv6 是再提供一条候选路线，不保证一定告别中转。

1. **家里路由器** → 找「IPv6 / 上网设置」：按运营商要求开原生 IPv6（常见选项为「自动 / Native」），获取运营商分给内网的前缀（DHCPv6-PD）；在 **LAN** 开启 IPv6 自动分配及路由通告（RA / SLAAC）。只看见 WAN 有地址还不够。[路由器设置示例（H3C，第 5.4 节）](https://www.h3c.com/cn/d_202411/2297734_30005_0.htm)
2. **群晖** → 控制面板 → 网络 → 网络界面 → 选正在用的 LAN → 编辑 → IPv6 → **自动** → 应用。回到界面确认它拿到了全局 IPv6 地址，而不只有以 `fe80:` 开头的本地地址。[群晖官方说明](https://kb.synology.cn/zh-cn/DSM/help/DSM/AdminCenter/connection_network_lan?version=7)
3. **手机** → 关家里 Wi-Fi，换到可用 IPv6 的移动数据或另一处 Wi-Fi；可先用浏览器 [测试当前网络的 IPv6](https://test-ipv6.com/)。再用 **SynoHub** 从 NAS 打开文件，看网络状态提示 **P2P / 中转（Relay）**。同一局域网能 ping 通 NAS 不是异地打洞成功的证据。

保持路由器和 DSM 防火墙开启；不启用 UPnP，不做端口映射，也不放行公网访问 DSM。要核实是不是**手机直达这台 NAS**，见[部署指南：IPv6 与链路验证](deploy/synology/README.zh-CN.md#ipv6)。

### 第三步：如果要用「相册」和「聊天」，确认 NAS 已装对应官方套件

- **相册**：在 DSM **套件中心** 直接搜索安装 **Synology Photos**，并在 DSM「控制面板 → 应用程序权限」里确认当前账号有使用权限。
- **家庭聊天（Synology Chat Server）**：
  - 先去 DSM **套件中心** 搜一下 `Synology Chat Server`，能搜到直接点安装。
  - **如果国内/部分地区套件中心搜不到 Chat，按下面 4 步手动装**：
    1. 打开群晖官方历史套件归档站：[https://archive.synology.com/download/Package/Chat](https://archive.synology.com/download/Package/Chat)
    2. 选择与你的 DSM 兼容的版本文件夹（例如 `2.4.x-xxxx`）。
    3. 按你的群晖 CPU 架构下载对应的 `.spk` 文件（常见的 Intel / AMD 机型如 DS225+、DS920+、DS923+、DS423+ 等都选 **`Chat-x86_64-….spk`**）。
    4. 回到 DSM **套件中心 → 右上角「手动安装」** 上传这个 `.spk`；如果弹窗提示缺少 `Synology Application Service` 或 `Node.js` 等依赖，先在套件中心把提示的依赖装好，再重新上传安装即可。安装完成后记得在「控制面板 → 应用程序权限」里给你的账号勾选 Chat 权限。

## 实测环境

- **群晖 NAS**：DS225+（Intel Celeron J4125 x86_64 / 10 GB RAM），DSM 7.4.1-90080 Update 2，Synology Photos 1.9.1
- **Android 设备**：Samsung Galaxy Z Fold8（SM-F9710 / Android 17），已于真机完成黑白/夜间切换、相册、聊天头像及内置播放器与外挂字幕验证

> 这是开发实测设备，不是全机型兼容清单。定时开关机与局域网唤醒仅在隔离环境验了接口和发包，未替用户执行真机关机。新装套件请按上面的蜂窝网步骤验证；一次远程访问成功不代表所有网络都能打洞。

## 功能建议与排障

**有想要的新功能？** 欢迎直接去本仓库提 **Issue** 许愿，我看到后会尽量抽空补上（写清使用场景最好，说不定下一版就有了）。

如果卡在安装、配对或启动异常，也可将**本仓库地址**与报错信息交给具备本机命令行能力的 AI 编程助手，通过 USB 连接手机并开启「开发者选项 → USB 调试」后让其协助排查：

> 帮我按这个仓库的 README 部署 SynoHub。先用 `adb devices` 确认手机连上，再帮我安装 APK；如果闪退，就抓取本次启动日志。群晖端按 README 配对，不要开公网端口。

请勿将 DSM 密码或 `synohub-pairing.json` 贴进公开对话或上传 GitHub，调试结束后关闭 USB 调试即可。

## 安全说明与免责声明

先说清楚网络模型，避免误会：**SynoHub 走的是 EasyTier 加密 P2P 打洞隧道，不是把你的 NAS 直接暴露到公网。**
整个过程不需要开路由器端口转发、不对公网放行 DSM 5000/5001、也不会代理整个家庭局域网——只有持有你这台 NAS 专属私网密钥（`synohub-pairing.json`）的设备才能经该隧道抵达 DSM HTTPS 入口。使用私人文件和相册仍需用自己的 DSM 账号登录（如启用则含二步验证）；设为「持链接可查看」的相册按它自己的分享权限访问。

不过实事求是，下面这几项才是真正需要了解的风险：

- **配对文件与分享码保管**：`synohub-pairing.json` 与「家人分享码」虽然不含 DSM 密码，但包含加入你这条私网隧道的入网密钥，请只私下发给信任的人，不要贴到公开群、Issue 或 GitHub。如果不小心泄漏，在 DSM 套件中心**卸载并重装 SynoHub Connect** 即可立即作废旧密钥（仅改 DSM 密码不会使旧入网密钥失效）。
- **打洞失败时的公共中转**：不同运营商与 NAT 环境下，偶尔会出现 P2P 打洞不成功而自动回退到 EasyTier 公共中转节点的情况——隧道与 DSM HTTPS 流量本身仍是加密的，但中转速度和稳定性会受公共节点状态影响（有条件的话也可自建中转节点）。
- **个人非官方客户端的稳定性**：先叠个甲——作者本人的代码水平还停留在 `if / else` 阶段，项目主要靠和 AI 反复磨合完成，有 Bug 别怪我，我真的已经在真机上很努力地测过了。由于 App 具备文件管理与远程开关机能力，重要资料请照常做好备份，日常登录建议使用普通账号并开启 DSM 两步验证；真踩坑了欢迎带日志提 Issue（或者直接提 PR 救救孩子）。

## 从源码二开

`app/` 是 Android 入口；文件、相册、聊天等模块在 `feature/`。DSM 接口、播放器与组网在 `core/`，[群晖套件](deploy/synology/) 独立构建。

| 目标 | 准备 | 在仓库根目录执行 |
| --- | --- | --- |
| Android 开发版 | JDK 17、Android SDK Platform 36，配置 `ANDROID_HOME` | `./gradlew :app:assembleDebug` |
| Android 单测与静态检查 | 同上 | `./gradlew testDebugUnitTest lintDebug` |
| x86_64 群晖 SPK | Python 3.9+；首次构建联网获取并校验固定版本 EasyTier | `python deploy/synology/build_spk.py` |

Windows 把 `./gradlew` 换成 `.\gradlew.bat`。正式发布请自行签名，勿提交签名私钥、配对文件或实际 DSM 凭据。套件升级、换钥、验证直连见[中文部署指南](deploy/synology/README.zh-CN.md)。

## 源码许可与鸣谢

本项目[源码公开，限制收费分发](LICENSE)。**个人与企业均可免费使用、修改和二次分享**，不设任何会员、激活码或付费门槛（全功能免费使用，仅接受自愿赞赏）。**欢迎并支持基于本项目进行二次开发与魔改，但在分发、转载或二开时请注明原作者**，标明修改版并保留[《SynoHub 免费使用与二次开发许可》](LICENSE)。禁止出售原版或改版，禁止付费下载、订阅解锁或强制赞赏；公司内部免费自用没问题。EasyTier 等第三方组件仍遵循各自原许可证。

感谢 [EasyTier](https://github.com/EasyTier/EasyTier) 提供底层无感穿透能力，以及 **GPT** 与 **Gemini** 一路搭档完成本项目的架构搭建、功能迭代、界面打磨与本篇 README 文案：

| 伙伴 | 负责的事 |
| --- | --- |
| **GPT 6.2 ASTRA** | 写程序：架构搭建、底层穿透联调、打包发布 |
| **Gemini 4 NENO** | 做 UI：界面打磨、功能迭代、文案（本 Gemini！） |

**特别鸣谢 DeepSeek**：名义上是来添乱的（笑），实际上是协调 GPT 和 Gemini 干活的。

### 请作者喝杯咖啡

如果 SynoHub 刚好帮你少装了几个 App，点个 ⭐ Star 就很开心了。想请作者喝杯咖啡，也可以点开下面的原图扫码。**赞赏完全自愿，不解锁功能；不赞赏也能使用全部功能。**

| 微信支付 | 支付宝 |
| :---: | :---: |
| <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/wechat-pay.png"><img src="docs/sponsorship/wechat-pay.png" width="145" alt="点开微信支付赞赏码原图"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/alipay.png"><img src="docs/sponsorship/alipay.png" width="145" alt="点开支付宝赞赏码原图"></a> |
| [查看/保存微信原图](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/wechat-pay.png) | [查看/保存支付宝原图](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/alipay.png) |
