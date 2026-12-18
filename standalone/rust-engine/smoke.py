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
                assert api(child+"permission")["data"][0]["id"] == "ask_branch"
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
disconnected = threading.Event()
gates = {name: threading.Event() for name in ("live", "abort", "kill")}


class Provider(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        assert self.path == "/v1/chat/completions" and not self.headers.get("Authorization")
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert body["stream"] and body["model"] == "unit/model"
        text = body["messages"][0]["content"]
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
