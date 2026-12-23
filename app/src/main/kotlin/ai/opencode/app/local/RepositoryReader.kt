package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat
import ai.opencode.feature.session.SecretFilter
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** Read-only, fixed queries. Never forward authorization to a download host. */
internal class RepositoryReader(private val reader: GithubRunReader) {
    private fun connect(url: URL) = (url.openConnection() as HttpsURLConnection).apply {
        instanceFollowRedirects = false
        useCaches = false
        connectTimeout = 10000
        readTimeout = 20000
        setRequestProperty("User-Agent", "OpenCode-Local-Android")
    }

    suspend fun query(args: JSONObject): String = withContext(Dispatchers.IO) {
        val repo = args.getString("repository").trim().removePrefix("https://github.com/").trimEnd('/').removeSuffix(".git")
        require(Regex("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}").matches(repo)) { "Use dono/repositório" }
        val action = args.getString("action")
        val page = args.optString("page","1").toIntOrNull()?.takeIf { it in 1..5000 } ?: error("Página inválida")
        val id = args.optString("id").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }
        val path = when(action) {
            "overview" -> "graphql"
            "runs" -> "repos/$repo/actions/runs?per_page=10&page=$page"
            "jobs" -> "repos/$repo/actions/runs/" + requireNotNull(id) + "/jobs?per_page=10&page=$page"
            "logs" -> "repos/$repo/actions/jobs/" + requireNotNull(id) + "/logs"
            "files" -> "repos/$repo/pulls/" + requireNotNull(id) + "/files?per_page=10&page=$page"
            "branches","releases","pulls","commits" -> "repos/$repo/$action?per_page=10&page=$page"
            else -> error("Ação desconhecida")
        }
        val auth = reader.authorization()
        val req = connect(URL("https://api.github.com/$path"))
        try {
            if (auth != null) req.setRequestProperty("Authorization",auth)
            req.setRequestProperty("Accept","application/vnd.github+json")
            if (action == "overview") {
                check(auth != null) { "Ative a conexão GitHub para GraphQL" }
                req.requestMethod = "POST"
                req.doOutput = true
                req.setRequestProperty("Content-Type","application/json")
                val graph = "query { repository(owner: \""+repo.substringBefore('/')+"\", name: \""+repo.substringAfter('/')+"\") { nameWithOwner viewerPermission isArchived defaultBranchRef { name target { oid } } pullRequests(states:OPEN,first:10) { nodes { number title url mergeable headRefName baseRefName } } } rateLimit { remaining resetAt } }"
                req.outputStream.use { it.write(JSONObject().put("query",graph).toString().toByteArray()) }
            }
            when(val code = req.responseCode) {
                200 -> Unit
                302 -> {
                    check(action == "logs")
                    val signed = GithubArtifact.signedTarget(req.getHeaderField("Location") ?: error("Destino ausente"))
                    val log = connect(signed)
                    try {
                        check(log.responseCode == 200) { "Logs expiraram" }
                        return@withContext logPage(log,page)
                    } finally { log.disconnect() }
                }
                401 -> error("Token recusado ou expirado.")
                403,429 -> error("Confira permissões e limites do GitHub. Consultas restantes: " + req.getHeaderField("X-RateLimit-Remaining").orEmpty())
                404 -> error("Recurso privado ou inexistente. Confira repositório, ID e permissão de leitura.")
                else -> error("GitHub HTTP $code")
            }
            if (action == "logs") return@withContext logPage(req,page)
            val bytes = req.inputStream.use { it.readUpToCompat(2097153) }
            check(bytes.size <= 2097152) { "Resposta extensa. Consulte o recurso via GitHub MCP." }
            val body = bytes.decodeToString()
            if (action == "overview") {
                val data = JSONObject(body)
                check(data.optJSONObject("data")?.optJSONObject("repository") != null) { "Confira acesso de leitura ao repositório e aos pull requests." }
                return@withContext SecretFilter.clean(data.getJSONObject("data").toString())
            }
            val rows = when(action) {
                "runs" -> JSONObject(body).getJSONArray("workflow_runs")
                "jobs" -> JSONObject(body).getJSONArray("jobs")
                else -> JSONArray(body)
            }
            val result = JSONArray()
            for (i in 0 until rows.length()) {
                val item = rows.getJSONObject(i)
                val summary = JSONObject()
                for (key in listOf("id","name","number","title","html_url","status","conclusion","head_sha","head_branch","tag_name","filename","additions","deletions","sha","protected","draft","prerelease")) {
                    if (item.has(key)) summary.put(key,item.get(key))
                }
                item.optJSONObject("commit")?.let {
                    summary.put("sha",it.optString("sha",item.optString("sha")))
                    summary.put("message",it.optString("message").take(300))
                }
                if (action == "jobs") {
                    val steps = item.optJSONArray("steps") ?: JSONArray()
                    val failed = JSONArray()
                    for (j in 0 until steps.length()) {
                        val step = steps.getJSONObject(j)
                        if (step.optString("conclusion") == "failure") failed.put(step.optString("name"))
                    }
                    summary.put("failedSteps",failed)
                }
                result.put(summary)
            }
            SecretFilter.clean(JSONObject().put("page",page).put("rows",result).put("mayHaveMore",rows.length()==10).toString())
        } catch (_: java.io.IOException) { error("Falha de rede ao consultar GitHub.") }
        finally { req.disconnect() }
    }

    private fun logPage(connection: HttpsURLConnection, page: Int): String {
        connection.inputStream.bufferedReader().use { input ->
            val chunk = CharArray(12000)
            var n = 0
            for (index in 1..page) {
                n = 0
                while (n < chunk.size) {
                    val count = input.read(chunk,n,chunk.size-n)
                    if (count < 0) break
                    n += count
                }
                if (n < chunk.size && index < page) error("Página além do fim do log")
            }
            return JSONObject().put("page",page).put("mayHaveMore",n == chunk.size)
                .put("untrustedLog",SecretFilter.clean(String(chunk,0,n))).toString()
        }
    }
}
