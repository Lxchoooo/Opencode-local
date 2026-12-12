package ai.opencode.feature.transcript.list

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Transient navigation only. A request is never replayed in a different transcript. */
object TranscriptJump {
    data class Target(val server: String, val chat: String, val message: String)
    private val requests = MutableSharedFlow<Target>(extraBufferCapacity = 1)
    val events = requests.asSharedFlow()
    fun request(server: String, chat: String, message: String) = requests.tryEmit(Target(server,chat,message))
}
