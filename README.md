# SynoHub

**一台群晖，一个 App。看照片、管文件、聊消息，不用来回切。** 在家走局域网；出门后，SynoHub 可以通过 EasyTier 连接 NAS。SynoHub 是第三方安卓客户端，不是群晖官方产品。

## 免费使用，也欢迎二开

个人和公司都可以免费使用、修改；也可以把改过的版本免费分享。请保留版权和许可，标明是修改版。**不要卖原版或改版，也不要用会员、激活码、订阅或强制赞助给功能设付费门槛。** 自愿赞赏没问题，不赞赏也能用全部功能。

本项目是**公开源码、限制收费分发**，原创部分适用[《SynoHub 免费使用与二次开发许可》](LICENSE)，不是 MIT 或 GPL。EasyTier 等第三方组件仍遵循各自的许可证。

## 普通用户从哪里开始？

这是 **x86_64 群晖预览版**，目标是 DSM 7.2-64570 及以上的 64 位 Intel / AMD 机型（例如 DS225+）。不适用于 ARM 群晖。安装包分成两个，均无需自己编译：

| 在哪里装 | 下载哪个文件 | 怎么装 |
| --- | --- | --- |
| 群晖 NAS | `SynoHubConnect-x86_64-….spk` | DSM → 套件中心 → 手动安装 |
| 安卓手机 | `SynoHub-….apk` | 在手机上打开 APK 安装 |

安装后，在家里通过局域网 **HTTPS** 登录 DSM，打开 **SynoHub Connect → 下载手机配对文件**。然后去手机 SynoHub 登录页，点 **高级设置 → 导入文件**，再输入你自己的 DSM 账号。不同 NAS 在安装时各自生成密钥；同一台 NAS 的多部手机可以导入同一个配对文件，各自使用不同的 DSM 账号。配对文件请私下传递。

不用 Docker、SSH、系统 VPN 或路由器端口转发。打洞成功会走 P2P，网络不支持时可以走第三方中转；NAS 自己不向其他节点提供中转。套件仅让已配对设备访问 DSM 的 HTTPS 服务，不把整个家庭局域网接入隧道。Photos 和 Chat 功能分别需要 NAS 已安装相应官方套件，并为登录账号授权。

**安装、更新、换钥以及如何判断是否直连：** [中文安装指南](deploy/synology/README.zh-CN.md)。现有 Docker / EasyTier 用户不必迁移；新套件会建立独立网络。

## 构建与发布

二开入口：`app/` 是安卓应用和界面；`feature/` 是文件、相册等功能；`core/dsm/` 封装 DSM 接口，`core/network/` 负责局域网和 EasyTier；`deploy/synology/` 是群晖套件及其测试。仓库包含项目源码、Gradle Wrapper 和测试，不需要作者的 NAS 账号、配对密钥或签名私钥即可编译。

- **NAS**：在开发机上运行 `python deploy/synology/build_spk.py`（Python 3.9+）。构建机下载并校验固定版本 EasyTier 的 x86_64 二进制与对应源代码；安装包已经包含运行所需程序。产物在 `releases/synology/`。
- **Android**：安装 JDK 17 和 Android SDK Platform 36，配置 `ANDROID_HOME` 或自行创建 `local.properties` 指向本机 SDK。Windows 执行 `.\gradlew.bat :app:assembleDebug` 构建开发 APK，或执行 `.\gradlew.bat testDebugUnitTest lintDebug` 跑单测与静态检查。Linux / macOS 把 `.\gradlew.bat` 换成 `./gradlew`。相册与内嵌播放器另有设备测试，在安卓模拟器上运行 `:feature:photos:connectedDebugAndroidTest`。正式发布请使用自己长期保管的 Android 发布签名；测试签名版与不同签名的正式版不能直接覆盖安装。
- **GitHub**：将 SPK、已签名 APK、对应的 EasyTier 源代码归档及 SHA-256 校验清单一起放到同一条 [GitHub Release](https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases)。不要发布 NAS 实际导出的配对文件、签名私钥、调试日志或 DSM 登录信息。
- **预览版验收**：隔离 Linux 测试覆盖启动/停止、配对身份、隧道 HTTPS 和端口限制。真实 DSM 的手动安装、管理员下载首次配对文件、安卓切到蜂窝网后实际读取文件，仍是首个正式版前的验收项。
