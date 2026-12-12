"""Create a Release attachment from the source archives listed in source-sha256.json."""
import argparse
import json
from pathlib import Path
import zipfile
from verify import HERE, digest


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("source_dir", type=Path)
    p.add_argument("output_zip", type=Path)
    args = p.parse_args()
    manifest = json.loads((HERE / "source-sha256.json").read_text())
    with zipfile.ZipFile(args.output_zip, "x", allowZip64=True) as z:
        for name in ["README.md", "AndroidX-LICENSE.txt", "verify.py", "native-sha256.json",
                     "source-sha256.json", "maplibre-submodules.json", "prepare.py", "build-androidx.py",
                     "build-maplibre.sh", "cargo-vendored.toml", "make-kit.py"]:
            z.write(HERE / name, name)
        recipe = HERE.parent / "android-core/build.sh"
        recipe = recipe if recipe.is_file() else HERE / "build-easytier.sh"
        z.write(recipe, "build-easytier.sh")
        for name in ("synohub-direct-network.patch", "synohub-quic-port-forward.patch", "synohub_android_network.rs"):
            z.write(recipe.with_name(name), name)
        for name, h in manifest.items():
            file = args.source_dir / name
            with file.open("rb") as f:
                if digest(f) != h:
                    raise ValueError(f"Wrong source archive: {file}")
            z.write(file, "sources/" + name)
    print(args.output_zip)


if __name__ == "__main__":
    main()
