package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Android-native port of the wgcf/wireproxy WARP adapter embedded in instalar-termux. */
class LocalWarpManager(private val context: Context) {
    enum class Phase { Off, Registering, Connecting, Connected, Rotating, Failed }
    data class State(val phase: Phase = Phase.Off, val ip: String = "", val detail: String = "")
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private val mutex = Mutex()
    private val proxyPassword = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })
    private val epoch = AtomicInteger()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processes = ConcurrentHashMap.newKeySet<Process>()
    private val directory = File(context.noBackupFilesDir, "standalone/warp-wg").apply { mkdirs(); android.system.Os.chmod(path, 448) }
    private val profileFile = File(directory, "wgcf-profile.conf")
    private var proof: File? = null
    private var monitoring: Job? = null
    private var endpointIndex = 0

    @Volatile private var requestID = ""
    @Volatile private var requestedAt = 0L
    private fun clearProof() {
        proof?.let { file ->
            listOf("",".request",".new").forEach { suffix -> File(file.path+suffix).delete() }
        }
        requestID=""
    }
    @Synchronized private fun challenge() {
        val file=proof ?: return
        val nonce=java.util.UUID.randomUUID().toString()
        writePrivate(File(file.path+".request"),nonce)
        requestID=nonce
        requestedAt=android.os.SystemClock.elapsedRealtime()
        mutable.value=State(Phase.Connecting)
    }
    suspend fun verifyNow() = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(current?.process?.isAlive==true && monitoring?.isActive==true && proof!=null) { "Reconecte o WARP para testar a rota." }
            challenge()
        }
    }
    @Synchronized fun startVerification(): String {
        monitoring?.cancel()
        clearProof()
        val file=File(directory,"route-"+java.util.UUID.randomUUID().toString())
        proof=file
        val generation=epoch.get()
        challenge()
        monitoring=cleanup.launch {
            while(isActive && generation==epoch.get()) {
                delay(5000)
                val endpoint = current
                val expected=requestID
                val stamp = file.lastModified()
                val result = if(file.isFile && file.length() in 1L..112L && System.currentTimeMillis()-stamp in 0L..90000L)
                    runCatching { file.readText().trim() }.getOrNull()
                        ?.takeIf { it.startsWith(expected+" ") }?.substringAfter(' ') else null
                val valid = endpoint!=null && endpoint.process.isAlive && result!=null && result==endpoint.ip
                synchronized(this@LocalWarpManager) {
                    if(generation==epoch.get() && endpoint===current && proof===file && requestID==expected &&
                        mutable.value.phase !in setOf(Phase.Rotating,Phase.Registering)) {
                        mutable.value=when {
                            valid -> State(Phase.Connected, result.orEmpty())
                            result==null && android.os.SystemClock.elapsedRealtime()-requestedAt<30000L -> State(Phase.Connecting)
                            else -> State(Phase.Failed,detail="engine-route")
                        }
                    }
                }
            }
        }
        return file.path
    }
    @Volatile private var front: WarpSwitchboard? = null
    @Volatile private var current: Slot? = null
    private var retired: Slot? = null
    private var retireJob: Job? = null
    private val binary by lazy { mapOf("wgcf" to executable("libocwgcf.so"), "wireproxy" to executable("libocwireproxy.so")) }
    private data class Slot(val process: Process, val port: Int, val config: File, val ip: String)
    fun hasProfile(): Boolean = profileFile.isFile

    suspend fun ensureConnected(): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (current?.process?.isAlive != true || front == null || mutable.value.phase == Phase.Failed) connectLocked(false)
            "http://opencode:$proxyPassword@127.0.0.1:${checkNotNull(front).port}"
        }
    }
    suspend fun enable(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            connectLocked(false)
            LocalNetworkSettings.setWarpEnabled(true)
        }
    }
    suspend fun rotate() = withContext(Dispatchers.IO) {
        mutex.withLock { connectLocked(true) }
    }
    suspend fun disable() = withContext(Dispatchers.IO) { mutex.withLock { LocalNetworkSettings.setWarpEnabled(false); stop() } }
    @Synchronized fun stop() {
        epoch.incrementAndGet()
        monitoring?.cancel(); monitoring=null
        clearProof(); proof=null
        front?.close(); front = null; current?.config?.delete(); retired?.config?.delete(); current = null
        retireJob?.cancel(); retireJob = null; retired = null
        processes.toList().forEach { it.destroy(); if (it.isAlive) it.destroyForcibly() }; processes.clear()
        mutable.value = State()
    }
    suspend fun importProfile(text: String) = withContext(Dispatchers.IO) {
        val normalized = InstallerWarpPolicy.profile(text)
        mutex.withLock {
            val temporary = File.createTempFile("profile-", ".conf", directory)
            try {
                writePrivate(temporary, InstallerWarpPolicy.withEndpoint(normalized, InstallerWarpPolicy.endpoints[0], 40011))
                command("wireproxy", listOf("-n", "-c", temporary.path), directory)
                stop()
                writePrivate(profileFile, normalized)
            } finally { temporary.delete() }
        }
    }
    private suspend fun enroll(generation: Int) {
        check(LocalNetworkSettings.warpTermsAccepted()) { "Confirme os termos WARP ou importe um perfil" }
        mutable.value = State(Phase.Registering)
        val temporary = File(directory, "registration-${System.nanoTime()}").apply { mkdir(); android.system.Os.chmod(path, 448) }
        try {
            var success = false
            repeat(3) { attempt ->
                if (!success) {
                    currentCoroutineContext().ensureActive(); check(epoch.get() == generation)
                    try {
                        if (!File(temporary, "wgcf-account.toml").isFile) command("wgcf", listOf("register", "--accept-tos"), temporary)
                        command("wgcf", listOf("generate"), temporary)
                        val file = File(temporary, "wgcf-profile.conf")
                        check(file.isFile && file.length() <= 16384)
                        val normalized = InstallerWarpPolicy.profile(file.readText())
                        check(epoch.get() == generation)
                        writePrivate(profileFile, normalized)
                        File(temporary, "wgcf-account.toml").takeIf { it.isFile }?.let { account ->
                            check(account.length() < 65536); writePrivate(File(directory, "wgcf-account.toml"), account.readText())
                        }
                        success = true
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (attempt == 2) throw e; delay(8000) }
                }
            }
            check(success)
        } finally { temporary.deleteRecursively() }
    }
    private suspend fun connectLocked(rotation: Boolean) {
        if (!rotation && current?.process?.isAlive == true && front != null && mutable.value.phase in setOf(Phase.Connected,Phase.Connecting)) return
        retired?.let(::closeSlot); retired = null; retireJob?.cancel(); retireJob = null
        val generation = epoch.get()
        var candidate: Slot? = null
        try {
            if (!profileFile.exists()) enroll(generation)
            val profile = InstallerWarpPolicy.profile(profileFile.readText())
            if (front == null) front = try { WarpSwitchboard() } catch (_: java.net.BindException) { WarpSwitchboard(0) }
            val old = current
            mutable.value = State(if (rotation) Phase.Rotating else Phase.Connecting, old?.ip.orEmpty())
            val oldKey = old?.ip?.let { InstallerWarpPolicy.networkKey(it) }
            repeat(8) {
                currentCoroutineContext().ensureActive(); check(epoch.get() == generation)
                val endpoint = InstallerWarpPolicy.endpoints[endpointIndex++ % InstallerWarpPolicy.endpoints.size]
                val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val config = File.createTempFile("wireproxy-", ".conf", directory)
                writePrivate(config, InstallerWarpPolicy.withEndpoint(profile, endpoint, port, proxyPassword))
                val process = spawn("wireproxy", listOf("-s", "-c", config.path), directory)
                candidate = Slot(process, port, config, "")
                var ip: String? = null
                repeat(3) {
                    if (ip == null && process.isAlive) {
                        delay(1000)
                        ip = runCatching { trace(port) }.getOrNull()
                    }
                }
                if (ip != null) {
                    val key = InstallerWarpPolicy.networkKey(ip!!)
                    if (!rotation || key != oldKey) {
                        val ready = candidate!!.copy(ip = ip!!)
                        val relay = checkNotNull(front)
                        check(epoch.get()==generation)
                        relay.select(port)
                        if (runCatching { trace(relay.port) }.getOrNull() != ready.ip) {
                            old?.let { relay.select(it.port) }
                            closeSlot(ready); candidate=null
                            return@repeat
                        }
                        synchronized(this) {
                            check(epoch.get() == generation)
                            challenge()
                            current = ready; candidate = null
                            mutable.value = State(Phase.Connecting)
                            retired = old
                            if (old != null) retireJob = cleanup.launch { delay(15000); synchronized(this@LocalWarpManager) { if (retired === old) { closeSlot(old); retired = null } } }
                        }
                        return
                    }
                }
                closeSlot(candidate!!); candidate = null
            }
            error("Nenhum endpoint WARP forneceu uma rota válida e diferente")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutable.value = State(Phase.Failed, current?.ip.orEmpty(), if (current == null) "connect" else "rotation")
            if (current == null) { front?.close(); front = null }
            throw e
        } finally { candidate?.let(::closeSlot) }
    }
    private fun trace(port: Int): String {
        val client = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS)
            .followRedirects(false).proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null else response.request.newBuilder()
                    .header("Proxy-Authorization", okhttp3.Credentials.basic("opencode", proxyPassword)).build()
            }.build()
        try {
            return client.newCall(Request.Builder().url("https://www.cloudflare.com/cdn-cgi/trace").build()).execute().use { response ->
                check(response.isSuccessful)
                val bytes = response.body?.byteStream()?.readUpToCompat(8193) ?: error("trace missing")
                check(bytes.size <= 8192)
                val fields = bytes.toString(Charsets.UTF_8).lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                check(fields["warp"] in setOf("on", "plus"))
                fields.getValue("ip").also { InstallerWarpPolicy.networkKey(it) }
            }
        } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
    }
    private fun closeSlot(slot: Slot) {
        slot.process.destroy(); if (slot.process.isAlive) slot.process.destroyForcibly()
        processes.remove(slot.process); slot.config.delete()
    }
    private fun spawn(tool: String, args: List<String>, cwd: File): Process {
        val process = ProcessBuilder(listOf(binary.getValue(tool).path) + args).directory(cwd).redirectErrorStream(true).redirectOutput(File("/dev/null")).apply {
            environment().clear()
            environment().putAll(mapOf("HOME" to cwd.path, "TMPDIR" to context.cacheDir.path, "PATH" to "/system/bin", "ANDROID_ROOT" to "/system", "ANDROID_DATA" to "/data", "GOMAXPROCS" to "2", "GOMEMLIMIT" to "48MiB", "GOGC" to "75"))
        }.start()
        processes.add(process); return process
    }
    private suspend fun command(tool: String, args: List<String>, cwd: File) {
        val process = spawn(tool, args, cwd)
        try {
            val exit = withTimeout(90000) { runInterruptible(Dispatchers.IO) { process.waitFor() } }
            check(exit == 0) { "$tool falhou (exit=$exit); verifique conectividade ou importe seu perfil WARP" }
        } finally { if (process.isAlive) process.destroyForcibly(); processes.remove(process) }
    }
    private fun executable(name: String): File {
        val manifest = Properties().apply { context.assets.open("standalone/runtime-${ai.opencode.app.BuildConfig.STANDALONE_ABI}.properties").use { load(it) } }
        val file = File(context.applicationInfo.nativeLibraryDir, name)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val bytes = ByteArray(65536); while (true) { val n = input.read(bytes); if (n < 0) break; digest.update(bytes, 0, n) } }
        check(file.canExecute() && digest.digest().joinToString("") { "%02x".format(it) } == manifest.getProperty(name)) { "WARP runtime integrity failure" }
        return file
    }
    private fun writePrivate(file: File, value: String) {
        val temporary = File.createTempFile("warp-", ".tmp", file.parentFile)
        try {
            android.system.Os.chmod(temporary.path, 384)
            java.io.FileOutputStream(temporary).use { it.write(value.toByteArray()); it.fd.sync() }
            android.system.Os.rename(temporary.path, file.path)
        } finally { temporary.delete() }
    }
    companion object Key : DependencyKey<LocalWarpManager> {
        override val liveValue get() = LocalWarpManager(dependency(AppContext))
        override val testValue get(): LocalWarpManager = error("WARP is disabled in JVM tests")
    }
}
