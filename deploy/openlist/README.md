# SynoHub Drive — DSM 7.2+ / x86_64

**工作台 → 网盘 → 右上角「NAS 套件」**。管理员在 App 内点「一键安装网盘套件」或原位更新。不需要手动上传 SPK、Docker、Cloud Sync、SSH、浏览器后台或另建网关账号。非管理员请切换 DSM 管理员。App 根据实际 DSM 配置发现 HTTPS 端口；EasyTier 使用现有 DSM 加密线路，不向路由器申请端口。

**添加 WebDAV：** 填写服务商提供的地址、用户名和专用密码。PikPak Premium 的「设置 → 访问与集成 → WebDAV」可创建三项专用凭证；这是 WebDAV 方式，不是独立的一键登录。其他驱动的卡片不代表已通过自动授权验收。夸克仅支持主动提交已有凭证。

**传输：** 在「文件」里点单项的「⋮ → 上传到网盘」，或长按多选后点「上传到网盘」。选择器只列出本账号已挂载的网盘；进入目标子目录后确认即可。反方向在网盘页选中项目，点「下载到 NAS」后选择 DSM 目标目录。手机只发送指令，NAS 负责数据和进度，关闭 App 不会中转或截断传输。

**共享目录和账号：** 原有 `SynoHubDrive` 本机挂载仍可用。4.2.10-6 新增 File Station 服务端互传：NAS 用当前 DSM 账号的会话读写所选文件或目录，不需要扩大套件的共享权限，不挂整个卷，也不修改 DSM ACL。源文件需可读，目标目录需可写；同名文件不覆盖。套件只在内存中使用这次任务的 DSM 会话，不把它写入任务记录。网盘和后台任务按 DSM UID 隔离。

**服务：** OpenList 与控制进程运行在 NAS，使用 Unix socket；手机只 POST JSON 到 DSM 同源的套件 CGI。无需开放 TCP 5244，不设置 UPnP 或端口转发。运行凭证在套件私有目录内，App 不收到 OpenList 管理 Token。升级不删除原有网盘、文件或其他套件。请勿把个人网盘凭证、DSM 配置或签名密钥打进 APK。

**构建：** Python 3.9+ 和 Go。运行 `python deploy/openlist/build_spk.py`；`--archive` 可指定本地上游发行包，`--go` 可指定 Go 路径。脚本校验固定的 OpenList 发行摘要并从本仓库源码交叉编译 Linux amd64 控制程序。上游未修改二进制及授权见同目录 LICENSE.OpenList 和 UPSTREAM.txt。完成后构建 Android APK，它会再次验证内置 SPK 的 ID、版本、二进制架构与摘要。
