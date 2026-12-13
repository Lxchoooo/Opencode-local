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
        val preview = ByteArrayOutputStream()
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
                val keep = minOf(count, 65536 - preview.size())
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
        return preview.toString("UTF-8") + when {
            failure -> "\n[Saída parcial · $total bytes recebidos · falha ao salvar o log]"
            log != null -> "\n[Prévia · $total bytes · log temporário completo em ${log.absolutePath}]"
            else -> ""
        }
    }
}
