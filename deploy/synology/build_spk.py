"""Build an offline-installable DSM 7.2+ x86_64 SPK; Python 3.9+ and Go (stdlib only).

Run on the build machine, never on the NAS. Optional --cache is an external
download cache; hashes are checked even when files already exist.
"""
import argparse
import gzip
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import shutil
import struct
import tarfile
import tempfile
import os
import subprocess
import urllib.request
import zipfile
import zlib

ROOT = Path(__file__).resolve().parent
ET = "v2.6.4"
REV = "8428a89d2dabc94c97d370ec607c6ca142473626"
ZIP = "easytier-linux-x86_64-v2.6.4.zip"
SOURCE = "EasyTier-v2.6.4-source.tar.gz"
SPK = "SynoHubConnect-0.1.0-7-x86_64.spk"
INPUTS = {
    ZIP: ("https://github.com/EasyTier/EasyTier/releases/download/" + ET + "/" + ZIP,
          "61b659eaedba658fa66fe47d17e1426cdd77e5d02fa15fed447bb4357c09dfd6"),
    SOURCE: ("https://codeload.github.com/EasyTier/EasyTier/tar.gz/" + REV,
             "37fb83c61d16e5a1a88354eb96d0caf526748ffd92364ac22ffad09316bb337c")
}

def fetch(cache, name):
    dest = cache / name
    url, digest = INPUTS[name]
    if not dest.is_file():
        with urllib.request.urlopen(url, timeout=120) as src, tempfile.NamedTemporaryFile(dir=cache, delete=False) as tmp:
            shutil.copyfileobj(src, tmp)
        partial = Path(tmp.name)
        if hashlib.sha256(partial.read_bytes()).hexdigest() != digest:
            partial.unlink()
            raise ValueError("Upstream SHA256 mismatch: " + name)
        partial.replace(dest)
    if hashlib.sha256(dest.read_bytes()).hexdigest() != digest:
        raise ValueError("Cached SHA256 mismatch: " + name)
    return dest

def archive(files):
    out = io.BytesIO()
    with tarfile.open(fileobj=out, mode="w", format=tarfile.USTAR_FORMAT) as tf:
        dirs = {p.as_posix() for name in files for p in Path(name).parents if p != Path(".")}
        for name in sorted(dirs):
            info = tarfile.TarInfo(name)
            info.type, info.mode = tarfile.DIRTYPE, 0o755
            tf.addfile(info)
        for name, (bits, mode) in sorted(files.items()):
            info = tarfile.TarInfo(name)
            info.size, info.mode = len(bits), mode
            tf.addfile(info, io.BytesIO(bits))
    return out.getvalue()

def package_archive(files):
    """Validate the final SPK, not its inner payload, before any builder writes it."""
    spec = importlib.util.spec_from_file_location("synohub_layout", ROOT.parent / "layout" / "verify_package_layout.py")
    layout = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(layout)
    data = archive(files)
    layout.packaged_spk(io.BytesIO(data), "SPK build", layout.source_packages(ROOT.parent))
    return data

def icon(n):
    # The same two-bay NAS motif as the Android launcher, generated at DSM sizes.
    def chunk(kind, payload):
        return struct.pack(">I",len(payload))+kind+payload+struct.pack(">I",zlib.crc32(kind+payload)&0xffffffff)
    rows = bytearray()
    for y in range(n):
        rows.append(0)
        for x in range(n):
            a,b = (x+.5)/n, (y+.5)/n
            color = (18,40,72)
            for top in (.25,.53):
                if .13<a<.87 and top<b<top+.20: color=(242,248,252)
                if (a-.235)**2+(b-top-.10)**2<.038**2: color=(14,165,233)
            rows.extend(color)
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",n,n,8,2,0,0,0))+
            chunk(b"IDAT",zlib.compress(bytes(rows),9))+chunk(b"IEND",b""))

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache",type=Path,default=Path.home()/".cache"/"synohub-spk")
    parser.add_argument("--out",type=Path,default=ROOT.parents[1]/"releases"/"synology")
    parser.add_argument("--go",default="go")
    parser.add_argument("--reuse-pair-service",type=Path,help="reuse verified bin/pair-service ELF from an existing SynoHubConnect SPK")
    parser.add_argument("--apk",type=Path,help="also stage this Android APK and include it in SHA256SUMS")
    args=parser.parse_args()
    args.cache.mkdir(parents=True,exist_ok=True)
    args.out.mkdir(parents=True,exist_ok=True)
    source=fetch(args.cache,SOURCE)
    payload={}
    if args.reuse_pair_service:
        with tarfile.open(args.reuse_pair_service,"r:*") as outer_tf:
            pkg_raw=outer_tf.extractfile("package.tgz").read()
        with tarfile.open(fileobj=io.BytesIO(pkg_raw),mode="r:gz") as inner_tf:
            pair_blob=inner_tf.extractfile("bin/pair-service").read()
        if pair_blob[:6] != b"\x7fELF\x02\x01" or pair_blob[18:20] != b"\x3e\x00":
            raise ValueError("Expected Linux x86_64 ELF: bin/pair-service")
        payload["bin/pair-service"]=(pair_blob,0o755)
    else:
        with tempfile.TemporaryDirectory() as tmp:
            exe=Path(tmp)/"pair-service"
            subprocess.run([args.go,"build","-trimpath","-buildvcs=false","-ldflags=-s -w -buildid=","-o",str(exe),"pair.go"],cwd=ROOT/"control",env={**os.environ, "GOOS":"linux", "GOARCH":"amd64", "CGO_ENABLED":"0"},check=True)
            payload["bin/pair-service"]=(exe.read_bytes(),0o755)
    with zipfile.ZipFile(fetch(args.cache,ZIP)) as z:
        for bin_name in ("easytier-core","easytier-cli"):
            blob=z.read("easytier-linux-x86_64/"+bin_name)
            if blob[:6] != b"\x7fELF\x02\x01" or blob[18:20] != b"\x3e\x00":
                raise ValueError("Expected Linux x86_64 ELF: "+bin_name)
            payload["bin/"+bin_name]=(blob,0o755)
    def read(p): return p.read_bytes().replace(b"\r\n",b"\n")
    def required(rel):
        p=ROOT/"package"/rel
        if not p.is_file(): raise FileNotFoundError(rel)
        payload[rel]=(read(p),0o755 if rel.endswith((".cgi",".sh")) else 0o644)
    for rel in ("bin/init-config.sh","licenses/SynoHub-LICENSE.txt","licenses/THIRD-PARTY.txt","licenses/EasyTier-LICENSE.txt",
                "licenses/GPL-3.0.txt","ui/config","ui/index.html","ui/pairing.cgi","ui/app-pair.cgi"):
        required(rel)
    if payload["licenses/SynoHub-LICENSE.txt"][0] != read(ROOT.parents[1]/"LICENSE"):
        raise ValueError("Sync package/licenses/SynoHub-LICENSE.txt with repository LICENSE")
    for p in sorted((ROOT/"package"/"ui").glob("*")):
        if p.suffix in (".js",".css"): required("ui/"+p.name)
    for n in (16,24,32,48,64,72,256):
        payload[f"ui/images/icon_{n}.png"]=(icon(n),0o644)
    ui=json.loads(payload["ui/config"][0])[".url"]["SYNO.SDS.SynoHubConnect.Application"]
    assert ui.get("allUsers") is False
    compressed=io.BytesIO()
    with gzip.GzipFile(fileobj=compressed,mode="wb",filename="",mtime=0) as gz: gz.write(archive(payload))
    tgz=compressed.getvalue()
    # MD5 in INFO is DSM's package format, not our download authenticity check.
    info=read(ROOT/"INFO").rstrip()+b'\nchecksum="'+hashlib.md5(tgz).hexdigest().encode()+b'"\n'
    outer={"INFO":(info,0o644),"package.tgz":(tgz,0o644),"PACKAGE_ICON.PNG":(icon(64),0o644),
           "PACKAGE_ICON_256.PNG":(icon(256),0o644),"conf/privilege":(read(ROOT/"conf"/"privilege"),0o644)}
    for name in ("preinst","postinst","preuninst","postuninst","preupgrade","postupgrade","start-stop-status"):
        f=ROOT/"scripts"/name
        if name in ("postinst","start-stop-status") and not f.is_file(): raise FileNotFoundError(name)
        outer["scripts/"+name]=(read(f) if f.is_file() else b"#!/bin/sh\nexit 0\n",0o755)
    (args.out/SPK).write_bytes(package_archive(outer))
    if source.resolve() != (args.out/SOURCE).resolve(): shutil.copyfile(source,args.out/SOURCE)
    assets=[SPK,SOURCE]
    if args.apk:
        if args.apk.suffix.lower() != ".apk" or not args.apk.is_file(): parser.error("--apk requires an existing .apk")
        if args.apk.resolve() != (args.out/args.apk.name).resolve(): shutil.copyfile(args.apk,args.out/args.apk.name)
        assets.append(args.apk.name)
    sums="".join(hashlib.sha256((args.out/n).read_bytes()).hexdigest()+"  "+n+"\n" for n in assets)
    (args.out/"SHA256SUMS").write_bytes(sums.encode("ascii"))
    print(sums,end="")

if __name__=="__main__": main()
