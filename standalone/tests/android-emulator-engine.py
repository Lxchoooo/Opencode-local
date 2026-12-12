import pathlib,subprocess,selectors,json,urllib.request,urllib.error,base64,time
adb='/workspace/work/tooling/android-sdk/platform-tools/adb'
base='/data/local/tmp/opencode-smoke'
command=f'cd {base} && env HOME={base} TMPDIR={base}/tmp XDG_CONFIG_HOME={base}/config XDG_DATA_HOME={base}/data XDG_STATE_HOME={base}/state XDG_CACHE_HOME={base}/cache SHELL=/system/bin/sh PATH=/system/bin OPENCODE_ANDROID_PTY={base}/libocpty.so OPENCODE_PASSWORD=emulator-test-lease OPENCODE_DISABLE_FFF=1 OPENCODE_DISABLE_FILEWATCHER=1 OPENCODE_DISABLE_MODELS_FETCH=1 ./opencode serve --stdio'
p=subprocess.Popen([adb,'exec-out',command],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=open('/workspace/work/emulator-engine-stderr.log','wb'))
try:
 sel=selectors.DefaultSelector();sel.register(p.stdout,selectors.EVENT_READ)
 assert sel.select(150),'readiness timeout'
 line=p.stdout.readline();print('READY',line.decode()[:200],flush=True)
 url=json.loads(line)['url'];port=int(url.rsplit(':',1)[1]);hostport=39871
 subprocess.run([adb,'forward',f'tcp:{hostport}',f'tcp:{port}'],check=True,capture_output=True)
 endpoint=f'http://127.0.0.1:{hostport}';auth='Basic '+base64.b64encode(b'opencode:emulator-test-lease').decode()
 def api(path,method='GET',data=None,authorized=True):
  headers={'Content-Type':'application/json'}
  if authorized:headers['Authorization']=auth
  req=urllib.request.Request(endpoint+path,headers=headers,method=method,data=json.dumps(data).encode() if data is not None else None)
  try:
   with urllib.request.urlopen(req,timeout=60) as r:return r.status,r.read().decode()
  except urllib.error.HTTPError as e:return e.code,e.read().decode()
 print('UNAUTHORIZED',api('/api/info',authorized=False)[0],flush=True)
 print('INFO',api('/api/info'),flush=True)
 print('SESSION',api('/api/session','POST',{}),flush=True)
 status,pty=api('/api/pty','POST',{'command':'/system/bin/sh','args':['-c',"printf 'android-bionic-file' > actual-android.txt; test -t 0; exit 7"]})
 print('PTY CREATE',status,pty,flush=True)
 id=json.loads(pty)['data']['id']
 for i in range(15):
  time.sleep(1);result=api('/api/pty/'+id);info=json.loads(result[1])['data']
  if info['status']=='exited':break
 print('PTY RESULT',info,flush=True)
 result=subprocess.run([adb,'shell','cat',base+'/actual-android.txt'],capture_output=True,timeout=30);print('FILE',result.stdout.decode(),flush=True)
 assert info['exitCode']==7 and result.stdout==b'android-bionic-file'
 print('ANDROID_EMULATOR_ENGINE_PASS',flush=True)
finally:
 p.stdin.close()
 try:p.wait(timeout=30)
 except subprocess.TimeoutExpired:p.kill();p.wait()
 subprocess.run([adb,'forward','--remove','tcp:39871'],capture_output=True)
 print('EXIT',p.returncode,flush=True)
