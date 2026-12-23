"""Execute the exact body of the native layout panel in desktop Chromium on a local fixture."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import shutil

workbench = Path("app/src/main/kotlin/ai/opencode/app/local/BrowserWorkbench.kt").read_text()
snippet = workbench.split('"issues" -> """', 1)[1].split('"""', 1)[0]
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which("chromium"), headless=True)
    try:
        page = browser.new_page(viewport={"width": 360, "height": 800})
        page.set_content("""<style>button {height:18px;width:18px}img{width:32px;height:32px}</style>
          <label>Telefone<input value="confidencial"></label><textarea>rascunho</textarea>
          <img><img alt=""><div style="width:620px">teste</div><button>+</button>""")
        def inspect():
            return page.evaluate("() => {"+snippet+"}")
        first = inspect()
        assert first["width"] == 360 and first["contentWidth"] >= 620
        assert {x["reason"] for x in first["alerts"]} == {
            "Alvo de toque pequeno", "Imagem sem atributo alt", "Campo sem rótulo associado", "Possível corte lateral"
        }, first
        assert not any(x["tag"] == "input" for x in first["alerts"])
        assert "confidencial" not in str(first) and "rascunho" not in str(first)
        assert page.locator("textarea").input_value() == "rascunho"
        page.set_content("<main><label>Texto<input></label><img alt='' style='width:24px;height:24px'></main>")
        assert not inspect()["alerts"]
        page.set_content("<section></section>"*1600)
        assert inspect()["partial"] and inspect()["checked"] == 1500
        print("Chromium 360x800 OK · 4 alertas, página sem alertas, privacidade, limite e preservação do formulário")
    finally:
        browser.close()
