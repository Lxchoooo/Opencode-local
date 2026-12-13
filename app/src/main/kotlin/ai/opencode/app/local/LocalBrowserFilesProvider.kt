package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns

class LocalBrowserFilesProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = dependency(LocalBrowserRuntime).uploadMime(uri.lastPathSegment.orEmpty())
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r")
        val file = dependency(LocalBrowserRuntime).uploadFile(uri.lastPathSegment.orEmpty())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = dependency(LocalBrowserRuntime).uploadFile(uri.lastPathSegment.orEmpty())
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(dependency(LocalBrowserRuntime).uploadName(uri.lastPathSegment.orEmpty()), file.length())) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
