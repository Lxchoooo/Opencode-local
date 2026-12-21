package ai.opencode.app.local

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.dependency
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Only spill when the inline preview is full. Always drain the pipe, including after ENOSPC. */
internal object CommandCapture {
    fun read(input: InputStream, directory: () -> File = { dependency(AppContext).cacheDir }): String {
        val limit = MemoryBudget.level.value.previewBytes
        val preview = ByteArrayOutputStream()
        val tail = ByteArray(limit / 4)
        var cursor = 0
        var log: File? = null
        var sink: OutputStream? = null
        var failure = false
        val buffer = ByteArray(16384)
        var total = 0L
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                var offset = (count - tail.size).coerceAtLeast(0)
                while (offset < count) {
                    val copy = minOf(tail.size - cursor, count - offset)
                    buffer.copyInto(tail, cursor, offset, offset + copy)
                    cursor = (cursor + copy) % tail.size
                    offset += copy
                }
                val keep = minOf(count, limit - preview.size())
                if (count > keep && !failure) {
                    try {
                        if (sink == null) {
                            val root = directory()
                            check(root.usableSpace > 64L.shl(20))
                            val file = File.createTempFile("oc-command-", ".log", root)
                            log = file
                            sink = file.outputStream().buffered()
                            preview.writeTo(sink)
                        }
                        if (total % 1048576 < count) check(checkNotNull(log).usableSpace > 64L.shl(20))
                        sink.write(buffer,0,count)
                    } catch (_: Exception) { failure = true }
                }
                if (keep > 0) preview.write(buffer,0,keep)
            }
        } finally {
            try { sink?.close() } catch (_: Exception) { failure = true }
            if (failure) log?.delete()
        }
        val excerpt = if (total <= limit) preview.toString("UTF-8") else {
            val start = String(preview.toByteArray(), 0, limit - tail.size, Charsets.UTF_8)
            val end = (tail.copyOfRange(cursor, tail.size) + tail.copyOfRange(0, cursor)).toString(Charsets.UTF_8)
            "$start\n[…]\n$end"
        }
        return excerpt + when {
            failure -> "\n[Saída parcial · $total bytes recebidos · falha ao salvar o log]"
            log != null -> "\n[Prévia · $total bytes · log temporário completo em ${log.absolutePath}]"
            else -> ""
        }
    }
}
