#!/usr/bin/env python3
import hashlib,pathlib,struct,sys
root=pathlib.Path(__file__).resolve().parents[2]
abi=sys.argv[1] if len(sys.argv)>1 else 'arm64-v8a'
files=sorted((root/'app/src/main/jniLibs'/abi).glob('*.so'))
assert any(p.name=='libopencode.so' for p in files)
for p in files:
 data=p.read_bytes()
 assert data[:4]==b'\x7fELF' and data[4]==2
 machine=struct.unpack_from('<H',data,18)[0]
 assert machine=={'arm64-v8a':183,'x86_64':62}[abi],(p,machine)
 if p.name not in {'libocpty.so','libocspake.so','libcodex.so'}: assert b'/system/bin/linker64\0' in data,p
 assert b'/lib/ld-linux-aarch64.so.1\0' not in data,p
out=root/f'app/src/main/assets/standalone/runtime-{abi}.properties'
out.parent.mkdir(parents=True,exist_ok=True)
out.write_text(''.join(f'{p.name}={hashlib.sha256(p.read_bytes()).hexdigest()}\n' for p in files))
print(out)
