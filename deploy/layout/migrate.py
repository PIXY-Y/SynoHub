"""Stage legacy SynoHub data off-line. Does not stop, uninstall or delete anything.

Usage: python3 migrate.py --volume /volume1 --kind cloud-payload stage
       python3 migrate.py --volume /volume1 --kind cloud-payload verify
       python3 migrate.py --volume /volume1 --kind cloud-payload compare-target

Stage is deliberately OUTSIDE all shared folders. Administrator-controlled cutover
into the new, correctly ACL'd directory is separate. Never publish a provisioning
secret merely because the data hashes match.
"""
import argparse, hashlib, json, os, shutil, stat, subprocess, tempfile
from pathlib import Path

LAYOUT = {
    "cloud-payload": ("SynoHubCloud/payload", "SynoHub/旧网盘数据"),
    "drive": ("SynoHubDrive", "SynoHub/网盘"),
    "bt": ("SynoHubBT", None),
    "provision": ("synohub-provision", None),
}

def real_directory(path):
    try: return path.is_dir() and path.resolve(strict=True)==path
    except OSError: return False

def tree_digest(root, acl_tool):
    if not real_directory(root): raise ValueError("expected an existing directory (no symlinks)")
    digest=hashlib.sha256()
    files=nbytes=0
    def put(s):
        if not isinstance(s,bytes):s=str(s).encode("utf-8","surrogateescape")
        digest.update(len(s).to_bytes(8,"big")+s)
    stack=[root]; device=root.stat().st_dev
    while stack:
        p=stack.pop()
        st=p.lstat()
        if st.st_dev!=device or not (stat.S_ISDIR(st.st_mode) or stat.S_ISREG(st.st_mode)):
            raise ValueError("mount boundary, symlink or special file; leave original untouched")
        put(p.relative_to(root));put(st.st_mode);put(st.st_uid);put(st.st_gid)
        for k in sorted(os.listxattr(p,follow_symlinks=False)):
            put(k);put(os.getxattr(p,k,follow_symlinks=False))
        if acl_tool:
            acl=subprocess.run([acl_tool,"-get",os.fspath(p)],capture_output=True,check=True).stdout
            if not acl.strip():raise ValueError("Missing DSM ACL")
            put(acl)
        if stat.S_ISDIR(st.st_mode):
            stack.extend(sorted(p.iterdir(),reverse=True))
        else:
            files+=1;nbytes+=st.st_size;put(st.st_size)
            h=hashlib.sha256()
            with p.open("rb") as stream:
                for block in iter(lambda:stream.read(1<<20),b""):h.update(block)
            put(h.digest())
            if (p.stat().st_size,p.stat().st_mtime_ns)!=(st.st_size,st.st_mtime_ns):raise ValueError("source changed during snapshot")
    return {"files":files,"bytes":nbytes,"tree_sha256":digest.hexdigest()}

def private_stage_acl(text):
    # A volume-private directory may still inherit DSM ACEs irrespective of
    # POSIX mode. Do not copy credentials when another principal can traverse.
    if "linux mode" in text.lower(): return not any("]" in s for s in text.splitlines())
    seen=False
    for line in text.splitlines():
        line=line.strip()
        if not line.startswith("["):continue
        seen=True
        fields=line.partition("]")[2].strip().split(":")
        if len(fields)<5 or fields[2] not in ("allow","deny"):return False
        if fields[2]=="allow" and fields[3].strip("-"):
            if (fields[0],fields[1]) not in {("user","root"),("user","SYSTEM"),("group","administrators")}:
                return False
    return seen

def stage_base(volume,acl_tool):
    base=volume/"@SynoHub-layout-private"
    if not base.exists():base.mkdir(mode=0o700)
    st=base.lstat()
    if not real_directory(base) or st.st_uid!=os.geteuid() or stat.S_IMODE(st.st_mode)!=0o700:
        raise ValueError("staging directory must be private, owned by this operator and mode 0700")
    if acl_tool:
        r=subprocess.run([acl_tool,"-get",os.fspath(base)],capture_output=True,text=True)
        if not private_stage_acl(r.stdout+"\n"+r.stderr):
            raise ValueError("unshared staging has broad or unknown DSM ACL; originals retained")
    return base

def perform(volume,kind,action,acl_tool=None,fixture=False):
    volume=Path(volume).absolute()
    if not real_directory(volume):raise ValueError("invalid volume")
    if not fixture and (volume.parent!=Path("/") or not volume.name.startswith("volume") or not volume.name[6:].isdigit()):
        raise ValueError("DSM volume must be an absolute /volumeN")
    if not fixture and (os.geteuid()!=0 or not acl_tool):
        raise ValueError("run as DSM administrator with synoacltool, or use an offline test fixture")
    src=volume/LAYOUT[kind][0]; target=LAYOUT[kind][1]
    original=tree_digest(src,acl_tool)
    if action=="plan":return original
    if action=="compare-target":
        if not target:raise ValueError("BT control and provisioning have no shared migration target; keep originals private")
        if tree_digest(volume/target,acl_tool)!=original:raise ValueError("data/ownership/ACL mismatch; do not remove original or redirect any service")
        return original
    base=stage_base(volume,acl_tool); staged=base/kind
    if action=="stage" and not staged.exists():
        temp=Path(tempfile.mkdtemp(prefix=".working-",dir=base))
        # Never remove failed staging automatically, and never overwrite an existing target.
        if not fixture:
            subprocess.run(["rsync","-aHAX","--numeric-ids","--",os.fspath(src)+"/",os.fspath(temp)+"/"],check=True)
        else:
            shutil.copytree(src,temp,dirs_exist_ok=True,copy_function=shutil.copy2)
        if tree_digest(temp,acl_tool)!=original or tree_digest(src,acl_tool)!=original:
            raise ValueError("copy differs or source changed; retained the original and private working copy")
        temp.rename(staged)
    if tree_digest(staged,acl_tool)!=original:raise ValueError("private staging does not match original data/ownership/ACL")
    return original

if __name__=="__main__":
    args=argparse.ArgumentParser(description=__doc__)
    args.add_argument("--volume",required=True,type=Path)
    args.add_argument("--kind",required=True,choices=LAYOUT)
    args.add_argument("action",choices=("plan","stage","verify","compare-target"))
    opt=args.parse_args()
    acl=shutil.which("synoacltool") or "/usr/syno/bin/synoacltool"
    if not os.path.isfile(acl):args.error("DSM synoacltool required for effective ACL verification")
    print(json.dumps(perform(opt.volume,opt.kind,opt.action,acl),sort_keys=True))
