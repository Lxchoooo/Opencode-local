package ai.opencode.app.local
import kotlinx.coroutines.runBlocking
import java.io.*
import java.util.zip.*
fun main() = runBlocking {
    val folder=java.nio.file.Files.createTempDirectory("bundle-test").toFile()
    try {
        val b=ByteArrayOutputStream()
        SessionBundle.export(b,listOf("ses_a","ses_b")){ id -> File(folder,id).apply{writeText(id)} }
        val got=mutableListOf<String>()
        SessionBundle.restore(b.toByteArray().inputStream(),folder,{check(it.length()>0)}) {got+=it.readText()}
        check(got==listOf("ses_a","ses_b"))
        for (name in listOf("../escape","ses_a.json","/bad","ses_x.json/sub")) {
            val bad=ByteArrayOutputStream()
            ZipOutputStream(bad).use {it.putNextEntry(ZipEntry(name));it.write(1);it.closeEntry()}
            check(runCatching{ SessionBundle.restore(bad.toByteArray().inputStream(),folder,{}) {got+="bad"} }.isFailure)
        }
        check(got.size==2 && folder.listFiles()!!.isEmpty())
        println("Bundle roundtrip + 4 invalid archives OK")
    } finally {folder.deleteRecursively()}
}
