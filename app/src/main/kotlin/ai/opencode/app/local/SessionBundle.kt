package ai.opencode.app.local

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object SessionBundle {
    private val allowed=Regex("ses_[a-zA-Z0-9_-]{1,128}\\.json")
    private const val totalLimit=256L*1024*1024
    private const val entryLimit=32L*1024*1024
    suspend fun export(out:OutputStream, ids:List<String>, file:suspend(String)->File) {
        require(ids.size in 1..50 && ids.distinct().size==ids.size)
        ZipOutputStream(out).use { zip ->
            var total=0L
            for(id in ids) {
                currentCoroutineContext().ensureActive()
                require(allowed.matches("$id.json"))
                val src=file(id)
                try {
                    total+=src.length()
                    require(src.length() in 1..entryLimit && total<=totalLimit) { "Backup grande demais. Exporte as conversas separadamente." }
                    zip.putNextEntry(ZipEntry("$id.json"))
                    src.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                } finally { src.delete() }
            }
            zip.putNextEntry(ZipEntry("opencode-sessions-v1"))
            zip.closeEntry()
        }
    }
    suspend fun restore(input:InputStream, temp:File, validate:(File)->Unit, consume:suspend(File)->Unit) {
        val folder=java.nio.file.Files.createTempDirectory(temp.toPath(),"session-import").toFile()
        try {
            val files=linkedMapOf<String,File>()
            var total=0L
            var complete=false
            ZipInputStream(input).use { zip ->
                val buf=ByteArray(32768)
                while(true) {
                    val entry=zip.nextEntry ?: break
                    require(!complete && !entry.isDirectory)
                    if(entry.name=="opencode-sessions-v1") {
                        require(zip.read()==-1)
                        complete=true
                        continue
                    }
                    require(files.size<50 && allowed.matches(entry.name) && entry.name !in files) { "Pacote de conversas inválido." }
                    val dest=File(folder,entry.name)
                    var size=0L
                    dest.outputStream().use { sink ->
                        while(true) {
                            currentCoroutineContext().ensureActive()
                            val n=zip.read(buf)
                            if(n<0) break
                            total+=n; size+=n
                            require(size<=entryLimit && total<=totalLimit)
                            sink.write(buf,0,n)
                        }
                    }
                    require(size>0)
                    validate(dest)
                    files[entry.name]=dest
                }
            }
            require(complete && files.isNotEmpty()) { "Backup incompleto." }
            for(f in files.values) { currentCoroutineContext().ensureActive(); consume(f) }
        } finally { folder.deleteRecursively() }
    }
}
