"""Drive production Android widgets in the emulator without model credentials."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

evidence = Path("rust-android/device-evidence")


def adb(*args):
    return subprocess.check_output(["adb", *args])


def snapshot(name):
    adb("shell", "uiautomator", "dump", "/sdcard/oc-ui.xml")
    data = adb("exec-out", "cat", "/sdcard/oc-ui.xml")
    (evidence / f"{name}.xml").write_bytes(data)
    return list(ET.fromstring(data).iter("node"))


def click(nodes, *, text=None, hint=None):
    match = next(
        node for node in nodes
        if (text is not None and node.get("text") == text)
        or (hint is not None and node.get("class") == "android.widget.EditText"
            and node.get("text") == hint)
    )
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", match.attrib["bounds"]))
    assert x2 > x1 and y2 > y1, match.attrib
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.3)


def type_text(text):
    adb("shell", "input", "text", text)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.3)


home = snapshot("chat")
click(home, text="Projetos")
projects = snapshot("projects")
click(projects, hint="Nome do projeto ou da conversa")
type_text("ProjetoRust")
click(snapshot("project-name"), text="Novo projeto")
assert any("ProjetoRust" in node.get("text", "") for node in snapshot("new-project"))
click(snapshot("new-project-nav"), text="Arquivos")
files = snapshot("files")
click(files, hint="Caminho relativo ou texto da busca")
type_text("hello.rs")
click(snapshot("file-name"), text="Novo arquivo")
editor = snapshot("editor")
click(editor, hint="Conteúdo UTF-8")
type_text("hello-rust")
click(snapshot("edited-file"), text="Salvar arquivo")
assert any(node.get("text") == "Arquivo salvo e conferido." for node in snapshot("saved"))
click(snapshot("saved-nav"), text="Arquivos")
click(snapshot("file-list"), text="hello.rs")
assert any(node.get("text") == "hello-rust" for node in snapshot("reopened"))
click(snapshot("reopened-nav"), text="Arquivos")
click(snapshot("file-checkpoints"), text="Checkpoints")
checkpoints = snapshot("checkpoints")
checkpoint = next(node.get("text") for node in checkpoints if node.get("text", "").startswith("Concluído · "))
click(checkpoints, text=checkpoint)
click(snapshot("checkpoint-confirm"), text="Confirmar restauração")
assert any("1 arquivo(s) restaurado(s)." == node.get("text") for node in snapshot("restored"))
click(snapshot("restored-nav"), text="Ajustes")
settings = snapshot("settings")
assert any(node.get("text") == "https://openrouter.ai/api/v1" for node in settings)
click(settings, text="Chat")
print("Validated project creation, native editor save/reopen, checkpoint restore and provider navigation.")
