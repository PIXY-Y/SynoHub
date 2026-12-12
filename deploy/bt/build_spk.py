"""Build an x86_64 DSM 7.2+ BT package from the engine build and a Go 1.25+ toolchain."""
import argparse, gzip, hashlib, importlib.util, io, os, subprocess, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
RELEASE = ROOT.parents[1] / "releases"
NAME = "SynoHubBT-0.2.0-1-x86_64.spk"
spec = importlib.util.spec_from_file_location("spk",ROOT.parent/"synology"/"build_spk.py")
spk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(spk)
def text(path): return path.read_bytes().replace(b"\r\n",b"\n")
def elf(path):
    data=path.read_bytes()
    if data[:6]!=b"\x7fELF\x02\x01" or data[18:20]!=b"\x3e\x00": raise ValueError(str(path)+" is not x86_64 ELF")
    return data,0o755
def main():
    arg=argparse.ArgumentParser(description=__doc__)
    arg.add_argument("--go",default="go")
    arg.add_argument("--engine-dir",type=Path,default=RELEASE/"bt-build")
    arg.add_argument("--out",type=Path,default=RELEASE/"bt")
    arg.add_argument("--worker",type=Path,help="Use a previously cross-compiled bt-worker")
    opts=arg.parse_args();eng=opts.engine_dir
    checks=dict(line.split()[::-1] for line in (eng/"engine.SHA256").read_text().splitlines() if line.strip())
    bins={}
    for name in ("bt-engine","bt-session"):
        data,mode=elf(eng/name)
        if hashlib.sha256(data).hexdigest()!=checks[name]: raise ValueError(name+" checksum mismatch")
        bins["bin/"+name]=(data,mode)
    with tempfile.TemporaryDirectory() as d:
        worker=opts.worker or Path(d)/"bt-worker"
        if not opts.worker:
            subprocess.run([opts.go,"build","-trimpath","-buildvcs=false","-ldflags=-s -w -buildid=","-o",str(worker),"."],
                cwd=ROOT/"worker",env={**os.environ,"GOOS":"linux","GOARCH":"amd64","GOAMD64":"v1","CGO_ENABLED":"0","GOTOOLCHAIN":"local"},check=True)
        bins["bin/bt-worker"]=elf(worker)
    for f in sorted((eng/"licenses").iterdir()):
        if f.is_file(): bins["licenses/"+f.name]=(text(f),0o644)
    if "licenses/libtorrent-LICENSE.txt" not in bins: raise ValueError("Missing libtorrent license")
    bins["licenses/SynoHub-LICENSE"]=(text(ROOT.parents[1]/"LICENSE"),0o644)
    bins["ui/bt.cgi"]=(text(ROOT/"ui"/"bt.cgi"),0o755)
    bins["ui/config"]=(text(ROOT/"ui"/"config"),0o644)
    bins["README.md"]=(text(ROOT/"README.md"),0o644)
    buf=io.BytesIO()
    with gzip.GzipFile(filename="",fileobj=buf,mode="wb",mtime=0,compresslevel=6) as gz: gz.write(spk.archive(bins))
    tgz=buf.getvalue()
    outer={"INFO":(text(ROOT/"INFO").rstrip()+b'\nchecksum="'+hashlib.md5(tgz).hexdigest().encode()+b'"\n',0o644),
           "package.tgz":(tgz,0o644),"PACKAGE_ICON.PNG":(spk.icon(64),0o644),"PACKAGE_ICON_256.PNG":(spk.icon(256),0o644)}
    for name in ("privilege","resource"): outer["conf/"+name]=(text(ROOT/"conf"/name),0o644)
    for name in ("preinst","postinst","preuninst","postuninst","preupgrade","postupgrade","start-stop-status"):
        f=ROOT/"scripts"/name
        outer["scripts/"+name]=(text(f) if f.is_file() else b"#!/bin/sh\nexit 0\n",0o755)
    dest=opts.out/NAME;dest.parent.mkdir(parents=True,exist_ok=True)
    data=spk.package_archive(outer); dest.write_bytes(data)
    s=hashlib.sha256(data).hexdigest()+"  "+NAME+"\n";(dest.parent/"SHA256SUMS").write_bytes(s.encode());print(s,end="")
if __name__=="__main__":main()
