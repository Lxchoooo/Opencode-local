package ai.opencode.app.local

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class LocalFiles(directory: File) {
    val root: File = directory.apply { mkdirs() }.canonicalFile
    data class Entry(val relative: String, val name: String, val directory: Boolean, val bytes: Long)
    data class TextFile(val relative: String, val text: String, val digest: String?)

    fun resolve(relative: String): File {
        require(!File(relative).isAbsolute && '\u0000' !in relative)
        val target = File(root, relative).canonicalFile
        require(target.toPath().startsWith(root.toPath())) { "Caminho fora da pasta do aplicativo" }
        return target
    }

    fun list(relative: String): List<Entry> {
        val directory = resolve(relative)
        require(directory.isDirectory) { "A pasta não existe" }
        val children = directory.listFiles() ?: error("Sem permissão para listar esta pasta")
        return children.filter { runCatching { resolve(it.relativeTo(root).path) }.isSuccess }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(1000).map { Entry(it.relativeTo(root).path, it.name, it.isDirectory, it.length()) }
    }

    fun editable(relative: String): Boolean {
        val target = resolve(relative)
        val path = target.relativeTo(root).invariantSeparatorsPath
        return (path.startsWith("projects/") || path.startsWith("home/.config/opencode/")) &&
            !path.endsWith(".db") && !path.endsWith(".sqlite") && !path.endsWith("-wal") && !path.endsWith("-shm") &&
            !target.isDirectory
    }

    fun read(relative: String): TextFile {
        require(editable(relative)) { "Arquivo interno somente para consulta; bancos não são editáveis como texto" }
        val file = resolve(relative)
        if (!file.exists()) return TextFile(relative, "", null)
        require(file.length() <= MAX_TEXT_BYTES) { "O editor aceita arquivos de até 1 MiB" }
        val bytes = file.readBytes()
        require(0.toByte() !in bytes) { "Arquivo binário; não pode ser editado como texto" }
        val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return TextFile(relative, text, digest(bytes))
    }

    @Synchronized fun save(document: TextFile, text: String) {
        require(editable(document.relative))
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_TEXT_BYTES && '\u0000' !in text)
        val target = resolve(document.relative)
        require(!target.exists() || target.length() <= MAX_TEXT_BYTES) { "O arquivo foi alterado ou excede o limite do editor" }
        require((if (target.exists()) digest(target.readBytes()) else null) == document.digest) {
            "O arquivo foi alterado desde a abertura. Reabra antes de salvar."
        }
        target.parentFile!!.mkdirs()
        if (target.exists()) {
            val backups = File(root, "editor-backups").apply { mkdirs() }
            Files.copy(target.toPath(), File(backups, digest(document.relative.toByteArray()) + ".previous").toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val temporary = File.createTempFile(".edit-", ".tmp", target.parentFile)
        try {
            java.io.FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    @Synchronized fun restore(relative: String): TextFile {
        val current = read(relative)
        val backup = java.io.File(root, "editor-backups/" + digest(relative.toByteArray()) + ".previous")
        require(backup.isFile && backup.length() <= MAX_TEXT_BYTES) { "Não há versão anterior disponível" }
        val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(backup.readBytes())).toString()
        save(current, text)
        return read(relative)
    }

    fun createFolder(relative: String, name: String): String {
        require(name.matches(Regex("[\\p{L}\\p{N}_. -]{1,80}")) && name !in setOf(".", ".."))
        val parent = resolve(relative)
        val allowed = resolve("projects")
        require(parent.toPath().startsWith(allowed.toPath()))
        val target = resolve(File(parent, name).relativeTo(root).path)
        require(!target.exists() && target.mkdir()) { "Não foi possível criar a pasta; talvez já exista" }
        return target.relativeTo(root).path
    }

    companion object {
        const val MAX_TEXT_BYTES = 1048576
        fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
