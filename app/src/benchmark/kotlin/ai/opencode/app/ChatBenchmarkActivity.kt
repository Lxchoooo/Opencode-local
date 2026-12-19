package ai.opencode.app

import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.AppearanceColorScheme
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.transcript.TranscriptConfiguration
import ai.opencode.feature.transcript.TranscriptEntry
import ai.opencode.feature.transcript.list.TranscriptList
import ai.opencode.server.model.OpenCodeJSONValue
import ai.opencode.server.model.OpenCodeToolCall
import ai.opencode.server.model.OpenCodeTranscriptItem
import android.os.Bundle
import android.os.Trace
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay

/** Renderer only. No server, provider, commands, saved messages or user input. */
class ChatBenchmarkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scenario = when (intent.getStringExtra("scenario")) {
            "pinned" -> "pinned"
            "detached" -> "detached"
            "fling" -> "fling"
            else -> return finish()
        }
        val history = buildList<OpenCodeTranscriptItem> {
            repeat(200) { turn ->
                add(OpenCodeTranscriptItem.UserText("u$turn", "Revisão $turn"))
                repeat(8) { n ->
                    val id = "t$turn-$n"
                    add(OpenCodeTranscriptItem.Tool(id, OpenCodeToolCall(
                        callID = id, name = if (n < 6) "read" else "shell",
                        status = OpenCodeToolCall.Status.Completed,
                        input = OpenCodeJSONValue.Object(mapOf("path" to OpenCodeJSONValue.Str("src/$id.kt"))),
                        output = listOf("ok"), metadata = emptyMap(),
                    )))
                }
                add(OpenCodeTranscriptItem.AssistantMarkdown("a$turn", "Teste **$turn**. " + "Texto longo. ".repeat(12)))
            }
            add(OpenCodeTranscriptItem.UserText("end", "Resumo"))
        }
        val chunk = "Olá 😃 linha de teste. ".repeat(4)
        val prefix = TranscriptEntry.build(history, isRunning = true)
        val complete = TranscriptEntry.build(history + OpenCodeTranscriptItem.AssistantMarkdown("tail", chunk.repeat(200)))
        setContent {
            OpenCodeTheme(theme = AppTheme.OpenCode, appearance = AppearanceColorScheme.Dark) {
                var step by remember { mutableIntStateOf(if (scenario == "fling") 200 else 0) }
                val entries = remember(step) {
                    if (step == 200) complete else prefix + TranscriptEntry.Single(
                        OpenCodeTranscriptItem.AssistantMarkdown("tail", chunk.repeat(step + 1), inProgress = true),
                    )
                }
                val jump = remember { booleanArrayOf(false) }
                TranscriptList(
                    configuration = TranscriptConfiguration(sessionID = "synthetic", entries = entries, isRunning = step < 200),
                    onShowsJumpButtonChanged = { jump[0] = it },
                    send = {}, modifier = Modifier.fillMaxSize(),
                )
                LaunchedEffect(Unit) {
                    delay(3000)
                    Log.i("ChatFixture", "ready $scenario")
                    delay(5000)
                    val panel = requireNotNull(window.decorView.display)
                    Log.i("ChatFixture", "supported=" + panel.supportedModes.map { it.refreshRate }.distinct())
                    val section = "ChatFixture-$scenario"
                    Trace.beginAsyncSection(section, 1)
                    try {
                        Log.i("ChatFixture", "start $scenario")
                        var away = 0
                        repeat(200) { index ->
                            if (jump[0]) away++
                            Trace.setCounter("ChatFixture-away", if (jump[0]) 1L else 0L)
                            Trace.setCounter("ChatFixture-mHz", (panel.refreshRate * 1000).toLong())
                            delay(75)
                            if (scenario != "fling") step = index + 1
                        }
                        delay(500)
                        val positionOK = when (scenario) {
                            "pinned" -> away == 0
                            "detached" -> away == 200
                            else -> away > 0
                        }
                        if (positionOK && step == 200) Log.i("ChatFixture", "done $scenario")
                    } finally {
                        Trace.endAsyncSection(section, 1)
                    }
                }
            }
        }
    }
}
