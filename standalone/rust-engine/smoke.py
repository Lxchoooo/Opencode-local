"""Exercise the opt-in executable using only disposable data."""
import base64
import json
import secrets
import socket
import subprocess
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

binary = Path(__file__).parent / "target/debug/local-engine"
auth = "Basic " + base64.b64encode(("opencode:" + secrets.token_hex(24)).encode()).decode()
client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
session = "/api/session/ses_mock/"


def start(*options):
    global process, url
    process = subprocess.Popen([binary, "--experimental-mock", root, *options], stdin=-1, stdout=-1)
    process.stdin.write(auth.encode())
    process.stdin.close()
    url = json.loads(process.stdout.readline())["url"]
    assert url.startswith("http://127.0.0.1:")


def api(path, data=None, status=200, cursor=None, token=auth, count=0, chat="ses_mock"):
    headers = {"Authorization": token,"X-Session-ID":chat}
    if cursor is not None:
        headers["Last-Event-ID"] = str(cursor)
    request = urllib.request.Request(url + path, None if data is None else json.dumps(data).encode(), headers)
    try:
        response = client.open(request, timeout=3)
    except urllib.error.HTTPError as exc:
        response = exc
    with response:
        assert response.status == status, (path, response.status)
        if response.headers.get_content_type() == "text/event-stream":
            events = []
            for line in response:
                if line.startswith(b"data: "):
                    events.append(json.loads(line[6:]))
                    if len(events) == count:
                        break
            return events
        return json.load(response)


with tempfile.TemporaryDirectory() as root:
    try:
        start()
        api("/api/info", status=401, token="")
        model = api("/api/info")["model"]
        assert api("/api/session", {})["data"]["id"] == "ses_mock"
        api(session + "model", {"model": model})
        api(session + "model", {"model": {}}, 400)
        with client.open(urllib.request.Request(url + "/api/event", headers={"Authorization": auth}), timeout=3) as live:
            assert live.readline() == b"retry: 500\n"
            api(session + "prompt", {"id": "msg_1", "text": "olá"})
            assert live.readline() == b"\n" and live.readline() == b"id: 1\n"
            assert json.loads(live.readline()[6:])["type"] == "message.created"
        assert api(session + "message")["data"][0]["text"] == "Echo: olá"
        assert api("/api/event", cursor=2, count=2)[-1]["type"] == "message.completed"
        for key in ["a", "b", "c"]:
            api(session + "prompt", {"id": key, "text": "/counter"})
        api(session + "permission/ask_a/reply", {"decision": "reject"})
        api(session + "permission/ask_a/reply", {"decision": "once"}, 409)
        api(session + "abort", {"requestID": "b"})
        api(session + "permission/ask_b/reply", {"decision": "once"}, 409)
        process.kill()
        process.wait()
        start()
        assert [row["id"] for row in api(session + "permission")["data"]] == ["ask_c"]
        reply = session + "permission/ask_c/reply"
        api(reply, {"decision": "always"}, 400)
        api(reply, {"decision": "once"})
        process.kill()
        process.wait()
        start()
        api(session + "prompt", {"id": "c", "text": "/counter"})
        api(session + "prompt", {"id": "c", "text": "changed"}, 409)
        api(reply, {"decision": "once"})
        effects = [e for e in api("/api/event", count=15) if e["type"] == "tool.completed"]
        assert len(effects) == 1 and effects[0]["data"]["count"] == 1
        for key, sample, expected in [("j1", "{}", "Valid JSON"), ("j2", "{", "Invalid JSON")]:
            api(session + "prompt", {"id": key, "text": "/validate-json " + sample})
            assert api(session + "message")["data"][-1]["state"] == "waiting"
            api(session + "permission/ask_" + key + "/reply", {"decision": "once"})
            assert api(session + "message")["data"][-1]["text"].startswith(expected)
        api("/shutdown", {})
        assert process.wait(timeout=3) == 0
        print("HTTP/SSE, denial, cancellation, restart and replay OK")
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()

import sqlite3
from contextlib import closing
from unittest.mock import patch
from migrate import migrate, preview, digest

with tempfile.TemporaryDirectory() as root:
    src, dest = Path(root) / "fixture", Path(root) / "out"
    with closing(sqlite3.connect(src)) as db:
        db.executescript("""
            CREATE TABLE session_v2(id TEXT,metadata TEXT);
            CREATE TABLE session_message(id TEXT,session_id TEXT,seq INTEGER,data TEXT);
            CREATE TABLE session_part(message_id TEXT,session_id TEXT,ordinal INTEGER,data TEXT);
            INSERT INTO session_v2 VALUES('s','{"title":"Olá"}');
            INSERT INTO session_message VALUES('b','s',2,'{}'),('a','s',1,'{}');
            INSERT INTO session_part VALUES('b','s',1,'{}');
        """)
    with closing(sqlite3.connect(src)) as db, db:
        db.executemany("INSERT INTO session_message VALUES(?, 's', ?, ?)",
                       [(f"m{i}", i, '{"text":"/counter"}') for i in range(3, 37)])
        db.execute("INSERT INTO session_part VALUES('b','s',0,'{}')")
    key, _ = preview(src)
    migrate(src, dest, None)
    assert not dest.exists()
    target = dest / "archive-v1.sqlite"
    def refuse_archive():
        result = subprocess.run([binary, "--experimental-mock", root, "--archive", dest],
                                input=auth.encode(), capture_output=True, timeout=3)
        assert result.returncode != 0 and not result.stdout and b"unverified archive" in result.stderr

    with patch("migrate.verify", side_effect=InterruptedError):
        try:
            migrate(src, dest, key)
        except InterruptedError:
            pass
    assert not target.exists() and digest(dest / "backup.sqlite") == key
    refuse_archive()
    migrate(src, dest, key)
    report = subprocess.check_output([binary, "--verify-archive", dest], timeout=3)
    assert json.loads(report) == {"digest":key, "sessions":1, "messages":36}
    before = digest(target)
    migrate(src, dest, key)
    assert digest(target) == before and digest(src) == key
    try:
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            listener.listen()
            listener.settimeout(0.25)
            config = [str(listener.getsockname()[1]), "unit/model", "--archive", dest]
            start(*config)
            assert api("/api/archive/session/s/message")["data"][2]["data"]["text"] == "/counter"
            api("/api/session", {"id":"ses_untyped", "source":"s"})
            assert api("/api/session/ses_untyped/context")["data"] is None
            assert api(session + "permission")["data"] == []
            assert api(session + "message")["data"] == []
            try:
                listener.accept()[0].close()
                raise AssertionError("archive invoked provider")
            except TimeoutError:
                pass
            api(session + "prompt", {"id": "pending", "text": "/counter"})
            assert api(session + "permission")["data"][0]["id"] == "ask_pending"
            process.kill()
            process.wait()
            start()
            assert api(session + "permission")["data"][0]["id"] == "ask_pending"
            api(session + "permission/ask_pending/reply", {"decision": "reject"})
            assert api(session + "message")["data"][0]["state"] == "denied"
            api("/shutdown", {})
            process.wait(timeout=3)
        root = str(Path(root) / "fresh")
        Path(root).mkdir()
        # Simulate an interrupted v2 schema upgrade with one unanswered legacy turn.
        old = Path(root) / "mock-v1.sqlite"
        with closing(sqlite3.connect(old)) as db:
            db.executescript("""
                CREATE TABLE turns(seq INTEGER PRIMARY KEY,id TEXT UNIQUE,prompt TEXT,state TEXT,response TEXT);
                INSERT INTO turns(id,prompt,state,response) VALUES('legacy','/counter','waiting','');
                BEGIN;
                ALTER TABLE turns ADD COLUMN chat TEXT;
            """)
        child = "/api/session/ses_child/"
        for iteration in range(2):
            start("--archive", dest)
            api("/api/archive/session", status=401, token="")
            archive = api("/api/archive/session")
            assert archive["readOnly"] and archive["data"][0]["metadata"]["title"] == "Olá"
            page = api("/api/archive/session/s/message")
            assert page["nextOffset"] == 32 and [r["seq"] for r in page["data"]] == list(range(1, 33))
            rest = api("/api/archive/session/s/message?offset=32")
            assert rest["nextOffset"] is None and [r["seq"] for r in rest["data"]] == [33, 34, 35, 36]
            assert [r["ordinal"] for r in api("/api/archive/message/b/part")["data"]] == [0, 1]
            api("/api/archive/session/s/prompt", {"text": "/counter"}, 405)
            assert api(session + "permission")["data"][0]["id"] == "ask_legacy"
            created = api("/api/session", {"id":"ses_child","source":"s"})["data"]
            assert created["digest"] == key and created["source"] == "s"
            api("/api/session", {"id":"ses_child"}, 409)
            api("/api/session", {"id":"ses_bad","source":"absent"}, 400)
            api(child + "permission/ask_legacy/reply", {"decision":"once"},409)
            if iteration == 0:
                assert api(child+"message")["data"] == []
                api(child+"prompt", {"id":"branch","text":"/counter"})
            else:
                pending = api(child+"message")["pending"]
                assert pending == api(child+"permission")["data"]
                assert pending[0]["id"] == "ask_branch" and pending[0]["requestID"] == "branch"
                api(child+"permission/ask_branch/reply", {"decision":"once"})
                api(child+"permission/ask_branch/reply", {"decision":"once"})
                assert api(child+"message")["data"][0]["text"] == "Counter: 1"
                events=api("/api/event", chat="ses_child", count=5)
                assert all(e["sessionID"]=="ses_child" for e in events)
                assert sum(e["type"]=="tool.completed" for e in events)==1
            process.kill()
            process.wait()
        start()
        api("/api/archive/session", status=404)
        assert api(session + "message")["data"][0]["state"] == "waiting"
        assert api("/api/session")["data"][0]["source"] == "s"
        assert len(api(child+"message")["data"]) == 1
        api("/shutdown", {})
        process.wait(timeout=3)
    finally:
        process.kill()
        process.wait()
    assert digest(target) == before and digest(src) == digest(dest / "backup.sqlite") == key
    original = target.read_bytes()
    for sql in ["UPDATE messages SET data='{}' WHERE seq=3", "PRAGMA user_version=2",
                "DELETE FROM parts WHERE ordinal=0"]:
        with closing(sqlite3.connect(target)) as db, db:
            db.execute(sql)
        refuse_archive()
        target.write_bytes(original)
    target.write_bytes(b"broken")
    refuse_archive()
    print("read-only migrated archive, pagination, restart, rejection and fallback OK")
    try:
        migrate(src, dest, key)
        raise AssertionError("corrupt archive accepted")
    except sqlite3.DatabaseError:
        pass
    for sql in ["INSERT INTO session_message SELECT * FROM session_message",
                "UPDATE session_part SET data='{'", "UPDATE session_part SET session_id='x'"]:
        bad = Path(root) / "bad"
        bad.write_bytes(src.read_bytes())
        with closing(sqlite3.connect(bad)) as db, db:
            db.execute(sql)
        try:
            preview(bad)
            raise AssertionError("invalid source accepted")
        except ValueError:
            pass
    print("migration OK")

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import time

calls = []
requests_seen = []
disconnected = threading.Event()
gates = {name: threading.Event() for name in ("live", "abort", "kill")}


usage = {"prompt_tokens": 4, "completion_tokens": 2, "total_tokens": 6}
usage_cases = {
    "valid": ("completed", usage),
    "inline": ("completed", usage),
    "overflow": ("interrupted", None),
    "fraction": ("interrupted", None),
    "length": ("interrupted", None),
    "zero": ("completed", dict.fromkeys(usage, 0)),
    "absent": ("completed", None),
    "duplicate": ("interrupted", None),
    "invalid": ("interrupted", None),
    "partial": ("interrupted", None),
    "negative": ("interrupted", None),
    "early": ("interrupted", None),
    "late": ("interrupted", None),
    "error": ("interrupted", None),
    "nostop": ("interrupted", None),
    "nodone": ("interrupted", None),
}


class Provider(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        assert self.path == "/v1/chat/completions" and not self.headers.get("Authorization")
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert body["stream"] and body["model"] == "unit/model"
        requests_seen.append(body["messages"])
        text = body["messages"][-1]["content"]
        calls.append(text)
        if text == "quota":
            self.send_response(429)
            self.send_header("Retry-After", "120")
            self.end_headers()
            return
        if text == "forbidden":
            self.send_error(403)
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()

        def chunk(data):
            wire = ("data: " + data + "\r\n\r\n").encode()
            for part in (wire[:3], wire[3:]):
                self.wfile.write(b"%x\r\n" % len(part) + part + b"\r\n")

        def frame(delta, finish=None):
            chunk(json.dumps({"choices": [{"delta": delta, "finish_reason": finish}]}, ensure_ascii=False))

        try:
            if text == "tool":
                frame({"tool_calls": [{"name": "fixture.increment"}]})
                return
            frame({"content": "Olá"})
            if text.startswith("usage-"):
                case = text[6:]
                stats = {
                    "invalid": dict(usage, total_tokens=7),
                    "overflow": dict(usage, prompt_tokens=2**63-1),
                    "fraction": dict(usage, completion_tokens=2.5),
                    "partial": {"prompt_tokens": 4},
                    "negative": dict(usage, completion_tokens=-1, total_tokens=3),
                    "zero": dict.fromkeys(usage, 0),
                }.get(case, usage)
                trailer = {"choices": [], "usage": stats}
                if case == "error":
                    trailer["error"] = {"message": "fixture"}
                if case == "early":
                    chunk(json.dumps(trailer))
                if case == "inline":
                    chunk(json.dumps({"choices":[{"delta":{}, "finish_reason":"stop"}], "usage":stats}))
                elif case != "nostop":
                    frame({}, "length" if case == "length" else "stop")
                if case not in ("absent", "nostop", "early", "inline", "length"):
                    chunk(json.dumps(trailer))
                if case == "duplicate":
                    chunk(json.dumps(trailer))
                if case == "late":
                    frame({"content":"unexpected"})
                if case != "nodone":
                    chunk("[DONE]")
                self.wfile.write(b"0\r\n\r\n")
                return
            if text == "drop":
                return
            if text == "abort":
                self.connection.settimeout(2)
                assert self.connection.recv(1) == b""
                disconnected.set()
                return
            if text in gates:
                assert gates[text].wait(5)
            frame({"content": " mundo"}, "stop")
            chunk("[DONE]")
            self.wfile.write(b"0\r\n\r\n")
        except (BrokenPipeError, ConnectionResetError):
            pass


def wait_row(state, expected):
    for _ in range(100):
        row = api(session + "message")["data"][-1]
        if (row["state"], row["text"]) == (state, expected):
            return
        time.sleep(0.02)
    raise AssertionError(row)


with tempfile.TemporaryDirectory() as root, ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    config = [str(server.server_port), "unit/model"]
    a, b = "/api/session/ses_a/", "/api/session/ses_b/"

    def say(path, key, text, preview=None):
        payload = {"id": key, "text": text}
        if preview:
            payload.update(context=preview, confirmed=True)
        api(path+"prompt", payload)
        for _ in range(150):
            row = api(path+"message")["data"][-1]
            if row["state"] != "streaming":
                assert row["state"] == ("interrupted" if text == "drop" else "completed"), row
                return payload
            time.sleep(.02)
        raise AssertionError("provider did not settle")

    try:
        start(*config)
        for key in ("ses_a", "ses_b"):
            api("/api/session", {"id":key})
        say(a, "a1", "alpha")
        say(b, "b1", "private-b")
        first = api(a+"context")["data"]
        assert first and first["entries"][0]["content"] == "alpha", first
        assert api(a+"message")["canPreview"]
        api(b+"prompt", {"id":"cross", "text":"leak", "context":first, "confirmed":True}, 409)
        api(a+"prompt", {"id":"tool11", "text":"/counter"})
        reply = a+"permission/ask_tool11/reply"
        api(reply, {"decision":"once"})
        say(a, "lost", "drop")
        assert api(a+"context")["data"] == first
        second = say(a, "a2", "beta", first)
        assert requests_seen[-1] == [{"role":"user","content":"alpha"},
                                     {"role":"assistant","content":"Olá mundo"},
                                     {"role":"user","content":"beta"}]
        api(a+"prompt", dict(second, id="stale"), 409)
        say(a, "a3", "gamma")
        assert requests_seen[-1] == [{"role":"user","content":"gamma"}]
        say(a, "a4", "delta")
        pairs_preview = api(a+"context")["data"]
        assert [e["content"] for e in pairs_preview["entries"]] == ["beta","Olá mundo","gamma","Olá mundo","delta","Olá mundo"]
        assert [e["content"] for e in api(b+"context")["data"]["entries"]] == ["private-b","Olá mundo"]
        before = api(a+"message")
        api("/shutdown", {})
        process.wait(timeout=3)
        start(*config)
        api(a+"prompt", second)
        api(a+"prompt", {"id":"tool11","text":"/counter"})
        api(reply, {"decision":"once"})
        assert api(a+"message") == before and api(a+"context")["data"] == pairs_preview
        assert not api(a+"permission")["data"]
        assert calls == ["alpha","private-b","drop","beta","gamma","delta"]
        say(a, "a5", "á"*2043, pairs_preview)
        capped = api(a+"context")["data"]
        assert capped["bytes"] == 4096 and len(capped["entries"]) == 2
        api("/shutdown", {})
        process.wait(timeout=3)
        start(str(server.server_port), "unit/other")
        assert api(a+"context")["data"] is None
        api(a+"prompt", second, 409)
        assert len(calls) == 7
        with closing(sqlite3.connect(Path(root)/"mock-v1.sqlite")) as db:
            assert db.execute("SELECT id FROM receipts").fetchall() == [("tool11",)]
            assert db.execute("SELECT count(*) FROM context_receipts").fetchone() == (2,)
        print("two chats, approved bounded pairs, restart and single tool receipt OK")
    finally:
        process.kill()
        process.wait()
        server.shutdown()
        calls.clear()
        requests_seen.clear()


with tempfile.TemporaryDirectory() as root, ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    config = [str(server.server_port), "unit/model"]
    try:
        start(*config)
        for case, (state, expected) in usage_cases.items():
            payload = {"id":case, "text":"usage-" + case}
            api(session + "prompt", payload)
            wait_row(state, "Olá")
            snapshot = api(session + "message")
            row = snapshot["data"][-1]
            assert row["usage"] == expected, row
            if case in ("length", "nostop"):
                assert row["error"] == "incomplete"
            if case == "nodone":
                assert row["error"] == "interrupted"
            assert (row["error"] is None) == (state == "completed"), row
            api(session + "prompt", payload)
            assert api(session + "message") == snapshot
            if case == "valid":
                assert snapshot["cursor"] == 3
                assert api("/api/event", count=3)[-1]["type"] == "message.completed"
        api("/shutdown", {})
        process.wait(timeout=3)
        start(*config)
        api(session + "prompt", {"id":"valid", "text":"usage-valid"})
        assert api(session + "message") == snapshot
        assert calls == ["usage-" + key for key in usage_cases]
        print("usage trailer, nullable totals, invalid termination and durable replay OK")
    finally:
        process.kill()
        process.wait()
        server.shutdown()
        calls.clear()
        requests_seen.clear()


with tempfile.TemporaryDirectory() as root, ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    config = [str(server.server_port), "unit/model"]
    try:
        start(*config)
        assert api("/api/info")["model"] == {"providerID": "loopback", "id": "unit/model"}
        api(session + "model", {"model": api("/api/info")["model"]})
        api(session + "prompt", {"id": "live", "text": "live"})
        assert api("/api/event", count=2)[-1]["data"] == "Olá"
        api(session + "prompt", {"id": "live", "text": "live"})
        gates["live"].set()
        wait_row("completed", "Olá mundo")
        assert api("/api/event", cursor=2, count=2)[-1]["type"] == "message.completed"
        for key in ("drop", "tool", "forbidden"):
            api(session + "prompt", {"id": key, "text": key})
            wait_row("interrupted", "Olá" if key == "drop" else "")
        assert api(session + "message")["data"][-1]["error"] == "client_forbidden"
        api(session + "prompt", {"id": "forbidden", "text": "forbidden"})
        api(session + "prompt", {"id": "abort", "text": "abort"})
        wait_row("streaming", "Olá")
        api(session + "prompt", {"id":"competing", "text":"/counter"}, 409)
        api(session + "abort", {"requestID": "abort"})
        assert disconnected.wait(3)
        wait_row("cancelled", "Olá")
        api(session + "prompt", {"id": "kill", "text": "kill"})
        wait_row("streaming", "Olá")
        process.kill()
        process.wait()
        gates["kill"].set()
        start()
        wait_row("interrupted", "Olá")
        api(session + "prompt", {"id": "kill", "text": "kill"})
        wait_row("interrupted", "Olá")
        api("/shutdown", {})
        process.wait(timeout=3)
        start(*config)
        api(session + "prompt", {"id": "kill", "text": "kill"})
        wait_row("interrupted", "Olá")
        api(session + "prompt", {"id":"quota", "text":"quota"})
        wait_row("interrupted", "")
        limited = api(session + "message")["data"][-1]
        assert limited["usage"] is None
        assert limited["error"] == "rate_limited" and limited["retryAt"] >= time.time() + 118
        api("/shutdown", {})
        process.wait(timeout=3)
        start(*config)
        api(session + "prompt", {"id":"quota", "text":"quota"})
        blocked = api(session + "prompt", {"id":"next", "text":"next"}, 429)
        assert blocked["error"]["retryAt"] == limited["retryAt"]
        assert calls == ["live", "drop", "tool", "forbidden", "abort", "kill", "quota"]
        api("/shutdown", {})
        process.wait(timeout=3)
        print("local provider streaming, abort, 429, restart and no replay OK")
    finally:
        for gate in gates.values():
            gate.set()
        process.kill()
        process.wait()
        server.shutdown()


with tempfile.TemporaryDirectory() as root:
    process = subprocess.Popen([binary, "--supervised", "--experimental-mock", root], stdin=-1, stdout=-1)
    try:
        process.stdin.write((auth + "\n").encode())
        process.stdin.flush()
        url = json.loads(process.stdout.readline())["url"]
        api(session + "prompt", {"id": "lost", "text": "/counter"})
        process.stdin.close()
        assert process.wait(timeout=3) == 0
        start()
        assert api(session + "permission")["data"][0]["id"] == "ask_lost"
        api("/shutdown", {})
        process.wait(timeout=3)
        print("owner loss releases lock and leaves approval pending OK")
    finally:
        process.kill()
        process.wait()

with tempfile.TemporaryDirectory() as root, ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    calls.clear()
    requests_seen.clear()
    source = Path(root) / "closed.sqlite"
    dest = Path(root) / "verified"
    with closing(sqlite3.connect(source)) as db, db:
        db.executescript("""
            CREATE TABLE session_v2(id TEXT PRIMARY KEY,metadata TEXT);
            CREATE TABLE session_message(id TEXT,session_id TEXT,seq INTEGER,type TEXT,data TEXT);
            CREATE TABLE session_part(message_id TEXT,session_id TEXT,ordinal INTEGER,type TEXT,data TEXT);
            INSERT INTO session_v2 VALUES('origin','{}'),('other','{}');
            INSERT INTO session_message VALUES('secret','other',1,'user','{"text":"other chat"}');
            INSERT INTO session_message VALUES('reply','origin',12,'assistant','{}');
            INSERT INTO session_message VALUES('hidden','origin',13,'system','{"text":"internal"}');
            INSERT INTO session_message VALUES('command','origin',14,'tool','{"text":"/counter"}');
            INSERT INTO session_part VALUES('reply','origin',0,'text','{"text":"olá"}');
            INSERT INTO session_part VALUES('reply','origin',1,'tool','{"text":"/counter"}');
        """)
        db.executemany("INSERT INTO session_message VALUES(?, 'origin', ?, 'user', ?)",
                       [(f"u{i}", i, json.dumps({"text":str(i)})) for i in range(1,11)] +
                       [("huge", 11, json.dumps({"text":"á"*2049}))])
    key = digest(source)
    migrate(source, dest, key)
    archived = digest(dest / "archive-v1.sqlite")
    try:
        start(str(server.server_port), "unit/model", "--archive", dest)
        api("/api/session", {"id":"ses_copy", "source":"origin"})
        chat = "/api/session/ses_copy/"
        assert api(session + "context")["data"] is None
        reviewed = api(chat + "context")["data"]
        assert [r["id"] for r in reviewed["entries"]] == ["u6", "u7", "u8", "u9", "u10", "reply"]
        assert reviewed["bytes"] == 10 and reviewed["digest"] == key
        request = {"id":"approved", "text":"continue", "context":reviewed}
        api(chat + "prompt", request, 400)
        request["confirmed"] = True
        for patch_value in ({"chat":"ses_other"}, {"model":"changed"}, {"port":1}, {"entries":[]}):
            api(chat + "prompt", dict(request, context=dict(reviewed, **patch_value)), 409)
        api(chat + "prompt", dict(request, text="/counter"), 400)
        assert not calls and not api(chat+"message")["data"] and not api(chat+"permission")["data"]
        for payload in (request, {"id":"plain","text":"no history"}):
            api(chat+"prompt", payload)
            for _ in range(100):
                if api(chat+"message")["data"][-1]["state"] == "completed":
                    break
                time.sleep(0.02)
            else:
                raise AssertionError("provider did not complete")
        api(chat+"prompt", request)
        api(chat+"prompt", {"id":"approved", "text":"continue"}, 409)
        api(chat+"prompt", dict(request, confirmed=False), 409)
        api(chat+"prompt", dict(request, context=dict(reviewed, digest="wrong")), 409)
        api(chat+"prompt", dict(request, id="plain", text="no history"), 409)
        api("/shutdown", {})
        process.wait(timeout=3)
        start(str(server.server_port), "unit/model", "--archive", dest)
        api(chat+"prompt", request)
        api(chat+"prompt", dict(request, context=dict(reviewed, entries=[])), 409)
        assert len(api(chat+"message")["data"]) == 2
        expected = [{"role":r["role"],"content":r["content"]} for r in reviewed["entries"]]
        assert requests_seen == [expected + [{"role":"user","content":"continue"}],
                                 [{"role":"user","content":"no history"}]]
        api("/shutdown", {})
        process.wait(timeout=3)
        start(str(server.server_port), "unit/other", "--archive", dest)
        changed = api(chat+"context")["data"]
        assert changed["model"] == "unit/other"
        api(chat+"prompt", request, 409)
        api(chat+"prompt", dict(request, context=changed), 409)
        assert len(requests_seen) == 2
        api("/shutdown", {})
        process.wait(timeout=3)
        start()
        assert api(chat+"context")["data"] is None
        api(chat+"prompt", dict(request,id="disabled"),409)
        api(chat+"prompt", request, 409)
        api(chat+"prompt", {"id":"plain", "text":"no history"})
        assert len(api(chat+"message")["data"]) == 2
        assert digest(source) == key and digest(dest / "archive-v1.sqlite") == archived
        print("bounded confirmed context, session isolation and no carryover OK")
    finally:
        process.kill()
        process.wait()
        server.shutdown()

# Optional integration with the pinned host Bun build. Only read the database
# created under this run's temporary directory, never a supplied profile.
import os
import sys

if native := os.getenv("OPENCODE_TEST_BUN_NATIVE"):
    with tempfile.TemporaryDirectory() as root, ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
        here = Path(__file__).resolve().parent
        subprocess.run([sys.executable, here.parent / "tests/host-tools.py",
                        "--native-dir", Path(native).resolve(), "checks"],
                       cwd=root, check=True, timeout=180, stdout=subprocess.DEVNULL)
        source, = Path(root).glob("work/chat-fixture-*/data/opencode/opencode-stable.db")
        key, counts = preview(source)
        assert counts["sessions"] == 1 and counts["messages"] > 1 and counts["parts"] > 0
        dest = Path(root) / "archive"
        migrate(source, dest, key)
        archive_hash = digest(dest / "archive-v1.sqlite")
        requests_seen.clear()
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            start(str(server.server_port), "unit/model", "--archive", dest)
            origin, = api("/api/archive/session")["data"]
            api("/api/session", {"id":"ses_from_bun","source":origin["id"]})
            chat = "/api/session/ses_from_bun/"
            context = api(chat+"context")["data"]
            assert context["digest"] == key
            assert [item["role"] for item in context["entries"]] == ["user", "assistant"]
            assert "FIXTURE_REPLY_OK" in context["entries"][-1]["content"]
            assert not requests_seen and not api(chat+"permission")["data"]
            request = {"id":"next", "text":"resume", "context":context, "confirmed":True}
            api(chat+"prompt", request)
            for _ in range(100):
                if api(chat+"message")["data"][-1]["state"] == "completed":
                    break
                time.sleep(0.02)
            else:
                raise AssertionError("Bun fixture continuation failed")
            api(chat+"prompt", request)
            assert len(requests_seen) == 1 and len(requests_seen[0]) == 3
            assert not api(chat+"permission")["data"]
            assert digest(source) == key and digest(dest / "archive-v1.sqlite") == archive_hash
            print("Bun checks SQLite -> migration -> Rust confirmed continuation OK", counts)
        finally:
            process.kill()
            process.wait()
            server.shutdown()
