package app.shkriuss.core.photos.files

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * A file that Android's "open document" screen gave, to be added to an app
 * of large files ("Adding a file" in docs/architecture/large-files.md). The
 * app keeps no lasting permission: it reads the file once.
 */
interface PickedFile {
    /**
     * What the provider says of the file. It never throws: a provider that
     * does not answer says nothing. It may not listen to [stop]: ask it
     * through [PickedFileWriter.facts], which then no longer waits.
     */
    fun facts(stop: CancellationSignal): PickedFacts

    /**
     * Opens the file to read it. Throws an [IOException], or whatever its
     * provider throws, if it cannot be read now. It may not listen to [stop].
     */
    fun open(stop: CancellationSignal): InputStream
}

/**
 * What the provider of a picked file says of it, as it says it. Nothing
 * here is checked: another app wrote it. Null where it says nothing.
 */
class PickedFacts(
    /** The name of the file, with its ending. */
    val name: String? = null,
    /** Its type, such as `application/pdf`. */
    val mimeType: String? = null,
    /** Its length in bytes. Never negative. The bytes that come count, not this. */
    val size: Long? = null,
    /** When it last changed, in milliseconds since 1970 UTC. */
    val modifiedAt: Long? = null,
)

/**
 * A document that the "open document" screen gave, read through [resolver].
 * The app has checked its address first: only one of another app's provider
 * is a document (`BackupDocuments.isFromAnotherApp`).
 */
class PickedDocument(private val resolver: ContentResolver, private val uri: Uri) : PickedFile {
    /**
     * All of it comes from one question for the columns of a document, the
     * type too: `ContentResolver.getType` writes the address of the document
     * to the phone's log when its provider fails.
     */
    override fun facts(stop: CancellationSignal): PickedFacts = try {
        resolver.query(uri, COLUMNS, null, null, null, stop)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            PickedFacts(
                name = cursor.valueOf(OpenableColumns.DISPLAY_NAME, Cursor::getString),
                mimeType = cursor.valueOf(DocumentsContract.Document.COLUMN_MIME_TYPE, Cursor::getString),
                size = cursor.valueOf(OpenableColumns.SIZE, Cursor::getLong)?.takeIf { it >= 0 },
                modifiedAt = cursor.valueOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED, Cursor::getLong),
            )
        }
    } catch (_: RuntimeException) {
        // A provider that cannot answer, or a stop.
        null
    } ?: PickedFacts()

    override fun open(stop: CancellationSignal): InputStream =
        resolver.openAssetFileDescriptor(uri, "r", stop)?.createInputStream() ?: throw FileNotFoundException("The picker gave no file")

    private fun <T> Cursor.valueOf(column: String, read: Cursor.(Int) -> T?): T? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else read(index)
    }

    private companion object {
        val COLUMNS = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            OpenableColumns.SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }
}
