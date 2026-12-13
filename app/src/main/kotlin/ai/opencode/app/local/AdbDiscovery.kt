package ai.opencode.app.local

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.NetworkInterface

class AdbDiscovery(context: Context, private val found: (String, Int) -> Unit) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    fun start() {
        stop()
        for (type in listOf("_adb-tls-pairing._tcp.", "_adb-tls-connect._tcp.")) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onServiceFound(info: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    manager.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, code: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION") val address = info.host ?: return
                            val local = address.isLoopbackAddress || NetworkInterface.getNetworkInterfaces().toList().any { network -> network.inetAddresses.toList().contains(address) }
                            if (local && info.port in 1..65535) found(type, info.port)
                        }
                    })
                }
            }
            listeners.add(listener)
            manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }
    fun stop() { listeners.forEach { runCatching { manager.stopServiceDiscovery(it) } }; listeners.clear() }
}
