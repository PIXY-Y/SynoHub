"""Pack a previously staged, signed release for transport; restore exact public asset bytes."""
import argparse, hashlib, json, re, shutil, subprocess, tempfile, zipfile
from pathlib import Path


def digest(p):
    h = hashlib.sha256()
    with p.open('rb') as f:
        for b in iter(lambda: f.read(2 << 20), b''):
            h.update(b)
    return h.hexdigest()


def simple(name):
    if not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._+-]*',name):
        raise ValueError(f'Unexpected asset name: {name!r}')
    return name


def assets(d):
    sums = d / 'SHA256SUMS'
    result = {}
    for line in sums.read_text(encoding='ascii').splitlines():
        sha, name = line.split('  ', 1)
        if name in result or digest(d / simple(name)) != sha:
            raise ValueError(f'Bad or duplicate checksum for {name}')
        result[name] = sha
    result[sums.name] = digest(sums)
    return result


def link_or_copy(src, dst):
    try:
        dst.hardlink_to(src)
    except OSError:
        shutil.copyfile(src,dst)


def run_git(*args, cwd, stdout=None, ok=(0,)):
    res = subprocess.run(['git','-c','core.autocrlf=false',*args],cwd=cwd,stdout=stdout,stderr=subprocess.PIPE)
    if res.returncode not in ok:
        raise RuntimeError(res.stderr.decode('utf-8','replace'))


def pack(base, target, bundle):
    old, new = assets(base), assets(target)
    by_sha = {v:k for k,v in old.items()}
    manifest = []
    with tempfile.TemporaryDirectory(dir=bundle.parent) as temp, zipfile.ZipFile(bundle,'x',zipfile.ZIP_DEFLATED,compresslevel=3) as z:
        tmp=Path(temp)
        for srcdir in ('old','new'):
            (tmp/srcdir).mkdir()
        for n,sha in new.items():
            row={'name':n,'sha':sha}
            if sha in by_sha:
                row.update(mode='reuse',base=by_sha[sha],oldsha=sha)
            else:
                row.update(mode='upload')
                payload=target/n
                match=re.fullmatch(r'SynoHub-(Full|Light)-.+\.apk',n)
                if match:
                    priors=[k for k in old if re.fullmatch(fr'SynoHub-{match[1]}-.+\.apk',k)]
                    if len(priors)==1:
                        ov,nv=tmp/'old/artifact',tmp/'new/artifact'
                        ov.unlink(missing_ok=True); nv.unlink(missing_ok=True)
                        link_or_copy(base/priors[0],ov); link_or_copy(target/n,nv)
                        patch=tmp/'transfer.patch'
                        with patch.open('wb') as f:
                            run_git('diff','--no-index','--binary','--full-index','--no-ext-diff','--no-textconv',
                                    '--src-prefix=a/','--dst-prefix=b/','--','old/artifact','new/artifact',
                                    cwd=tmp,stdout=f,ok=(1,))
                        if patch.stat().st_size < payload.stat().st_size:
                            payload=patch
                            row.update(mode='delta',base=priors[0],oldsha=old[priors[0]])
                z.write(payload,'data/'+n)
            manifest.append(row)
            print(row['mode'],n,flush=True)
        z.writestr('manifest.json',json.dumps(manifest,sort_keys=True))
    print(f'Upload {bundle.stat().st_size} bytes; bundle SHA-256: {digest(bundle)}')


def restore(base,bundle,out,bundle_sha):
    if digest(bundle)!=bundle_sha.lower():
        raise ValueError('Transport bundle fingerprint mismatch')
    out.mkdir(exist_ok=False)
    with zipfile.ZipFile(bundle) as z, tempfile.TemporaryDirectory(dir=out.parent) as temp:
        tmp=Path(temp)
        run_git('init','-q',cwd=tmp)
        for row in json.loads(z.read('manifest.json')):
            n=simple(row['name']); mode=row['mode']; dst=out/n
            if dst.exists(): raise ValueError(f'Duplicate asset: {n}')
            if mode in ('reuse','delta'):
                src=base/simple(row['base'])
                if digest(src)!=row['oldsha']: raise ValueError(f'Wrong base for {n}')
            if mode=='reuse':
                link_or_copy(src,dst)
            elif mode=='delta':
                active=tmp/'artifact'
                shutil.copyfile(src,active)  # never apply a patch to the base itself
                patch=tmp/'transfer.patch'
                with z.open('data/'+n) as inp, patch.open('wb') as f: shutil.copyfileobj(inp,f)
                run_git('apply','--binary','-p2','--',str(patch),cwd=tmp)
                shutil.copyfile(active,dst)
            elif mode=='upload':
                with z.open('data/'+n) as inp,dst.open('xb') as f: shutil.copyfileobj(inp,f)
            else: raise ValueError(f'Unknown mode {mode}')
            if digest(dst)!=row['sha']: raise ValueError(f'Wrong output for {n}')
        result=assets(out)
        if set(result)!={p.name for p in out.iterdir()}: raise ValueError('SHA256SUMS asset set differs')
        print(f'{len(result)} assets restored; every checksum matches.')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest='op',required=True)
    for cmd in ('pack','restore'):
        q=sub.add_parser(cmd); q.add_argument('base',type=Path)
        if cmd=='pack':
            q.add_argument('target',type=Path); q.add_argument('bundle',type=Path)
        else:
            q.add_argument('bundle',type=Path); q.add_argument('out',type=Path)
            q.add_argument('--bundle-sha256',required=True)
    a=p.parse_args()
    if a.op=='pack': pack(a.base.resolve(),a.target.resolve(),a.bundle.resolve())
    else: restore(a.base.resolve(),a.bundle.resolve(),a.out.resolve(),a.bundle_sha256)
