"""Exercise both shipped DSM start scripts and real workers. Run as root inside an isolated Alpine mount/PID namespace, never on the NAS."""
import hashlib, io, json, os, re, shutil, signal, socket, subprocess, sys, tarfile, tempfile, time, uuid
from pathlib import Path

def check_cloud_queue(vol):
    task=str(uuid.uuid4())
    req={"version":1,"id":task,"direction":"list","remote":"unconfigured","remotePath":""}
    (vol/"inbox"/(task+".json")).write_text(json.dumps(req))
    until=time.monotonic()+20
    while time.monotonic()<until:
        receipt=vol/"status"/(task+".json")
        if receipt.exists():
            status=json.loads(receipt.read_text())
            if status["state"]=="failed":
                assert status["errorCode"]=="invalid_config"
                return
        time.sleep(.15)
    raise AssertionError("packaged worker did not consume the queue")

def check_spk(path):
    with tarfile.open(path) as t:
        info=dict(re.findall(r'(?m)^([a-z_]+)="([^"]*)"$',t.extractfile("INFO").read().decode()))
        pkg=info["package"]
        package_dirs={"SynoHubBT":"bt","SynoHubCloudTransfer":"cloud-transfer"}
        assert pkg in package_dirs and info["arch"]=="x86_64"
        manifest=Path(__file__).resolve().parents[3]/package_dirs[pkg]/"INFO"
        expected=dict(re.findall(r'(?m)^([a-z_]+)="([^"]*)"$',manifest.read_text()))
        assert (pkg,info["version"])==(expected["package"],expected["version"]), "SPK does not match its source manifest"
        assert json.load(t.extractfile("conf/privilege"))=={"defaults":{"run-as":"package"}}
        share=json.load(t.extractfile("conf/resource"))["data-share"]["shares"][0]
        assert share["permission"]=={"rw":[pkg]}
        script=t.extractfile("scripts/start-stop-status").read()
        payload=t.extractfile("package.tgz").read();assert hashlib.md5(payload).hexdigest()==info["checksum"]
    names=["bt-worker","bt-engine","bt-session"] if pkg=="SynoHubBT" else ["cloud-worker"]
    with tempfile.TemporaryDirectory() as tmp:
        root=Path(tmp);root.chmod(0o755);loc=Path("var/packages")/pkg;b=root/loc; vol=root/"volume1"/share["name"]
        for f in [b/"target/bin",b/"var",b/"shares",vol,root/"bin",root/"proc",root/"lib",root/"dev",root/"usr/syno/bin"]: f.mkdir(parents=True,exist_ok=True)
        (b/"shares"/share["name"]).symlink_to("/volume1/"+share["name"]);os.chown(vol,65534,65534);os.chown(b/"var",65534,65534)
        with tarfile.open(fileobj=io.BytesIO(payload)) as t:
            for name in names:
                member=t.getmember("bin/"+name);assert member.mode==0o755
                data=t.extractfile(member).read();assert data[:6]==b"\x7fELF\x02\x01" and data[18:20]==b"\x3e\x00"
                f=b/"target/bin"/name;f.write_bytes(data);f.chmod(0o755)
        (b/"control").write_bytes(script);(b/"control").chmod(0o755);shutil.copy("/bin/busybox",root/"bin")
        for cmd in ("sh","cat","readlink","rm","stat","sleep","date","grep"): (root/"bin"/cmd).symlink_to("busybox")
        shutil.copy("/lib/ld-musl-x86_64.so.1",root/"lib")
        acl=root/"usr/syno/bin/synoacltool";acl.write_text('#!/bin/sh\necho "[0] group:administrators:allow:rwxpdDaARWcCo:fd--"\necho "[1] user:'+pkg+':allow:rwxpdDaARWcCo:fd--"\n');acl.chmod(0o755)
        subprocess.run(["mount","--bind","/proc",str(root/"proc")],check=True)
        try:
            os.mknod(root/"dev/null",0o020666,os.makedev(1,3));os.chmod(root/"dev/null",0o666)
            def enter():
                os.chroot(root);os.chdir("/");os.setgroups([]);os.setgid(65534);os.setuid(65534)
            def control(action):
                return subprocess.run(["/"+str(loc/"control"),action],preexec_fn=enter,env={"PATH":"/bin"},timeout=54,
                                      stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode
            m=b/"var/private/worker.ready";p=b/"var/worker.pid";h=vol/"status/worker.json"
            assert control("status")!=0 and control("start")==0 and control("status")==0, "start must wait for ready"
            pid,token=p.read_text().split();assert m.read_text().strip()==pid+":"+token and json.loads(h.read_text())["state"]=="ready"
            if pkg=="SynoHubCloudTransfer":check_cloud_queue(vol)
            os.kill(int(pid),signal.SIGSTOP)
            try:
                m.write_text(pid+":old-instance");assert control("status")!=0, "stale launch token accepted"
                m.write_text(pid+":"+token);os.utime(h,(time.time()-200,)*2);assert control("status")!=0,"stale heartbeat accepted"
            finally:os.kill(int(pid),signal.SIGCONT)
            assert control("stop")==0 and control("status")!=0 and not m.exists()
            assert control("start")==0;assert p.read_text().split()[1]!=token,"launch ID reused"
            assert control("stop")==0
            # Keep the control share valid but make the *first heartbeat* impossible to publish.
            if h.exists():h.unlink()
            h.mkdir();assert control("start")!=0 and control("status")!=0 and not m.exists(), "fork-only false ready"
            print(pkg+": actual amd64 workers and rc script PASS: fresh/restart/stale token/stale time/stop/unwritable heartbeat")
        finally:
            if "control" in locals() and (b/"var/worker.pid").is_file():
                control("stop")
            subprocess.run(["umount",str(root/"proc")],check=True)
if __name__=="__main__":
    for spk in sys.argv[1:]:check_spk(Path(spk))
