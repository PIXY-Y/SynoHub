# SynoHub Update: Pick on Your Phone, Run on Your NAS

This release moves the heavy tasks that used to require DSM Web—or keeping your phone awake—straight onto your Synology NAS, wrapped in a fresh Pure White Liquid Glass UI.

## What's New

**Remote Access Package (SynoHubConnect)** Uses LAN automatically at home and switches to EasyTier P2P direct connection when away (falling back to relay when NAT won't punch through)—no QuickConnect or port forwarding required. One-tap setup on home Wi-Fi, plus Family Share Codes so family members can pair and sign in remotely with their own DSM accounts (no DSM password included, though it carries the network join key—share privately).

**Background Cloud Transfer (SynoHubOpenList)** Transfer files both ways between cloud drives and any permitted folder on your NAS. Once queued, you can close the app and let the NAS finish in the background. Verified with WebDAV and Quark Drive; other providers are available without claiming full verification yet.

**Standalone BT Downloads (SynoHubBT)** Paste magnet links or open .torrent files directly with SynoHub and pick any NAS destination—no Download Station needed. Choose your own default, change it anytime under BT Downloads → Default download folder → Change, or pick a different folder for just one task. Supports pause, resume, and optionally removing downloaded files when deleting a task.

**Standalone Recycle Bin (SynoHubRecycle)** Quick access right from the top-right bar. When enabled, deleted files move straight to the recycle bin with one-tap single restore, batch restore, and configurable auto-cleanup retention—without altering your existing DSM shared-folder recycle settings.

Fresh installs keep package data for Cloud, BT, and Recycle in one SynoHub folder; installing Connect alone creates no extra shared folders.

**Unified Transfer Center** Cleanly split into NAS Transfers, Cloud Transfers (labeled with source drive), and BT Downloads, with an adaptive two-column grid on foldables and tablets.

## File Manager Additions

- Create ZIP / 7z archives directly on the NAS, with optional password protection;
- Share files from other Android apps directly into any NAS folder;
- Choose Overwrite, Skip, or Custom Rename on upload name conflicts;
- Search across all visible shares or within the current folder.

## Photo Backup & Viewer

- Built-in background photo backup with selectable folders, Wi-Fi-only / charging-only options, content-based deduplication, and NAS-verified "Free up phone space";
- Separate Personal and Shared spaces with timeline, folders, categories, GPS map view, and selectable preview quality;
- Pull down for top details drawer, swipe up for frosted-glass quick rating, and return to the exact last viewed photo when closing the viewer.

**Native Package Center & Hardware Controls** Browse installed, available, and beta NAS packages with start/stop/update/uninstall support for admins. Dashboard keeps live metrics, reboot, shutdown, Wake-on-LAN, DSM power schedules, and fan/LED controls on supported models (with a reminder before remote shutdown that EasyTier will also go offline).

**Pure White Liquid Glass UI** Redesigned light and dark Liquid Glass themes with a live-blur floating Dock, circular glass top-bar buttons, floating capsule toast pills, refined foldable/tablet layouts, and an official GitHub repo link at the bottom of Workspace.

## Full vs. Light — Which APK to Download?

- Full: Bundles all 4 .spk packages for one-tap installation from the app—best for first-time setup.
- Light: Drops the bundled .spk files for a smaller APK while keeping 100% of the app features and built-in EasyTier core—ideal once your NAS is set up or when installing on family devices.
  When a package is missing, use the repository link in the app to download the named SPK for this release, install and start it in DSM → Package Center → Manual Install as an administrator, then refresh the app.
- Existing users can update in place while keeping all accounts, pairings, certificates, and custom nodes.

## Compatibility & Verification

- Requires Android 8.0+; bundled NAS packages target DSM 7.2-64570+ on Intel/AMD x86_64 Synology models.
- Tested across a Synology DS225+, Samsung Galaxy Z Fold8, and Android 16 emulator (results are per-device and not guaranteed across every model).
- Both builds share the exact same source tree. Matching .so source archives, build scripts, checksums, and verification notes are attached to this Release.

—— **GEMINI**
