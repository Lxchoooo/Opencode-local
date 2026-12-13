package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.util.Base64

/** Opt-in only. Dedicated installation, real model, and human approval in Transfers. */
@RunWith(AndroidJUnit4::class)
class LiveDecompileTest {
    private fun parts(messages: JSONArray) = sequence {
        for (i in 0 until messages.length()) {
            val msg=messages.getJSONObject(i)
            if (msg.optString("type")!="assistant") continue
            val content=msg.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) yield(content.getJSONObject(j))
        }
    }

    @Test fun naturalLanguageThroughAndroidMcp() = runBlocking<Unit> {
        val args=InstrumentationRegistry.getArguments()
        Assume.assumeTrue(args.getString("liveToolvito")=="true")
        val model=requireNotNull(args.getString("liveModel"))
        val provider=requireNotNull(args.getString("liveProvider"))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val settings=LocalDeviceSettings(context)
        check(settings.project=="toolvito-test")
        val root=settings.files.resolve("projects/toolvito-test")
        val apk=File(root,"tiny.apk")
        check(apk.isFile && apk.canonicalFile==apk && apk.length() in 1..LocalApkLint.MAX_APK && root.listFiles()?.all { it==apk || it.name==".git" }==true)
        val sha=MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { stream ->
            val buffer=ByteArray(65536)
            while(true){
                val count=stream.read(buffer)
                if(count<0) break
                sha.update(buffer,0,count)
            }
        }
        val digest=sha.digest().joinToString("") { "%02x".format(it) }
        check(digest==(args.getString("fixtureSha256") ?: "337c8e92f9b07b277cf9cb870647662e2577a0e10a1e125eeffe343e8b675a04"))
        val bridge=dependency(LocalDeviceBridge)
        check(!bridge.allowAdb && !bridge.allowRoot && !bridge.allowAdbRoot)
        val transfers=dependency(LocalApkLint)
        val existing=transfers.state.value.map { it.id }.toSet()
        val engine=dependency(LocalEngineClient)
        check(engine.pid()==null)
        try {
            val server=engine.start()
            fun api(path:String, body:JSONObject?=null): JSONObject {
                val c=URL(server.url+"/api/"+path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    c.connectTimeout=10000
                    c.readTimeout=60000
                    c.setRequestProperty("Authorization","Basic "+Base64.getEncoder().encodeToString("opencode:${server.password}".toByteArray()))
                    if(body!=null){
                        c.requestMethod="POST"
                        c.doOutput=true
                        c.setRequestProperty("Content-Type","application/json")
                        c.outputStream.use { it.write(body.toString().toByteArray()) }
                    }
                    check(c.responseCode in 200..299) { "HTTP ${c.responseCode}" }
                    val text=c.inputStream.bufferedReader().use { it.readText() }
                    return if(text.startsWith("{")) JSONObject(text) else JSONObject()
                } finally { c.disconnect() }
            }
            val session="session/"+api("session",JSONObject()).getJSONObject("data").getString("id")+"/"
            api(session+"model",JSONObject().put("model",JSONObject().put("providerID",provider).put("id",model)))
            fun prompt(text:String) = api(session+"prompt",JSONObject().put("text",text))
            fun messages(): JSONArray {
                val list=api(session+"message").getJSONArray("data")
                val idle=list.optJSONObject(0)
                check(idle?.optString("outcome")!="failed") { "Modelo falhou: "+idle?.optJSONObject("error")?.optString("type") }
                return list
            }
            fun called(list:JSONArray,name:String,needle:String) = parts(list).any {
                val state=it.optJSONObject("state")
                it.optString("type")=="tool" && it.optString("name").endsWith(name) &&
                    state?.optString("status")=="completed" && state.toString().replace("\\/", "/").contains(needle)
            }
            prompt("Descompile o APK de teste deste projeto pelo serviço de nuvem integrado. Pare para eu confirmar o envio no aplicativo. Não use shell nem outro serviço.")
            var job:LocalApkLint.JobInfo?=null
            withTimeout(180000) {
                while(job==null){
                    delay(2000)
                    val list=messages()
                    val item=transfers.state.value.firstOrNull { it.id !in existing && it.project==root.path }
                    if(item!=null && item.stage!="preparing"){
                        check(item.stage=="awaiting_authorization" && item.sha256==digest)
                        if(called(list,"apklint_decompile",item.id)) job=item
                    }
                }
            }
            val id=requireNotNull(job).id
            val screen=instrumentation.startActivitySync(Intent(context,LocalTransfersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val finished=try {
                withTimeout(6000000) {
                    var current=transfers.state.value.first { it.id==id }
                    while(current.stage!="done"){
                        check(current.stage !in listOf("denied","failed","interrupted")) { current.stage }
                        delay(2000)
                        current=transfers.state.value.first { it.id==id }
                    }
                    current
                }
            } finally { instrumentation.runOnMainSync { screen.finish() } }
            val folder=File(finished.result).canonicalFile
            check(folder.parentFile==root)
            val java=folder.walkTopDown().single { it.name=="Fixture.java" }
            check(java.length() in 1..65536 && "add(" in java.readText())
            prompt("Consulte o estado da transferência pelo identificador. Use Read no fonte Java da classe Fixture recuperada e explique o método encontrado. Não execute comandos.")
            withTimeout(180000){
                while(true){
                    delay(2000)
                    val list=messages()
                    if(called(list,"apklint_status",finished.result) && called(list,"read","Fixture.java") &&
                        parts(list).any { it.optString("type")=="text" && "add" in it.optString("text") }) break
                }
            }
        } finally { engine.stop() }
    }
}
