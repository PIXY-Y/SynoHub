"""Validate a built recycle SPK locally; this never installs a package or touches DSM."""
import hashlib, io, json, os, subprocess, sys, tarfile, tempfile
from pathlib import Path

root=Path(__file__).resolve().parent
p=Path(sys.argv[1]) if len(sys.argv)>1 else root.parents[1]/"releases/recycle/SynoHubRecycle-0.1.0-7-x86_64.spk"
digest=hashlib.sha256(p.read_bytes()).hexdigest()
assert (p.parent/"SHA256SUMS").read_text().strip()==f"{digest}  {p.name}"
with tarfile.open(p) as spk:
    read=lambda n: spk.extractfile(n).read()
    pkg=read("package.tgz")
    info=read("INFO").decode()
    for entry in ('package="SynoHubRecycle"','version="0.1.0-7"','arch="x86_64"','dsmuidir="ui"',f'checksum="{hashlib.md5(pkg).hexdigest()}"'):
        assert entry in info
    assert json.loads(read("conf/privilege"))=={"defaults":{"run-as":"package"}}
    assert json.loads(read("conf/resource"))["data-share"]["shares"]==[{"name":"SynoHub","permission":{"rw":["SynoHubRecycle"]}}]
    for n in ("preinst","postinst","preuninst","postuninst","preupgrade","postupgrade","start-stop-status"):
        assert spk.getmember("scripts/"+n).mode==0o755
        subprocess.run(["sh","-n"],input=read("scripts/"+n),check=True)
    with tarfile.open(fileobj=io.BytesIO(pkg), mode="r:gz") as inner:
        assert inner.extractfile("README.md").read() == (root/"README.md").read_bytes().replace(b"\r\n",b"\n")
        exe=inner.extractfile("bin/recycle-worker").read()
        assert exe[:6]==b"\x7fELF\x02\x01" and exe[18:20]==b"\x3e\x00" and inner.getmember("bin/recycle-worker").mode==0o755
        assert inner.getmember("ui/recycle.cgi").mode==0o755
        cgi=inner.extractfile("ui/recycle.cgi").read()
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp)/"recycle.cgi";f.write_bytes(cgi)
            for env,code in (({},403),({"REQUEST_METHOD":"POST","HTTP_X_SYNOHUB_RECYCLE":"1","CONTENT_LENGTH":"n/a"},400),({"REQUEST_METHOD":"POST","HTTP_X_SYNOHUB_RECYCLE":"1","CONTENT_LENGTH":"65537"},413)):
                output=subprocess.check_output(["sh",str(f)],env={**os.environ,**env})
                assert json.loads(output.split(b"\r\n\r\n")[1])["code"]==code
print(f"OK package, lifecycle, service user/share, CGI bounds, worker architecture and SHA-256: {digest}")
