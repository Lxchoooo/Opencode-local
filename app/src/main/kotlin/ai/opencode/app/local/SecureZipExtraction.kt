package ai.opencode.app.local

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.zip.ZipInputStream

object SecureZipExtraction {
    fun extract(zip: File, destination: File, progress: (Long, Int) -> Unit): Pair<Long, Int> {
        require(!destination.exists()) { "O destino já existe" }
        require(destination.mkdirs())
        val root = destination.canonicalFile.toPath()
        var total = 0L; var entries = 0
        try {
            ZipInputStream(zip.inputStream().buffered(65536)).use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = input.nextEntry ?: break
                    require(++entries <= 200000) { "ZIP contém entradas demais" }
                    val name = entry.name
                    require(name.isNotEmpty() && '\u0000' !in name && '\\' !in name && !name.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(name)) { "Caminho inválido no ZIP" }
                    val target = File(destination, name).canonicalFile.toPath()
                    require(target.startsWith(root) && target != root) { "ZIP tentou sair do diretório de extração" }
                    if (entry.isDirectory) Files.createDirectories(target)
                    else {
                        Files.createDirectories(target.parent)
                        require(target.parent.toFile().canonicalFile.toPath().startsWith(root))
                        Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS).use { output ->
                            while (true) {
                                val count = input.read(buffer); if (count < 0) break
                                total += count
                                require(total <= 8L * 1024 * 1024 * 1024) { "ZIP expandido excede o limite de segurança de 8 GiB" }
                                require(destination.usableSpace > 32L * 1024 * 1024) { "Espaço insuficiente para extrair o ZIP" }
                                output.write(buffer, 0, count)
                                progress(total, entries)
                            }
                        }
                    }
                    input.closeEntry()
                }
            }
            require(entries > 0) { "ZIP vazio ou inválido" }
            return total to entries
        } catch (e: Exception) { destination.deleteRecursively(); throw e }
    }
}
