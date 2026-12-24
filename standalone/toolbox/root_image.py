"""Build the trusted chroot from the verified Alpine archive, never the writable PRoot installation."""
import hashlib, json, os, tarfile, zlib, subprocess, tempfile
from pathlib import Path

def compile_root(cc, archive, output, arch="x86_64"):
    data = bytearray()
    entries = []
    with tarfile.open(archive, 'r:gz') as tar:
        for member in tar:
            path = Path(member.name)
            if str(path) == '.':
                continue
            if path.is_absolute() or '..' in path.parts:
                raise ValueError(member.name)
            size = 0
            target = None
            if member.isdir():
                kind = 0
            elif member.isreg():
                kind = 1
                raw = tar.extractfile(member).read()
                size = len(raw)
                data.extend(raw)
            elif member.issym():
                kind = 2
                target = member.linkname
            else:
                raise ValueError(member.name)
            entries.append((kind, str(path), target, len(data)-size, size, member.mode & 0o777))
    cache=Path(os.environ.get('TOOL_CACHE','tool-cache')).resolve()
    cache.mkdir(exist_ok=True)
    entries.append((0,'oc-bootstrap',None,0,0,0o700))
    for row in Path(__file__).with_name('htop-'+arch+'.lock').read_text().splitlines():
        digest, name = row.split()
        package=cache/(arch+'-'+name)
        if not package.exists() or hashlib.sha256(package.read_bytes()).hexdigest()!=digest:
            subprocess.run(['curl','--proto','=https','-fsSL','--retry','3','--max-time','90',
                            f'https://dl-cdn.alpinelinux.org/alpine/v3.22/main/{arch}/{name}',
                            '-o',str(package)],check=True)
        raw=package.read_bytes()
        if hashlib.sha256(raw).hexdigest()!=digest:raise ValueError(name)
        entries.append((1,'oc-bootstrap/'+name,None,len(data),len(raw),0o600))
        data.extend(raw)
    with tempfile.TemporaryDirectory() as temp:
        folder = Path(temp)
        (folder/'image.z').write_bytes(zlib.compress(data, 9))
        with (folder/'image.h').open('w') as header:
            print('#define RAW_BYTES',len(data),file=header)
            print('#define PACKED_BYTES',(folder/'image.z').stat().st_size,file=header)
            print('static const struct entry files[] = {',file=header)
            for kind,name,target,offset,count,mode in sorted(entries):
                link=json.dumps(target) if target else 'NULL'
                print(f'{{{json.dumps(name)},{link},{kind},{offset},{count},{mode}}},',file=header)
            print('};',file=header)
        subprocess.run([str(cc),'-O2','-Wall','-Werror','-fPIE','-pie','-Wl,-z,max-page-size=16384',
                        '-I.',str(Path(__file__).resolve().with_name('root_linux.c')),
                        '-lz','-o',str(output.resolve())],cwd=folder,check=True)
