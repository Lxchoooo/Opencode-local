package ai.opencode.feature.transcript.list

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Transient navigation only. A request is never replayed in a different transcript. */
object TranscriptJump {
    data class Target(val server: String, val chat: String, val message: String)
    private val requests = MutableSharedFlow<Target>(extraBufferCapacity = 1)
    data class Deferred(val target:Target,val requested:Long)
    private val queued=MutableStateFlow<Deferred?>(null)
    val pending=queued.asStateFlow()
    fun onOpen(server:String,chat:String,message:String) {
        queued.value=Deferred(Target(server,chat,message),System.nanoTime())
    }
    fun claim(entry:Deferred):Boolean = queued.compareAndSet(entry,null) &&
        System.nanoTime()-entry.requested in 0L..30_000_000_000L

    val events = requests.asSharedFlow()
    fun request(server: String, chat: String, message: String) = requests.tryEmit(Target(server,chat,message))
}
