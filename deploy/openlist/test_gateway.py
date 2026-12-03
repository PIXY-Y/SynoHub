"""Local SPK acceptance: run inside a disposable Linux netns with a private IPv4 default route."""
import base64, hashlib, json, os, secrets, subprocess, sys, time
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError
root=Path.cwd(); var=root/"var"; target=root/"target"; var.mkdir(exist_ok=True)
env=dict(os.environ,SYNOPKG_PKGVAR=str(var),SYNOPKG_PKGDEST=str(target),SYNOPKG_PKG_STATUS="INSTALL")
pw=secrets.token_hex(20)
def script(name,*args,more=None):
    subprocess.run(["sh",str(root/"scripts"/name),*args],env=dict(env,**(more or {})),check=True,timeout=90)
def ctl(cmd): script("start-stop-status",cmd)
def req(path,body=None,token=None):
    hdr={"Content-Type":"application/json"}
    if token: hdr["Authorization"]=token
    r=Request(base+path,headers=hdr,data=None if body is None else json.dumps(body).encode())
    with urlopen(r,timeout=10) as f: result=json.load(f)
    if result["code"]!=200:raise RuntimeError((path,result["code"],result.get("message")))
    return result.get("data")
base="http://"+sys.argv[1]+":5244"
script("postinst",more={"wizard_openlist_password":pw})
ctl("start")
try:
    ctl("status")
    assert not (var/"initial.json").exists()
    def login(user):return req("/api/auth/login",{"username":user,"password":pw})["token"]
    token=login("admin")
    for name in ("NAS","Remote","Back"):
        p=root/name;p.mkdir()
        req("/api/admin/storage/create",dict(mount_path="/"+name,driver="Local",addition=json.dumps(dict(root_folder_path=str(p)))),token)
    req("/api/admin/user/create",dict(username="ordinary",password=pw,base_path="/",role=0,permission=0x71ff),token)
    req("/api/admin/user/create",dict(username="other",password=pw,base_path="/",role=0,permission=0x71ff),token)
    user=login("ordinary");other=login("other")
    data=os.urandom(8*1024*1024);name="gateway-check.bin"; (root/"NAS"/name).write_bytes(data)
    def copy(src,dst):
        job=req("/api/fs/copy",dict(src_dir="/"+src,dst_dir="/"+dst,names=[name]),user)["tasks"][0]["id"]
        for _ in range(100):
            done=req("/api/task/copy/done",token=user) or []
            row=next((r for r in done if r["id"]==job),None)
            if row:
                assert not row["error"],row["error"]
                break
            time.sleep(.1)
        else: raise RuntimeError("no completed server task")
        assert (root/dst/name).read_bytes()==data
        assert not any(r["id"]==job for r in (req("/api/task/copy/done",token=other) or []))
    copy("NAS","Remote");copy("Remote","Back")
    ctl("stop");ctl("start");ctl("status")
    assert login("admin") and login("ordinary")
    print(json.dumps(dict(bytes_each_way=len(data),sha256=hashlib.sha256(data).hexdigest(),ordinary_copy_jobs=2,other_account_visible=0,admin_and_user_survive_restart=True)))
finally:
    ctl("stop")
