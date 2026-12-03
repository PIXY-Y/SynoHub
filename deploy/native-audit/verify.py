"""Offline native artifact audit. Python 3.9+, no Android SDK or dependencies."""
import argparse
import hashlib
import json
from pathlib import Path
import sys
import zipfile

HERE = Path(__file__).resolve().parent
AARS = {
    "ee2eac05c1560e9281127190ddb65e4029180a8c923bd8587daff9b9447ac771": "libmaplibre.so",
    "8ca4032b6d79b351f0b59ad4b580eddbb9423e1652f7c958830687f1eee2ec03": "libandroidx.graphics.path.so",
}


def digest(stream):
    sha = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(block)
    return sha.hexdigest()


def verify_apk(apk, expected):
    seen = set()
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.infolist():
            name = entry.filename
            if entry.is_dir() or not name.lower().endswith(".so"):
                continue
            if name in seen or name not in expected:
                raise ValueError(f"{apk}: unexpected or duplicate native entry {name}")
            seen.add(name)
            with archive.open(entry) as fp:
                actual = digest(fp)
            if actual != expected[name]:
                raise ValueError(f"{apk}!{name}: SHA-256 mismatch ({actual})")
            print(f"  {actual}  {name}")
    missing = expected.keys() - seen
    if missing:
        raise ValueError(f"{apk}: missing native entries {sorted(missing)}")
    print(f"OK {apk}: all {len(seen)} .so entries match.")


def main():
    cmd = argparse.ArgumentParser(description=__doc__)
    cmd.add_argument("apk", type=Path, nargs="+", help="Full and/or Light release APK")
    cmd.add_argument("--sources", type=Path, help="also verify all archives in the expanded source kit")
    cmd.add_argument("--aar", type=Path, action="append", default=[], help="optional independent comparison with an original pinned Maven AAR; repeat for both")
    args = cmd.parse_args()
    try:
        expected = json.loads((HERE / "native-sha256.json").read_text(encoding="utf-8"))
        for apk in args.apk:
            verify_apk(apk, expected)
        for aar in args.aar:
            with aar.open("rb") as fp:
                library = AARS.get(digest(fp))
            if not library:
                raise ValueError(f"Unrecognized upstream AAR digest: {aar}")
            with zipfile.ZipFile(aar) as upstream:
                for name, h in expected.items():
                    if name.endswith("/" + library):
                        member = "jni/" + name.split("/", 1)[1]
                        with upstream.open(member) as f:
                            if digest(f) != h:
                                raise ValueError(f"Differs from upstream {aar}!{member}")
            print(f"OK original AAR {aar.name}: {library}")
        if args.sources:
            manifest = json.loads((HERE / "source-sha256.json").read_text(encoding="utf-8"))
            for name, checksum in manifest.items():
                with (args.sources / name).open("rb") as f:
                    if digest(f) != checksum:
                        raise ValueError(f"source SHA-256 mismatch: {name}")
            print(f"OK {len(manifest)} source archives.")
    except (OSError, ValueError, zipfile.BadZipFile, RuntimeError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
