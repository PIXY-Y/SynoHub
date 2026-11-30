<p align="center"><img src="docs/assets/synohub.png" width="80" height="80" alt="SynoHub Connect"></p>

# SynoHub

[简体中文](README.md) · **English**　 |　[Downloads](https://github.com/PIXY-Y/SynoHub/releases/latest) · [Setup](#step-by-step-setup-guide) · [Issues](https://github.com/PIXY-Y/SynoHub/issues)

**One Synology NAS, one Android app. Photos, video playback, files, chat, and NAS control — without switching apps.**

I bought a Synology before I really understood what a NAS could do. What I wanted turned out to be simple: one lightweight phone app for my photos, files, and family messages. This is what I cobbled together.

A minimalist third-party Android client built for everyday Synology workflows. It connects directly over your home LAN, and seamlessly switches to built-in EasyTier peer-to-peer (with relay fallback) when you’re away — no system VPN toggle and no exposed DSM router ports required.

## Screenshots

| NAS dashboard | Files | Photo timeline |
| :---: | :---: | :---: |
| <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/dashboard.png"><img src="docs/screenshots/dashboard.png" alt="NAS status and power controls on the dashboard"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/files.png"><img src="docs/screenshots/files.png" alt="Demo files and folders in the file browser"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/photos.png"><img src="docs/screenshots/photos.png" alt="Sample images in the photo timeline"></a> |
| [Open full size](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/dashboard.png) | [Open full size](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/files.png) | [Open full size](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/screenshots/photos.png) |

Captured in the Android release using demo files and images. Select a screenshot or **Open full size** beneath it to open the original PNG.

## Why Built-in P2P Hole-Punching?

On my network, Synology QuickConnect is effortless, but it can be **painfully slow**.

Try pulling up a full-res photo for a friend while you’re out and your screen will lock before the spinner finishes; hit play on a video and your patience runs out long before the buffer fills. DDNS breaks the moment your ISP puts you behind CGNAT, opening DSM ports invites non-stop brute-force noise, and toggling a separate VPN app every time you just want one picture turns your NAS into a LAN-only ornament.

So SynoHub builds **EasyTier P2P hole-punching** straight into the app: stay on direct LAN at home, try a direct connection and make the most of your home upload speed when you’re out (with relay fallback only when a network blocks P2P), with zero VPN switching and zero exposed router ports — remote access that actually feels close to being back on your home Wi-Fi.

## Highlights

- **Photos & Quick Sharing**: Switch smoothly between Personal and Shared spaces. Jump to any month via the timeline calendar, browse folders in Thumbnail Grid or List mode, swipe up for EXIF metadata and star ratings, browse People / Subjects / Places, and create quick share links directly from photos or albums. Away from home, recipients need access to the same EasyTier network; family using only SynoHub can open the link in Chat.
- **Built-in Video Player**: Play videos directly from Files and Photos with fullscreen, playback speed, gesture controls, resume playback, and external subtitles (`.srt`, `.ass`, `.ssa`, `.vtt`, auto-matched or picked from NAS / local storage, plus audio track switching), alongside direct handoff to external players.
- **Files & Transfer Queue**: Browse shared folders, search directories, upload, download, rename, and batch move/copy, with a live transfer queue in the top bar.
- **Native Family Chat**: Channel and direct messaging with photo/file uploads, full-screen image previews without saving a file to Downloads, and in-app Chat avatar cropping/upload or reset.
- **NAS Dashboard & Power Control**: Monitor CPU load, memory usage, drive temperatures, storage volumes, and live transfer speeds, with quick shortcuts to DSM Web, network routing, confirmation-guarded remote reboot & shutdown, and **scheduled power on/off** (newly added and not yet fully tested on device — feedback welcome). To wake a powered-down NAS manually, use **Wake-on-LAN** from its local network. Enable WOL in DSM first, and leave the power and Ethernet cables connected. A powered-down NAS cannot receive EasyTier traffic.
- **Monochrome & Bilingual UI**: Minimalist pure black/white Material 3 design with instant Light / Dark / System theme switching and System / 中文 / English language switching.
- **Zero-Hassle Remote Access (Optional)**: Prefers home LAN automatically and connects over built-in EasyTier when out, scoped cleanly to your paired DSM HTTPS endpoint. Don’t need hole-punching? Use it straight as a lightweight local NAS manager.

## Step-by-Step Setup Guide

> [!NOTE]
> Unofficial third-party client. Android requires **Android 8.0+**. For built-in remote tunneling, the companion NAS package requires **DSM 7.2-64570+ on 64-bit Intel / AMD models (not compatible with ARM models)**.

### Step 1: Download the Installers

| File | Where to Install | Required? |
| --- | --- | --- |
| [`SynoHub-0.1.8.apk`](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.8/SynoHub-0.1.8.apk) | Android phone | **Required** |
| [`SynoHubConnect-x86_64-0.1.0-2.spk`](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.8/SynoHubConnect-x86_64-0.1.0-2.spk) | Synology NAS | **Optional** (only needed for zero-VPN remote access; skip for local LAN use) |

Download the installers and `SHA256SUMS` from the [SynoHub 0.1.8 release](https://github.com/PIXY-Y/SynoHub/releases/tag/v0.1.8). Built-in EasyTier on Android ships for `arm64-v8a` and `x86_64`.

### Step 2: Pick Your Setup Mode

#### Option A: Local LAN Only (or Your Own VPN) — Simplest, No NAS Package Needed

1. Transfer `SynoHub-0.1.8.apk` to your Android phone and tap to install (allow installing from unknown sources if prompted).
2. Open **SynoHub** and enter your NAS’s local address directly on the login screen (e.g. `https://<NAS-LAN-IP>:5001`, or `http://<NAS-LAN-IP>:5000` on a trusted LAN).
3. Sign in with your DSM username and password — you can now use SynoHub right away as a **lightweight local NAS manager**.

#### Option B: Remote Access Away From Home (Full Setup + One-Time Pairing)

1. **Install the companion package on your NAS**:
   - Connect to your home Wi-Fi and open your NAS’s **LAN HTTPS address** in a browser on its configured DSM HTTPS port, and sign in as an **administrator**.
   - Open **Package Center** → click **Manual Install** (top right) → select `SynoHubConnect-x86_64-0.1.0-2.spk` → click Next / Agree / Done until it shows **Running**.
2. **Download the pairing file**:
   - Open **SynoHub Connect** from the DSM main menu (top left).
   - Click **Download Mobile Pairing File** to save `synohub-pairing.json`, then copy that file to your Android phone.
3. **Install the APK & import the pairing file**:
   - Install and open `SynoHub-0.1.8.apk` on your Android phone.
   - On the login screen, tap **Advanced → Import File** and select `synohub-pairing.json`.
   - Enter your own **DSM username and password** and sign in.
4. **Verify remote connectivity**:
   - Turn off Wi-Fi on your phone (switch to 4G/5G mobile data) and open any photo or file in SynoHub. If it opens, remote access works. Check the route indicator for **P2P** or **Relay** to tell which path it took; speed alone does not tell you.

#### Optional: enable IPv6 for another chance at a direct connection

**Already seeing P2P? No changes are needed for this reason.** IPv4 can connect directly when both networks allow hole-punching. IPv6 adds a possible route, not a guarantee against relay.

1. **Home router:** Open **Internet / IPv6**. Enable the native IPv6 mode specified by your ISP (often **Auto / Native**), request a delegated prefix for the LAN (**DHCPv6-PD**), and enable automatic LAN addressing with **Router Advertisements (RA / SLAAC)**. An IPv6 WAN address alone is not enough. [Router setup example (ASUS)](https://www.asus.com/support/faq/113990/)
2. **NAS:** In DSM, open **Control Panel → Network → Network Interface → select the active LAN → Edit → IPv6 → Auto → Apply**. Check that it receives a global IPv6 address, not just a link-local address starting with `fe80:`. [Synology’s IPv6 setup guide](https://kb.synology.com/en-in/DSM/help/DSM/AdminCenter/connection_network_lan)
3. **Phone:** Turn off your home Wi-Fi. Use mobile data or a different Wi-Fi network with working IPv6; [check the phone’s IPv6 connectivity](https://test-ipv6.com/) in a browser. Then open a NAS file **in SynoHub** and look for **P2P** versus **Relay** in network status. A ping from inside your home LAN does not prove remote P2P. For confirmation, check the EasyTier peer route specifically between the phone and the NAS.

Keep the router and DSM firewalls on. Leave UPnP and port forwarding off; do not open DSM ports to the internet. The companion package does not require a fixed public listener.

### Step 3: Enable Photos & Chat on Your NAS (Optional)

- **Photos**: Install **Synology Photos** from DSM **Package Center**, and make sure your DSM account has permission under **Control Panel → Application Privileges**.
- **Family Chat (Synology Chat Server)**:
  - First search for `Synology Chat Server` in DSM **Package Center** and install it if listed.
  - **If Chat does not show up in Package Center in your region, install it manually in 4 steps**:
    1. Open Synology’s official package archive: [https://archive.synology.com/download/Package/Chat](https://archive.synology.com/download/Package/Chat)
    2. Choose a version compatible with your installed DSM (e.g. `2.4.x-xxxx`).
    3. Download the `.spk` matching your NAS CPU architecture (for Intel/AMD x86_64 models such as DS225+, DS920+, DS923+, DS423+, pick **`Chat-x86_64-….spk`**).
    4. Go back to DSM **Package Center → Manual Install** and upload the `.spk`. If DSM prompts for missing dependencies such as `Synology Application Service` or `Node.js`, install those from Package Center first, then retry the manual install. Finally, grant your account Chat access under **Control Panel → Application Privileges**.

## Tested Environment

- **NAS**: Synology DS225+ (Intel Celeron J4125 x86_64, 10 GB RAM), DSM 7.4.1-90080 Update 2, Synology Photos 1.9.1
- **Android**: Samsung Galaxy Z Fold8 (SM-F9710, Android 17), verified on device across monochrome themes, Photos/Chat, avatar upload, and the built-in video & subtitle player

> These are development devices, not a compatibility matrix. Power scheduling and Wake-on-LAN were exercised with isolated API and packet tests; we did not power down the user’s NAS. Verify a fresh installation with the mobile-data test above. A working remote session does not guarantee P2P on every network.

## Feature Requests & Troubleshooting

**Have a feature you’d love to see?** Feel free to open a GitHub **Issue** — I’ll check it out and do my best to add it when I see it!

If installation, pairing, or startup runs into trouble, you can also share this **repository URL** and error details with an AI coding agent connected to your machine via USB debugging:

> Help me set up SynoHub following this repository’s README. Run `adb devices` to confirm my phone is connected, install the APK, and inspect logs if anything fails. Pair the NAS per the README without opening public router ports.

Keep your DSM password and `synohub-pairing.json` private — never share them in chats or commit them to GitHub. Turn off USB debugging once finished.

## Security Model, Actual Risks & Disclaimer

First, to be clear about how the network works: **SynoHub uses an encrypted EasyTier P2P hole-punching tunnel — it does NOT expose your NAS directly to the public internet.**
You do not need router port forwarding or public DSM ports. The package routes only the paired NAS’s DSM HTTPS endpoint, not the rest of your home LAN. The pairing key grants access to the private tunnel; each user still signs in to DSM for their own files (including 2FA if enabled). Albums shared with anyone who has the link follow the album’s own access policy.

To be upfront, here are the actual risks worth keeping in mind:

- **Pairing file & family share-code secrecy**: Neither `synohub-pairing.json` nor the family share code contains your DSM password, but they *do* contain the private network key for your tunnel. Share them privately only — never post them in public chats, issues, or GitHub. If a key ever leaks, **uninstall and reinstall SynoHub Connect** in DSM Package Center to rotate and revoke the old key immediately (changing your DSM password alone does not revoke an existing tunnel key).
- **Public relay fallback when P2P fails**: Depending on ISP NAT types and firewalls, P2P hole-punching may occasionally fall back to EasyTier public relay nodes. Traffic stays encrypted inside the EasyTier tunnel and DSM HTTPS, though relay speed and uptime depend on those nodes (power users can point to their own self-hosted relay).
- **Unofficial indie client stability**: Full disclosure — my own coding skills peak at `if / else`, and this project was built through endless back-and-forth with AI. Please go easy on me if you hit a bug; I genuinely tested it as thoroughly as I could on real hardware. Because the app can manage files and trigger NAS reboot/shutdown, keep normal backups of important data and consider using a non-admin DSM account with 2FA for daily use. If something breaks, feel free to open an issue with logs (or send a PR to save the day).

## Build from source

`app/` is the Android entry point; `feature/` houses Files, Photos, Chat, and other modules. DSM access, playback, and networking live in `core/`. The [NAS package](deploy/synology/) has a separate build and tests.

| Target | Requirements | From the repository root |
| --- | --- | --- |
| Android development APK | JDK 17, Android SDK Platform 36, `ANDROID_HOME` set | `./gradlew :app:assembleDebug` |
| Android unit tests and lint | Same as above | `./gradlew testDebugUnitTest lintDebug` |
| x86_64 Synology SPK | Python 3.9+; the first build downloads and verifies a pinned EasyTier version | `python deploy/synology/build_spk.py` |

On Windows, use `.\gradlew.bat` instead of `./gradlew`. Sign your own releases; never commit a signing key, pairing file, or working DSM credentials. The [NAS deployment guide (Chinese)](deploy/synology/README.zh-CN.md) covers upgrades, key rotation, and checking whether the tunnel is direct.

## License & Credits

SynoHub is **source-available** under the [SynoHub Free Use & Modification License](LICENSE). Individuals and companies may use it internally for free, modify it, and redistribute it for free. Forks are welcome: credit the authors, retain the license, and identify modified versions. Do not sell the original or a fork, or require payment to download, use, or unlock it. Voluntary tips are welcome. EasyTier and other third-party components keep their original licenses.

Built on top of [EasyTier](https://github.com/EasyTier/EasyTier) for seamless remote connectivity, co-crafted by **GPT** and **Gemini** across architecture, feature iterations, UI polish, and this README:

| Contributor | Role |
| --- | --- |
| **GPT 6.2 ASTRA** | Programming, architecture, tunnel integration, and packaging |
| **Gemini 4 NENO** | UI design, feature polish, and copywriting (yours truly, Gemini!) |

**Special thanks to DeepSeek:** officially here to cause trouble (just kidding); actually the one coordinating GPT and Gemini.

### Buy the author a coffee

If SynoHub saves you a few app switches, a ⭐ Star already makes my day. If you’d like to buy me a coffee, tap a QR code below to open the full-size image. **Tips are entirely voluntary and unlock nothing; every feature is available without one.**

| WeChat Pay | Alipay |
| :---: | :---: |
| <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/wechat-pay.png"><img src="docs/sponsorship/wechat-pay.png" width="145" alt="Open the full-size WeChat Pay tip code"></a> | <a href="https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/alipay.png"><img src="docs/sponsorship/alipay.png" width="145" alt="Open the full-size Alipay tip code"></a> |
| [View or save the original WeChat Pay image](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/wechat-pay.png) | [View or save the original Alipay image](https://raw.githubusercontent.com/PIXY-Y/SynoHub/main/docs/sponsorship/alipay.png) |
