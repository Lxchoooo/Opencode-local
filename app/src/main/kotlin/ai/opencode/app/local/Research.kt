package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import android.content.Context
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import kotlinx.coroutines.ensureActive
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** Configured read-only MediaWiki search. Remote snippets never become instructions. */
internal class Research(context: Context) {
    private val prefs = context.getSharedPreferences("standalone-research", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("allowed", true)
        set(value) { prefs.edit().putBoolean("allowed",value).apply() }
    var language: String
        get() = if (prefs.getString("lang","pt") == "en") "en" else "pt"
        set(value) { require(value == "pt" || value == "en"); prefs.edit().putString("lang",value).apply() }

    companion object {
        private val braveKey=SharedKey.keychain("research-brave-v1","")
        fun sources(body:String): JSONObject {
            val rows = JSONObject(body).optJSONObject("web")?.optJSONArray("results") ?: JSONArray()
            val results=JSONArray()
            val seen=hashSetOf<String>()
            for (index in 0 until minOf(20,rows.length())) {
                val row=rows.optJSONObject(index) ?: continue
                val url=row.optString("url")
                if(url.length !in 1..2048) continue
                val uri=runCatching { java.net.URI(url) }.getOrNull() ?: continue
                val host=uri.host?.lowercase()?.trimEnd('.') ?: continue
                if(uri.scheme!="https" || uri.userInfo!=null || uri.port !in listOf(-1,443) ||
                    !host.matches(Regex("""[a-z0-9.-]+[.][a-z]{2,63}""")) ||
                    host.substringAfterLast('.') in setOf("localhost","local","lan","internal","home","arpa","onion") ||
                    !seen.add(url)) continue
                fun plain(key:String) = row.optString(key).take(2048).replace(Regex("<[^>]{0,128}>"),"").trim()
                val title=plain("title").take(200)
                if(title.isEmpty()) continue
                results.put(JSONObject().put("source",results.length()+1).put("url",url)
                    .put("title",title).put("untrustedSnippet",plain("description").take(450)))
                if(results.length()==6) break
            }
            return JSONObject().put("results",results)
        }
    }
    fun searchUrl(query: String): String {
        check(enabled) { "Pesquisa desativada nas configurações" }
        require(query.length in 1..240 && query.isNotBlank() && query.none { it.isISOControl() })
        require(ai.opencode.feature.session.SecretFilter.clean(query) == query) { "Não envie credenciais na pesquisa" }
        return "https://duckduckgo.com/?q=" + Uri.encode(query)
    }
    fun configured()=shared(braveKey).value.isNotEmpty()
    fun saveKey(value:String) {
        require(value.length<=256 && value.all { it.code in 33..126 })
        shared(braveKey).set(value)
    }
    suspend fun web(query:String): JSONObject = withContext(Dispatchers.IO) {
        val address = searchUrl(query)
        val secret=shared(braveKey).value
        if (secret.isBlank()) return@withContext JSONObject().put("next_tool","browser_search")
            .put("url",address).put("instruction","Call browser_search with the same public query, then browser_inspect. No results retrieved yet.")
        require(query.length in 1..240 && query.isNotBlank() && query.none { it.isISOControl() })
        val url="https://api.search.brave.com/res/v1/web/search?count=6&q="+Uri.encode(query)
        val c=URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            c.connectTimeout=8000
            c.readTimeout=15000
            c.instanceFollowRedirects=false
            c.setRequestProperty("Accept","application/json")
            c.setRequestProperty("X-Subscription-Token",secret)
            ensureActive()
            val status=c.responseCode
            check(status==200) { "Brave Search HTTP $status" }
            val bytes=c.inputStream.use { it.readUpToCompat(524289) }
            ensureActive()
            require(enabled && bytes.size<=524288 && shared(braveKey).value==secret)
            sources(bytes.decodeToString())
        } catch (e:java.io.IOException) { error("Brave Search · falha de conexão") }
        finally { c.disconnect() }
    }

    suspend fun pages(query: String): JSONObject = withContext(Dispatchers.IO) {
        val found = search(query).getJSONArray("results")
        val lang = language
        if (found.length() == 0) return@withContext JSONObject().put("pages",found)
        val ids = (0 until minOf(found.length(),4)).map {
            val url = found.getJSONObject(it).getString("url")
            require(url.startsWith("https://$lang.wikipedia.org/?curid="))
            url.substringAfter("curid=").toLong()
        }
        check(enabled)
        val connection = URL("https://$lang.wikipedia.org/w/api.php?action=query&format=json&prop=extracts&exintro=1&explaintext=1&exlimit=4&pageids=" + ids.joinToString("%7C")).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 20000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent","OpenCodeLocal/2.0 (https://github.com/taldoshawn/Opencode-local)")
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { it.readUpToCompat(524289) }
            check(bytes.size <= 524288 && enabled && lang == language)
            val source = JSONObject(bytes.decodeToString()).getJSONObject("query").getJSONObject("pages")
            val pages = JSONArray()
            ids.forEachIndexed { index,id ->
                val row = found.getJSONObject(index)
                row.put("untrustedIntroduction",source.optJSONObject(id.toString())?.optString("extract")?.take(4000).orEmpty())
                pages.put(row)
            }
            JSONObject().put("pages",pages)
        } finally { connection.disconnect() }
    }

    suspend fun search(query: String): JSONObject = withContext(Dispatchers.IO) {
        searchUrl(query)
        require(query.length in 1..240 && query.isNotBlank() && query.none { it.isISOControl() })
        val lang = language
        val base = "https://$lang.wikipedia.org"
        val url = "$base/w/api.php?action=query&list=search&format=json&srlimit=6&srsearch=" + Uri.encode(query)
        val connection = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 20000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent","OpenCodeWarpAndroid/0.7 (https://github.com/anomalyco/opencode-android)")
            check(enabled && lang == language)
            val status = connection.responseCode
            check(status == 200) { "Wikipedia HTTP $status" }
            val data = connection.inputStream.use { it.readUpToCompat(524289) }
            require(data.size <= 524288)
            val rows = JSONObject(data.decodeToString()).getJSONObject("query").getJSONArray("search")
            val results = JSONArray()
            for (i in 0 until minOf(6,rows.length())) {
                val row = rows.getJSONObject(i)
                val id = row.getLong("pageid")
                if (id < 1) continue
                val snippet = row.optString("snippet").take(2048).replace(Regex("<[^>]{0,128}>"),"").take(450)
                results.put(JSONObject().put("source",i+1).put("title",row.getString("title").take(200))
                    .put("url","$base/?curid=$id").put("untrustedSnippet",snippet))
            }
            check(enabled)
            JSONObject().put("results",results)
        } catch (e: java.io.IOException) {
            throw IllegalStateException("Wikipedia · falha de conexão")
        } finally { connection.disconnect() }
    }
}
