"""Run against an isolated Linux host build, never an installed app or user workspace.
The provider is a deterministic test fixture. No external API is called.
The patch case uses a model identifier that selects the upstream Patch tool.
"""
import os, pathlib, subprocess, threading, http.server, json, time, selectors, urllib.request, urllib.error, base64, gzip, argparse, tempfile
parser = argparse.ArgumentParser(description='Local deterministic protocol test for the host build of standalone/engine')
parser.add_argument('--native-dir', type=pathlib.Path, required=True)
parser.add_argument('case', choices=['checks','intel','edit', 'loop', 'rollback', 'patch'])
args = parser.parse_args()
fixture_parent = pathlib.Path('work').resolve()
fixture_parent.mkdir(exist_ok=True)
base = pathlib.Path(tempfile.mkdtemp(prefix='chat-fixture-', dir=fixture_parent))
root = base / 'project'
root.mkdir()
print('FIXTURE_ROOT', root, flush=True)
subprocess.run(['git', 'init', '-q', str(root)], check=True)
requests = []
import hashlib
sample = "import {twice} from './math'\nfunction calc(value:number){ return twice(value) }\n"
if args.case == 'intel':
    (root / 'main.ts').write_text(sample)
    (root / 'math.ts').write_text("export function twice(x:number){ return x*2 }\n")
intel = [('code_intel', dict(files=['main.ts','math.ts'],action=action,**opts)) for action,opts in [
    ('symbols',{}), ('map',{}), ('references',dict(line=2,column=15)),
    ('definition',dict(line=2,column=37)), ('diagnostics',{}),
    ('rename_local',dict(line=2,column=15,newName='amount',revision=hashlib.sha256(sample.encode()).hexdigest()))
]]
if args.case == 'loop':
    (root / 'quotes.py').write_text('‘olá’')
model_name = 'gpt-5-fixture' if args.case in ('rollback', 'patch') else 'chat'

class Model(http.server.BaseHTTPRequestHandler):

    def log_message(self, *a):
        pass

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        if self.headers.get('Content-Encoding') == 'gzip':
            raw = gzip.decompress(raw)
        body = json.loads(raw)
        requests.append(body)
        tools = [t.get('function', {}).get('name') for t in body.get('tools', [])]
        print('MODEL_REQUEST', self.path, 'tools', tools, flush=True)
        messages = [m for m in body.get('messages', []) if m.get('role') == 'tool']
        if messages:
            print('RESULT', str(messages[-1])[:400], flush=True)
        calls = {'checks':[
            ('task_checks', {'steps':[{'id':'build','command':'printf ready'}, {'id':'test','command':'test 2 = 2','after':['build']}]}),
            ('shell',{'command':'test 2 = 2','description':'premature'}),
            ('shell',{'command':'printf ready','description':'build'}),
            ('shell',{'command':'test 2 = 2','description':'test'}),
            ('task_checks',{}), ('write',{'path':'file.txt','content':'change'}), ('task_checks',{})
        ], 'intel':intel,'edit': [('write', {'path': 'test.py', 'content': 'def hello():\n    return 12\n'}), ('read', {'path': 'test.py', 'inspect': 'outline'}), ('edit', {'path': 'test.py', 'oldString': 'return 12', 'newString': 'return 42'}), ('read', {'path': 'test.py', 'inspect': 'references hello'})], 'loop': [('edit', {'path': 'quotes.py', 'oldString': "'olá'", 'newString': 'changed'})] * 4, 'rollback': [('patch', {'patchText': '*** Begin Patch\n*** Add File: other.py\n+print(42)\n*** Add File: bad.json\n+abc\n*** End Patch'})], 'patch': [('patch', {'patchText': '*** Begin Patch\n*** Add File: other.py\n+print(42)\n*** End Patch'})]}[args.case]
        i = len(messages)
        if tools and i < len(calls):
            name, params = calls[i]
            delta = {'role': 'assistant', 'tool_calls': [{'index': 0, 'id': 'fixture-tool-' + str(i), 'type': 'function', 'function': {'name': name, 'arguments': json.dumps(params)}}]}
            finish = 'tool_calls'
        else:
            delta = {'role': 'assistant', 'content': 'FIXTURE_REPLY_OK'}
            finish = 'stop'
        if body.get('stream'):
            self.send_response(200)
            self.send_header('Content-Type', 'text/event-stream')
            self.end_headers()
            for d, f in [(delta, None), ({}, finish)]:
                frame = {'id': 'fixture-chat-1', 'object': 'chat.completion.chunk', 'created': 1, 'model': 'fixture', 'choices': [{'index': 0, 'delta': d, 'finish_reason': f}]}
                self.wfile.write(('data: ' + json.dumps(frame) + '\n\n').encode())
                self.wfile.flush()
            self.wfile.write(b'data: [DONE]\n\n')
            self.wfile.flush()
        else:
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'id': 'fixture', 'object': 'chat.completion', 'created': 1, 'model': 'fixture', 'choices': [{'index': 0, 'message': delta, 'finish_reason': finish}], 'usage': {'prompt_tokens': 1, 'completion_tokens': 1, 'total_tokens': 2}}).encode())
model = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Model)
threading.Thread(target=model.serve_forever, daemon=True).start()
config = {'model': 'fixture/' + model_name, 'providers': {'fixture': {'name': 'Local fixture', 'package': '@opencode/ai/providers/openai-compatible', 'settings': {'baseURL': f'http://127.0.0.1:{model.server_port}/v1', 'apiKey': 'local-fixture-key'}, 'models': {model_name: {'name': 'Fixture', 'limit': {'context': 16384, 'output': 1024}}}}}}
(base / 'opencode.json').write_text(json.dumps(config))
env = {'OC_STRATEGY': 'Max' if args.case == 'rollback' else 'Deep', 'PATH': '/usr/bin:/bin', 'BUN_JSC_useJIT': 'false', 'HOME': str(base), 'TMPDIR': str(base), 'SHELL': '/bin/sh', 'XDG_CONFIG_HOME': str(base / 'config'), 'XDG_DATA_HOME': str(base / 'data'), 'XDG_STATE_HOME': str(base / 'state'), 'XDG_CACHE_HOME': str(base / 'cache'), 'OPENCODE_PASSWORD': 'fixture-lease', 'OPENCODE_CONFIG': str(base / 'opencode.json'), 'OPENCODE_ANDROID_PTY': str(args.native_dir.resolve() / 'libocpty.so'), 'OPENCODE_DISABLE_FFF': '1', 'OPENCODE_DISABLE_FILEWATCHER': '1', 'OPENCODE_DISABLE_MODELS_FETCH': '1'}
p = subprocess.Popen([str(args.native_dir.resolve() / 'libopencode.so'), 'serve', '--stdio'], env=env, cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=open(base / 'engine-stderr.log', 'w'))
try:
    sel = selectors.DefaultSelector()
    sel.register(p.stdout, selectors.EVENT_READ)
    assert sel.select(60), 'readiness timeout'
    line = p.stdout.readline()
    print('READY', line.decode()[:200], flush=True)
    endpoint = json.loads(line)['url']

    def api(path, method='GET', data=None):
        headers = {'Authorization': 'Basic ' + base64.b64encode(b'opencode:fixture-lease').decode(), 'Content-Type': 'application/json'}
        req = urllib.request.Request(endpoint + path, headers=headers, method=method, data=json.dumps(data).encode() if data is not None else None)
        try:
            with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=120) as r:
                data = r.read()
                return json.loads(data) if data else None
        except urllib.error.HTTPError as e:
            print('HTTP_ERROR', path, e.code, e.read()[:1000], flush=True)
            raise
    time.sleep(6)
    session = api('/api/session', 'POST', {})['data']['id']
    print('SESSION', session, flush=True)
    api(f'/api/session/{session}/model', 'POST', {'model': {'providerID': 'fixture', 'id': model_name}})
    print('PROMPT', api(f'/api/session/{session}/prompt', 'POST', {'text': 'Run the isolated file test, then reply.'}), flush=True)
    for i in range(100):
        time.sleep(1)
        print('MEM', next((x.strip() for x in open(f'/proc/{p.pid}/smaps_rollup') if x.startswith('Pss:'))), flush=True)
        messages = api(f'/api/session/{session}/message')
        rendered = json.dumps(messages)
        if 'FIXTURE_REPLY_OK' in rendered:
            break
    assert 'FIXTURE_REPLY_OK' in rendered, 'No assistant reply'
    print('FILES', list(root.iterdir()), flush=True)
    transcript = json.dumps(requests, ensure_ascii=False)
    if args.case == 'checks':
        results = [msg['content'] for msg in requests[-1]['messages'] if msg['role']=='tool']
        assert 'Dependências pendentes' in results[1]
        assert json.loads(results[4])['checksPassed']
        assert not json.loads(results[6])['checksPassed']
    elif args.case == 'intel':
        assert (root / 'main.ts').read_text() == sample.replace('value','amount')
        results = [json.loads(msg['content']) for msg in requests[-1]['messages'] if msg['role']=='tool']
        assert results[1]['rows'][0]['resolved']==str(root/'math.ts')
        assert results[2]['count']==2
        assert results[3]['rows'][0]['file']==str(root/'math.ts')
        assert results[4]['count']==0
    elif args.case == 'edit':
        assert 'return 42' in (root / 'test.py').read_text()
        assert 'Análise lexical' in transcript
    elif args.case == 'loop':
        assert (root / 'quotes.py').read_text() == '‘olá’'
        assert 'Falhas repetidas' in transcript
    elif args.case == 'rollback':
        assert 'Reversão' in transcript
        assert not (root / 'other.py').exists()
        assert not (root / 'bad.json').exists()
    else:
        assert 'print(42)' in (root / 'other.py').read_text()
finally:
    p.stdin.close()
    try:
        p.wait(timeout=10)
    except subprocess.TimeoutExpired:
        p.kill()
        p.wait()
    model.shutdown()
    print('EXIT', p.returncode, flush=True)
