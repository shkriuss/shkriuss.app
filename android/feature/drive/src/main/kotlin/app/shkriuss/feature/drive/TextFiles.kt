package app.shkriuss.feature.drive

import android.database.SQLException
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.OpenFile
import app.shkriuss.core.photos.files.StreamReader
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/** What shows of an open text (docs/apps/drive/spec.md, "A file"). */
sealed interface FileText {
    /** The text. */
    class Shown(val pieces: TextPieces) : FileText

    /** It is larger than Drive shows. */
    data object TooLarge : FileText

    /** It could not be read. If the file is damaged or does not open any more, [FileStates] says so. */
    data object CannotShow : FileText
}

/**
 * Reads the text of a file for its view: the whole file in memory, as UTF-8
 * ("Showing a file without writing it out" in
 * docs/architecture/large-files.md). A text that is small enough to show is
 * one segment of its stream, so of a damaged one nothing shows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TextFiles(
    private val reader: StreamReader,
    private val states: FileStates,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
) {
    /**
     * The text of the file [id] of [size] bytes, or null while it loads and
     * while the file cannot be opened. It is dropped when Drive leaves the
     * screen, when it locks and when nobody collects this any more, and read
     * again when Drive is back.
     */
    fun of(id: String, size: Long): Flow<FileText?> = when {
        size > DriveLimits.MOST_BYTES_OF_A_TEXT -> flowOf(FileText.TooLarge)
        else -> fileKeysUsable.flatMapLatest { usable -> if (usable) whileItOpens(id, size) else flowOf(null) }
    }

    private fun whileItOpens(id: String, size: Long): Flow<FileText?> = states.of(id, size).transformLatest { now ->
        emit(null)
        if (now.state != FileState.READY) return@transformLatest
        val text = read(id, size)
        try {
            emit(text)
            awaitCancellation()
        } finally {
            (text as? FileText.Shown)?.pieces?.drop()
        }
    }

    private suspend fun read(id: String, size: Long): FileText = try {
        withContext(work) { reader.open(id).use { textOf(it, id, size) } }
    } catch (_: BlobException) {
        // The file or its key does not open any more: its state says why.
        states.lookAgain()
        FileText.CannotShow
    } catch (_: IOException) {
        FileText.CannotShow
    } catch (_: SQLException) {
        FileText.CannotShow
    }

    /** Reads [file], of [size] bytes. */
    private suspend fun textOf(file: OpenFile, id: String, size: Long): FileText {
        val bytes = ByteArray(size.toInt())
        var count = 0
        val isWhole = try {
            while (count < bytes.size) {
                currentCoroutineContext().ensureActive()
                val read = file.read(bytes, count, bytes.size - count)
                if (read < 0) break
                count += read
            }
            // Of another length than its record says, it is not the file that was stored.
            (count == bytes.size && file.read() < 0).also { if (!it) file.foundDamage() }
        } catch (_: BlobException) {
            false
        }
        if (!isWhole) {
            states.foundDamaged(id)
            return FileText.CannotShow
        }
        // A byte that is not UTF-8 becomes "�".
        return FileText.Shown(TextPieces(bytes.toString(Charsets.UTF_8)))
    }
}
