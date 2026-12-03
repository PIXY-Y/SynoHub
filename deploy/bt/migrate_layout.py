"""DSM admin offline cutover for an idle, previously standalone SynoHubBT.

Upgrade the SPK first (it stays on the old layout), then run:
  synopkg stop SynoHubBT
  python3 migrate_layout.py cutover
  synopkg start SynoHubBT
  python3 migrate_layout.py verify-running

On failure do not remove the old share. If start fails after cutover and before
any new commands are accepted: stop the service; run with rollback; restart.
Only the explicit retire command unregisters the old share with --del FALSE.
It keeps a verified private backup including DSM metadata, plus the original directory.
"""
import argparse, fcntl, hashlib, json, os, re, shutil, stat, subprocess, tempfile, time
from pathlib import Path

BASE=Path("/var/packages/SynoHubBT")
V=BASE/"var/private"
NAMES=("inbox","status","metadata","downloads")
CENTRAL="/SynoHub/BT"
LEGACY="/SynoHubBT"

def need(condition,error):
    if not condition: raise ValueError(error)
def run(args): return subprocess.run(args,check=True,capture_output=True).stdout
def worker(mode):
    run(["/usr/bin/sudo","-u","SynoHubBT","--",str(BASE/"target/bin/bt-worker"),mode])
def paths():
    prev=BASE/"shares/SynoHubBT"
    old=prev.resolve() if prev.is_symlink() else Path(run(["/usr/syno/sbin/synoshare","--get-real-path","SynoHubBT"]).decode().strip())
    new=(BASE/"shares/SynoHub").resolve()/"BT"
    for p,suffix in ((old,"/SynoHubBT"),(new,"/SynoHub/BT")):
        need(re.fullmatch(r"/volume[1-9][0-9]*"+suffix,str(p)) and p.resolve()==p,"unexpected share path")
    return old,new
def digest(root):
    # Include the effective DSM ACL and xattrs in addition to bytes and POSIX
    # ownership/mode. Do not report tokens, torrent metadata or private names.
    h=hashlib.sha256();dev=root.lstat().st_dev;count=0
    def add(b):
        if not isinstance(b,bytes): b=str(b).encode("utf-8","surrogateescape")
        h.update(len(b).to_bytes(8,"big"));h.update(b)
    stack=[root]
    while stack:
        p=stack.pop();s=p.lstat();need(s.st_dev==dev and (stat.S_ISDIR(s.st_mode) or stat.S_ISREG(s.st_mode)),"unsupported entry, leave old layout unchanged")
        for value in (p.relative_to(root),s.st_uid,s.st_gid,s.st_mode):add(value)
        for key in sorted(os.listxattr(p,follow_symlinks=False)):add(key);add(os.getxattr(p,key,follow_symlinks=False))
        acl=subprocess.run(["/usr/syno/bin/synoacltool","-get",str(p)],capture_output=True)
        acltext=(acl.stdout+acl.stderr).strip()
        if acl.returncode!=0:
            need(b"linux mode" in acltext.lower() and b"permission denied" not in acltext.lower(),"could not verify DSM file ACL")
            add(b"posix")
        else:add(acltext)
        if stat.S_ISDIR(s.st_mode):stack.extend(sorted(p.iterdir(),reverse=True))
        else:
            need(s.st_nlink==1,"hard links require manual offline migration");count+=1
            add(s.st_size);fhash=hashlib.sha256()
            with p.open("rb") as f:
                for buf in iter(lambda:f.read(1048576),b""):fhash.update(buf)
            add(fhash.digest())
    return (count,h.hexdigest())
def idle(old):
    q=V/"tasks.json"
    need(not q.exists() or json.loads(q.read_text())==[],"queue contains tasks; keep the old layout")
    need(not any((old/"inbox").iterdir()) and not any((old/"downloads").iterdir()),"old inbox/downloads not empty; keep old layout")
def marker():
    p=V/"bt-layout";return p.read_text().strip() if p.is_file() else LEGACY
def setmarker(value):
    st=V.stat();fd,tmp=tempfile.mkstemp(dir=V,prefix=".bt-layout-cutover-")
    with os.fdopen(fd,"wb") as f:
        os.fchown(f.fileno(),st.st_uid,st.st_gid);os.fchmod(f.fileno(),0o600)
        f.write((value+"\n").encode());f.flush();os.fsync(f.fileno())
    os.replace(tmp,V/"bt-layout")
def receipts(folder):
    return {p.name:digest(p) for p in folder.iterdir() if p.name not in ("tasks.json","worker.json")}
def verify_static(old,new):
    for name in ("metadata","inbox","downloads"):need(digest(old/name)==digest(new/name),"control data/ACL differs: "+name)
    need(receipts(old/"status")==receipts(new/"status"),"stored receipts differ")
def retire():
    """Retire only after the live central worker and a complete private backup are verified."""
    old,new=paths();main("verify-running")
    base=old.parent/"@SynoHub-layout-private"
    if not base.exists():base.mkdir(mode=0o700)
    st=base.lstat()
    need(base==base.resolve() and stat.S_ISDIR(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o700,"private root is not isolated")
    acl=subprocess.run(["/usr/syno/bin/synoacltool","-get",str(base)],capture_output=True)
    need(b"linux mode" in (acl.stdout+acl.stderr).lower(),"private root is not POSIX-only")
    pre=digest(old);oid=old.stat();need(oid.st_uid==0,"unexpected legacy share owner")
    token=__import__("uuid").uuid4().hex
    snapshot=base/("bt-safe-"+token);snapshot.mkdir(mode=0o700)
    copy=snapshot/"SynoHubBT"
    run(["rsync","-aHAX","--syno-acl","--numeric-ids","--",str(old),str(snapshot)+"/"])
    need(digest(copy)==pre==digest(old),"complete private backup differs; old export remains")
    need(marker()==CENTRAL and json.loads((old/"status/worker.json").read_text())["state"]=="stopped","old worker still active")
    run(["/usr/syno/sbin/synoshare","--del","FALSE","SynoHubBT"])
    probe=subprocess.run(["/usr/syno/sbin/synoshare","--get-real-path","SynoHubBT"],capture_output=True)
    need(probe.stdout.strip()!=str(old).encode(),"old export still registered")
    retained=base/("bt-original-"+token)
    if old.exists():
        current=old.lstat()
        need((oid.st_dev,oid.st_ino)==(current.st_dev,current.st_ino) and not retained.exists(),"old root changed; retained in place with backup")
        os.rename(str(old),str(retained))
        need(not old.exists() and digest(retained)==pre,"original moved, private snapshot remains; inspect attributes")
    link=BASE/"shares/SynoHubBT"
    if link.is_symlink() and os.readlink(str(link))==str(old):link.unlink()
    h=json.loads((new/"status/worker.json").read_text())
    need(h["state"]=="ready" and h["controlRoot"]==CENTRAL and abs(time.time()-h["updatedAt"])<90,"central heartbeat no longer live")
    print("old export removed (data retained); full verified archive:",snapshot,"; original:",retained,"; file count:",pre[0])

def main(action):
    need(os.geteuid()==0,"run as DSM administrator")
    if action=="retire":return retire()
    old,new=paths()
    need(V.is_dir(),"package private directory missing")
    if action=="verify-running":
        worker("audit-central")
        status=json.loads((new/"status/worker.json").read_text())
        need(marker()==CENTRAL and status.get("controlRoot")==CENTRAL and status.get("state")=="ready" and abs(time.time()-status.get("updatedAt",0))<90,"no fresh centralized heartbeat")
        need((V/"bt-heartbeat-path").read_text().strip()==str(new/"status/worker.json"),"heartbeat is reading a different location")
        verify_static(old,new)
        print("central heartbeat OK; retained metadata and receipt hashes, ownership and ACL match; legacy share unchanged")
        return
    lock=open(V/"worker.lock","rb");fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
    idle(old)
    worker("audit-legacy")
    if action=="rollback":
        need(marker()==CENTRAL,"no committed central cutover")
        idle(new);verify_static(old,new);setmarker(LEGACY)
        print("idle worker points to the legacy copy; central files retained");return
    need(marker()==LEGACY,"not the legacy layout (already switched?)")
    before={k:digest(old/k) for k in NAMES}
    # The package creates and verifies its isolated root *before* any data is copied.
    worker("prepare-central");worker("audit-central")
    need(set(p.name for p in new.iterdir())<=set(NAMES),"unexpected central files; no overwrite")
    for name in NAMES:
        dst=new/name
        if dst.exists():
            if name=="status" and before[name]!=digest(dst):
                # On a verified retry the old worker has meanwhile restarted/stopped.
                # Refresh *only* its recognized stopped heartbeat, never any user receipt.
                heartbeat="worker.json";a=old/name/heartbeat;b=dst/heartbeat
                need(a.is_file() and b.is_file() and not b.is_symlink() and receipts(old/name)==receipts(dst) and digest(old/name/"tasks.json")==digest(dst/"tasks.json"),"staged status is not this idle worker’s own copy")
                x=json.loads(a.read_text());y=json.loads(b.read_text());x.pop("updatedAt",None);y.pop("updatedAt",None)
                need(x==y and x.get("state")=="stopped" and x.get("controlRoot")==LEGACY,"staged heartbeat does not belong to this cutover")
                run(["rsync","-aHAX","--syno-acl","--numeric-ids","--checksum","--",str(a),str(b)])
            need(before[name]==digest(dst),"existing destination differs: "+name)
        else:
            run(["rsync","-aHAX","--syno-acl","--numeric-ids","--",str(old/name),str(new)+"/"])
    for name in NAMES:
        need(before[name]==digest(old/name)==digest(new/name),"content, ownership or ACL differs: "+name)
    idle(old);worker("audit-central");setmarker(CENTRAL)
    print("idle queue; all four directories copied with verified content/ownership/ACL; private queue untouched; old share retained")
if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("action",choices=("cutover","verify-running","rollback","retire"))
    main(ap.parse_args().action)

