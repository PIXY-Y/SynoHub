# SynoHub Android native audit kit · 手机端原生组件审计

Full 和 Light 共用本附件。审计对象是 APK 内全部 10 个 `.so`（3 个组件）；完整版的 DSM 套件是运行在 NAS 上的另一组产物，不是这 10 个文件。本附件不含安装包、签名私钥、用户配置或任何真实 NAS 会话。

## 一键核对 / Verify offline

在 Release 下载 APK 和 **SynoHub-native-sources.zip**，解压源码附件，在解压目录执行（Python 3.9+ 标准库，Windows、Linux、macOS 均可）。只要核对其中一个版本就只传一个 APK：

```sh
python verify.py Full.apk Light.apk --sources sources
```

脚本直接读取 APK 的 ZIP 条目，逐个对 SHA-256；额外/遗漏/同路径重复的原生文件或不匹配的字节均返回失败。它也能校验附件里的每个源码归档。哈希依据是独立的上游 AAR 条目及本项目原生构建记录，而非运行时信任 APK 自报。校验不代替 APK 签名检查，也不证明源码没有漏洞。

如需独立于附件核对两个上游官方 Maven 二进制，下载 [MapLibre AAR](https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk/11.13.5/android-sdk-11.13.5.aar) 和 [AndroidX AAR](https://dl.google.com/dl/android/maven2/androidx/graphics/graphics-path/1.0.1/graphics-path-1.0.1.aar)，重复传 `--aar`。脚本先校验 AAR 整包，再读每个 `jni/<abi>` 条目对照。仓库中同一脚本位于 `deploy/native-audit/verify.py`。

```sh
python verify.py Full.apk --aar android-sdk-11.13.5.aar --aar graphics-path-1.0.1.aar
```

| 文件 | 上游及内容 | 实际核对范围 |
|---|---|---|
| `libeasytier_core.so` × 2 | [EasyTier v2.6.4](https://github.com/EasyTier/EasyTier/tree/8428a89d2dabc94c97d370ec607c6ca142473626)，arm64-v8a / x86_64。实际是启动为子进程的 Rust CLI，不是 JNI。 | 上游完整快照 + Cargo.lock + `cargo vendor --locked` 所有 1,114 个依赖源码目录，含 git 依赖；无项目私有补丁。此前的 Android NDK 构建产物与两个 APK 条目分别对照。 |
| `libmaplibre.so` × 4 | [MapLibre Native Android 11.13.5](https://github.com/maplibre/maplibre-native/releases/tag/android-v11.13.5)，commit `9e2084d3a7707bfdbb4bafdeb1bd067578b31585`，OpenGL release。 | 完整主仓快照 + 48 个递归子模块挂载点，各自的版本、路径、哈希见 `maplibre-submodules.json`。附上游 Android 构建命令；四个 ABI 与官方 Maven AAR 字节一致。未验证从源码重编后逐字节相同。 |
| `libandroidx.graphics.path.so` × 4 | [AndroidX graphics-path 1.0.1](https://developer.android.com/jetpack/androidx/releases/graphics#graphics-path-1.0.1)，[发布对应模块](https://android.googlesource.com/platform/frameworks/support/+/8a05a22af450d589ef911d772a001a49dcb05b71/graphics/graphics-path/)，含 JNI/C++、Kotlin、测试、上游 Gradle/CMake 文件。 | 四个 ABI 与 Google Maven AAR 字节一致；另用 NDK r28c 从模块源码重建了四个 ELF。**重建 ELF 的哈希与 Google 发布的二进制不同。** |

两个四架构组件均为 arm64-v8a、armeabi-v7a、x86、x86_64。MapLibre 和 AndroidX 在 SynoHub 中使用原版发布依赖，没有打私有补丁。上游和各依赖在归档中保留自己的许可证和版权声明，**不适用 SynoHub 自身的收费限制**。

## 从附件构建 / Build from the kit

Linux 推荐；解包脚本用 Python 3.12+ 的安全 tar 解包。新建的工作目录必须不存在。源码附件不是整个操作系统/编译环境镜像：JDK、Android SDK/NDK、Rust、Node、Gradle/构建插件等按构建说明安装，MapLibre 的 Gradle、npm 可能联网拉取构建依赖。未声明整个 APK 或三个组件均可跨机器逐字节复现。

```sh
# 1. EasyTier: Rust 1.95.0, NDK r28c, protoc 28.3; preinstall both Android rustup targets.
python3 prepare.py easytier sources work-easytier
ANDROID_NDK_HOME=/path/to/ndk/r28c sh build-easytier.sh work-easytier out/easytier
# 仓库内的同一脚本为 deploy/android-core/build.sh。准备好的工作目录使用离线 Cargo 源。
# 脚本还会应用附件内的 SynoHub Android 补丁，将用户选择的网络限制在独立的 EasyTier 进程。

# 2. MapLibre: JDK 17, Node (see upstream .nvmrc), Android SDK + NDK 28.1.13356709.
python3 prepare.py maplibre sources work-maplibre
sh build-maplibre.sh work-maplibre
# 调用上游 platform/android 的 make apackage；不执行发布或签名命令。

# 3. AndroidX JNI: standalone native rebuild, does not require compiling the full AndroidX monorepo.
python3 prepare.py androidx sources work-graphics
python3 build-androidx.py work-graphics out/graphics --ndk /path/to/ndk/r28c
```

The same source kit and verifier serve both APK variants. The native hashes establish which binaries shipped, not the absence of vulnerabilities. EasyTier is built from Rust source. For MapLibre and AndroidX we independently compared every ABI to its published Maven AAR. AndroidX also builds from the supplied native sources with r28c, but that result is **not bit-identical** to Google's AAR. Upstream sources, build scripts, version pins, licenses and checksums are supplied separately from APK signing material.
