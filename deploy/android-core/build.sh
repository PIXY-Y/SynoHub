#!/bin/sh
# Linux host. Point these at the upstream NDK r28c and exact v2.6.4 source bundle.
# Also install Rust 1.95.0 and protoc 28.3, then run this script from any directory.
set -eu
recipe_dir=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
: "${ANDROID_NDK_HOME:?set the path to Android NDK r28c}"
src_archive=${1:?pass EasyTier-v2.6.4-source.tar.gz or the verified prepared source directory}
output=${2:?pass an output directory}
grep -qx 'Pkg.Revision = 28.2.13676358' "$ANDROID_NDK_HOME/source.properties"
mkdir -p "$output"
output=$(realpath "$output")
if [ -d "$src_archive" ]; then
    # prepare.py verified upstream and vendored dependency archives.
    cd "$src_archive"
    test -f Cargo.lock && test -d vendor
    export CARGO_NET_OFFLINE=true
else
    printf '%s  %s\n' 37fb83c61d16e5a1a88354eb96d0caf526748ffd92364ac22ffad09316bb337c "$src_archive" | sha256sum -c -
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    tar -xf "$src_archive" -C "$work"
    cd "$work/EasyTier-8428a89d2dabc94c97d370ec607c6ca142473626"
fi

direct_patch="$recipe_dir/synohub-direct-network.patch"
if ! patch --dry-run -s -f -R -p1 < "$direct_patch" >/dev/null 2>&1; then
    patch -s -f -p1 < "$direct_patch"
fi
quic_patch="$recipe_dir/synohub-quic-port-forward.patch"
if ! patch --dry-run -s -f -R -p1 < "$quic_patch" >/dev/null 2>&1; then
    patch -s -f -p1 < "$quic_patch"
fi
install -m644 "$recipe_dir/synohub_android_network.rs" easytier/src/synohub_android_network.rs

tool="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_PROFILE_RELEASE_LTO=off CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16 CARGO_PROFILE_RELEASE_STRIP=symbols CARGO_PROFILE_RELEASE_DEBUG=false
for abi in x86_64 arm64-v8a; do
    case "$abi" in arm64-v8a) triple=aarch64-linux-android;; *) triple=x86_64-linux-android;; esac
    rustup target add --toolchain 1.95.0 "$triple"
    lower=$(printf %s "$triple" | tr - _)
    upper=$(printf %s "$lower" | tr '[:lower:]' '[:upper:]')
    env "CARGO_TARGET_${upper}_LINKER=$tool/${triple}26-clang" \
        "CARGO_TARGET_${upper}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384" \
        "CC_$lower=$tool/${triple}26-clang" "CXX_$lower=$tool/${triple}26-clang++" "AR_$lower=$tool/llvm-ar" \
        cargo +1.95.0 build --locked --release --target "$triple" --package easytier --bin easytier-core \
            --no-default-features --features wireguard,websocket,smoltcp,socks5,tun,magic-dns,quic
    binary="${CARGO_TARGET_DIR:-target}/$triple/release/easytier-core"
    "$tool/llvm-readelf" --program-headers "$binary" | grep -F '/system/bin/linker64'
    mkdir -p "$output/$abi"
    install -m755 "$binary" "$output/$abi/libeasytier_core.so"
done
