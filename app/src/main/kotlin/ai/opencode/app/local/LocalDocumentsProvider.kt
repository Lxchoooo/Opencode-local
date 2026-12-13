package ai.opencode.app.local

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

class LocalDocumentsProvider : DocumentsProvider() {
    private val roots get(): Map<String, File> {
        val base = File(context!!.noBackupFilesDir, "standalone").canonicalFile
        return mapOf("projects" to "projects", "config" to "home/.config/opencode").mapValues { (_, relative) ->
            val file = File(base, relative).apply { mkdirs() }
            if (file.canonicalFile != file.absoluteFile) throw FileNotFoundException("Shared root must not be a symlink")
            file.canonicalFile
        }
    }
    override fun onCreate() = true
    private fun resolve(id: String): File {
        val key = id.substringBefore(':')
        val base = roots[key] ?: throw FileNotFoundException("Unknown root")
        val relative = id.substringAfter(':', "")
        if (File(relative).isAbsolute || '\u0000' in relative) throw FileNotFoundException("Invalid path")
        val target = File(base, relative).canonicalFile
        if (!target.toPath().startsWith(base.toPath())) throw FileNotFoundException("Outside shared root")
        return target
    }
    private fun id(root: String, file: File): String = root + ":" + file.canonicalFile.relativeTo(roots.getValue(root)).path
    private fun mime(file: File) = if (file.isDirectory) Document.MIME_TYPE_DIR else
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
    private fun include(cursor: MatrixCursor, documentId: String) {
        val file = resolve(documentId)
        if (!file.exists()) throw FileNotFoundException()
        val root = documentId.substringBefore(':')
        val isRoot = file == roots.getValue(root)
        val flags = (if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE) or
            (if (isRoot) 0 else Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME)
        val values = mapOf<String, Any?>(Document.COLUMN_DOCUMENT_ID to documentId,
            Document.COLUMN_DISPLAY_NAME to if (isRoot) if (root == "projects") "OpenCode · Projetos" else "OpenCode · Configuração" else file.name,
            Document.COLUMN_MIME_TYPE to mime(file), Document.COLUMN_SIZE to file.length(),
            Document.COLUMN_LAST_MODIFIED to file.lastModified(), Document.COLUMN_FLAGS to flags)
        cursor.addRow(cursor.columnNames.map { values[it] }.toTypedArray())
    }
    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_AVAILABLE_BYTES))
        for ((key, file) in roots) {
            val values = mapOf<String, Any?>(Root.COLUMN_ROOT_ID to key, Root.COLUMN_DOCUMENT_ID to "$key:",
                Root.COLUMN_TITLE to if (key == "projects") "OpenCode · Projetos" else "OpenCode · Configuração",
                Root.COLUMN_FLAGS to (Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD),
                Root.COLUMN_ICON to ai.opencode.app.R.mipmap.ic_launcher, Root.COLUMN_AVAILABLE_BYTES to file.usableSpace)
            cursor.addRow(cursor.columnNames.map { values[it] }.toTypedArray())
        }
        return cursor
    }
    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: COLUMNS).also { include(it, documentId) }
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: COLUMNS)
        val root = parentDocumentId.substringBefore(':')
        val children = resolve(parentDocumentId).listFiles() ?: throw FileNotFoundException("Cannot list directory")
        children.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name }).take(1000).forEach {
            runCatching { include(cursor, id(root, it)) }
        }
        return cursor
    }
    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = runCatching {
        parentDocumentId.substringBefore(':') == documentId.substringBefore(':') &&
            resolve(documentId) != resolve(parentDocumentId) && resolve(documentId).toPath().startsWith(resolve(parentDocumentId).toPath())
    }.getOrDefault(false)
    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(resolve(documentId), ParcelFileDescriptor.parseMode(mode))
    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        validateName(displayName)
        val parent = resolve(parentDocumentId)
        val target = File(parent, displayName)
        if (target.exists() || !(if (mimeType == Document.MIME_TYPE_DIR) target.mkdir() else target.createNewFile())) throw FileNotFoundException("Already exists or cannot create")
        return id(parentDocumentId.substringBefore(':'), target)
    }
    override fun deleteDocument(documentId: String) {
        val file = resolve(documentId)
        if (file == roots[documentId.substringBefore(':')] || !file.delete()) throw FileNotFoundException("Cannot delete root or non-empty folder")
    }
    override fun renameDocument(documentId: String, displayName: String): String {
        validateName(displayName)
        val file = resolve(documentId)
        if (file == roots[documentId.substringBefore(':')]) throw FileNotFoundException("Cannot rename root")
        val target = File(file.parentFile, displayName)
        if (target.exists() || !file.renameTo(target)) throw FileNotFoundException("Cannot rename")
        return id(documentId.substringBefore(':'), target)
    }
    private fun validateName(name: String) {
        if (name.isBlank() || name.length > 200 || name in setOf(".", "..") || '/' in name || '\\' in name || '\u0000' in name) throw FileNotFoundException("Invalid name")
    }
    companion object {
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
    }
}
