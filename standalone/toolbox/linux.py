"""First start only. Expand the pinned image in app storage, never over user data."""
import fcntl, os, pathlib, shutil, sys, tarfile
base = pathlib.Path(__file__).resolve().parent
target = base.parent / 'alpine-3.22'
pending = target.with_suffix('.pending')
with (base.parent / 'alpine.lock').open('a') as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    if not target.exists():
        if pending.exists():
            shutil.rmtree(pending)
        pending.mkdir(mode=0o700)
        try:
            with tarfile.open(base / 'alpine.tar.gz','r:gz') as archive:
                for entry in archive:
                    if entry.issym() and entry.linkname.startswith('/'):
                        entry.linkname=os.path.relpath(entry.linkname,'/'+os.path.dirname(entry.name))
                    archive.extract(entry,pending,filter='data')
            (pending/'work').mkdir(exist_ok=True)
            (pending/'etc/hosts').write_text('127.0.0.1 localhost\n::1 localhost\n')
            (pending/'etc/resolv.conf').touch()
            pending.rename(target)
        finally:
            if pending.exists(): shutil.rmtree(pending)
if not (target/'bin/sh').is_file():
    sys.exit('Linux incompleto. Use Reparar Linux nas ferramentas locais.')
os.execv(sys.argv[1], ['linux', *sys.argv[2:]])
