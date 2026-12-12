package ai.opencode.app.local

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Proxy
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class LocalApkLint(private val context: Context, private val network: OkHttpClient? = null) {
    data class JobInfo(val id: String, val file: String, val project: String, val size: Long, val sha256: String, val stage: String, val bytes: Long = 0, val total: Long = 0, val detail: String = "", val result: String = "", val remoteID: String = "", val resumeAllowed: Boolean = false, val started: Long = System.currentTimeMillis())
    private val mutable = MutableStateFlow<List<JobInfo>>(emptyList())
    val state = mutable.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tasks = ConcurrentHashMap<String, Job>()
    private val folder = File(context.noBackupFilesDir, "standalone/apklint-jobs").apply { mkdirs() }
    private val http by lazy { network ?: OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).proxy(Proxy.NO_PROXY).connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).writeTimeout(90, TimeUnit.SECONDS).followRedirects(false).retryOnConnectionFailure(false).build() }
    private var lastProgress = 0L
    private fun track(id: String, task: Job) {
        tasks[id] = task
        task.invokeOnCompletion { tasks.remove(id, task) }
    }
    init {
        mutable.value = folder.listFiles().orEmpty().filter { it.extension == "json" }.sortedByDescending { it.lastModified() }.take(16).mapNotNull { file -> runCatching {
            val j = JSONObject(file.readText()); UUID.fromString(j.getString("id")); if (j.getString("stage") !in setOf("done", "failed", "denied")) { File(folder, "${j.getString("id")}.apk").delete(); File(folder, "${j.getString("id")}.zip").delete() }; JobInfo(j.getString("id"), j.getString("file"), j.getString("project"), j.getLong("size"), j.getString("sha256"), if (j.getString("stage") in setOf("done", "failed", "denied")) j.getString("stage") else "interrupted", detail = j.optString("detail"), result = j.optString("result"), remoteID = j.optString("remoteID"), resumeAllowed = j.optBoolean("resumeAllowed"), started = j.optLong("started",file.lastModified()))
        }.getOrNull() }
    }
    private fun publish(info: JobInfo, persist: Boolean = true) = synchronized(this) {
        mutable.value = (mutable.value.filterNot { it.id == info.id } + info).takeLast(16)
        if (persist) {
            val value = toJson(info).toString()
            val temp = File(folder, "${info.id}.new"); temp.writeText(value)
            java.nio.file.Files.move(temp.toPath(), File(folder, "${info.id}.json").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }
    private fun current(id: String) = mutable.value.first { it.id == id }
    fun toJson(j: JobInfo): JSONObject = JSONObject().put("id", j.id).put("remoteID", j.remoteID).put("resumeAllowed", j.resumeAllowed).put("started",j.started).put("file", j.file).put("project", j.project).put("size", j.size).put("sha256", j.sha256).put("stage", j.stage).put("bytes", j.bytes).put("total", j.total).put("detail", j.detail).put("result", j.result)
    fun status(id: String?): String = if (id == null) JSONArray(mutable.value.map(::toJson)).toString() else toJson(current(id)).toString()
    suspend fun request(path: String, projectDirectory: String): String = withContext(Dispatchers.IO) {
        val projects = File(context.noBackupFilesDir, "standalone/projects").canonicalFile
        val project = File(projectDirectory).canonicalFile
        require(project.isDirectory && project.toPath().startsWith(projects.toPath())) { "Informe o diretório real do projeto atual dentro de projects" }
        val file = File(path).canonicalFile
        require(file.isFile && file.extension.equals("apk", true) && file.length() in 1..MAX_APK) { "Selecione um APK válido de até 1 GiB" }
        val id = UUID.randomUUID().toString()
        val initial = JobInfo(id, file.name, project.path, file.length(), "", "preparing", total = file.length())
        synchronized(this@LocalApkLint) {
            check(mutable.value.none { it.stage !in setOf("done", "failed", "denied", "interrupted") }) { "Há uma tarefa APKLint em andamento; aguarde para respeitar o serviço" }
            publish(initial)
        }
        track(id, scope.launch {
            try {
                val snapshot = File(folder, "$id.apk")
                require(folder.usableSpace > file.length() + 64L * 1024 * 1024) { "Espaço insuficiente para preparar uma cópia autorizável do APK" }
                val digest = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                file.inputStream().use { input -> snapshot.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) { ensureActive(); val n = input.read(buffer); if (n < 0) break; copied += n; require(copied <= MAX_APK); digest.update(buffer, 0, n); output.write(buffer, 0, n); progress(id, copied, file.length()) }
                } }
                require(copied == initial.size) { "O arquivo mudou durante a preparação" }
                java.util.zip.ZipFile(snapshot).use { archive ->
                    val manifest = archive.getEntry("AndroidManifest.xml")
                    require(manifest != null && !manifest.isDirectory && manifest.size in 1..16777216) { "APK inválido: AndroidManifest.xml ausente ou inválido" }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                publish(current(id).copy(stage = "awaiting_authorization", sha256 = hash, bytes = copied, detail = "Autorize no aplicativo o envio deste arquivo ao APKLint. Motor: jadx; saída: Download ZIP. https://apklint.com/terms"))
            } catch (e: Exception) { fail(id, e) }
        })
        context.startActivity(Intent(context, LocalTransfersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        toJson(initial).toString()
    }
    @Synchronized fun authorize(id: String, allowed: Boolean) {
        val info = current(id)
        if (info.stage != "awaiting_authorization") return
        if (!allowed) { publish(info.copy(stage = "denied", detail = "Envio não autorizado")); File(folder, "$id.apk").delete(); return }
        publish(info.copy(stage = "uploading", bytes = 0, total = info.size))
        track(id, scope.launch { try { execute(id) } catch (e: CancellationException) { fail(id, IllegalStateException("Tarefa interrompida; o serviço pode já ter recebido o arquivo")) } catch (e: Exception) { fail(id, e) } })
    }
    fun cancel(id: String) { tasks.remove(id)?.cancel(); val info = current(id); if (info.stage == "awaiting_authorization") authorize(id, false) }
    private fun fail(id: String, e: Exception) {
        val job = current(id)
        val message = when (e) {
            is ApiFailure -> e.message
            is java.net.SocketTimeoutException -> "Tempo limite de conexão"
            is java.io.IOException -> e.javaClass.simpleName
            else -> e.message?.replace(Regex("https?://[^ ]+"), "[URL]")
        }
        val failed = job.copy(stage = "failed", detail = (job.stage + " · " + (message ?: "Erro")).take(500)); runCatching { publish(failed) }.onFailure { publish(failed, persist = false) }; File(folder, "$id.apk").delete(); File(folder, "$id.zip").delete() }
    private fun progress(id: String, bytes: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - lastProgress < 250 && bytes != total) return
        lastProgress = now
        publish(current(id).copy(bytes = bytes, total = total), persist = false)
    }
    private suspend fun call(request: Request): Response = runInterruptible(Dispatchers.IO) { http.newCall(request).execute() }
    private class ApiFailure(val code: Int, val retrySeconds: Long) : java.io.IOException("APKLint HTTP $code. Aguarde $retrySeconds segundos. Nenhum processamento local foi iniciado.")
    private suspend fun json(url: String, body: JSONObject? = null, post: Boolean = false): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", "OpenCode-Android/0.7 (+https://apklint.com/apk-decompiler/)")
        if (post || body != null) request.post((body?.toString() ?: "").toRequestBody("application/json".toMediaType()))
        call(request.build()).use { response ->
            if (!response.isSuccessful) throw ApiFailure(response.code, response.header("Retry-After")?.let { header -> header.toLongOrNull() ?: runCatching { java.time.Duration.between(java.time.Instant.now(), java.time.ZonedDateTime.parse(header, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).seconds }.getOrNull() }?.coerceAtLeast(1) ?: 10)

            val bytes = response.body.byteStream().readNBytes(2 * 1024 * 1024 + 1); require(bytes.size <= 2 * 1024 * 1024)
            return JSONObject(bytes.toString(Charsets.UTF_8))
        }
    }
    private fun checkedUrl(value: String): String {
        val url = java.net.URI(value)
        val host = url.host?.lowercase().orEmpty()
        require(url.scheme == "https" && url.userInfo == null && (host == "apklint.com" || host.endsWith(".apklint.com") || host.endsWith(".r2.cloudflarestorage.com") || host.endsWith(".r2.dev"))) { "O serviço retornou uma URL de armazenamento não reconhecida; transferência interrompida" }
        return value
    }
    private suspend fun execute(id: String) {
        val coroutineJob = currentCoroutineContext()[Job]!!
        val info = current(id); val snapshot = File(folder, "$id.apk")
        val prepared = json("$API/v1/uploads", JSONObject().put("tool", "apk-decompiler").put("filename", info.file).put("size", info.size).put("contentType", "application/vnd.android.package-archive").put("options", JSONObject().put("engine", "jadx").put("output", "download")))
        val remote = prepared.getString("jobId"); require(remote.matches(Regex("[a-zA-Z0-9_-]{1,200}")))
        publish(current(id).copy(remoteID = remote))
        val body = object : RequestBody() {
            override fun contentType() = "application/vnd.android.package-archive".toMediaType()
            override fun contentLength() = snapshot.length()
            override fun writeTo(sink: BufferedSink) {
                var sent = 0L
                snapshot.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { if (!coroutineJob.isActive) throw java.io.InterruptedIOException("Upload cancelado"); val n = input.read(buffer); if (n < 0) break; sink.write(buffer, 0, n); sent += n; progress(id, sent, info.size) } }
            }
        }
        val upload = Request.Builder().url(checkedUrl(prepared.getString("uploadUrl")))
        prepared.optJSONObject("headers")?.let { headers -> headers.keys().forEach { upload.header(it, headers.getString(it)) } }
        require(prepared.optString("method", "PUT") == "PUT")
        call(upload.put(body).build()).use { check(it.isSuccessful) { "Falha no upload: HTTP ${it.code}" } }
        snapshot.delete()
        json("$API/v1/jobs/$remote/start", post = true)
        resumeRemote(id, remote)
    }
    @Synchronized fun resume(id: String) {
        val info = current(id)
        if (!info.resumeAllowed || info.stage !in setOf("failed","interrupted") || tasks.isNotEmpty()) return
        require(info.remoteID.matches(Regex("[a-zA-Z0-9_-]{1,200}")))
        publish(info.copy(stage = "processing", detail = ""))
        track(id, scope.launch {
            try { resumeRemote(id,info.remoteID) }
            catch (e: Exception) { fail(id,e) }
        })
    }
    private suspend fun resumeRemote(id: String, remote: String) {
        val coroutineJob = currentCoroutineContext()[Job]!!
        val info = current(id)
        publish(info.copy(stage = "processing", bytes = 0, total = 0, detail = "", resumeAllowed = true))
        val deadline = System.currentTimeMillis() + 90L * 60 * 1000
        var result: JSONObject
        var failures = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            check(System.currentTimeMillis() < deadline) { "Tempo de processamento excedido; o APKLint pode ainda estar processando. Nenhum JADX local foi iniciado." }
            val job = try { json("$API/v1/jobs/$remote").also { failures = 0 } } catch (e: ApiFailure) { if (++failures > 5 || (e.code in 400..499 && e.code !in listOf(408, 429))) throw e; if (e.retrySeconds > 86400) throw e; publish(current(id).copy(detail = "APKLint pediu uma espera de ${e.retrySeconds}s; respeitando Retry-After")); delay(e.retrySeconds * 1000); continue } catch (e: java.io.IOException) { if (++failures > 5) throw e; delay(10000); continue }
            when (job.getString("status")) {
                "done" -> { result = job.getJSONObject("result"); break }
                "error" -> error(job.optString("error", "APKLint não conseguiu processar o APK"))
                "queued", "running" -> { val percent = job.optDouble("progress", Double.NaN); if (percent.isFinite()) progress(id, percent.toLong(), 100) }
                else -> error("Estado desconhecido do APKLint")
            }
            delay(5000)
        }
        val downloads = result.optJSONArray("downloads") ?: error("APKLint terminou sem disponibilizar o ZIP")
        val download = (0 until downloads.length()).map { downloads.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".zip", true) || it.optString("url").substringBefore('?').endsWith(".zip", true) } ?: error("ZIP Java não encontrado no resultado")
        val zip = File(folder, "$id.zip")
        publish(current(id).copy(stage = "downloading", bytes = 0, total = 0))
        call(Request.Builder().url(checkedUrl(download.getString("url"))).build()).use { response ->
            check(response.isSuccessful) { "Falha ao baixar ZIP: HTTP ${response.code}" }
            val total = response.body.contentLength(); var received = 0L
            response.body.byteStream().use { input -> zip.outputStream().use { output ->
                val buffer = ByteArray(65536)
                while (true) { currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break; received += n; require(received <= 4L * 1024 * 1024 * 1024 && folder.usableSpace > 32L * 1024 * 1024) { "ZIP excede espaço disponível ou 4 GiB" }; output.write(buffer, 0, n); progress(id, received, total) }
            } }
        }
        publish(current(id).copy(stage = "extracting", bytes = 0, total = 0))
        val project = File(info.project).canonicalFile
        require(project.toPath().startsWith(File(context.noBackupFilesDir, "standalone/projects").canonicalFile.toPath())) { "O diretório do projeto mudou" }
        val partial = File(project, ".apklint-$id.partial")
        val destination = File(project, "decompiled-${id.take(8)}")
        try {
            SecureZipExtraction.extract(zip, partial) { bytes, entries ->
                check(coroutineJob.isActive) { "Extração cancelada" }; progress(id, bytes, 0)
            }
            check(!destination.exists() && partial.renameTo(destination)) { "Não foi possível finalizar a pasta descompilada" }
            publish(current(id).copy(stage = "done", resumeAllowed = false, result = destination.path, detail = "ZIP extraído no projeto; arquivos disponíveis para ler, pesquisar e editar"))
        } finally { zip.delete(); if (partial.exists()) partial.deleteRecursively() }
    }
    companion object Key : DependencyKey<LocalApkLint> {
        private const val API = "https://api.apklint.com"
        const val MAX_APK = 1024L * 1024 * 1024
        override val liveValue get() = LocalApkLint(dependency(AppContext))
        override val testValue get(): LocalApkLint = error("APKLint requires explicit injection in tests")
    }
}
