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


def click(nodes, *, text=None, hint=None, resource_id=None, description=None):
    match = next(
        node for node in nodes
        if (text is not None and node.get("text") == text)
        or (resource_id is not None and node.get("resource-id") == resource_id)
        or (description is not None and node.get("content-desc") == description)
        or (hint is not None and node.get("class") == "android.widget.EditText"
            and node.get("text") == hint)
    )
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", match.attrib["bounds"]))
    assert x2 > x1 and y2 > y1, match.attrib
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.3)


def wait_for_node(matches, name):
    for attempt in range(8):
        nodes = snapshot(f"{name}-{attempt}")
        if any(matches(node) for node in nodes):
            return nodes
        time.sleep(1)
    raise AssertionError(f"UI element missing: {name}")


def wait_for_text(text, name):
    return wait_for_node(lambda node: node.get("text") == text, name)


def scroll_to(matches, name):
    for attempt in range(6):
        nodes = snapshot(f"{name}-{attempt}")
        if any(matches(node) for node in nodes):
            return nodes
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", nodes[0].attrib["bounds"]))
        x = str((x1 + x2) // 2)
        lower = str(y1 + ((y2 - y1) * 7 // 8))
        upper = str(y1 + ((y2 - y1) * 3 // 8))
        adb("shell", "input", "swipe", x, lower, x, upper, "450")
    raise AssertionError(f"Scroll target missing: {name}")


def type_text(text):
    adb("shell", "input", "text", text)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.3)


home = snapshot("chat")
click(home, text="Esforço · Padrão (motor)")
click(wait_for_text("Reduzido · motor", "effort-selector"), text="Reduzido · motor")
home = wait_for_text("Esforço · Reduzido (motor)", "effort-applied")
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
type_text("'fn%shello()%s{}'")
click(snapshot("edited-file"), text="Salvar arquivo")
assert any(node.get("text") == "Arquivo salvo e conferido." for node in snapshot("saved"))
click(snapshot("saved-nav"), text="Arquivos")
click(snapshot("file-list"), text="hello.rs")
reopened = snapshot("reopened")
assert any(node.get("text") == "fn hello() {}" for node in reopened)
click(reopened, text="Símbolos do arquivo")
click(wait_for_text("L1–1 · Função · hello", "syntax-symbols"), text="Voltar ao editor")
click(snapshot("editor-after-outline"), text="Projetos")
click(snapshot("exportable-project"), text="Exportar projeto TAR")
save_button = "android:id/button1"
picker = wait_for_node(
    lambda node: node.get("package", "").endswith(".documentsui")
    and node.get("resource-id") == save_button,
    "export-picker",
)
click(picker, resource_id=save_button)
exported = wait_for_text("Projeto exportado. 1 arquivo(s), 1 KiB.", "archive-exported")
click(exported, text="Importar projeto TAR")
picker = wait_for_node(lambda node: node.get("package", "").endswith(".documentsui"), "import-picker")
if not any(node.get("text") == "OpenCode-Project.tar" for node in picker):
    click(picker, description="Show roots")
    click(wait_for_text("Downloads", "pick-downloads"), text="Downloads")
click(wait_for_text("OpenCode-Project.tar", "pick-project-tar"), text="OpenCode-Project.tar")
imported = wait_for_text("Projeto importado. 1 arquivo(s).", "archive-imported")
click(imported, text="Arquivos")
click(snapshot("imported-files"), text="hello.rs")
assert any(node.get("text") == "fn hello() {}" for node in snapshot("imported-source"))
click(snapshot("imported-source-nav"), text="Projetos")
click(snapshot("return-to-original-project"), text="ProjetoRust / Nova conversa")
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
assert any("Token GitHub opcional" in node.get("text", "") for node in settings)
assert any(node.get("text") == "Servidor MCP HTTPS opcional" for node in settings)
wait_for_node(lambda node: re.fullmatch(r"[1-9]\d* modelos retornados pelo provedor\.", node.get("text", "")), "live-provider-catalog")
search = scroll_to(lambda node: node.get("class") == "android.widget.EditText"
                   and node.get("text") == "Buscar modelos", "find-catalog-search")
click(search, hint="Buscar modelos")
type_text("z-ai/glm-5.3:free")
click(scroll_to(lambda node: node.get("text") == "Filtrar catálogo", "find-catalog-filter"), text="Filtrar catálogo")
scroll_to(lambda node: "z-ai/glm-5.3:free" in node.get("text", "")
          and "Texto sem custo no catálogo" in node.get("text", ""), "found-glm-free")
click(snapshot("return-to-settings"), text="Ajustes")
settings = snapshot("settings-from-top")
click(settings, text="https://openrouter.ai/api/v1")
adb("shell", "input", "keycombination", "113", "29")
type_text("https://127.0.0.1:1/v1")
click(snapshot("local-endpoint"), hint="Identificador do modelo")
type_text("fixture-offline")
click(snapshot("offline-provider"), text="Salvar")
click(snapshot("saved-provider"), text="Chat")
click(snapshot("chat-for-checks"), text="Verificações")
click(wait_for_text("Nenhuma verificação registrada.", "verification"), text="Chat")
click(snapshot("chat-for-recovery"), hint="Mensagem para o agente")
type_text("Tarefa-sem-rede")
click(snapshot("offline-prompt"), text="Enviar")
wait_for_text("Retomar", "pending-before-restart")
adb("shell", "am", "force-stop", "ai.opencode.local.rust")
adb("shell", "am", "start", "-W", "-n", "ai.opencode.local.rust/ai.opencode.rust.MainActivity")
restarted = wait_for_text("Retomar", "pending-after-restart")
assert any(node.get("text") == "Esforço · Reduzido (motor)" for node in restarted)
click(restarted, text="Retomar")
wait_for_text("Falha de transporte ou tempo limite no provedor.", "resume-offline")
click(wait_for_text("Encerrar pendência", "pending-after-resume"), text="Encerrar pendência")
click(snapshot("dismiss-confirmation"), text="Confirmar encerramento")
cleared = wait_for_text("Pendência encerrada.", "pending-dismissed")
assert not any(node.get("text") == "Retomar" for node in cleared)
print("Validated project editing, checkpoint restore, verification screen and turn recovery after process restart.")
