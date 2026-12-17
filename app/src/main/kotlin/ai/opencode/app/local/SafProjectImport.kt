package ai.opencode.app.local

import ai.opencode.app.R
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Documents
import android.text.format.Formatter
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal class SafProjectImport(private val context: Context) {
    /**
     * A private copy from the picker grant. Import does not write to or persist a grant on the source.
     * Cancellation is cooperative between provider operations; a blocked read must return first.
     */
    suspend fun copy(tree: Uri): WorkspaceImport.Result {
        val jobContext = coroutineContext
        val resolver = context.contentResolver
        val source = object : WorkspaceImport.Source {
            override fun forEachChild(parent: String, visit: (WorkspaceImport.Entry) -> Unit) {
                val children = Documents.buildChildDocumentsUriUsingTree(tree, parent)
                val columns = arrayOf(
                    Documents.Document.COLUMN_DOCUMENT_ID,
                    Documents.Document.COLUMN_DISPLAY_NAME,
                    Documents.Document.COLUMN_MIME_TYPE,
                )
                resolver.query(children, columns, null, null, null)?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(columns[0])
                    val nameColumn = cursor.getColumnIndexOrThrow(columns[1])
                    val typeColumn = cursor.getColumnIndexOrThrow(columns[2])
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(idColumn) ?: throw WorkspaceImport.InvalidTree()
                        val name = cursor.getString(nameColumn) ?: throw WorkspaceImport.InvalidTree()
                        val type = cursor.getString(typeColumn) ?: throw WorkspaceImport.InvalidTree()
                        visit(WorkspaceImport.Entry(id, name, type == Documents.Document.MIME_TYPE_DIR))
                    }
                } ?: throw IOException("Document provider unavailable")
            }

            override fun open(id: String): InputStream {
                val document = Documents.buildDocumentUriUsingTree(tree, id)
                return resolver.openInputStream(document) ?: throw IOException("Document unavailable")
            }
        }
        return WorkspaceImport(File(context.noBackupFilesDir, "standalone"))
            .copy(source, Documents.getTreeDocumentId(tree), jobContext::ensureActive)
    }

    fun summary(result: WorkspaceImport.Result): String = context.getString(
        R.string.local_workspace_import_done,
        result.directory.path,
        context.resources.getQuantityString(R.plurals.local_workspace_files, result.files, result.files),
        context.resources.getQuantityString(R.plurals.local_workspace_folders, result.folders, result.folders),
        Formatter.formatShortFileSize(context, result.bytes),
    )

    fun error(error: Exception): String = context.getString(
        when (error) {
            is WorkspaceImport.LimitExceeded -> R.string.local_workspace_import_limit
            is WorkspaceImport.InvalidTree -> R.string.local_workspace_import_invalid
            else -> R.string.local_workspace_import_failed
        },
    )
}
