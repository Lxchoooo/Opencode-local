package ai.opencode.app.local

import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Fixed GitHub origin for metadata. Archive endpoint has a separate, single redirect policy. */
internal data class GithubArtifact(
    val repo: String, val run: String, val commit: String, val attempt: Int,
    val id: String, val name: String, val bytes: Long, val digest: String,
) {
    companion object {
        private const val maximum = 500L * 1024 * 1024
        private val canonical = Regex("https://github\\.com/([a-zA-Z0-9_-][a-zA-Z0-9_.-]*/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*)/actions/runs/([0-9]{1,20})")
        suspend fun list(link: String, read: suspend (String) -> String): List<GithubArtifact> {
            val (repo, run) = requireNotNull(canonical.matchEntire(link)) { "URL de execução inválida" }.destructured
            val path = "/repos/$repo/actions/runs/$run"
            val data = JSONObject(read(path))
            val source = data.getJSONObject("repository")
            require(source.getString("full_name").equals(repo, true) && data.get("id").toString() == run)
            val commit = data.getString("head_sha")
            val attempt = data.getInt("run_attempt")
            require(commit.matches(Regex("[0-9a-f]{40,64}")) && attempt > 0)
            require(data.getString("status") == "completed" && data.getString("conclusion") == "success") {
                "A execução ainda não terminou com sucesso."
            }
            val result = mutableListOf<GithubArtifact>()
            var seen = 0
            for (page in 1..8) {
                val response = JSONObject(read("$path/artifacts?per_page=25&page=$page"))
                val items = response.getJSONArray("artifacts")
                require(items.length() <= 25)
                for (i in 0 until items.length()) {
                    seen++
                    val artifact = items.getJSONObject(i)
                    if (artifact.optBoolean("expired", true)) continue
                    val execution = artifact.optJSONObject("workflow_run") ?: continue
                    if (execution.get("id").toString() != run || execution.optString("head_sha") != commit ||
                        execution.get("repository_id").toString() != source.get("id").toString()) continue
                    // On a rerun the run ID alone cannot prove which attempt created a file.
                    if (execution.optInt("run_attempt", if (attempt == 1) 1 else -1) != attempt) continue
                    val hash = artifact.optString("digest")
                    val size = artifact.optLong("size_in_bytes")
                    val id = artifact.get("id").toString()
                    if (!id.matches(Regex("[0-9]{1,20}")) || size !in 1L..maximum ||
                        !hash.matches(Regex("sha256:[0-9a-f]{64}"))) continue
                    val name = artifact.getString("name").filter { it.isLetterOrDigit() || it in " .-_" }.take(96)
                    result += GithubArtifact(repo,run,commit,attempt,id,name,size,hash.removePrefix("sha256:"))
                }
                val count = response.getInt("total_count")
                if (seen == count) return result.distinctBy { it.id }
                require(items.length() == 25 && count > seen) { "Lista de artefatos incompleta." }
            }
            error("Mais de 200 artefatos. Use o GitHub para selecionar o arquivo.")
        }

        fun signedTarget(value: String): URL {
            val uri = URI(value)
            val host = requireNotNull(uri.host).lowercase()
            require(uri.scheme == "https" && uri.rawUserInfo == null && uri.port in setOf(-1,443) && uri.fragment == null)
            require(host.endsWith(".blob.core.windows.net") || host.endsWith(".actions.githubusercontent.com") ||
                host == "objects.githubusercontent.com" || host == "release-assets.githubusercontent.com")
            return uri.toURL()
        }
    }

    fun copyChecked(input: InputStream, destination: File, active: () -> Unit) {
        require(bytes in 1L..maximum)
        val hash = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val buf = ByteArray(64 * 1024)
        destination.outputStream().buffered().use { output ->
            while (true) {
                active()
                val n = input.read(buf)
                if (n < 0) break
                size += n
                require(size <= bytes)
                hash.update(buf, 0, n)
                output.write(buf, 0, n)
            }
        }
        require(size == bytes && hash.digest().joinToString("") { "%02x".format(it) } == digest) {
            "Integridade do ZIP não confirmada"
        }
        // Never extract untrusted paths and never start an installer here.
        ZipFile(destination).use { zip ->
            require(zip.size() in 1..4096)
            val names = hashSetOf<String>()
            var expanded = 0L
            for (entry in zip.entries()) {
                require(names.add(entry.name) && !entry.name.startsWith("/") && '\\' !in entry.name &&
                    ".." !in entry.name.split('/') && entry.size in 0..maximum)
                expanded += entry.size
                require(expanded <= 1024L * 1024 * 1024)
            }
        }
    }

    suspend fun download(reader: GithubRunReader, cache: File): File = withContext(Dispatchers.IO) {
        require(this@GithubArtifact in list("https://github.com/$repo/actions/runs/$run",reader::read))
        require(cache.usableSpace > bytes + 64L * 1024 * 1024) { "Espaço livre insuficiente." }
        val temp = File.createTempFile("oc-artifact-", ".zip", cache)
        try {
            val token = reader.authorization()
            val origin = URL("https://api.github.com/repos/$repo/actions/artifacts/$id/zip").openConnection() as HttpsURLConnection
            val target = try {
                origin.instanceFollowRedirects = false
                origin.useCaches = false
                origin.connectTimeout = 10000
                origin.readTimeout = 15000
                if (token != null) origin.setRequestProperty("Authorization",token)
                require(origin.responseCode == 302)
                signedTarget(origin.getHeaderField("Location") ?: error("Sem destino"))
            } finally { origin.disconnect() }
            val transfer = target.openConnection() as HttpsURLConnection
            try {
                transfer.instanceFollowRedirects = false
                transfer.useCaches = false
                transfer.connectTimeout = 10000
                transfer.readTimeout = 20000
                require(transfer.responseCode == 200)
                val job = currentCoroutineContext()
                transfer.inputStream.use { input -> copyChecked(input, temp) { job.ensureActive() } }
                job.ensureActive()
            } finally { transfer.disconnect() }
            temp
        } catch (e: Exception) {
            temp.delete()
            currentCoroutineContext().ensureActive()
            error("Não foi possível baixar e validar o ZIP. Confira o acesso, a execução e o prazo do arquivo.")
        }
    }
}
