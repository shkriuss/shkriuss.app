package app.shkriuss.drive

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/**
 * The storage app behind the system file picker of the tests. Unlike the
 * one of core/testing it says the name, the type, the size and the time of
 * a document, which Drive keeps with a file.
 */
class StorageApp : ContentProvider() {
    /** What it says of a document. [size] can be more than the document holds. */
    private class Document(val type: String, val size: Long, val modifiedAt: Long?)

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        onOpen(mode)
        return ParcelFileDescriptor.open(file(nameOf(uri)), ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor {
        val document = documents.getValue(nameOf(uri))
        val answer = listOfNotNull<Pair<String, Any>>(
            OpenableColumns.DISPLAY_NAME to nameOf(uri),
            DocumentsContract.Document.COLUMN_MIME_TYPE to document.type,
            OpenableColumns.SIZE to document.size,
            document.modifiedAt?.let { DocumentsContract.Document.COLUMN_LAST_MODIFIED to it },
        )
        return MatrixCursor(answer.map { it.first }.toTypedArray()).apply { addRow(answer.map { it.second }.toTypedArray<Any>()) }
    }

    override fun getType(uri: Uri): String = documents.getValue(nameOf(uri)).type

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, where: String?, arguments: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?): Int = 0

    companion object {
        private const val AUTHORITY = "app.shkriuss.drive.test.storage"
        private val documents = ConcurrentHashMap<String, Document>()

        /** Runs before a document is opened, with the mode it is opened in: `r` to read, `wt` to write. */
        @Volatile
        var onOpen: (mode: String) -> Unit = {}

        private val folder: File get() = File(RuntimeEnvironment.getApplication().cacheDir, "storage-app")

        private fun nameOf(uri: Uri): String = checkNotNull(uri.lastPathSegment)

        /** Sets it up, with no documents. */
        fun start() {
            documents.clear()
            onOpen = {}
            folder.deleteRecursively()
            folder.mkdirs()
            Robolectric.setupContentProvider(StorageApp::class.java, AUTHORITY)
        }

        /** Makes the document [name] with [content], of which it says [size], and returns its address. */
        fun document(
            name: String,
            content: ByteArray = ByteArray(0),
            type: String = "application/pdf",
            size: Long = content.size.toLong(),
            modifiedAt: Long? = null,
        ): Uri {
            documents[name] = Document(type, size, modifiedAt)
            file(name).writeBytes(content)
            return Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build()
        }

        /** The file behind the document [name]. */
        fun file(name: String): File = File(folder, name)
    }
}
