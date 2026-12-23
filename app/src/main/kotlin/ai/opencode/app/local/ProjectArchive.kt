package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import android.content.Context
import android.content.pm.PackageManager
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/** Only the selected project's ordinary files. Never retain file contents in the index. */
internal class ProjectArchive(private val device: LocalDeviceSettings, val project: String) {
    private val files = device.files
    private val root = File(files.root,"projects/$project")
    private val archive = File(files.root,"private-archive/$project")
    private val index = AtomicFile(File(archive,"files.json"))
    data class Item(val path: String,val size: Long,val changed: Long,val added: Long,val sessionID:String="",val directory:String="")
    data class Snapshot(val id: String, val path: String, val at: Long, val hash: String)
    init {
        require(project.isNotBlank() && project !in setOf(".","..") && '/' !in project)
    }
    fun file(relative: String): File {
        check(device.project == project)
        require(relative.isNotBlank() && !File(relative).isAbsolute && relative.split('/').none { it in setOf("",".","..",".git") })
        val f = File(root,relative)
        require(f.canonicalFile == f && f.isFile && f.toPath().startsWith(root.toPath()))
        return f
    }
    fun list(): List<Item> {
        require(archive.canonicalFile == archive && index.baseFile.canonicalFile == index.baseFile && project == device.project)
        if (!index.baseFile.exists()) return emptyList()
        val raw = index.openRead().use { it.readUpToCompat(1048577) }
        require(raw.size <= 1048576)
        val rows = JSONArray(raw.decodeToString())
        return (0 until rows.length()).map { val row = rows.getJSONArray(it)
            Item(row.getString(0),row.getLong(1),row.getLong(2),row.getLong(3),row.optString(4,""),row.optString(5,"")) }
    }
    fun update(path: String, add: Boolean,sessionID:String="",directory:String=""): List<Item> = synchronized(lock) {
        val next = list().filterNot { it.path == path && it.directory==directory }.toMutableList()
        if (add) {
            require(directory.isEmpty() || (sessionID.isNotEmpty() && !File(path).isAbsolute))
            val file = if(directory.isEmpty()) file(path) else device.chatSource(directory,path)
            require(next.size < 256 && path.length <= 512)
            next.add(0,Item(path,file.length(),file.lastModified(),System.currentTimeMillis(),sessionID.take(256),directory))
        }
        check(archive.canonicalFile == archive)
        archive.mkdirs()
        val arr = JSONArray()
        next.forEach { arr.put(JSONArray().put(it.path).put(it.size).put(it.changed).put(it.added).put(it.sessionID).put(it.directory)) }
        val data = arr.toString().toByteArray()
        require(data.size <= 1048576)
        val stream = index.startWrite()
        try { stream.write(data); index.finishWrite(stream) } catch(e:Exception) {index.failWrite(stream);throw e}
        next
    }
    fun export(item: Item, sink: OutputStream, progress: (Long) -> Unit) {
        require(item in list())
        val source = if (item.directory.isEmpty()) file(item.path) else device.chatSource(item.directory,item.path)
        require(source.length() == item.size && source.lastModified() == item.changed)
        source.inputStream().use { input ->
            val buffer = ByteArray(65536)
            var sent = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                sent += count
                require(sent <= item.size)
                sink.write(buffer,0,count)
                progress(sent)
            }
            require(sent == item.size && source.lastModified() == item.changed)
        }
    }
    private fun text(path: String): LocalFiles.TextFile {
        file(path)
        return files.read("projects/$project/$path")
    }
    fun snapshots(): List<Snapshot> = archive.also { require(it.canonicalFile == it && project == device.project) }.listFiles().orEmpty().filter { it.extension == "snapshot" && it.isFile && it.canonicalFile == it }
        .sortedByDescending { it.lastModified() }.take(32).map {
            require(it.length() <= 65536)
            val row = JSONArray(it.readText())
            Snapshot(it.nameWithoutExtension,row.getString(0),it.lastModified(),row.getString(1))
        }
    fun take(path: String) = synchronized(lock) {
        require(snapshots().size < 32)
        val current = text(path)
        val id = UUID.randomUUID().toString()
        require(archive.canonicalFile == archive)
        archive.mkdirs()
        val blob = File(archive,"$id.txt")
        val meta = File(archive,"$id.snapshot")
        try {
            blob.writeText(current.text)
            File(archive,"$id.tmp").apply {
                writeText(JSONArray().put(path).put(current.digest).toString())
                Files.move(toPath(),meta.toPath())
            }
        } catch(e:Exception) {blob.delete(); throw e}
    }
    fun preview(snapshot: Snapshot): Pair<LocalFiles.TextFile,String> {
        val current = text(snapshot.path)
        require(snapshot in snapshots())
        val blob = File(archive,"${snapshot.id}.txt")
        require(blob.canonicalFile == blob && blob.length() <= 1048576)
        val bytes = blob.readBytes()
        require(LocalFiles.digest(bytes) == snapshot.hash)
        return current to bytes.decodeToString()
    }
    fun restore(snapshot: Snapshot, expected: String?) = synchronized(lock) {
        val (now,old) = preview(snapshot)
        require(expected != null && expected == now.digest)
        files.save(now,old)
    }
    fun applyChanges(snapshot:Snapshot,expected:String,selected:Set<Int>) = synchronized(lock) {
        require(selected.isNotEmpty())
        val (now,old)=preview(snapshot)
        require(expected==now.digest)
        val next=TextReview.compare(now.text,old).apply(selected)
        files.save(now,next)
    }
    fun remove(snapshot: Snapshot) = synchronized(lock) {
        require(snapshot in snapshots())
        check(File(archive,"${snapshot.id}.snapshot").delete())
        File(archive,"${snapshot.id}.txt").delete()
    }
    data class Node(val path:String,val directory:Boolean,val size:Long,val modified:Long)
    data class Edge(val declaration:String,val candidate:String?)

    fun page(folder:String, query:String, offset:Int, checkActive:()->Unit = {}):List<Node> {
        require(offset >= 0 && project == device.project && root.canonicalFile == root)
        val start = if (folder.isEmpty()) root else File(root,folder)
        require(start.canonicalFile == start && start.toPath().startsWith(root.toPath()) &&
            ".git" !in folder.split('/') && start.isDirectory)
        var skipped = 0
        val result = mutableListOf<Node>()
        fun visit(dir:File,depth:Int) {
            Files.newDirectoryStream(dir.toPath()).use { stream ->
                for (path in stream) {
                    checkActive()
                    if (path.fileName.toString()==".git" || Files.isSymbolicLink(path)) continue
                    val file = path.toFile()
                    if (file.canonicalFile != file) continue
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    val directory = file.isDirectory
                    if (!directory && !file.isFile) continue
                    if (file.name.contains(query,true) && skipped++ >= offset) {
                        result += Node(relative,directory,if(directory) 0 else file.length(),file.lastModified())
                    }
                    if (result.size==51) return
                    if (directory && query.isNotBlank() && depth<48) visit(file,depth+1)
                    if (result.size==51) return
                }
            }
        }
        visit(start,0)
        return result
    }

    fun edges(relative:String):List<Edge> {
        val gradle = Regex("""project\s*\(\s*["'](:[\w:-]+)["']""")
        val base = relative.substringBefore("/src/","")
        return dependencies(relative).map { declaration ->
            val module = gradle.find(declaration)?.groupValues?.get(1)?.drop(1)?.replace(':','/')
            val symbol = declaration.removePrefix("import ").trim().replace('.','/')
            val choices = when {
                module != null -> listOf("$module/build.gradle.kts","$module/build.gradle")
                declaration.startsWith("import ") -> listOf("main/kotlin","main/java","test/kotlin","test/java").flatMap { dir ->
                    listOf("kt","java").map { ext ->
                        listOf(base,"src",dir,"$symbol.$ext").filter(String::isNotEmpty).joinToString("/")
                    }
                }
                else -> emptyList()
            }
            Edge(declaration,choices.firstOrNull { runCatching { file(it) }.isSuccess })
        }
    }

    fun dependencies(relative: String): List<String> {
        val body = text(relative).text
        val pattern = Regex("""^\s*(?:import\s+([\w.]+)|(?:api|implementation|testImplementation)\s*\(.{1,180})""")
        return body.lineSequence().mapNotNull { line -> pattern.find(line.take(512))?.value?.trim() }.distinct().take(80).toList()
    }
    fun apk(context: Context, path: String): Map<String,String> {
        val file = file(path)
        require(file.extension.equals("apk",true))
        require(file.inputStream().use { it.read()==80 && it.read()==75 })
        val abis=sortedSetOf<String>()
        ZipFile(file).use { zip ->
            require(zip.size() in 1..100000 && zip.getEntry("AndroidManifest.xml")!=null)
            for(entry in zip.entries()) {
                val name=entry.name
                if(name.startsWith("lib/") && name.endsWith(".so")) {
                    val abi=name.substringAfter("lib/").substringBefore('/')
                    if(abi.length in 1..48 && abis.size<64) abis.add(abi)
                }
            }
        }
        val pkg = requireNotNull(context.packageManager.getPackageArchiveInfo(file.path,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES))
        val hashes = pkg.signingInfo?.apkContentsSigners?.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        return linkedMapOf("packageId" to pkg.packageName,"version" to "${pkg.versionName} (${pkg.longVersionCode})",
            "bytes" to file.length().toString(),"min / target SDK" to "${pkg.applicationInfo?.minSdkVersion} / ${pkg.applicationInfo?.targetSdkVersion}",
            "ABIs" to abis.joinToString(), "SHA-256 · certificate" to hashes?.joinToString().orEmpty(),
            "permissions" to pkg.requestedPermissions.orEmpty().sorted().joinToString("\n").take(8192))
    }
    companion object { private val lock = Any() }
}
