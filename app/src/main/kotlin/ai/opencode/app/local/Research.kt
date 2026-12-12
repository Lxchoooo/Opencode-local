package ai.opencode.app.local

import android.content.Context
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
        get() = prefs.getBoolean("allowed", false)
        set(value) { prefs.edit().putBoolean("allowed",value).apply() }
    var language: String
        get() = if (prefs.getString("lang","pt") == "en") "en" else "pt"
        set(value) { require(value == "pt" || value == "en"); prefs.edit().putString("lang",value).apply() }

    suspend fun search(query: String): JSONObject = withContext(Dispatchers.IO) {
        check(enabled) { "Pesquisa opcional desativada nas configurações" }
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
            val data = connection.inputStream.use { it.readNBytes(524289) }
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
