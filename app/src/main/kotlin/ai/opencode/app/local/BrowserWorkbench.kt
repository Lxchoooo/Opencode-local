package ai.opencode.app.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal data class SiteScript(val id: String, val name: String, val source: String)

internal class BrowserWorkbench(private val context: Context) {
    private val prefs = context.getSharedPreferences("browser-local-scripts", Context.MODE_PRIVATE)
    private val shared = mutableSetOf<String>()

    fun resetAccess() = shared.clear()
    fun share(id: String, allowed: Boolean) { if (allowed) shared.add(id) else shared.remove(id) }
    fun allowed(id: String) = id in shared

    fun scripts(site: String): List<SiteScript> {
        if (site.isBlank()) return emptyList()
        val entries = JSONArray(prefs.getString(site, "[]"))
        return List(entries.length()) { i ->
            val entry = entries.getJSONObject(i)
            SiteScript(entry.getString("id"), entry.getString("name"), entry.getString("js"))
        }
    }

    private fun write(site: String, list: List<SiteScript>) {
        require(site.isNotEmpty())
        val json = JSONArray()
        list.forEach { json.put(JSONObject().put("name", it.name).put("id", it.id).put("js", it.source)) }
        prefs.edit().putString(site, json.toString()).apply()
    }

    fun remove(site: String, id: String) {
        share(id, false)
        write(site, scripts(site).filterNot { it.id == id })
    }

    fun save(site: String, name: String, js: String) {
        val list = scripts(site)
        require(list.size < 12 && js.isNotBlank() && js.length <= 24000 && name.isNotBlank())
        write(site, list + SiteScript(UUID.randomUUID().toString(), name.trim().take(64), js))
    }

    internal fun unpack(bytes: ByteArray, site: String): Pair<String?, String> {
        fun source(data: ByteArray): String = data.decodeToString(throwOnInvalidSequence = true)
            .removePrefix("\uFEFF").also { require(it.isNotBlank() && it.length <= 24000 && '\u0000' !in it) }
        if (bytes.size < 4 || bytes[0] != 80.toByte() || bytes[1] != 75.toByte()) return null to source(bytes)
        val files = mutableMapOf<String, ByteArray>()
        var remaining = 256000
        var count = 0
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            val chunk = ByteArray(4096)
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= 48 && entry.name.length <= 160 && entry.name !in files)
                val output = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    remaining -= n
                    require(remaining >= 0)
                    output.write(chunk, 0, n)
                }
                files[entry.name] = output.toByteArray()
            }
        }
        val manifest = JSONObject(source(files.getValue("manifest.json")))
        require(manifest.getInt("manifest_version") == 3)
        require(listOf("background", "permissions", "host_permissions", "action", "externally_connectable").none { manifest.has(it) })
        val specs = manifest.getJSONArray("content_scripts")
        require(specs.length() == 1)
        val spec = specs.getJSONObject(0)
        require(spec.keys().asSequence().all { it in setOf("matches", "js", "run_at", "world") })
        val matches = spec.getJSONArray("matches")
        val valid = setOf("<all_urls>", "*://*/*", site.substringBefore(':') + "://*/*", "$site/*")
        require(site.isNotBlank() && (0 until matches.length()).any { matches.getString(it) in valid })
        val scripts = spec.getJSONArray("js")
        require(scripts.length() in 1..12)
        val js = (0 until scripts.length()).joinToString("\n;\n") {
            val path = scripts.getString(it)
            require(path.endsWith(".js") && !path.startsWith('/') && ".." !in path)
            source(files.getValue(path))
        }
        require(js.length <= 24000)
        return manifest.getString("name").take(64) to js
    }

    suspend fun read(uri: Uri, site: String) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(4096)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                require(output.size() + count <= 96000)
                output.write(chunk, 0, count)
            }
            output.toByteArray()
        } ?: error("JS")
        unpack(bytes, site)
    }

    companion object {
        fun site(url: String): String = runCatching {
            val uri = URI(LocalBrowserRuntime.checkedUrl(url))
            require(uri.port in -1..65535)
            val port = when (uri.port) { -1, if (uri.scheme == "https") 443 else 80 -> ""; else -> ":${uri.port}" }
            "${uri.scheme}://${uri.host.lowercase()}$port"
        }.getOrDefault("")

        fun expression(panel: String, arg: String): String = when (panel) {
            "dom" -> """
                const matches = document.querySelectorAll(${JSONObject.quote(arg.ifBlank { "body" }.take(512))});
                const node = matches[0];
                if (!node) return {matches: 0};
                const css = getComputedStyle(node), box = node.getBoundingClientRect();
                return {matches: matches.length, tag: node.tagName, id: node.id, classes: String(node.className).slice(0,400),
                    width: Math.round(box.width), height: Math.round(box.height), display: css.display, color: css.color,
                    background: css.backgroundColor, font: css.font, children: Array.from(node.children).slice(0,50).map(e => e.localName+(e.id ? '#'+e.id : ''))};
            """
            "issues" -> """
                const root=document.documentElement, width=root.clientWidth, alerts=[];
                const nodes=document.querySelectorAll('body *');
                let checked=0;
                for(const element of nodes) {
                    if(checked>=1500 || alerts.length>=40) break;
                    checked++;
                    const rect=element.getBoundingClientRect();
                    if(!rect.width || !rect.height) continue;
                    const style=getComputedStyle(element);
                    if(style.visibility==='hidden' || style.display==='none')continue;
                    const entry={tag:element.localName, index:checked-1};
                    let reason='';
                    if(element.matches('img:not([alt])')) reason='Imagem sem atributo alt';
                    else if(element.matches('input:not([type=hidden]):not([type=button]):not([type=submit]):not([type=reset]),textarea,select')
                      && !element.labels?.length && !element.hasAttribute('aria-label') && !element.hasAttribute('aria-labelledby'))
                        reason='Campo sem rótulo associado';
                    else if(element.matches('button,a[href]') && (rect.width<24 || rect.height<24))
                        reason='Alvo de toque pequeno';
                    else if(root.scrollWidth>width+1 && (rect.right>width+1 || rect.left < -1))
                        reason='Possível corte lateral';
                    if(reason) alerts.push({...entry,reason});
                }
                return {width, contentWidth:root.scrollWidth, checked, partial:checked<nodes.length, alerts};
            """
            "network" -> """
                return performance.getEntriesByType('resource').slice(-60).reverse().map(e => {
                    let host = '';
                    try { host = new URL(e.name).origin; } catch {}
                    return {host, type:e.initiatorType, ms:Math.round(e.duration), bytes:e.transferSize || null};
                });
            """
            "page" -> """
                return {title:document.title, ready:document.readyState, viewport:[innerWidth,innerHeight],
                    elements:document.getElementsByTagName('*').length, links:document.links.length,
                    images:document.images.length, resources:performance.getEntriesByType('resource').length};
            """
            "js" -> {
                require(arg.isNotBlank() && arg.length <= 24000)
                "return (0,eval)(${JSONObject.quote(arg)});"
            }
            else -> error("Unknown panel")
        }

        fun guarded(site: String, panel: String, arg: String): String = """
            (() => {
                if (location.origin !== ${JSONObject.quote(site)}) return {error:'Origin changed'};
                try {
                    const value = (() => { ${expression(panel, arg)} })();
                    if (value && typeof value.then === 'function') return {error:'Promise: use console.log in then()'};
                    const text = typeof value === 'string' ? value : (JSON.stringify(value,null,2) ?? String(value));
                    return {result:text.length > 24000 ? text.slice(0,24000)+'…' : text};
                } catch(e) { return {error:String(e).slice(0,1000)}; }
            })()
        """
    }
}
