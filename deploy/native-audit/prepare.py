"""Unpack only verified source archives into a NEW work directory (Python 3.12+, Linux recommended)."""
import argparse
import json
from pathlib import Path
import shutil
import tarfile
from verify import HERE, digest


def unpack(src, dest, strip_root=False):
    with tarfile.open(src, "r|gz") as tar:
        for entry in tar:
            if strip_root:
                _, _, name = entry.name.partition("/")
                if not name:
                    continue
                # Tar hard links are archive-root relative.
                if entry.islnk():
                    entry.linkname = entry.linkname.partition("/")[2]
                entry.name = name
            tar.extract(entry, dest, filter="data")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("component", choices=["easytier", "maplibre", "androidx"])
    p.add_argument("sources", type=Path)
    p.add_argument("work", type=Path)
    args = p.parse_args()
    hashes = json.loads((HERE / "source-sha256.json").read_text())
    args.work.mkdir(parents=True, exist_ok=False)

    def extract(name, target, strip=False):
        archive = args.sources / name
        with archive.open("rb") as fp:
            if digest(fp) != hashes[name]:
                raise ValueError(f"Wrong source archive: {name}")
        unpack(archive, target, strip)

    if args.component == "easytier":
        extract("EasyTier-v2.6.4-source.tar.gz", args.work, True)
        extract("easytier-cargo-vendor.tar.gz", args.work)
        config = args.work / ".cargo/config.toml"
        config.parent.mkdir(exist_ok=True)
        # Keep upstream target settings if present and add Cargo's locked source replacement.
        with config.open("a", encoding="utf-8") as f:
            f.write("\n" + (HERE / "cargo-vendored.toml").read_text())
    elif args.component == "maplibre":
        extract("maplibre-native-android-v11.13.5.tar.gz", args.work, True)
        for m in json.loads((HERE / "maplibre-submodules.json").read_text()):
            extract("modules/" + m["commit"] + ".tar.gz", args.work / m["path"], True)
    else:
        extract("androidx-graphics-path-1.0.1.tar.gz", args.work)
        shutil.copyfile(HERE / "AndroidX-LICENSE.txt", args.work / "LICENSE.txt")
    print(args.work.resolve())


if __name__ == "__main__":
    main()
