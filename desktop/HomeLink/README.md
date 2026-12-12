# HomeLink (Windows x64)

**SynoHub 配套 Windows 桌面端连接器**，用于直接粘贴手机端导出的「家人共享链接（`synohub://join/...`）」、JSON/TOML 或填写群晖局域网地址（如 `192.168.1.10:5000`），一键打通连接并在默认浏览器打开 DSM 登录页。

Companion Windows desktop connector for **SynoHub**. Paste a family share link (`synohub://join/...`), exported JSON/TOML, or a local NAS address (e.g. `192.168.1.10:5000`) to connect via LAN or EasyTier and open DSM Web in your default browser.

## 特点 / Highlights

- **零硬编码凭据**：不包含任何写死的服务器地址、隧道密钥或账号密码；连接记录仅保存在本机 `%LOCALAPPDATA%\SynoHubConnect`，可在界面点击「清空」随时擦除。
- **三种连接策略**：
  - **自动切换（推荐）**：优先探测局域网直连秒开 DSM，不在同一局域网时自动切到 EasyTier P2P 打洞；
  - **仅局域网直连**：仅探测局域网地址并打开 DSM；
  - **强制 EasyTier 远程打洞**：内置 SynoHub 定制版 EasyTier v2.6.4 核心，默认免提权端口转发已原生启用 QUIC+BBR 双向加速以跑满上下行带宽；勾选「虚拟网卡模式」可请求一次管理员权限用于 `\\虚拟IP` 访问 SMB 共享盘。
- **界面风格**：Nixie 辉光钟深/浅双主题与英文/中文切换。

## 使用预编译压缩包 / Using the Release Zip

从 [SynoHub Releases](https://github.com/PIXY-Y/SynoHub/releases/latest) 下载 **`HomeLink-Windows-x64.zip`**，**完整解压**到本地目录（需保留 `engine\` 目录中的 SynoHub 定制 EasyTier QUIC+BBR 加速运行时组件），双击 `SynoHubConnect.exe` 即可运行。

> 若未携带内置 EasyTier 二进制，请下载官方 [EasyTier v2.6.4 Windows x64](https://github.com/EasyTier/EasyTier/releases/tag/v2.6.4) 放入同级 `engine\` 目录。

## 从源码编译 / Build from Source (Windows)

无需安装 Visual Studio，使用系统自带 .NET Framework 4.x `csc.exe` 即可直接编译：

```powershell
$csc = "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
& $csc /nologo /target:winexe /optimize+ `
  /win32icon:desktop\HomeLink\src\SynoHubConnect.ico `
  /out:SynoHubConnect.exe `
  /reference:System.Web.Extensions.dll `
  desktop\HomeLink\src\Program.cs `
  desktop\HomeLink\src\ShareLinkParser.cs

# 运行解析器自测 / Run parser self-tests
& $csc /nologo /target:exe /out:ParserSelfTest.exe `
  /reference:System.Web.Extensions.dll `
  desktop\HomeLink\tests\ParserSelfTest.cs `
  desktop\HomeLink\src\ShareLinkParser.cs
.\ParserSelfTest.exe
```
