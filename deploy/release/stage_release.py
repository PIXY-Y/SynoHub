"""Prepare signed Full/Light APKs and manual DSM installers locally; never uploads anything."""
import argparse
import hashlib
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

DEPLOY = Path(__file__).resolve().parents[1]
REPO = DEPLOY.parent
sys.path.insert(0, str(DEPLOY / "layout"))
import verify_package_layout as layout

OFFICIAL_CERT = "11395b2584746ce7e3a8af47c77ddfecda9831d620bf67903eacfac541c8bcf5"


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def run(argv):
    r = subprocess.run(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding="utf-8", errors="replace")
    if r.returncode:
        raise ValueError(f"{Path(argv[0]).name} failed: {(r.stderr or r.stdout).strip()[-1500:]}")
    return r.stdout


def build_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise ValueError("Set ANDROID_HOME or pass --build-tools")
    dirs = [p for p in (Path(sdk) / "build-tools").iterdir() if re.fullmatch(r"\d+(\.\d+)*", p.name)]
    if not dirs:
        raise ValueError("No stable Android SDK Build Tools installed")
    return max(dirs, key=lambda p: tuple(map(int,p.name.split("."))))


def apk_identity(apk, tools):
    aapt = tools / ("aapt.exe" if os.name == "nt" else "aapt")
    java = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java") if os.environ.get("JAVA_HOME") else "java"
    output = run([java, "-jar", tools / "lib/apksigner.jar", "verify", "--print-certs", apk])
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$", output, re.M)
    if len(signers) != 1:
        raise ValueError(f"{apk}: expected one verified APK signer")
    fields = run([aapt, "dump", "badging", apk])
    pkg = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", fields, re.M)
    if not pkg or not re.fullmatch(r"[0-9A-Za-z]+[0-9A-Za-z._-]*", pkg[3]):
        raise ValueError(f"{apk}: invalid package/version in AndroidManifest.xml")
    return (*pkg.groups(), signers[0].lower())


def spk_name(info):
    pid = layout.identity(info,"SPK INFO")
    def field(name):
        matches = re.findall(r'^' + name + r'="([^"]+)"\s*$',info.decode("utf-8"),re.M)
        if len(matches) != 1:
            raise ValueError(f"expected one {name} in SPK INFO")
        return matches[0]
    version = field("version")
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+)*-[0-9]+", version) or field("arch") != "x86_64":
        raise ValueError(f"{pid}: expected a versioned x86_64 DSM package")
    return f"{pid}-{version}-x86_64.spk"


def extract_manual(full, work):
    result = []
    with zipfile.ZipFile(full) as apk:
        for entry in apk.infolist():
            if entry.is_dir() or not entry.filename.lower().endswith(".spk"):
                continue
            temp = work / "embedded.spk"
            with apk.open(entry) as src, temp.open("wb") as dest:
                shutil.copyfileobj(src, dest, length=1024*1024)
            with tarfile.open(temp, "r:*") as spk:
                info, = [m for m in spk if str(PurePosixPath(m.name)) == "INFO" and m.isfile()]
                name = spk_name(spk.extractfile(info).read())
            target = work / name
            if target.exists():
                raise ValueError(f"duplicate DSM package: {name}")
            temp.rename(target)
            result.append(target)
    return result


def stage(full, light, tools, out, cert, code, version, extras):
    fid = apk_identity(full, tools)
    if apk_identity(light, tools) != fid:
        raise ValueError("Full and Light must have the same package name, versionCode, versionName and signer")
    pkg, actual_code, actual_version, signer = fid
    if pkg != "com.synohub" or signer != cert.lower() or (code and actual_code != code) or (version and actual_version != version):
        raise ValueError(f"unexpected release identity: {fid}")
    sources = layout.source_packages(DEPLOY)
    layout.packaged_apk(full, sources, "full")
    layout.packaged_apk(light, sources, "light")
    print(run([sys.executable, DEPLOY / "native-audit/verify.py", full, light]).strip())
    out = out or REPO / "releases" / actual_version
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as directory:
        work = Path(directory)
        artifacts = extract_manual(full, work)
        for edition, apk in (("Full",full),("Light",light)):
            dest = work / f"SynoHub-{edition}-{actual_version}.apk"
            shutil.copyfile(apk, dest)
            artifacts.append(dest)
        for extra in extras:
            dest = work / extra.name
            if any(p.name == extra.name for p in artifacts) or extra.name == "SHA256SUMS" or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]*",extra.name):
                raise ValueError(f"invalid or duplicate release attachment: {extra.name}")
            if extra.resolve() == (out/extra.name).resolve():
                artifacts.append(extra)  # Source kit prepared in place. Hash once; do not rewrite it.
            else:
                shutil.copyfile(extra,dest)
                artifacts.append(dest)
        sums = {p.name: digest(p) for p in sorted(artifacts,key=lambda p:p.name)}
        for p in artifacts:
            dest = out/p.name
            if dest.exists() and p.resolve()!=dest.resolve() and digest(dest)!=sums[p.name]:
                raise ValueError(f"existing artifact differs: {dest}; use a fresh --out")
        listing = work / "SHA256SUMS"
        listing.write_bytes("".join(f"{h}  {n}\n" for n,h in sums.items()).encode("ascii"))
        old = out / listing.name
        if old.exists():
            prev = set(old.read_text(encoding="ascii").splitlines())
            if not prev <= set(listing.read_text(encoding="ascii").splitlines()):
                raise ValueError("existing SHA256SUMS covers other files; pass them with --asset, or use a fresh --out")
        out.mkdir(exist_ok=True)
        for p in artifacts:
            if not (out/p.name).exists():
                p.replace(out/p.name)
        listing.replace(out/listing.name)
    print(f"Staged {pkg} {actual_version} ({actual_code}); signer SHA-256 {signer}\n{out}")
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--full", type=Path, required=True)
    parser.add_argument("--light", type=Path, required=True)
    parser.add_argument("--out", type=Path, help="default releases/<versionName>")
    parser.add_argument("--build-tools", type=Path, help="Android SDK Build Tools directory with aapt and lib/apksigner.jar")
    parser.add_argument("--cert-sha256", default=OFFICIAL_CERT, help="pinned signer (defaults to the official SynoHub key)")
    parser.add_argument("--version-code", help="also require this Android versionCode")
    parser.add_argument("--version-name", help="also require this versionName")
    parser.add_argument("--asset", action="append", type=Path, default=[], help="also stage and checksum this finished audit/source attachment (repeatable)")
    args = parser.parse_args()
    try:
        stage(args.full,args.light,args.build_tools or build_tools(),args.out,args.cert_sha256,args.version_code,args.version_name,args.asset)
    except (OSError, ValueError, KeyError, tarfile.TarError, zipfile.BadZipFile) as e:
        parser.exit(1, f"release not staged: {e}\n")

if __name__=="__main__":
    main()
