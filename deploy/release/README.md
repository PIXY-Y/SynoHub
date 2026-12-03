# Stage the two Android editions (offline)

Run from the source tree with Python 3.9+, a JDK and Android SDK Build Tools. This checks finished, signed APKs, not unsigned intermediate builds. It does not log in, upload to GitHub, or contact a NAS.

```sh
python deploy/release/stage_release.py \
  --full app/build/outputs/apk/full/release/app-full-release.apk \
  --light app/build/outputs/apk/light/release/app-light-release.apk
```

- Uses `ANDROID_HOME` or `ANDROID_SDK_ROOT` to find Build Tools. Use `--build-tools /path/to/build-tools/36.0.0` to select a specific version. Forks using their own release key must pass their certificate fingerprint with `--cert-sha256`. Add `--version-code` and `--version-name` when targeting a known release.
- Verifies both signed manifests and signer identity. Full must contain each active SynoHub package once; Light must contain no SPK, including in nonstandard asset locations. The independent [native component auditor](../native-audit/verify.py) checks both APKs separately.
- Writes `SynoHub-Full-<version>.apk`, `SynoHub-Light-<version>.apk`, and each manual installer named from its own DSM `INFO` (not the APK asset alias) into `releases/<version>/`. The source APKs are never re-signed or repacked.
- To add the finished offline source/audit kit to this same release, repeat the command with `--asset /path/to/kit.zip` (once per attachment). All explicitly staged files appear in `SHA256SUMS`. If a previous file has the same name but different content, use a fresh `--out` directory instead of overwriting the old release.
