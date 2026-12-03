"""Real private loopback BT transfer. No external tracker, router, or storage required."""
import hashlib,http.server,json,os,pathlib,select,signal,socket,socketserver,struct,subprocess,sys,tempfile,threading,time,urllib.parse


def enc(v):
    if isinstance(v,int):return b'i%d'%v+b'e'
    if isinstance(v,dict):return b'd'+b''.join(enc(k)+enc(v[k]) for k in sorted(v))+b'e'
    if isinstance(v,list):return b'l'+b''.join(enc(x) for x in v)+b'e'
    return str(len(v)).encode()+b':'+v
data=hashlib.shake_256(b'synohub-bt-private-seed').digest(4*1024*1024)
size=32768;n=len(data)//size
info={b'length':len(data),b'name':b'fixture.bin',b'piece length':size,b'pieces':b''.join(hashlib.sha1(data[j:j+size]).digest() for j in range(0,len(data),size)),b'private':1}
ih=hashlib.sha1(enc(info)).digest()
counts={'announce':0}
class Tracker(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        counts['announce']+=1
        q=urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query,encoding='latin-1')
        assert q['info_hash'][0].encode('latin-1')==ih and q['port']==['0']
        body=enc({b'interval':15,b'peers':socket.inet_aton('127.0.0.1')+struct.pack('!H',seed_port)})
        self.send_response(200);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
    def log_message(self,*args):pass
def listen_count(p):
    children=pathlib.Path('/proc/%d/task/%d/children'%(p.pid,p.pid))
    pids={p.pid}
    for d in pathlib.Path('/proc/%d/task'%p.pid).glob('*/children'):
        pids.update(int(s) for s in d.read_text().split())
    sockets=set()
    for pid in pids:
        for fd in pathlib.Path('/proc/%d/fd'%pid).glob('*'):
            try:
                v=os.readlink(fd)
                if v.startswith('socket:'):sockets.add(v[8:-1])
            except FileNotFoundError:pass
    for proto in ['tcp','tcp6','udp','udp6']:
        for row in pathlib.Path('/proc/net/'+proto).read_text().splitlines()[1:]:
            r=row.split()
            if r[9] in sockets and ((proto.startswith('tcp') and r[3]=='0A') or (proto.startswith('udp') and r[3]=='07')):raise AssertionError('unexpected listener '+proto)
    return len(pids)
if __name__=='__main__':
    BIN=pathlib.Path(sys.argv[1]).resolve()
    with http.server.ThreadingHTTPServer(('127.0.0.1',0),Tracker) as tr,tempfile.TemporaryDirectory() as root:
        threading.Thread(target=tr.serve_forever,daemon=True).start()
        u='http://127.0.0.1:%s/announce'%tr.server_port
        d=pathlib.Path(root);nas=d/'nas-downloads';nas.mkdir()
        torrent=d/'test.torrent';torrent.write_bytes(enc({b'announce':u.encode(),b'info':info}))
        seed_dir=d/'seed';seed_dir.mkdir();(seed_dir/'fixture.bin').write_bytes(data)
        seed=subprocess.Popen([sys.argv[2],str(torrent),str(seed_dir)],stdin=subprocess.PIPE,stdout=subprocess.PIPE);seed_port=int(seed.stdout.readline())
        resume=d/'state';inputs=['--torrent',str(torrent)]
        def run(*,pause=False):
            p=subprocess.Popen([str(BIN),*inputs,'--dest',str(nas),'--resume',str(resume)],stdout=subprocess.PIPE)
            start=time.monotonic(); events=[]
            try:
                while time.monotonic()-start<50:
                    if not select.select([p.stdout],[],[],2)[0]:continue
                    line=p.stdout.readline()
                    if not line:break
                    v=json.loads(line);events.append(v)
                    if v.get('state')=='downloading' and v['done']>0 and pause:
                        assert listen_count(p)>=2;p.send_signal(signal.SIGTERM);pause=False
                    if v['state'] in ('completed','failed','paused'):break
                p.wait(timeout=5)
            finally:
                if p.poll() is None:p.kill()
            return events,p.returncode
        one,rc=run(pause=True);print('first',one,rc,flush=True);assert rc==75 and one[-1]['state']=='paused' and resume.stat().st_size>0
        two,rc=run();print('resumed',two,rc,flush=True);assert rc==0 and two[-1]['done']==len(data) and two[-1]['state']=='completed' and two[-1]['name']=='fixture.bin'
        assert hashlib.sha256((nas/'fixture.bin').read_bytes()).digest()==hashlib.sha256(data).digest()
        seed.stdin.close();seed.wait(timeout=10)
        # libtorrent deliberately does not serve magnet metadata for a private torrent (BEP 27).
        del info[b'private'];ih=hashlib.sha1(enc(info)).digest();torrent.write_bytes(enc({b'announce':u.encode(),b'info':info}))
        seed=subprocess.Popen([sys.argv[2],str(torrent),str(seed_dir)],stdin=subprocess.PIPE,stdout=subprocess.PIPE);seed_port=int(seed.stdout.readline())
        nas=d/'nas-magnet';nas.mkdir();resume=d/'magnet-resume';f=d/'magnet';f.write_text('magnet:?xt=urn:btih:'+ih.hex()+'&tr='+urllib.parse.quote(u,safe=''));inputs=['--magnet-file',str(f)]
        three,rc=run();print('magnet',three,rc,flush=True);assert rc==0 and three[-1]['state']=='completed' and three[-1]['name']=='fixture.bin' and all('name' not in v for v in three if v['state']=='metadata')
        assert hashlib.sha256((nas/'fixture.bin').read_bytes()).digest()==hashlib.sha256(data).digest()
        nas=d/'rejected';nas.mkdir();inputs=['--torrent',str(torrent)]
        for fi in [{b'length':1,b'path':[b'..',b'escape']},{b'attr':b'l',b'length':0,b'path':[b'link'],b'symlink path':[b'x']}]:
            ti={b'files':[fi],b'name':b'root',b'piece length':16384,b'pieces':b'x'*20};torrent.write_bytes(enc({b'info':ti}));r,rc=run();assert rc==1 and r[-1]['state']=='failed' and not list(nas.iterdir())
        seed.stdin.close();seed.wait(timeout=10)
        print(json.dumps(dict(bytes=len(data),sha256=hashlib.sha256(data).hexdigest(),tcp_listeners=0,udp_listeners=0,checkpoint=True,public_magnet_metadata=True,**counts)))
    