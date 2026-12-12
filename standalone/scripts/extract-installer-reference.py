#!/usr/bin/env python3
"""Static extraction for the exact user-supplied installer. Writes data only; never runs a payload."""
from pathlib import Path
import hashlib,struct,sys,re
source=Path(sys.argv[1]);destination=Path(sys.argv[2]);b=source.read_bytes()
assert hashlib.sha256(b).hexdigest()=='6fdd58aa1a868f8ff574d1ac5d6b081582d25625715dbe913002b7f3961978e2','Installer hash differs; inspect before adapting offsets'
elf=b[0x410:0x410+0x1f00a2];assert elf[:4]==b'\x7fELF'
pointer,length,capacity=struct.unpack_from('<QQQ',elf,0x1edbc0-0x10000)
assert length==92620 and capacity>=length
payload=bytes(x^0x5a for x in elf[pointer-0x10000:pointer-0x10000+length])
assert hashlib.sha256(payload).hexdigest()=='94df65906910fbcb2f9aad93ca9310fe60dddcfadb7c669da4da5f86014a2cfe'
destination.mkdir(parents=True,exist_ok=True)
p=destination/'installer-decoded.reference.txt';p.write_bytes(payload);p.chmod(0o600)
for marker in ['WARPCLI','SWITCHBOARD','PATTERNS']:
 text=payload.decode().split("<<'"+marker+"'\n",1)[1].split('\n'+marker+'\n',1)[0]+'\n'
 p=destination/(marker.lower()+'.reference.txt');p.write_text(text);p.chmod(0o600)
print('Static reference extracted and hashes verified. No installer executed.')
