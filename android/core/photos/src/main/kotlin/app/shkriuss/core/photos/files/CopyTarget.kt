package app.shkriuss.core.photos.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.OutputStream

/**
 * Where **Save a copy** writes: the document that Android's "create
 * document" screen made. An app never deletes it, also after a copy that
 * failed: when a delete fails, Android writes the storage app's error to
 * the phone's log from the app's own process, and that error names the
 * file (docs/apps/notes/spec.md, "A write fails").
 */
interface CopyTarget {
    /** Opens the document to write, in the mode that cuts off old content. */
    fun open(): OutputStream

    /** True only if the provider says the document holds no bytes. A provider that cannot tell gives false. */
    fun isEmpty(): Boolean
}

/**
 * True if a copy that failed left this document as it was: the app never
 * [opened] it to write, and its provider did not say it is empty. Then the
 * message says nothing of it, so that it never asks the user to delete a
 * file that may be theirs.
 */
fun CopyTarget.keptAsItWas(opened: Boolean): Boolean = !opened && !isEmpty()

/** A document the "create document" screen made, written through [resolver]. */
class ChosenDocument(private val resolver: ContentResolver, private val uri: Uri) : CopyTarget {
    override fun open(): OutputStream = resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("No document to write")

    override fun isEmpty(): Boolean = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            index >= 0 && cursor.moveToFirst() && !cursor.isNull(index) && cursor.getLong(index) == 0L
        } ?: false
    } catch (_: RuntimeException) {
        // A provider that cannot answer may hold something: the document stays.
        false
    }
}

/** What **Save a copy** did ([StreamReader.saveCopy]). The app gives the words. */
enum class CopyResult {
    /** The whole file is in the document. */
    SAVED,

    /** The file is damaged, and no copy was saved: the document stays as it was. */
    DAMAGED,

    /** The file is damaged. Part of the copy, or an empty document, stays in the place the user chose: the words ask to delete it there. */
    DAMAGED_PART_LEFT,

    /** The copy could not be saved: the document stays as it was. */
    FAILED,

    /** The copy could not be saved. Part of it, or an empty document, stays in the place the user chose: the words ask to delete it there. */
    FAILED_PART_LEFT,

    /** Another copy is being saved: one copy at a time. Nothing was written. */
    BUSY,
}
