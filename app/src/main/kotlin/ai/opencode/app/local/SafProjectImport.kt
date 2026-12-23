package ai.opencode.app.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Documents
import java.io.File
import java.util.UUID

class SafProjectImport(private val context: Context) {
    fun copy(tree: Uri, privateChat:Boolean=false): File {
        val roots = WorkspaceRoot(File(context.noBackupFilesDir, "standalone/projects"))
        val title = Documents.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':')
            .replace(Regex("[^a-zA-Z0-9_-]+"), "-").trim('-').take(40).ifEmpty { "import" }
        val destination = roots.project(if(privateChat) "oc-chat-"+UUID.randomUUID().toString().replace("-","") else title + "-" + UUID.randomUUID().toString().take(12))
        val seen = HashSet<String>()
        var count = 0
        var bytes = 0L
        fun walk(parent: String, directory: File, depth: Int) {
            check(depth < 32 && seen.add(parent)) { "Document tree cycle or depth limit" }
            val children = Documents.buildChildDocumentsUriUsingTree(tree, parent)
            context.contentResolver.query(children, arrayOf(Documents.Document.COLUMN_DOCUMENT_ID, Documents.Document.COLUMN_DISPLAY_NAME, Documents.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    check(++count <= 10000) { "Import file limit" }
                    val id = cursor.getString(0); val name = cursor.getString(1)
                    require(name.isNotBlank() && name !in setOf(".", "..") && !name.contains('/') && !name.contains('\\') && !name.contains('\u0000'))
                    val target = File(directory, name)
                    check(target.canonicalFile.toPath().startsWith(destination.toPath()) && !target.exists())
                    if (cursor.getString(2) == Documents.Document.MIME_TYPE_DIR) { check(target.mkdir()); walk(id, target, depth + 1) }
                    else {
                        val document = Documents.buildDocumentUriUsingTree(tree, id)
                        context.contentResolver.openInputStream(document)!!.use { input ->
                            target.outputStream().use { output ->
                                val buffer = ByteArray(65536)
                                while (true) {
                                    val n = input.read(buffer); if (n < 0) break
                                    bytes += n; check(bytes <= 256L * 1024 * 1024) { "Import byte limit" }
                                    output.write(buffer, 0, n)
                                }
                            }
                        }
                    }
                }
            } ?: error("Document provider unavailable")
        }
        try { walk(Documents.getTreeDocumentId(tree), destination, 0); return destination }
        catch (error: Throwable) { destination.deleteRecursively(); throw error }
    }
}
