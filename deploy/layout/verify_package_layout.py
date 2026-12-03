"""Check first-install DSM public share declarations in all source and candidate packages.

Run without arguments for all packages under deploy/. At release time, pass the actual
--spk files and/or --apk; every SPK anywhere inside each APK is inspected. This
checks declarations and direct shared-folder creation in installer hooks. It does
not execute package code, change a NAS, or inspect historical releases by default.
"""
import argparse
import json
from pathlib import Path, PurePosixPath
import re
import sys
import tarfile
import zipfile


SHARE = "SynoHub"


def identity(info, location):
    ids = re.findall(r'^package\s*=\s*["\']?([\w.-]+)["\']?\s*$', info.decode("utf-8"), re.M)
    if len(ids) != 1:
        raise ValueError(f"{location}: expected one package ID in INFO")
    return ids[0]


def unique_keys(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"duplicate JSON key {key!r}")
        obj[key] = value
    return obj


def public_shares(resource, location):
    if resource is None:
        return frozenset()
    try:
        resource = json.loads(resource, object_pairs_hook=unique_keys)
        if not isinstance(resource, dict):
            raise ValueError("expected resource object")
        if "data-share" not in resource:
            return frozenset()
        shares = resource["data-share"]["shares"]
        if not isinstance(shares, list):
            raise ValueError("expected data-share.shares array")
        names = [share["name"] for share in shares]
        if any(name != SHARE for name in names) or len(names) > 1:
            raise ValueError(f"only one {SHARE!r} share is allowed, got {names!r}")
        return frozenset(names)
    except (ValueError, KeyError, TypeError) as e:
        raise ValueError(f"{location}: invalid conf/resource: {e}") from e


def check_hook(data, location):
    # The public share is owned by DSM's resource worker, not created by a shell hook.
    lines = data.decode("utf-8").replace("\\\r\n", "").replace("\\\n", "").splitlines()
    for line in lines:
        if line.lstrip().startswith("#"):
            continue
        if (re.search(r"\bsynoshare\b[^;|\n]*--(?:add|create|rename)\b", line)
                or ("SYNO.Core.Share" in line and re.search(r"\b(?:create|rename)\b", line))):
            raise ValueError(f"{location}: declare public shares in conf/resource, not an install hook")


def source_packages(deploy):
    roots = {p.parent for p in deploy.rglob("INFO")} | {p.parent for p in deploy.rglob("build_spk.py")}
    roots.update(p.parent.parent for p in deploy.rglob("resource") if p.parent.name == "conf")
    if not roots:
        raise ValueError(f"{deploy}: no package sources found")
    found = {}
    for root in sorted(roots):
        info = root / "INFO"
        if not info.is_file():
            raise ValueError(f"{root}: package declaration or builder without INFO")
        pid = identity(info.read_bytes(), root)
        if pid in found:
            raise ValueError(f"{root}: duplicate source package ID {pid}")
        resource = root / "conf" / "resource"
        found[pid] = public_shares(resource.read_bytes() if resource.exists() else None, root)
        for hook in sorted((root / "scripts").rglob("*")):
            if hook.is_file():
                check_hook(hook.read_bytes(), hook)
    return found


def packaged_spk(stream, location, sources):
    info = resource = None
    seen = set()
    with tarfile.open(fileobj=stream, mode="r:*") as contents:
        for entry in contents:
            name = str(PurePosixPath(entry.name))
            if name not in ("INFO", "conf/resource") and not name.startswith("scripts/"):
                continue
            if entry.isdir() and name.startswith("scripts/"):
                continue
            if not entry.isfile() or name in seen:
                raise ValueError(f"{location}: ambiguous or non-file archive entry {name}")
            seen.add(name)
            data = contents.extractfile(entry).read()
            if name == "INFO":
                info = data
            elif name == "conf/resource":
                resource = data
            else:
                check_hook(data, f"{location}:{name}")
    if info is None:
        raise ValueError(f"{location}: missing INFO")
    pid = identity(info, location)
    if pid not in sources:
        raise ValueError(f"{location}: {pid} has no active source package")
    shares = public_shares(resource, location)
    if shares != sources[pid]:
        raise ValueError(f"{location}: {pid} public share declaration differs from source")
    return pid


def packaged_apk(path, sources, edition=None):
    found = []
    with zipfile.ZipFile(path) as contents:
        for entry in contents.infolist():
            if not entry.is_dir() and entry.filename.lower().endswith(".spk"):
                if edition == "light":
                    raise ValueError(f"{path}: Light must not contain {entry.filename}")
                location = f"{path}!{entry.filename}"
                with contents.open(entry) as stream:
                    found.append(packaged_spk(stream, location, sources))
    if edition == "full" and sorted(found) != sorted(sources):
        raise ValueError(f"{path}: Full needs exactly one SPK per active package; found {found}")
    if not found and edition != "light":
        raise ValueError(f"{path}: no SPK files in APK")
    return found


def model_install_orders(packages, sources):
    """Apply declarations to an empty DSM resource registry, for each install prefix."""
    if len(packages) != len(set(packages)):
        raise ValueError("install-order model requires one artifact per package ID")
    def install(remaining, registered):
        if not remaining:
            return 1, 0
        orders = prefixes = 0
        for pid in remaining:
            next_registry = registered | sources[pid]
            if next_registry - {SHARE}:
                raise ValueError(f"installing {pid} registered unexpected public shares: {next_registry}")
            count, partial = install(remaining - {pid}, next_registry)
            orders += count
            prefixes += partial + 1
        return orders, prefixes
    return install(set(packages), set())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--deploy", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--spk", nargs="+", type=Path, action="extend", default=[])
    parser.add_argument("--apk", nargs="+", type=Path, action="extend", default=[])
    parser.add_argument("--source-only", action="store_true", help="check package sources only (default without archives)")
    parser.add_argument("--edition", choices=("full", "light"), help="verify Full ships all active packages or Light ships none")
    parser.add_argument("--model-orders", action="store_true",
                        help="simulate the empty registry for all install orders of the given SPKs / each APK")
    opts = parser.parse_args(argv)
    if opts.source_only and (opts.spk or opts.apk):
        parser.error("--source-only must not be combined with --spk/--apk")
    if opts.model_orders and not (opts.spk or opts.apk):
        parser.error("--model-orders requires candidate SPKs or an APK")
    try:
        sources = source_packages(opts.deploy)
        for pid, shares in sorted(sources.items()):
            print(f"source {pid}: {', '.join(sorted(shares)) or '(private only)'}")
        def report_orders(ids):
            if opts.model_orders:
                orders, prefixes = model_install_orders(ids, sources)
                print(f"clean-install declaration model: {orders} complete orders, {prefixes} nonempty ordered prefixes")
        ids = []
        for path in opts.spk:
            with path.open("rb") as stream:
                pid = packaged_spk(stream, path, sources)
                ids.append(pid)
                print(f"SPK {path}: {pid}")
        if ids:
            report_orders(ids)
        for path in opts.apk:
            ids = packaged_apk(path, sources, opts.edition)
            print(f"APK {path}: {', '.join(ids)}")
            report_orders(ids)
    except (OSError, ValueError, tarfile.TarError, zipfile.BadZipFile) as e:
        print(f"package layout check failed: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
