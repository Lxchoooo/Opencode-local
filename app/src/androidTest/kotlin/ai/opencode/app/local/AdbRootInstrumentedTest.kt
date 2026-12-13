package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdbRootInstrumentedTest {
    @Test fun pairedWifiRootWorksWithSuChatDisabledAfterSettingsClose() = runBlocking<Unit> {
        val args=InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("adbPairingFixture")=="true")
        assertTrue(android.os.Build.HARDWARE in setOf("ranchu","goldfish"))
        assertTrue(android.os.Process.myUid()!=0)
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val adb=dependency(WirelessAdb)
        val bridge=dependency(LocalDeviceBridge)
        val gates=Triple(bridge.allowAdb,bridge.allowAdbRoot,bridge.allowRoot)
        val keys=listOf("standalone-adb-identity-v1","standalone-adb-peer-v1","standalone-adb-server-spki-v2").map {SharedKey.keychain(it,"")}
        val previous=keys.map {shared(it).value}
        val monitor=instrumentation.addMonitor(LocalSettingsActivity::class.java.name,null,false)
        var activity:android.app.Activity?=null
        try {
            assertTrue(adb.pair(args.getString("pairPort")!!.toInt(),args.getString("pairCode")!!))
            val port=args.getString("connectPort")!!.toInt()
            val connected=try {adb.connect(port)} catch(trust:WirelessAdb.TrustRequired) {adb.approveAndConnect(trust.request)}
            assertTrue(connected)
            assertEquals("0",adb.shell("id -u").trim())
            assertEquals("0",adb.rootCommand("id -u") {true}.trim())
            bridge.allowAdb=true
            bridge.allowAdbRoot=true
            bridge.allowRoot=false
            val requestID=java.util.concurrent.atomic.AtomicInteger()
            suspend fun call(tool:String,command:String="id -u"):JSONObject {
                return bridge.dispatch(JSONObject().put("id",requestID.incrementAndGet()).put("method","tools/call").put("params",
                    JSONObject().put("name",tool).put("arguments",JSONObject().put("command",command)))).getJSONObject("result")
            }
            fun body(result:JSONObject)=result.getJSONArray("content").getJSONObject(0).getString("text").trim()
            val status=JSONObject(body(call("adb_status")))
            assertTrue(status.getBoolean("connected"))
            assertTrue(status.getBoolean("adbRootChatAllowed"))
            assertFalse(status.getBoolean("rootChatAllowed"))
            assertEquals("0",body(call("adb_root_shell")))
            assertTrue(call("root_shell").getBoolean("isError"))
            context.startActivity(Intent(context,LocalSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("localPage",3))
            activity=monitor.waitForActivityWithTimeout(90_000)
            assertNotNull(activity)
            instrumentation.runOnMainSync {
                androidx.core.content.ContextCompat.startForegroundService(context,Intent(context,LocalDeviceService::class.java))
            }
            delay(500)
            instrumentation.runOnMainSync {activity!!.finish()}
            activity=null
            delay(20_000)
            assertTrue(adb.connected)
            assertEquals("0",body(call("adb_root_shell")))
            val started=android.os.SystemClock.elapsedRealtime()
            val results=coroutineScope {
                (1..3).map {index -> async {
                    body(call("adb_root_shell","/system/bin/sleep 33; printf tag$index"))
                }}.awaitAll()
            }
            assertEquals(listOf("tag1","tag2","tag3"),results)
            val elapsed=android.os.SystemClock.elapsedRealtime()-started
            assertTrue(elapsed>=33_000 && elapsed<90_000)
            bridge.allowAdbRoot=false
            assertTrue(call("adb_root_shell").getBoolean("isError"))
        } finally {
            activity?.let {open -> instrumentation.runOnMainSync {open.finish()}}
            context.stopService(Intent(context,LocalDeviceService::class.java))
            adb.disconnect()
            bridge.allowAdb=gates.first;bridge.allowAdbRoot=gates.second;bridge.allowRoot=gates.third
            keys.forEachIndexed {index,key -> shared(key).set(previous[index])}
            instrumentation.removeMonitor(monitor)
        }
    }
}
