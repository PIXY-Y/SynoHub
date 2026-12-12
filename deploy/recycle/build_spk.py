"""Offline build: DSM x86_64 package with the native SynoHubRecycle worker."""
import argparse, gzip, hashlib, importlib.util, io, os, subprocess, tempfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent
REPO=ROOT.parents[1]
NAME="SynoHubRecycle-0.1.0-8-x86_64.spk"
spec=importlib.util.spec_from_file_location("spk",ROOT.parent/"synology"/"build_spk.py")
spk=importlib.util.module_from_spec(spec); spec.loader.exec_module(spk)
def txt(p): return p.read_bytes().replace(b"\r\n", b"\n")

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--go", default="go")
    parser.add_argument("--worker", type=Path, default=None)
    parser.add_argument("--out",type=Path,default=REPO/"releases"/"recycle")
    args=parser.parse_args()
    if args.worker is not None:
        binary=args.worker.read_bytes()
    else:
        with tempfile.TemporaryDirectory() as tmp:
            exe=Path(tmp)/"recycle-worker"
            src=[f.name for f in sorted((ROOT/"worker").glob("*.go")) if not f.name.endswith("_test.go")]
            subprocess.run([args.go,"build","-trimpath","-buildvcs=false","-ldflags=-s -w -buildid=","-o",str(exe),*src],
                          cwd=ROOT/"worker",check=True,env={**os.environ,"GOOS":"linux","GOARCH":"amd64","GOAMD64":"v1","CGO_ENABLED":"0","GOTOOLCHAIN":"local"})
            binary=exe.read_bytes()
    if binary[:6]!=b"\x7fELF\x02\x01" or binary[18:20]!=b"\x3e\x00": raise ValueError("Not a Linux x86_64 worker")
    payload={"bin/recycle-worker":(binary,0o755),"ui/recycle.cgi":(txt(ROOT/"ui"/"recycle.cgi"),0o755),
             "ui/config":(txt(ROOT/"ui"/"config"),0o644),"README.md":(txt(ROOT/"README.md"),0o644),
             "licenses/SynoHub-LICENSE":(txt(REPO/"LICENSE"),0o644)}
    buf=io.BytesIO()
    with gzip.GzipFile(filename="",fileobj=buf,mode="wb",mtime=0,compresslevel=6) as gz: gz.write(spk.archive(payload))
    blob=buf.getvalue()
    outer={"INFO":(txt(ROOT/"INFO").rstrip()+b'\nchecksum="'+hashlib.md5(blob).hexdigest().encode()+b'"\n',0o644),
           "package.tgz":(blob,0o644),"PACKAGE_ICON.PNG":(spk.icon(64),0o644),"PACKAGE_ICON_256.PNG":(spk.icon(256),0o644)}
    for f in ("privilege","resource"):outer["conf/"+f]=(txt(ROOT/"conf"/f),0o644)
    for f in ("preinst","postinst","preuninst","postuninst","preupgrade","postupgrade","start-stop-status"):
        hook=ROOT/"scripts"/f
        outer["scripts/"+f]=(txt(hook) if hook.is_file() else b"#!/bin/sh\nexit 0\n",0o755)
    dest=args.out/NAME;dest.parent.mkdir(parents=True,exist_ok=True)
    archive=spk.package_archive(outer);dest.write_bytes(archive)
    (args.out/"SHA256SUMS").write_bytes((hashlib.sha256(archive).hexdigest()+"  "+NAME+"\n").encode())
    print(dest, len(archive), hashlib.sha256(archive).hexdigest())

if __name__=="__main__": main()
