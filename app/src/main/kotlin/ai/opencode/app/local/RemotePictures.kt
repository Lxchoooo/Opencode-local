package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.*
import java.net.Proxy
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Accept just the one Base64 string, never construct a multi-megabyte response tree. */
internal object PictureStream {
    fun decode(input: InputStream, target: OutputStream) {
        val source = input.buffered(65536)
        val key = "\"b64_json\"".toByteArray()
        var index = 0
        var scanned = 0
        while (index < key.size) {
            val ch = source.read()
            require(ch >= 0 && scanned++ < 65536)
            index = if (key[index].toInt() == ch) index+1 else if (ch == 34) 1 else 0
        }
        fun next(): Int {
            var ch = source.read()
            while (ch in listOf(9,10,13,32)) { require(scanned++ < 65536); ch = source.read() }
            return ch
        }
        require(next() == 58 && next() == 34)
        var ended = false
        val field = object : InputStream() {
            override fun read(): Int {
                if (ended) return -1
                val n = source.read()
                require(n >= 0)
                if (n == 34) { ended = true; return -1 }
                if (n == 92) { require(source.read() == 47); return 47 }
                return n
            }
        }
        val data = Base64.getDecoder().wrap(field)
        val chunk = ByteArray(65536)
        var total = 0
        while (true) {
            val n = data.read(chunk)
            if (n == -1) break
            total += n
            require(total <= 24*1024*1024)
            target.write(chunk,0,n)
        }
        require(total > 0 && (ended || field.read() == -1))
    }
}

private suspend fun picture(device: LocalDeviceSettings, project: String, token: String, prompt: String, size: String, reference: File?, call: (Call) -> Unit): File = withContext(Dispatchers.IO) {
    val folder = device.files.resolve("projects/$project")
    check(folder.isDirectory && folder == File(device.files.root,"projects/$project").absoluteFile && folder.usableSpace > 33554432)
    val model = "gpt-image-1"
    val requestBody = if (reference == null) {
        JSONObject().put("model",model).put("prompt",prompt).put("size",size).put("n",1).toString().toRequestBody("application/json".toMediaType())
    } else {
        MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model",model)
            .addFormDataPart("prompt",prompt).addFormDataPart("size",size)
            .addFormDataPart("image","reference.png",reference.asRequestBody("image/png".toMediaType())).build()
    }
    val api = if (reference == null) "generations" else "edits"
    val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(5,TimeUnit.MINUTES).readTimeout(4,TimeUnit.MINUTES).build()
    val temp = File.createTempFile(".image-", ".part", folder)
    try {
        val request = Request.Builder().url("https://api.openai.com/v1/images/$api")
            .header("Authorization","Bearer "+token.trim()).post(requestBody).build()
        val current = http.newCall(request)
        call(current)
        ensureActive()
        current.execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            temp.outputStream().buffered().use { PictureStream.decode(response.body.byteStream(),it) }
        }
        ensureActive()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(temp.path,bounds)
        require(bounds.outMimeType == "image/png" && "${bounds.outWidth}x${bounds.outHeight}" == size)
        check(folder == folder.canonicalFile && device.project == project)
        File(folder,"image-${UUID.randomUUID()}.png").also { check(temp.renameTo(it)) }
    } finally {
        temp.delete()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }
}

@Composable
internal fun RemotePictures(device: LocalDeviceSettings, project: String) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("1024x1024") }
    var ref by remember { mutableStateOf<File?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Job?>(null) }
    val network = remember { java.util.concurrent.atomic.AtomicReference<Call>() }
    var message by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val busy = active != null
    val error = stringResource(R.string.picture_error)
    DisposableEffect(Unit) { onDispose { network.get()?.cancel(); active?.cancel(); ref?.delete() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) active = scope.launch {
            val file = File(context.cacheDir,"picture-${UUID.randomUUID()}.png")
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
                        file.outputStream().use { out ->
                            val buffer = ByteArray(65536)
                            var count = 0
                            while (true) {
                                ensureActive()
                                val n = source.read(buffer)
                                if (n < 0) break
                                count += n
                                require(count <= 16*1024*1024)
                                out.write(buffer,0,n)
                            }
                        }
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path,bounds)
                    check(bounds.outMimeType == "image/png" && bounds.outHeight > 0 && bounds.outWidth > 0)
                }
                ref?.delete()
                ref = file
                message = ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = error }
            finally { if (ref != file) file.delete(); active = null }
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        item {
            Text(stringResource(R.string.picture_note,project),style=SettingsText.summary)
            OpenCodeTextField(key,{key=it},label="OpenAI API key",enabled=!busy,singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
            OpenCodeTextField(prompt,{prompt=it.take(4000)},label="Prompt",enabled=!busy,maxLines=8)
            listOf("1024x1024","1536x1024","1024x1536").forEach { option ->
                SettingsButtonRow(title=(if (size == option) "✓ " else "") + option, enabled=!busy,onClick={size=option})
            }
            SettingsButtonRow(title=stringResource(R.string.picture_ref),enabled=!busy,onClick={picker.launch("image/png")})
            ref?.let { file -> SettingsButtonRow(title=stringResource(R.string.picture_clear,file.length()),enabled=!busy,onClick={file.delete();ref=null}) }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                SettingsButtonRow(title=stringResource(R.string.local_settings_cancel),onClick={network.get()?.cancel();active?.cancel()})
            } else SettingsButtonRow(title=stringResource(R.string.picture_review),enabled=key.isNotBlank() && prompt.isNotBlank(),onClick={confirm=true})
            if (message.isNotEmpty()) Text(message,style=SettingsText.summary)
            image?.let { Image(it.asImageBitmap(),message,modifier=Modifier.fillMaxWidth().heightIn(max=320.dp)) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest={confirm=false},
        title={Text("OpenAI · gpt-image-1")},
        text={Text(stringResource(R.string.picture_confirm,size,ref?.length() ?: 0))},
        dismissButton={ TextButton(onClick={confirm=false}){Text(stringResource(R.string.local_settings_cancel))} },
        confirmButton={ TextButton(onClick={
            confirm=false
            message=""
            val secret=key
            key=""
            active=scope.launch {
                try {
                    val file=picture(device,project,secret,prompt,size,ref,network::set)
                    message=file.path
                    image=withContext(Dispatchers.IO){ BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply { inSampleSize=4 }) }
                } catch (e: CancellationException){ throw e }
                catch (e: Exception){message=error+" "+e.message.orEmpty().takeIf { it.matches(Regex("HTTP [0-9]{3}")) }.orEmpty()}
                finally { network.set(null);active=null }
            }
        }){Text(stringResource(R.string.picture_send))} })
}
