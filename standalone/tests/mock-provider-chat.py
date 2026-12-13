# Isolated fixture; no real provider credentials. ARM Bionic engine under QEMU, host tool shell.
import os,pathlib,subprocess,threading,http.server,json,time,selectors,urllib.request,urllib.error,base64,gzip,argparse,tempfile
parser=argparse.ArgumentParser(description="Bionic ARM64 engine fixture under QEMU; child shell is the host shell")
parser.add_argument("--qemu", required=True)
parser.add_argument("--bionic-root", required=True)
parser.add_argument("--native-dir", type=pathlib.Path, default=pathlib.Path(__file__).resolve().parents[2]/"app/src/main/jniLibs/arm64-v8a")
args=parser.parse_args()
fixture_parent=pathlib.Path("work").resolve();fixture_parent.mkdir(exist_ok=True)
base=pathlib.Path(tempfile.mkdtemp(prefix='chat-fixture-',dir=fixture_parent));root=base/'project';root.mkdir();print('FIXTURE_ROOT',root,flush=True)
subprocess.run(['git','init','-q',str(root)],check=True)
requests=[]
class Model(http.server.BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_POST(self):
  raw=self.rfile.read(int(self.headers.get('Content-Length',0)))
  if self.headers.get('Content-Encoding')=='gzip':raw=gzip.decompress(raw)
  body=json.loads(raw);requests.append(body)
  tools=[t.get('function',{}).get('name') for t in body.get('tools',[])];print('MODEL_REQUEST',self.path,'tools',tools,flush=True)
  used=any(m.get('role')=='tool' for m in body.get('messages',[]))
  has='shell' in tools
  if has and not used:
   delta={'role':'assistant','tool_calls':[{'index':0,'id':'fixture-tool-1','type':'function','function':{'name':'shell','arguments':json.dumps({'command':"printf 'agent-fixture-file' > agent-output.txt",'description':'Create isolated fixture file'})}}]};finish='tool_calls'
  else:delta={'role':'assistant','content':'FIXTURE_REPLY_OK'};finish='stop'
  if body.get('stream'):
   self.send_response(200);self.send_header('Content-Type','text/event-stream');self.end_headers()
   for d,f in [(delta,None),({},finish)]:
    frame={'id':'fixture-chat-1','object':'chat.completion.chunk','created':1,'model':'fixture','choices':[{'index':0,'delta':d,'finish_reason':f}]}
    self.wfile.write(('data: '+json.dumps(frame)+'\n\n').encode());self.wfile.flush()
   self.wfile.write(b'data: [DONE]\n\n');self.wfile.flush()
  else:
   self.send_response(200);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(json.dumps({'id':'fixture','object':'chat.completion','created':1,'model':'fixture','choices':[{'index':0,'message':delta,'finish_reason':finish}],'usage':{'prompt_tokens':1,'completion_tokens':1,'total_tokens':2}}).encode())
model=http.server.ThreadingHTTPServer(('127.0.0.1',0),Model);threading.Thread(target=model.serve_forever,daemon=True).start()
config={'model':'fixture/chat','providers':{'fixture':{'name':'Local fixture','package':'@opencode/ai/providers/openai-compatible','settings':{'baseURL':f'http://127.0.0.1:{model.server_port}/v1','apiKey':'local-fixture-key'},'models':{'chat':{'name':'Fixture','limit':{'context':16384,'output':1024}}}}}}
(base/'opencode.json').write_text(json.dumps(config))
env={**os.environ,'HOME':str(base),'TMPDIR':str(base),'SHELL':'/bin/sh','XDG_CONFIG_HOME':str(base/'config'),'XDG_DATA_HOME':str(base/'data'),'XDG_STATE_HOME':str(base/'state'),'XDG_CACHE_HOME':str(base/'cache'),'OPENCODE_PASSWORD':'fixture-lease','OPENCODE_CONFIG':str(base/'opencode.json'),'OPENCODE_ANDROID_PTY':str(args.native_dir.resolve()/'libocpty.so'),'OPENCODE_DISABLE_FFF':'1','OPENCODE_DISABLE_FILEWATCHER':'1','OPENCODE_DISABLE_MODELS_FETCH':'1'}
p=subprocess.Popen([args.qemu,'-L',args.bionic_root,str(args.native_dir.resolve()/'libopencode.so'),'serve','--stdio'],env=env,cwd=root,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=open(base/'engine-stderr.log','w'))
try:
 sel=selectors.DefaultSelector();sel.register(p.stdout,selectors.EVENT_READ)
 assert sel.select(60),'readiness timeout'
 line=p.stdout.readline();print('READY',line.decode()[:200],flush=True);endpoint=json.loads(line)['url']
 def api(path,method='GET',data=None):
  headers={'Authorization':'Basic '+base64.b64encode(b'opencode:fixture-lease').decode(),'Content-Type':'application/json'}
  req=urllib.request.Request(endpoint+path,headers=headers,method=method,data=json.dumps(data).encode() if data is not None else None)
  try:
   with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req,timeout=120) as r:
    data=r.read();return json.loads(data) if data else None
  except urllib.error.HTTPError as e:print('HTTP_ERROR',path,e.code,e.read()[:1000],flush=True);raise
 session=api('/api/session','POST',{})['data']['id'];print('SESSION',session,flush=True)
 api(f'/api/session/{session}/model','POST',{'model':{'providerID':'fixture','id':'chat'}})
 print('PROMPT',api(f'/api/session/{session}/prompt','POST',{'text':'Create agent-output.txt in this workspace, then reply.'}),flush=True)
 for i in range(45):
  time.sleep(1)
  messages=api(f'/api/session/{session}/message')
  rendered=json.dumps(messages)
  if 'FIXTURE_REPLY_OK' in rendered:break
 assert 'FIXTURE_REPLY_OK' in rendered, 'No assistant reply'
 assert (root/'agent-output.txt').read_text() == 'agent-fixture-file', 'Tool did not create expected file'
 completed=[part for message in messages['data'] for part in message.get('content',[]) if part.get('type')=='tool' and part.get('name')=='shell']
 assert len(completed)==1 and completed[0]['state']['metadata']['exit']==0, 'Tool completion or duplicate failure'
 print('REQUEST_COUNT',len(requests),'FILE',(root/'agent-output.txt').read_text() if (root/'agent-output.txt').exists() else 'MISSING',flush=True)
 print('MESSAGES',json.dumps(messages)[:7000],flush=True)
finally:
 p.stdin.close()
 try:p.wait(timeout=10)
 except subprocess.TimeoutExpired:p.kill();p.wait()
 model.shutdown()
 print('EXIT',p.returncode,flush=True)
