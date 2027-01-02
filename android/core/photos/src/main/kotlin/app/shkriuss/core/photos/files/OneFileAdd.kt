package app.shkriuss.core.photos.files

import android.database.SQLException
import android.os.CancellationSignal
import android.os.OperationCanceledException
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How the adding of one file ended ([OneFileAdd.add]). */
sealed interface FileAdded {
    /** Its record is written. */
    data object Added : FileAdded

    /** The app has this very file already ([Looked.HereAlready]). */
    data object HereAlready : FileAdded

    /** The user stopped it. Nothing of it is kept. */
    data object Stopped : FileAdded

    /** It is not added, for [why]. Nothing of it is kept. */
    class Refused(val why: AddProblem) : FileAdded
}

/**
 * Adds one file to an app of large files: each of a pick, for [FileAdds],
 * and one that the app itself has, such as a photo of the camera. It lives
 * as long as the app.
 *
 * Nobody may say that a file was added, or is here already, before [flush]
 * worked: the original may be deleted next.
 */
class OneFileAdd<P, R : Any>(
    private val app: FilesToAdd<P, R>,
    private val writer: PickedFileWriter,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** Ends the writing of a file that the look of the app does not want, so that nothing of it is kept. */
    private class NotWanted(val end: FileAdded) : RuntimeException()

    /**
     * Adds [file] with [record], which the app made of its facts. [saidSize]
     * is the size that its provider gave, or null. It waits until the app may
     * use its file keys. [written] gets the bytes written so far.
     *
     * [stop] ends the adding early. [isStopped] is true from a moment before
     * [stop] is cancelled, and gives what is true now at once.
     */
    suspend fun add(
        file: PickedFile,
        saidSize: Long?,
        record: R,
        stop: CancellationSignal,
        isStopped: Flow<Boolean>,
        written: (bytes: Long) -> Unit = {},
    ): FileAdded = try {
        app.problemOf(record)?.let(FileAdded::Refused) ?: write(file, saidSize, record, stop, isStopped, written)
    } catch (_: SQLException) {
        FileAdded.Refused(AddProblem.NOT_STORED)
    }

    private suspend fun write(
        file: PickedFile,
        saidSize: Long?,
        record: R,
        stop: CancellationSignal,
        isStopped: Flow<Boolean>,
        written: (Long) -> Unit,
    ): FileAdded {
        var found = record
        val end = try {
            writer.write(file, saidSize, stop, look = { found = look(record, it, stop) }, written)
        } catch (ended: NotWanted) {
            return ended.end
        }
        return when (end) {
            PickedFileWritten.Stopped -> FileAdded.Stopped
            is PickedFileWritten.Refused -> FileAdded.Refused(problemOf(end.problem))
            is PickedFileWritten.Kept -> writeRecord(end.file, found, isStopped)
        }
    }

    /** The record of a file that is to be added. Else it throws [NotWanted]. */
    private suspend fun look(record: R, content: NewContent, stop: CancellationSignal): R =
        when (val looked = lookOf(record, content, stop)) {
            is Looked.Add -> looked.record
            // Also after a Stop: what the app wrote about the file that is here stays.
            Looked.HereAlready -> throw NotWanted(FileAdded.HereAlready)
            is Looked.Refuse -> throw NotWanted(FileAdded.Refused(looked.problem))
        }

    /**
     * What the app finds. A read that ended early must not leave this as
     * what it is, such as one that the app itself cancelled at a lock: it
     * would end the adding of all files without a word. Here it says that
     * the file could not be stored. After a **Stop** that is no news.
     */
    private suspend fun lookOf(record: R, content: NewContent, stop: CancellationSignal): Looked<R> = try {
        app.look(record, content, stop)
    } catch (ended: OperationCanceledException) {
        throw IOException(ended)
    } catch (ended: CancellationException) {
        // It is never the end of this adding: that waits for the file (NewFileWriter.write).
        throw IOException(ended)
    }

    /** The last step. Once the record is being written, the file is added, also if a **Stop** comes. */
    private suspend fun writeRecord(file: NewFile, record: R, isStopped: Flow<Boolean>): FileAdded {
        var isAdded = false
        try {
            if (isStopped.first()) return FileAdded.Stopped
            isAdded = app.write(file, record)
        } finally {
            if (!isAdded) app.drop(file)
        }
        if (!isAdded) return FileAdded.Refused(AddProblem.TOO_MANY)
        finish(file, record, isStopped)
        return FileAdded.Added
    }

    /** Waits for [FilesToAdd.added], in a job of its own: nothing that happens there changes that the file is added. A **Stop** ends the wait. */
    private suspend fun finish(file: NewFile, record: R, isStopped: Flow<Boolean>) {
        val isOver = MutableStateFlow(false)
        scope.launch(work) { app.added(file, record) }.invokeOnCompletion { isOver.value = true }
        combine(isOver, isStopped) { over, stopped -> over || stopped }.first { it }
    }

    /** Flushes what was written of the files. It is tried again twice, and not in the background: who says that they are added waits for it. */
    suspend fun flush(): Boolean {
        for (pause in FLUSH_PAUSES) {
            if (tryFlush()) return true
            wait(pause)
        }
        return tryFlush()
    }

    private suspend fun tryFlush(): Boolean = try {
        app.flush()
    } catch (_: SQLException) {
        false
    }

    private companion object {
        val FLUSH_PAUSES = listOf(1_000L, 5_000L)

        fun problemOf(problem: PickedFileProblem): AddProblem = when (problem) {
            PickedFileProblem.TOO_LARGE -> AddProblem.TOO_LARGE
            PickedFileProblem.NO_ROOM -> AddProblem.NO_ROOM
            PickedFileProblem.INCOMPLETE -> AddProblem.INCOMPLETE
            PickedFileProblem.NOT_READ -> AddProblem.NOT_READ
            PickedFileProblem.NOT_STORED -> AddProblem.NOT_STORED
            PickedFileProblem.KEYS_NOT_USABLE -> AddProblem.KEYS_NOT_USABLE
        }
    }
}
