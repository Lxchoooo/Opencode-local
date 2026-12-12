# Host QEMU user-mode harness; tool shell is host /bin/sh, not Android.
import subprocess,os,selectors,time,pathlib,json,urllib.request,base64
root=pathlib.Path(os.environ.get('SMOKE_HOME','/workspace/work/engine-smoke'));root.mkdir(exist_ok=True)
env={**os.environ,'SHELL':'/bin/sh','TMPDIR':str(root),'HOME':str(root),'XDG_CONFIG_HOME':str(root/'config'),'XDG_DATA_HOME':str(root/'data'),'XDG_STATE_HOME':str(root/'state'),'XDG_CACHE_HOME':str(root/'cache'),'OPENCODE_PASSWORD':'isolated-local-test-password','OPENCODE_ANDROID_PTY':'/workspace/work/android/opencode-android-dev/app/src/main/jniLibs/arm64-v8a/libocpty.so','OPENCODE_DISABLE_FFF':'1','OPENCODE_DISABLE_FILEWATCHER':'1','OPENCODE_DISABLE_MODELS_FETCH':'1'}
err=open('/workspace/work/engine-smoke-stderr.log','wb')
p=subprocess.Popen([os.environ.get('QEMU_AARCH64','/workspace/work/tooling/qemu-aarch64-static'),'-L',os.environ.get('BIONIC_SYSROOT','/workspace/work/bionic-root'),os.environ.get('ENGINE_BINARY','/workspace/work/android/opencode-android-dev/app/src/main/jniLibs/arm64-v8a/libopencode.so'),'serve','--stdio'],cwd=root,env=env,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=err)
try:
 sel=selectors.DefaultSelector();sel.register(p.stdout,selectors.EVENT_READ)
 if not sel.select(90):raise RuntimeError('No readiness after 90 seconds')
 line=p.stdout.readline();print('READY',line.decode()[:300],flush=True)
 if not line:raise RuntimeError('Exited '+str(p.poll()))
 endpoint=json.loads(line)['url'];auth='Basic '+base64.b64encode(b'opencode:isolated-local-test-password').decode()
 for authval in [None,auth]:
  req=urllib.request.Request(endpoint+'/api/info',headers={'Authorization':authval} if authval else {})
  try:
   with urllib.request.urlopen(req,timeout=20) as r: print('INFO',r.status,r.read()[:1500],flush=True)
  except urllib.error.HTTPError as e:print('INFO',e.code,flush=True)
 for path,method,data in [('/api/session','POST',{}),('/api/session','GET',None),('/api/pty','POST',{'command':'/bin/sh','args':['-c','printf native-pty > engine-file; printf PTY-OK; exit 7']}),('/api/pty','GET',None)]:
  req=urllib.request.Request(endpoint+path,headers={'Authorization':auth,'Content-Type':'application/json'},method=method,data=json.dumps(data).encode() if data is not None else None)
  try:
   with urllib.request.urlopen(req,timeout=30) as r:print('CONTRACT',method,path,r.status,r.read()[:1600],flush=True)
  except urllib.error.HTTPError as e:print('CONTRACT',method,path,e.code,e.read()[:1000],flush=True)
  time.sleep(.5)
 print('PTY FILE', (root/'engine-file').read_text() if (root/'engine-file').exists() else 'MISSING',flush=True)
finally:
 p.stdin.close()
 try:p.wait(timeout=10)
 except subprocess.TimeoutExpired:p.kill();p.wait()
 err.close()
 print('EXIT',p.returncode,flush=True)
