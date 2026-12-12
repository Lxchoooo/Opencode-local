package ai.opencode.feature.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Lazily instantiated, local voices only. Engines without range events resume at a chunk boundary. */
private class ChatReader(private val context: Context) {
    private var engine: TextToSpeech? = null
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var utterance = 0
    private var content = ""
    private var offset = 0
    private var end = 0
    private var start = 0
    var rate by mutableFloatStateOf(1f)
    var status by mutableIntStateOf(0)
    var current by mutableStateOf("")

    fun read(id: String,text: String) {
        stop()
        if (text.isBlank()) return
        current = id
        content = text
        status = R.string.reader_loading
        val token = generation
        try {
            engine = TextToSpeech(context) { code ->
                main.post {
                    if (token != generation) return@post
                    val tts = engine ?: return@post
                    val voice = runCatching { tts.voices?.firstOrNull { !it.isNetworkConnectionRequired &&
                        it.locale.language == Locale.getDefault().language && "notInstalled" !in it.features.orEmpty() } }.getOrNull()
                    if (code != TextToSpeech.SUCCESS || voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) {
                        unavailable()
                        return@post
                    }
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String) { main.post { if (valid(id)) status = R.string.reader_playing } }
                        override fun onDone(id: String) { main.post { if (valid(id)) { offset = end; play() } } }
                        @Deprecated("Android compatibility")
                        override fun onError(id: String) { main.post { if (valid(id)) unavailable() } }
                        override fun onRangeStart(id: String, from: Int, to: Int, frame: Int) {
                            main.post { if (valid(id)) offset = (start + from).coerceIn(start,end) }
                        }
                        private fun valid(id: String) = generation == token && id == utterance.toString()
                    })
                    play()
                }
            }
        } catch (_: Exception) { unavailable() }
    }

    private fun unavailable() { stop(); status = R.string.reader_unavailable }
    fun pause() { utterance++; engine?.stop(); status = R.string.reader_paused }
    fun play() {
        val tts = engine ?: return
        if (offset >= content.length) { stop(); return }
        start = offset
        end = minOf(content.length, start + minOf(800,TextToSpeech.getMaxSpeechInputLength()))
        if (end < content.length) {
            val space = content.lastIndexOf(' ',end-1)
            if (space > start + 300) end = space + 1
            if (content[end-1].isHighSurrogate()) end--
        }
        tts.setSpeechRate(rate)
        status = R.string.reader_loading
        utterance++
        if (tts.speak(content.substring(start,end),TextToSpeech.QUEUE_FLUSH,null,utterance.toString()) == TextToSpeech.ERROR) unavailable()
    }
    fun stop() {
        generation++
        engine?.stop()
        engine?.shutdown()
        engine = null
        current = ""
        content = ""
        status = 0
        offset = 0
    }
}

@Composable
internal fun ReaderControls(id: String, text: String) {
    val context = LocalContext.current.applicationContext
    val reader = remember { ChatReader(context) }
    DisposableEffect(id,text) { onDispose { reader.stop() } }
    if (reader.status != 0) Text(stringResource(reader.status))
    Row {
        if (reader.current.isEmpty()) {
            TextButton(onClick = { reader.read(id,text) }) { Text(stringResource(R.string.reader_start)) }
        } else {
            if (reader.status == R.string.reader_playing) TextButton(onClick = { reader.pause() }) { Text(stringResource(R.string.reader_pause)) }
            if (reader.status == R.string.reader_paused) TextButton(onClick = { reader.play() }) { Text(stringResource(R.string.reader_resume)) }
            TextButton(onClick = { reader.stop() }) { Text(stringResource(R.string.reader_stop)) }
        }
        TextButton(onClick = {
            reader.rate = if (reader.rate >= 2f) .75f else reader.rate + .25f
            if (reader.status == R.string.reader_playing) { reader.pause();reader.play() }
        }) { Text("${reader.rate}×") }
    }
}
