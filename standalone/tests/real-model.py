"""Opt-in Read/Write acceptance check using a real, loopback OpenAI-compatible model."""

import argparse
import base64
import json
import secrets
import selectors
import subprocess
import tempfile
import time
import urllib.request
from pathlib import Path
from urllib.parse import urlsplit


SOURCE = "Project: Jacaranda\nRelease code: d7ac42\n"
PROMPT = (
    "Find the release code in source.txt. Create result.txt in this project containing only that code. "
    "Check the file you created and then tell me what you did. Do not alter the source."
)


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--native-dir", type=Path, required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:48123/v1")
    args = parser.parse_args()
    address = urlsplit(args.base_url)
    if address.scheme != "http" or address.hostname not in {"127.0.0.1", "::1"} or address.path.rstrip("/") != "/v1":
        parser.error("--base-url must be a local loopback HTTP endpoint ending in /v1")
    if address.username or address.password or address.query or address.fragment:
        parser.error("Use an isolated endpoint without credentials, query or fragment")
    return args


def api(endpoint, password):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    credentials = base64.b64encode(f"opencode:{password}".encode()).decode()
    headers = {"Content-Type": "application/json", "Authorization": f"Basic {credentials}"}

    def call(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        req = urllib.request.Request(endpoint + path, headers=headers, data=body)
        with opener.open(req, timeout=90) as response:
            data = response.read()
            return json.loads(data)["data"] if data else None

    return call


def execute(args):
    work = Path("work").resolve()
    work.mkdir(exist_ok=True)
    root = Path(tempfile.mkdtemp(prefix="real-model-", dir=work))
    project = root / "project"
    project.mkdir()
    (project / "source.txt").write_text(SOURCE, encoding="utf-8")
    subprocess.run(["git", "init", "-q", str(project)], check=True)
    password = secrets.token_urlsafe(24)
    model_ref = {"providerID": "fixture", "id": args.model}
    config = {
        "model": f"fixture/{args.model}",
        "providers": {"fixture": {
            "name": "Loopback fixture",
            "package": "@opencode/ai/providers/openai-compatible",
            "settings": {"baseURL": args.base_url.rstrip("/"), "apiKey": "fixture"},
            "models": {args.model: {"name": args.model, "limit": {"context": 16384, "output": 1024}}},
        }},
        "agents": {"build": {"mode": "primary", "permissions": [
            {"action": "*", "resource": "*", "effect": "deny"},
            {"action": "read", "resource": "source.txt", "effect": "allow"},
            {"action": "read", "resource": "result.txt", "effect": "allow"},
            {"action": "edit", "resource": "result.txt", "effect": "allow"},
        ]}},
    }
    config_file = root / "opencode.json"
    config_file.write_text(json.dumps(config), encoding="utf-8")
    native = args.native_dir.resolve()
    env = {
        "PATH": "/usr/bin:/bin", "HOME": str(root), "SHELL": "/bin/sh", "TMPDIR": str(root),
        "OPENCODE_CONFIG": str(config_file), "OPENCODE_PASSWORD": password,
        "OPENCODE_DISABLE_FFF": "1", "OPENCODE_DISABLE_FILEWATCHER": "1", "OPENCODE_DISABLE_MODELS_FETCH": "1",
        "OPENCODE_ANDROID_PTY": str(native / "libocpty.so"),
    }
    for name in ("config", "data", "cache", "state"):
        env[f"XDG_{name.upper()}_HOME"] = str(root / name)

    started = time.monotonic()
    with (root / "engine-stderr.log").open("wb") as errors:
        engine = subprocess.Popen(
            [native / "libopencode.so", "serve", "--stdio"], cwd=project, env=env,
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=errors,
        )
        try:
            with selectors.DefaultSelector() as selector:
                selector.register(engine.stdout, selectors.EVENT_READ)
                if not selector.select(90):
                    raise TimeoutError(f"Engine readiness timeout. Fixture directory: {root}")
                call = api(json.loads(engine.stdout.readline())["url"], password)
            summary = run_session(call, project, model_ref)
        finally:
            engine.stdin.close()
            try:
                engine.wait(timeout=15)
            except subprocess.TimeoutExpired:
                engine.kill()
                engine.wait()

    summary.update(model=args.model, fixture_directory=str(root), elapsed_seconds=round(time.monotonic() - started, 2))
    print(json.dumps(summary, ensure_ascii=False))
    return summary["passed"]


def run_session(call, project, model_ref):
    session = call("/api/session", {})["id"]
    path = f"/api/session/{session}"
    call(f"{path}/model", {"model": model_ref})
    call(f"{path}/prompt", {"text": PROMPT})
    deadline = time.monotonic() + 360
    assistant, errors = [], []
    latest, finished = {}, False
    while time.monotonic() < deadline:
        time.sleep(2)
        assistant = [message for message in call(f"{path}/message") if message.get("type") == "assistant"]
        errors = [message["error"] for message in assistant if message.get("error")]
        latest = assistant[0] if assistant else {}
        finish = latest.get("finish")
        finished = bool(latest.get("time", {}).get("completed") and finish and finish != "tool-calls")
        if finished or errors:
            break

    calls = []
    for message in reversed(assistant):
        for part in message.get("content", []):
            if part.get("type") != "tool":
                continue
            state = part.get("state", {})
            path_argument = (state.get("input") or part.get("input") or {}).get("path")
            calls.append((part.get("name"), state.get("status"), path_argument))
    observed = iter((name, (project / path_argument).resolve()) for name, status, path_argument in calls
                    if status == "completed" and isinstance(path_argument, str))
    expected = [("read", project / "source.txt"), ("write", project / "result.txt"), ("read", project / "result.txt")]
    tool_sequence = all(operation in observed for operation in expected)
    streamed = any(message.get("time", {}).get("firstToken") and message.get("time", {}).get("streamed") for message in assistant)
    final_reply = bool(finished and any(part.get("type") == "text" and part.get("text") for part in latest.get("content", [])))
    result = project / "result.txt"
    matched = result.is_file() and result.read_text(encoding="utf-8").strip() == "d7ac42"
    preserved = (project / "source.txt").read_text(encoding="utf-8") == SOURCE
    return {"calls": calls, "content_matches": matched, "source_preserved": preserved,
            "tool_sequence_verified": tool_sequence, "streamed": streamed, "errors": errors,
            "passed": tool_sequence and matched and preserved and streamed and final_reply and not errors}


if __name__ == "__main__":
    raise SystemExit(0 if execute(arguments()) else 1)
