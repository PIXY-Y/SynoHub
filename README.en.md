<p align="center"><img src="docs/assets/synohub.png" width="80" height="80" alt="SynoHub Connect"></p>

# SynoHub

[简体中文](README.md) · **English**　 |　[Downloads](https://github.com/PIXY-Y/SynoHub/releases/latest) · [Setup](#step-by-step-setup-guide) · [Issues](https://github.com/PIXY-Y/SynoHub/issues)

**One Synology NAS, one Android app. Photos, video playback, files, chat, and NAS control — without switching apps.**

I bought a Synology before I really understood what a NAS could do. What I wanted turned out to be simple: one lightweight phone app for my photos, files, and family messages. This is what I cobbled together.

A minimalist third-party Android client built for everyday Synology workflows. It connects directly over your home LAN, and seamlessly switches to built-in EasyTier peer-to-peer (with relay fallback) when you’re away — no system VPN toggle and no exposed DSM router ports required.

## Changelog

Latest release: **v0.1.37** · [Release notes](docs/releases/0.1.37.en.md) · [Verification](docs/releases/0.1.37.verification.md) · [All releases](https://github.com/PIXY-Y/SynoHub/releases)

<details>
<summary>Expand recent release notes (0.1.37 – 0.1.33)</summary>

### 0.1.37: Parallel Zero-Temp Quark Upload, EasyTier Throughput & Transfer Fixes

- **Zero-temp parallel Quark upload (`SynoHubOpenList 4.2.10-14`)**: Streams directly from File Station without writing full temporary copies to `data/temp`; adds `parallel_upload: true` with 64-bit safe `X-Oss-Hash-Ctx` incremental SHA-1 chains (fixing >536 MB overflows and `400 PartNotSequential`), sliding-window speed smoothing, clearer local-read vs. cloud-upload phase labels, whole-folder uploads, and fixed mobile pause/resume progress rollback.
- **EasyTier throughput, peer speed test & HomeLink (`SynoHubConnect 0.1.0-7`, `HomeLink-Windows-x64.zip`)**: Switched to domestic/IPv6 relays with one-tap peer speed testing, bundled EasyTier QUIC throughput patches, added multi-threaded `ParallelRangeDownloader`, fixed remote LAN-badge misdetection and trusted-device persistence, removed the local 2FA generator entry to avoid uninstall lockouts, and updated HomeLink for Windows.
- **Transfers, archives, Recycle Bin & Photos (`SynoHubRecycle 0.1.0-8`, `SynoHubBT 0.2.0-1`)**: Enforced upload concurrency queues with auto-retry, moved archive tasks to a live dedicated tab, fixed Recycle Bin cross-permission deletes, enabled batch deletion across Active/Completed downloads, preserved folder scroll positions on back navigation, and added subtle Photo selection haptics and return highlight outlines.

[0.1.37 release notes](docs/releases/0.1.37.en.md) · [Verification](docs/releases/0.1.37.verification.md)

### 0.1.36: Transfer & Photo Upgrades, 2FA Authenticator & HomeLink

- **Transfers & Downloads**: Fixed downloads stalling at 100% in Active without writing files; split Transfer Center into Active/Completed tabs with concurrency limit, Pause All / Cancel All, swipe multi-select, whole-folder downloads, custom local save directory, optional NAS file cleanup on removal, and resumable mobile uploads (`SynoHubOpenList 4.2.10-9`).
- **Photos & Themes**: Unified long-press swipe multi-select, pinch-to-zoom grid density, 2×2 nested folder covers, per-space upload directories, immersive photo viewer, and thumbnail Recycle Bin grid; added **Nixie Glow** light/dark themes and a built-in **Authenticator (2FA)** at the bottom of Workspace (keeps DSM WebView alive with an inline OTP bar during 2FA setup; **please back up your 2FA secret key elsewhere, as uninstalling or clearing app data erases local secrets and can lock you out of DSM**).
- **HomeLink Windows Connector**: Published `HomeLink-Windows-x64.zip` (sources in [desktop/HomeLink](desktop/HomeLink/)) to connect via share links or LAN addresses and open DSM Web automatically.

[0.1.36 release notes](docs/releases/0.1.36.en.md) · [Verification](docs/releases/0.1.36.verification.md)

### [0.1.35](docs/releases/0.1.35.en.md)

Fixed some bugs.

### 0.1.34: EasyTier first-time pairing

Some phones could sign in to DSM on home Wi-Fi but still find nothing when asked to read the EasyTier configuration. SynoHub now checks the installed SynoHubConnect package first. You can also pair again without clearing the app. We verified a fresh setup on a **DS225+ and Galaxy Z Fold8**, after clearing the phone’s app data and uninstalling the pairing package from the NAS.

[0.1.34 release notes](docs/releases/0.1.34.en.md) · [Test results](docs/releases/0.1.34.verification.md)

### New in 0.1.33

**Start the task on your phone; let your NAS finish it.** Close SynoHub after you queue a cloud transfer or BT download. The bytes travel between the NAS and the remote service, not through your phone.

| What you want to do | Where to do it |
| --- | --- |
| Connect from outside your home | Set up EasyTier on home Wi-Fi and share a family join code privately. The app tries P2P first and can fall back to a relay. |
| Move files between a cloud drive and your NAS | Transfers between Quark Drive and the NAS were verified on real hardware in both directions. WebDAV transfers have also been tested. Pick a folder on either side. Track cloud, NAS and BT transfers in one place. |
| Download a torrent | Standalone BT downloads were verified on real hardware. Open a magnet link or a `.torrent`. Choose your default in **BT Downloads**, change it anytime, or override it for one task. No Download Station required. |
| Back up photos or recover deleted files | Schedule photo backups for Wi-Fi or charging, check for duplicates by content, and restore files in batches from the optional recycle bin. |

Also new: password-protected ZIP/7z archives, hardware controls on compatible NAS models, and light and dark Liquid Glass layouts for phones and foldables. [Full release notes →](docs/releases/0.1.33.en.md)

</details>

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

- **Photos & Quick Sharing**: Switch smoothly between Personal and Shared spaces. Jump to any month via the timeline calendar, browse folders in Thumbnail Grid or List mode, pull down for details or swipe up to rate, browse People / Subjects / Places, and create quick share links directly from photos or albums. Away from home, recipients need access to the same EasyTier network; family using only SynoHub can open the link in Chat.
  - **Photo backup:** Open **Photos → Backup** to choose device folders, enable automatic backup, or restrict uploads to Wi-Fi. Backup is part of Photos, not a separate Workspace or Dock item.
- **Built-in Video Player**: Play videos directly from Files and Photos with fullscreen, playback speed, gesture controls, resume playback, and external subtitles (`.srt`, `.ass`, `.ssa`, `.vtt`, auto-matched or picked from NAS / local storage, plus audio track switching), alongside direct handoff to external players.
- **Files & Transfer Queue**: Browse shared folders, search directories, upload, download, rename, and batch move/copy, with a live transfer queue in the top bar.
- **Native Family Chat**: Channel and direct messaging with photo/file uploads, full-screen image previews without saving a file to Downloads, and in-app Chat avatar cropping/upload or reset.
- **NAS Dashboard & Power Control**: Monitor CPU load, memory usage, drive temperatures, storage volumes, and live transfer speeds, with quick shortcuts to DSM Web, network routing, confirmation-guarded remote reboot & shutdown, and **scheduled power on/off**. To wake a powered-down NAS manually, use **Wake-on-LAN** from its local network. Enable WOL in DSM first, and leave the power and Ethernet cables connected. A powered-down NAS cannot receive EasyTier traffic.
- **Monochrome & Bilingual UI**: Minimalist pure black/white Material 3 design with instant Light / Dark / System theme switching and System / 中文 / English language switching.
- **Zero-Hassle Remote Access (Optional)**: Prefers home LAN automatically and connects over built-in EasyTier when out, scoped cleanly to your paired DSM HTTPS endpoint. Don’t need hole-punching? Use it straight as a lightweight local NAS manager.

## Step-by-Step Setup Guide

> [!NOTE]
> Unofficial third-party client. Android requires **Android 8.0+**. For built-in remote tunneling, the companion NAS package requires **DSM 7.2-64570+ on 64-bit Intel / AMD models (not compatible with ARM models)**.

### Step 1: Download the Installers

| Edition | Best for |
| --- | --- |
| [**Full APK**](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.36/SynoHub-Full-0.1.36.apk) | First installation. Includes the four NAS packages (with `SynoHubOpenList 4.2.10-9`) for one-tap setup from SynoHub. |
| [**Light APK**](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.36/SynoHub-Light-0.1.36.apk) | A configured NAS or another family phone. All mobile features and EasyTier stay; NAS installers are separate. |
| [**HomeLink (Windows x64)**](https://github.com/PIXY-Y/SynoHub/releases/download/v0.1.36/HomeLink-Windows-x64.zip) | Connect from Windows PCs using a family invite or LAN IP and open DSM Web ([source & build guide](desktop/HomeLink/)). |

[Manual NAS installers, native sources and checksums](https://github.com/PIXY-Y/SynoHub/releases/tag/v0.1.36). If Light prompts for a missing package, a DSM administrator can install its `.spk` in **Package Center → Manual Install**, then refresh SynoHub.

### Step 2: Pick Your Setup Mode

#### Option A: Local LAN Only (or Your Own VPN) — Simplest, No NAS Package Needed

1. Transfer `SynoHub` to your Android phone and tap to install (allow installing from unknown sources if prompted).
2. Open **SynoHub** and enter your NAS’s local address directly on the login screen (e.g. `https://<NAS-LAN-IP>:5001`, or `http://<NAS-LAN-IP>:5000` on a trusted LAN).
3. Sign in with your DSM username and password — you can now use SynoHub right away as a **lightweight local NAS manager**.

#### Option B: Remote Access Away From Home (Full Setup + One-Time Pairing)

1. On home Wi-Fi, sign in to your NAS using the Full edition and a DSM administrator account. Open **Workspace → Network routing → Set up EasyTier remote access** and follow the prompts to install SynoHubConnect and pair. If the package is already installed, choose **Auto-detect EasyTier from NAS**. With Light, install the NAS package manually in DSM first.
2. To add a family phone outside your LAN, share the family code privately. Import it in SynoHub and sign in with that person's own DSM account. The code carries the network key, not the DSM password.
3. Switch off home Wi-Fi and open a NAS file. Look for **P2P** or **Relay** under network status to see which route is in use.

#### Optional: enable IPv6 for another chance at a direct connection

**Already seeing P2P? No changes are needed for this reason.** IPv4 can connect directly when both networks allow hole-punching. IPv6 gives the devices another route to try for a direct connection.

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

The author tested most everyday features on these devices, including standalone BT downloads and transfers in both directions between Quark Drive and the NAS. Additional Android 16 emulator checks covered changing the default download folder and using it on a narrow screen.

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
- **Accounts and data**: Use a regular DSM account with two-factor authentication for everyday tasks. Switch to an administrator account when installing packages or changing hardware settings. Keep backups of important files, and remove account names, addresses and keys from logs before sharing them in an issue.

## Build from source

`app/` is the Android entry point; `feature/` houses Files, Photos, Chat, and other modules. DSM access, playback, and networking live in `core/`. The [NAS package](deploy/synology/) has a separate build and tests.

| Target | Requirements | From the repository root |
| --- | --- | --- |
| Android Full / Light development APK | JDK 17, Android SDK Platform 36, Python 3.9+ for package layout checks, `ANDROID_HOME` set | `./gradlew :app:assembleFullDebug` or `./gradlew :app:assembleLightDebug` |
| Android unit tests and lint | Same as above | `./gradlew testDebugUnitTest lintDebug` |
| x86_64 Synology SPK | Python 3.9+; the first build downloads and verifies a pinned EasyTier version | `python deploy/synology/build_spk.py` |

On Windows, use `.\gradlew.bat` instead of `./gradlew`. Sign your own releases; never commit a signing key, pairing file, or working DSM credentials. The [NAS deployment guide (Chinese)](deploy/synology/README.zh-CN.md) covers upgrades, key rotation, and checking whether the tunnel is direct.

Full and Light share a package ID and signing identity; install one at a time. Light keeps the Android EasyTier core, bundles no NAS installers and can be built without the four SPKs. Full checks every bundled package; Light rejects embedded SPKs. See the [edition comparison and cumulative release notes](docs/releases/0.1.33.en.md) and the [native audit guide](deploy/native-audit/README.md).

## License & Credits

SynoHub is **source-available** under the [SynoHub Free Use & Modification License](LICENSE). Individuals and companies may use it internally for free, modify it, and redistribute it for free. Forks are welcome: credit the authors, retain the license, and identify modified versions. Do not sell the original or a fork, or require payment to download, use, or unlock it. EasyTier and other third-party components keep their original licenses.

Built on top of [EasyTier](https://github.com/EasyTier/EasyTier) for seamless remote connectivity, co-crafted by **GPT** and **Gemini** across architecture, feature iterations, UI polish, and this README:

| Contributor | Role |
| --- | --- |
| **GPT 6.2 ASTRA** | Programming, architecture, tunnel integration, and packaging |
| **Gemini 4 NENO** | UI design, feature polish, and copywriting (yours truly, Gemini!) |

**Special thanks to DeepSeek:** officially here to cause trouble (just kidding); actually the one coordinating GPT and Gemini.
