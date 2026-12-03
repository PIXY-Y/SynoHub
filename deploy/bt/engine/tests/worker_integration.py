"""Isolated Linux-only SPK worker end-to-end test. DSM ACL lookup is a fixture, not a real NAS."""
import contextlib,hashlib,http.server,json,os,pathlib,shutil,signal,subprocess,sys,tempfile,threading,time,uuid
import transfer as fx

assert os.geteuid()==0, 'run in the disposable Linux mount/network namespace as root; child is dropped to nobody'
assert not pathlib.Path('/proc/net/route').read_text().splitlines()[1:], 'need isolated loopback-only namespace'
bins,seedbin=[pathlib.Path(x).resolve() for x in sys.argv[1:]]
def poll(fn,n=35):
    end=time.monotonic()+n
    while time.monotonic()<end:
        try:
            v=fn()
            if v:return v
        except (FileNotFoundError,IndexError):pass
        time.sleep(.15)
    raise AssertionError('timed out: '+repr(fn))
with tempfile.TemporaryDirectory(prefix='bt-dsm-test-') as tmp,contextlib.ExitStack() as stack:
    d=pathlib.Path(tmp);root=d/'chroot';vol=root/'volume1/SynoHubBT';pkg=root/'var/packages/SynoHubBT'
    for name in ['usr/syno/bin','lib','bin','proc','dev','volume1/SynoHubBT','var/packages/SynoHubBT/target/bin','var/packages/SynoHubBT/shares','var/packages/SynoHubBT/var']:(root/name).mkdir(parents=True,exist_ok=True)
    for name in ['bt-engine','bt-session','bt-worker']:shutil.copy(bins/name,pkg/'target/bin'/name)
    shutil.copy('/bin/busybox',root/'bin/busybox');(root/'bin/sh').symlink_to('busybox')
    shutil.copy('/lib/ld-musl-x86_64.so.1',root/'lib/ld-musl-x86_64.so.1')
    acl=root/'usr/syno/bin/synoacltool'
    acl.write_text('#!/bin/sh\necho "[0] group:administrators:allow:rwxpdDaARWcCo:fd--"\necho "[1] user:SynoHubBT:allow:rwxpdDaARWcCo:fd--"\n');acl.chmod(0o755)
    (pkg/'shares/SynoHubBT').symlink_to('/volume1/SynoHubBT');os.chown(pkg/'var',65534,65534);os.chown(vol,65534,65534)
    ext=root/'volume2'/'Media'/'Downloads';ext.mkdir(parents=True);os.chown(ext,65534,65534)
    (ext/'unrelated.txt').write_bytes(b'keep')
    subprocess.run(['mount','--bind','/proc',str(root/'proc')],check=True);stack.callback(subprocess.run,['umount',str(root/'proc')],check=True)
    os.mknod(root/'dev/null',0o020666,os.makedev(1,3));os.chmod(root/'dev/null',0o666)
    def enter():
        os.chroot(root);os.chdir('/');os.setgroups([]);os.setgid(65534);os.setuid(65534)
    worker='/var/packages/SynoHubBT/target/bin/bt-worker'
    subprocess.run([worker,'check'],check=True,preexec_fn=enter)
    w=subprocess.Popen([worker,'run'],preexec_fn=enter)
    def stop():
        if w.poll() is None:w.send_signal(signal.SIGTERM);w.wait(timeout=30)
    stack.callback(stop)
    def read(n):return json.loads((vol/'status'/n).read_text())
    poll(lambda:read('worker.json')['state']=='ready')
    def cmd(action,id=None,**kw):
        uid=id or str(uuid.uuid4());j={'version':1,'id':uid,'action':action,**kw}
        # Same control files sent by Android; data path never passes through the controlling process.
        t=vol/'inbox'/(uid+'.tmp');t.write_text(json.dumps(j));t.rename(t.with_suffix('.json'))
        receipt=poll(lambda:read(uid+'.json'));assert receipt['state']=='accepted',receipt
        return uid
    tr=http.server.ThreadingHTTPServer(('127.0.0.1',0),fx.Tracker);threading.Thread(target=tr.serve_forever,daemon=True).start();stack.callback(tr.server_close)
    u='http://127.0.0.1:%s/announce'%tr.server_port;seed_dir=d/'seed';seed_dir.mkdir();(seed_dir/'fixture.bin').write_bytes(fx.data)
    def seed_and_metadata():
        raw=fx.enc({b'announce':u.encode(),b'info':fx.info});f=d/'fixture.torrent';f.write_bytes(raw)
        p=subprocess.Popen([str(seedbin),str(f),str(seed_dir)],stdin=subprocess.PIPE,stdout=subprocess.PIPE)
        fx.seed_port=int(p.stdout.readline())
        return p,raw
    taskid=str(uuid.uuid4());seed,raw=seed_and_metadata()
    def endseed(p):
        if p.poll() is None:p.stdin.close();p.wait(timeout=10)
    stack.callback(endseed,seed)
    (vol/'metadata'/(taskid+'.torrent')).write_bytes(raw)
    cmd('add',taskid,destination='/Media/Downloads',destinationReal='/volume2/Media/Downloads',torrentFile=taskid+'.torrent')
    def task(uid,fn):
        return next((t for t in read('tasks.json')['tasks'] if t['id']==uid and fn(t)),None)
    progress=poll(lambda:task(taskid,lambda t:t['state']=='downloading' and t['bytes']>0))
    cmd('pause',taskId=taskid);paused=poll(lambda:task(taskid,lambda t:t['state']=='paused'));assert paused['bytes']>0
    checkpoint=pkg/'var/private'/(taskid+'.resume');poll(lambda:checkpoint.stat().st_size)
    cmd('resume',taskId=taskid);complete=poll(lambda:task(taskid,lambda t:t['state']=='completed'))
    def verify(t):
        assert t['bytes']==t['total']==len(fx.data) and t['name']=='fixture.bin',t
        f=(ext if t['path']=='/Media/Downloads' else (root/'volume1'/t['path'].lstrip('/')))/'fixture.bin';assert hashlib.sha256(f.read_bytes()).digest()==hashlib.sha256(fx.data).digest()
    verify(complete);endseed(seed)
    assert not (ext/taskid).exists() and not (ext/('.synohub-bt-'+taskid)).exists()
    cmd('remove',taskId=taskid,deleteFiles=False)
    poll(lambda: not task(taskid,lambda t:True));assert (ext/'fixture.bin').is_file()
    del fx.info[b'private'];fx.ih=hashlib.sha1(fx.enc(fx.info)).digest();seed,raw=seed_and_metadata();stack.callback(endseed,seed)
    mid=cmd('add',destination='/SynoHubBT/downloads',destinationReal='/volume1/SynoHubBT/downloads',magnet='magnet:?xt=urn:btih:'+fx.ih.hex()+'&tr='+fx.urllib.parse.quote(u,safe=''))
    cm=poll(lambda:task(mid,lambda t:t['state']=='completed'));verify(cm)
    (vol/'downloads'/'keep').write_bytes(b'not part of torrent')
    cmd('remove',taskId=mid,deleteFiles=True);poll(lambda:not task(mid,lambda t:True))
    assert not (vol/'downloads'/'fixture.bin').exists() and (vol/'downloads'/'keep').read_bytes()==b'not part of torrent'
    live=cmd('add',destination='/Media/Downloads',destinationReal='/volume2/Media/Downloads',magnet='magnet:?xt=urn:btih:'+('89'*20))
    poll(lambda:task(live,lambda t:t['state']=='metadata'))
    cmd('remove',taskId=live,deleteFiles=True);poll(lambda:not task(live,lambda t:True))
    assert not (ext/('.synohub-bt-'+live)).exists() and (ext/'unrelated.txt').read_bytes()==b'keep'
    stop()
    print(json.dumps({'workerUID':65534,'workerState':read('worker.json')['state'],'torrentName':complete['name'],'magnetName':cm['name'],'torrentBytes':complete['bytes'],'pausedBytes':paused['bytes'],'magnetBytes':cm['bytes'],'hash':hashlib.sha256(fx.data).hexdigest(),'receipts':8,'externalFlatPath':True,'keptPayload':True,'removedPayload':True,'removedRunning':True}))
