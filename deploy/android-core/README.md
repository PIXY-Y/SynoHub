# Android EasyTier core

SynoHub uses two Android NDK builds of the EasyTier 2.6.4 CLI, for `arm64-v8a` and `x86_64`. The executable is installed in the APK’s native library directory and runs under the normal app UID. It is **not** the Linux CLI, a JNI library, or a system VPN. The DSM package continues to use its own Linux binary.

**支持范围：** 本版支持 TCP、UDP、WebSocket/WSS、WireGuard，以及 SynoHub 使用的 no-TUN 端口转发。没有编入 QUIC、KCP、FakeTCP 和 Zstd 压缩；此前手动填写只使用这些传输方式的节点，不适用于此 Android 内核。Android 系统 VPN 槽位不受影响。

**Supported scope:** TCP, UDP, WebSocket/WSS, WireGuard and the no-TUN port forwards used by SynoHub. This build does not include the optional QUIC, KCP, FakeTCP or Zstd compression features. A hand-written configuration that depends exclusively on an omitted transport will not connect using this build.

The Rust `tun` and `magic-dns` compile-time features are required by upstream v2.6.4’s Android types; SynoHub still explicitly sets `no_tun = true` at runtime. No root privileges or changes to Android’s sandbox or seccomp policy are required.

The recipe applies the included SynoHub Android network patch. If the user enables direct EasyTier routing, the Android launcher passes the selected OS network handle to this native child. It requests binding before creating the runtime or opening any sockets, without changing the main App's network. The normal system route is used when the option is off; when Android denies a requested binding, the child reports the rejection and exits without silently using another route.

## Build and inspect

Use Rust 1.95.0, Android NDK r28c, `protoc` 28.3 and the matching source tarball supplied alongside the SynoHub installers. On Linux:

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r28c \
  sh deploy/android-core/build.sh /path/to/EasyTier-v2.6.4-source.tar.gz /tmp/synohub-cores
python3 deploy/android-core/verify_elf.py /tmp/synohub-cores
```

The source tarball is SHA-256 checked before compilation. The ELF verifier checks the ABI, PIE type, Android’s `/system/bin/linker64` and 16 KiB segment alignment. See `THIRD-PARTY.txt` for upstream source and license information.
