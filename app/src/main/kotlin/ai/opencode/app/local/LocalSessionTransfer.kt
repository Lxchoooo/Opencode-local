package ai.opencode.app.local

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Bound both directions of the local JSON transfer without buffering the export. */
internal object LocalSessionTransfer {
    const val MaxBytes = 8 * 1024 * 1024

    class TooLarge : IOException()

    fun write(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var remaining = MaxBytes
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (count < 0) return
            if (count == 0) throw IOException("No progress reading session transfer")
            output.write(buffer, 0, count)
            remaining -= count
        }
        if (input.read() != -1) throw TooLarge()
    }
}
