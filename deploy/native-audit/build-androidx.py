"""Build standalone graphics-path JNI for four Android ABIs from the prepared module, using the NDK."""
import argparse
import os
from pathlib import Path
import subprocess

FLAGS = """-std=c++17 -fPIC -O2 -DNDEBUG -Wno-unused-command-line-argument -fno-exceptions
-fno-unwind-tables -fno-asynchronous-unwind-tables -fno-rtti -ffast-math -ffp-contract=fast
-fvisibility-inlines-hidden -fvisibility=hidden -fomit-frame-pointer -ffunction-sections
-fdata-sections -Wl,--hash-style=both -Wl,--gc-sections -Wl,-Bsymbolic-functions -nostdlib++
-shared -Wl,-z,max-page-size=16384 -Wl,--version-script=libandroidx.graphics.path.map
-Wl,-soname,libandroidx.graphics.path.so -Wl,-s""".split()
TARGETS = {"armeabi-v7a":"armv7a-linux-androideabi", "arm64-v8a":"aarch64-linux-android",
           "x86":"i686-linux-android", "x86_64":"x86_64-linux-android"}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("source", type=Path); p.add_argument("output", type=Path)
    p.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"), required=not os.environ.get("ANDROID_NDK_HOME"))
    args = p.parse_args()
    cc = next((args.ndk / "toolchains/llvm/prebuilt").glob("*/bin/clang++" + (".exe" if os.name == "nt" else ""))).resolve()
    for abi, triple in TARGETS.items():
        target = args.output.resolve() / abi / "libandroidx.graphics.path.so"
        target.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run([str(cc), "--target=" + triple + "21", *FLAGS, "Conic.cpp", "PathIterator.cpp", "pathway.cpp", "-o", str(target)],
                       cwd=args.source / "src/main/cpp", check=True)
        print(target)


if __name__ == "__main__":
    main()
