package ai.opencode.app.local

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
    data class Item(val path: String,val size: Long,val changed: Long,val added: Long)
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
        val raw = index.openRead().use { it.readNBytes(1048577) }
        require(raw.size <= 1048576)
        val rows = JSONArray(raw.decodeToString())
        return (0 until rows.length()).map { val row = rows.getJSONArray(it)
            Item(row.getString(0),row.getLong(1),row.getLong(2),row.getLong(3)) }
    }
    fun update(path: String, add: Boolean): List<Item> = synchronized(lock) {
        val next = list().filterNot { it.path == path }.toMutableList()
        if (add) {
            val file = file(path)
            require(next.size < 256 && path.length <= 512)
            next.add(0,Item(path,file.length(),file.lastModified(),System.currentTimeMillis()))
        }
        check(archive.canonicalFile == archive)
        archive.mkdirs()
        val arr = JSONArray()
        next.forEach { arr.put(JSONArray().put(it.path).put(it.size).put(it.changed).put(it.added)) }
        val data = arr.toString().toByteArray()
        require(data.size <= 1048576)
        val stream = index.startWrite()
        try { stream.write(data); index.finishWrite(stream) } catch(e:Exception) {index.failWrite(stream);throw e}
        next
    }
    fun export(item: Item, sink: OutputStream, progress: (Long) -> Unit) {
        val source = file(item.path)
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
    fun dependencies(relative: String): List<String> {
        val body = text(relative).text
        val pattern = Regex("""^\s*(?:import\s+([\w.]+)|(?:api|implementation|testImplementation)\s*\(([^)]{1,180})\)?)""")
        return body.lineSequence().mapNotNull { line -> pattern.find(line.take(512))?.value?.trim() }.distinct().take(80).toList()
    }
    fun apk(context: Context, path: String): Map<String,String> {
        val file = file(path)
        require(file.extension.equals("apk",true))
        val pkg = requireNotNull(context.packageManager.getPackageArchiveInfo(file.path,
            PackageManager.PackageInfoFlags.of((PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES).toLong())))
        val abis = ZipFile(file).use { zip -> zip.entries().asSequence().filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }.map { it.name.split('/')[1] }.toSortedSet() }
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
