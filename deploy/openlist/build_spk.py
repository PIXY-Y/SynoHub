"""Build the offline x86_64 DSM gateway from the exact upstream release (no Go/Node/Docker)."""
import argparse, gzip, hashlib, importlib.util, io, tarfile, urllib.request
from pathlib import Path
import os, subprocess, tempfile
ROOT = Path(__file__).resolve().parent
REPO = ROOT.parents[1]
TAG = "v4.2.10"
ASSET = "openlist-linux-musl-amd64.tar.gz"
ARCHIVE_SHA = "d862094de34f8cca4a57dcee8fb21e4f935fc4fcbd6a561b66ab2e07852e7e82"
URL = "https://github.com/OpenListTeam/OpenList/releases/download/" + TAG + "/" + ASSET
NAME = "SynoHubOpenList-4.2.10-14-x86_64.spk"
spec = importlib.util.spec_from_file_location("shared", ROOT.parent/"synology"/"build_spk.py")
shared = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shared)
def read(path): return (ROOT/path).read_bytes().replace(b"\r\n", b"\n")
def main():
    a = argparse.ArgumentParser(description=__doc__)
    a.add_argument("--archive", type=Path)
    a.add_argument("--out", type=Path, default=REPO/"releases"/"openlist")
    a.add_argument("--go", default="go")
    a.add_argument("--control", type=Path, help="Already cross-compiled linux/amd64 SynoHub control binary")
    o = a.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        exe=o.control or Path(tmp)/"cloud-control"
        if not o.control:
            subprocess.run([o.go,"build","-trimpath","-buildvcs=false","-ldflags=-s -w -buildid=","-o",str(exe),*[p.name for p in sorted((ROOT/"control").glob("*.go")) if not p.name.endswith("_test.go")]],cwd=ROOT/"control",env={**os.environ,"GOOS":"linux","GOARCH":"amd64","CGO_ENABLED":"0"},check=True)
        control=exe.read_bytes()
    if control[:6]!=b"\x7fELF\x02\x01" or control[18:20]!=b"\x3e\x00": raise ValueError("Not a Linux x86_64 control binary")
    if o.archive: source = o.archive.read_bytes()
    else:
        with urllib.request.urlopen(URL, timeout=120) as response: source = response.read()
    if hashlib.sha256(source).hexdigest() != ARCHIVE_SHA: raise ValueError("OpenList release SHA256 mismatch")
    with tarfile.open(fileobj=io.BytesIO(source), mode="r:gz") as t:
        entry = next(m for m in t if m.isfile() and m.name.removeprefix("./") == "openlist")
        binary = t.extractfile(entry).read()
    if binary[:6] != b"\x7fELF\x02\x01" or binary[18:20] != b"\x3e\x00": raise ValueError("Not x86_64 ELF")
    payload = shared.archive({"bin/openlist":(binary,0o755), "bin/cloud-control":(control,0o755), "ui/cloud.cgi":(read("ui/cloud.cgi"),0o755), "ui/config":(read("ui/config"),0o644), "licenses/OpenList-AGPL-3.0":(read("LICENSE.OpenList"),0o644),
                              "UPSTREAM.txt":(read("UPSTREAM.txt"),0o644)})
    tgz = gzip.compress(payload, compresslevel=6, mtime=0)
    info = read("INFO").rstrip()+b'\nchecksum="'+hashlib.md5(tgz).hexdigest().encode()+b'"\n'
    outer={"INFO":(info,0o644),"package.tgz":(tgz,0o644),"conf/privilege":(read("conf/privilege"),0o644),
           "conf/resource":(read("conf/resource"),0o644),"WIZARD_UIFILES/install_uifile":(read("WIZARD_UIFILES/install_uifile"),0o644),
           "PACKAGE_ICON.PNG":(shared.icon(64),0o644),"PACKAGE_ICON_256.PNG":(shared.icon(256),0o644)}
    for hook in ("preinst","postinst","preuninst","postuninst","preupgrade","postupgrade","start-stop-status"):
        name="scripts/"+hook
        outer[name]=(read(name) if (ROOT/name).exists() else b"#!/bin/sh\nexit 0\n",0o755)
    spk=shared.package_archive(outer)
    o.out.mkdir(parents=True,exist_ok=True)
    (o.out/NAME).write_bytes(spk)
    line=hashlib.sha256(spk).hexdigest()+"  "+NAME+"\n"
    (o.out/"SHA256SUMS").write_bytes(line.encode("ascii"))
    print(line,end="")
if __name__=="__main__": main()
