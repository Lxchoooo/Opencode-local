"""Stage pinned Android CLI tools. No device-side download or package scripts."""
from pathlib import Path
import os,sys,hashlib,subprocess,concurrent.futures,tempfile,zipfile,shutil
here=Path(__file__).resolve().parent
abi=sys.argv[1]
assert abi in ('arm64-v8a','x86_64')
out=Path(sys.argv[2]).resolve()
cache=Path(os.environ.get('TOOL_CACHE','tool-cache')).resolve()
cache.mkdir(exist_ok=True)
def sha(p):
    with p.open('rb') as fd:return hashlib.file_digest(fd,'sha256').hexdigest()
def call(*args):subprocess.run(args,check=True)
def fetch(row):
    digest,name,path=row.split()
    deb=cache/(name+'.deb')
    if not deb.exists() or sha(deb)!=digest:
        call('curl','--proto','=https','-fsSL','--retry','3','--max-time','210','https://packages.termux.dev/apt/termux-main/'+path,'-o',deb)
    if sha(deb)!=digest:raise ValueError('SHA-256 '+name)
    return deb
with concurrent.futures.ThreadPoolExecutor(5) as pool:
    packages=list(pool.map(fetch,(here/(abi+'.lock')).read_text().splitlines()))
native=out/'jniLibs'/abi
native.mkdir(parents=True,exist_ok=True)
assets=out/'assets'/'standalone'
assets.mkdir(parents=True,exist_ok=True)
archive=assets/'toolbox.zip'
with tempfile.TemporaryDirectory() as tmp:
    for deb in packages:call('dpkg-deb','-x',deb,tmp)
    prefix=Path(tmp)/'data/data/com.termux/files/usr'
    java=prefix/'lib/jvm/java-21-openjdk'
    for name in ['python3.14','node','aapt','aapt2','zipalign','java','javac','jar','javadoc','javap','keytool','jshell','jspawnhelper']:
        base=java/'lib' if name=='jspawnhelper' else java/'bin' if (java/'bin'/name).exists() else prefix/'bin'
        shutil.copyfile(base/name,native/('liboct_'+name+'.so'))
    with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=5) as z:
        def include(file,relative):
            if file.is_symlink() and os.readlink(file).startswith('/'):
                file=prefix/Path(os.readlink(file)).relative_to('/data/data/com.termux/files/usr')
            if not file.resolve().is_relative_to(prefix):raise ValueError(file)
            z.write(file,relative)
        for item in ['lib/python3.14','lib/node_modules/npm','share/java','etc/tls','share/doc','lib/jvm/java-21-openjdk/conf','lib/jvm/java-21-openjdk/lib','lib/jvm/java-21-openjdk/legal']:
            for f in sorted((prefix/item).rglob('*')):
                if f.is_dir() or f.name in ('jspawnhelper','src.zip') or f.suffix in ('.pyc','.a'):continue
                include(f,f.relative_to(prefix))
        aliases=[]
        for f in sorted((prefix/'lib').glob('*.so*')):
            if f.is_dir():continue
            if f.is_symlink() and f.resolve().parent==prefix/'lib' and '.so' in f.resolve().name:
                aliases.append(f.resolve().name+' '+f.name)
            else:include(f,f.relative_to(prefix))
        z.writestr(zipfile.ZipInfo('library-links'),'\n'.join(aliases))
        z.write(java/'release','lib/jvm/java-21-openjdk/release')
        z.writestr(zipfile.ZipInfo('sources.lock'),(here/(abi+'.lock')).read_bytes())
        if not all(x in z.namelist() for x in ['lib/python3.14/os.py','lib/node_modules/npm/bin/npm-cli.js','lib/jvm/java-21-openjdk/lib/modules','share/java/apktool.jar','share/java/jadx-1.5.7-all.jar']):raise ValueError('incomplete')
        print(len(z.filelist),sum(x.file_size for x in z.filelist))
(assets/'toolbox.sha256').write_text(sha(archive)+'\n')
if '--assets-only' in sys.argv: sys.exit(0)
if os.environ.get('ANDROID_NDK_HOME'):
    triple='aarch64' if abi=='arm64-v8a' else 'x86_64'
    cc=Path(os.environ['ANDROID_NDK_HOME'])/'toolchains/llvm/prebuilt/linux-x86_64/bin'/(triple+'-linux-android29-clang')
    call(cc,'-O2','-Wall','-Werror','-fPIE','-pie','-Wl,-z,max-page-size=16384',here/'launch.c','-o',native/'liboct_launch.so')
else:raise SystemExit('ANDROID_NDK_HOME required for native dispatcher')
