package ai.opencode.core.io

fun java.io.InputStream.readUpToCompat(limit: Int): ByteArray = BoundedInput.read(this, limit)
