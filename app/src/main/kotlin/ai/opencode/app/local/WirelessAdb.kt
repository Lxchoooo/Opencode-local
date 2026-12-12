package ai.opencode.app.local

import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.json.JSONObject
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.concurrent.TimeUnit

class WirelessAdb {
    private val mutableState = kotlinx.coroutines.flow.MutableStateFlow(false)
    val state: kotlinx.coroutines.flow.StateFlow<Boolean> get() = mutableState
    val connected: Boolean get() = (manager?.isConnected == true).also { mutableState.value = it }
    @Volatile var lastPort: Int = 0; private set
    private val mutex get() = operationMutex
    @Volatile private var manager: AbsAdbConnectionManager? = null
    private val connectionEpoch = java.util.concurrent.atomic.AtomicInteger()
    private val identity get() = shared(IDENTITY)
    private val peer get() = shared(PEER)
    private val serverKey get() = shared(SERVER_KEY)
    data class TrustRequest(val port: Int, val fingerprint: String, val changed: Boolean)
    class TrustRequired(val request: TrustRequest) : Exception("Confirme a identidade da conexão ADB")
    private var pendingTrust: TrustRequest? = null

    private fun connection(): AbsAdbConnectionManager {
        manager?.let { return it }
        val saved = identity.value
        val key: PrivateKey
        val certificate: Certificate
        if (saved.isNotEmpty()) {
            val value = JSONObject(saved)
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(value.getString("key"))))
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(value.getString("certificate")).inputStream())
        } else {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=OpenCode Standalone")
            certificate = JcaX509CertificateConverter().getCertificate(JcaX509v3CertificateBuilder(
                name, BigInteger(128, java.security.SecureRandom()), Date(System.currentTimeMillis() - 60000),
                Date(System.currentTimeMillis() + 315360000000L), name, pair.public,
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private)))
            key = pair.private
            identity.set(JSONObject().put("key", Base64.getEncoder().encodeToString(key.encoded))
                .put("certificate", Base64.getEncoder().encodeToString(certificate.encoded)).toString())
        }
        return object : AbsAdbConnectionManager() {
            override fun getPrivateKey(): PrivateKey = key
            override fun getCertificate(): Certificate = certificate
            override fun getDeviceName(): String = "OpenCode Standalone"
        }.apply { setApi(Build.VERSION.SDK_INT); setTimeout(15, TimeUnit.SECONDS); setThrowOnUnauthorised(true) }.also { manager = it }
    }
    private fun freshConnection(): AbsAdbConnectionManager {
        disconnect()
        return connection()
    }

    suspend fun pair(port: Int, code: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(port in 1..65535 && code.matches(Regex("[0-9]{6}")))
            val connection = freshConnection()
            AdbPeerTrust.candidate = ""
            AdbPeerTrust.pairing = true
            try {
                val paired = connection.pair("127.0.0.1", port, code)
                if (paired) {
                    check(AdbPeerTrust.candidate.isNotEmpty())
                    peer.set(AdbPeerTrust.candidate)
                    serverKey.set("")
                    pendingTrust = null
                }
                paired
            } finally { AdbPeerTrust.pairing = false; AdbPeerTrust.candidate = "" }
        }
    }
    suspend fun connect(port: Int): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(port in 1..65535)
            check(peer.value.isNotEmpty()) { "Faça o pareamento por código primeiro" }
            connectLocked(port, serverKey.value)
        }
    }
    suspend fun approveAndConnect(request: TrustRequest): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(pendingTrust == request && request.fingerprint.matches(Regex("[0-9a-f]{64}")))
            val connected = connectLocked(request.port, request.fingerprint)
            if (connected) { serverKey.set(request.fingerprint); pendingTrust = null }
            connected
        }
    }
    private fun connectLocked(port: Int, expectedKey: String): Boolean {
        val client = freshConnection()
        val epoch = connectionEpoch.get()
        AdbPeerTrust.pairing = false
        AdbPeerTrust.expected = expectedKey
        AdbPeerTrust.connectionCandidate = ""
        try {
            val connected = client.connect("127.0.0.1", port)
            if (epoch != connectionEpoch.get()) { runCatching { client.disconnect() }; return false }
            if (!connected) disconnect()
            mutableState.value = connected && manager === client
            if (connected) lastPort = port
            return connected && manager === client
        } catch (e: Exception) {
            runCatching { client.disconnect() }
            disconnect()
            val fingerprint = AdbPeerTrust.connectionCandidate
            if (fingerprint.isNotEmpty()) {
                val request = TrustRequest(port, fingerprint, expectedKey.isNotEmpty())
                pendingTrust = request
                throw TrustRequired(request)
            }
            throw e
        } finally { AdbPeerTrust.connectionCandidate = "" }
    }
    fun forget() {
        disconnect()
        serverKey.set(""); peer.set(""); pendingTrust = null
    }
    suspend fun identity(): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            connection().openStream("shell:id").use { stream ->
                stream.openInputStream().use { input ->
                    val bytes = ByteArray(4096); val count = input.read(bytes)
                    if (count < 0) "" else String(bytes, 0, count)
                }
            }
        }
    }
    val generation: Int get() = connectionEpoch.get()
    suspend fun verifyRoot(): Int {
        val epoch = generation
        val uid = shell("id -u", epoch).trim()
        check(uid == "0" || (uid == "2000" && shell("su -c 'id -u'", epoch).trim() == "0")) { "ADB não obteve UID 0" }
        check(epoch == generation && connected)
        return epoch
    }
    suspend fun rootCommand(command: String, allowed: () -> Boolean): String {
        require(command.isNotBlank() && command.length <= 4096 && command.indexOf(0.toChar()) < 0)
        val epoch = generation
        val uid = shell("id -u", epoch).trim()
        check(uid == "0" || uid == "2000") { "UID do ADB inesperado" }
        val checked = """[ "$(id -u)" = 0 ] || { echo "Root indisponível" >&2; exit 126; }
$command"""
        val actual = if (uid == "0") checked else "su -c '" + checked.replace("'", "'\\''") + "'"
        return shell(actual, epoch, allowed)
    }
    suspend fun shell(command: String, epoch: Int = generation, allowed: () -> Boolean = { true }): String = withContext(Dispatchers.IO) {
        val stream = mutex.withLock {
            check(connected) { "ADB desconectado" }
            require(command.isNotBlank() && command.length <= 4096 && !command.contains('\u0000'))
            check(epoch == generation && allowed()) { "Sessão ADB ou permissão alterada" }
            connection().openStream("shell:$command")
        }
        try {
            require(command.isNotBlank() && command.length <= 4096 && !command.contains('\u0000'))
            stream.use { stream ->
                val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
                val deadline = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { runnable -> Thread(runnable, "adb-command-deadline").apply { isDaemon = true } }
                val timeout = deadline.schedule({ timedOut.set(true); runCatching { stream.close() } }, 30, TimeUnit.SECONDS)
                try {
                stream.openInputStream().use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val bytes = ByteArray(4096)
                    var truncated = false
                    while (true) {
                        val n = input.read(bytes)
                        if (n < 0) break
                        val keep = minOf(n, 65536 - output.size())
                        if (keep > 0) output.write(bytes, 0, keep)
                        if (keep < n) truncated = true
                    }
                    check(!timedOut.get()) { "ADB: tempo limite de 30 s; resultado incompleto" }
                    output.toString("UTF-8") + if (truncated) "\n[limite de saída de 64 KiB atingido]" else ""
                }
                } finally { timeout.cancel(false); deadline.shutdownNow() }
            }
        } finally { runCatching { stream.close() } }
    }
    fun disconnect() { connectionEpoch.incrementAndGet(); mutableState.value = false; val previous = manager; manager = null; runCatching { previous?.disconnect() } }
    companion object Key : ai.opencode.core.dependencies.DependencyKey<WirelessAdb> {
        override val liveValue get() = WirelessAdb()
        override val testValue get() = WirelessAdb()
        private val operationMutex = Mutex()
        private val IDENTITY = SharedKey.keychain("standalone-adb-identity-v1", "")
        private val PEER = SharedKey.keychain("standalone-adb-peer-v1", "")
        private val SERVER_KEY = SharedKey.keychain("standalone-adb-server-spki-v2", "")
    }
}
