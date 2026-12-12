package ai.opencode.feature.transcript

import ai.opencode.core.sharing.*
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableSharedFlow

object MessageMarks {
    val flags = SharedKey.fileStorage<Map<String,Int>>(FileDirectory.Documents,"chat-marks-v1.json",emptyMap())
    val favorites = SharedKey.fileStorage<Map<String,List<String>>>(FileDirectory.Documents,"chat-project-favorites.json",emptyMap())
    fun key(vararg parts:String) = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("") { "${it.length}:$it" }.toByteArray()).joinToString("") { "%02x".format(it) }
    data class Passage(val server:String,val chat:String,val item:String,val text:String)
    val requests = MutableSharedFlow<Passage>(extraBufferCapacity=1)
    class Target(val server:String,val chat:String,val directory:String,val item:String) {
        val id = key(server,chat)+":"+item
        fun mask() = shared(flags).value[id] ?: 0
        fun toggle(bit:Int) {
            require(bit==1 || bit==2)
            val marks=shared(flags)
            marks.update { old ->
                if (id !in old && old.size>=2048) return@update old
                val next=(old[id] ?: 0) xor bit
                if (next==0) old-id else old+(id to next)
            }
            if(bit==2) shared(favorites).update { old ->
                if (mask() and 2 == 0) old-id else old+(id to listOf(key(server,directory),chat,item))
            }
        }
        fun discuss(text:String) { requests.tryEmit(Passage(server,chat,item,text.take(4096))) }
    }
    fun target(context:TranscriptRowContext,item:String?):Target? {
        return Target(context.server?.persistenceID ?: return null,context.sessionID ?: return null,
            context.directory ?: return null,item ?: return null)
    }
}
