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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Adds picked files to an app of large files, one after the other, in the
 * order they were picked ("Adding files" in docs/apps/drive/spec.md, and
 * "Adding photos and videos" in docs/apps/photos/spec.md). It lives as long
 * as the app. The files that wait are in memory only. So that the user hears
 * of it if Android stops the app meanwhile, the phone keeps how many files
 * were asked for, from before the first one until the line goes.
 *
 * It says that files were added, or are here already, only once the database
 * is flushed: the user may delete the originals next.
 */
class FileAdds<P, R : Any>(
    private val app: FilesToAdd<P, R>,
    private val writer: PickedFileWriter,
    private val phone: FilesOnPhone,
    private val fileKeysUsable: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
    /** Called with how many files were added, and how many were here already, once that is all of them, and the line is gone. */
    private val allAdded: (added: Int, hereAlready: Int) -> Unit,
    /** Called each time the adding ended, in whatever way: what had to wait for it goes on, as the trash and the move of the file keys. */
    private val ended: suspend () -> Unit,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** One picked file that waits, and what was open. */
    private class Waiting<P>(val file: PickedFile, val place: P)

    /** Held for each change of [waiting] with the line, never while anything is read or written. */
    private val lock = Any()
    private val waiting = ArrayDeque<Waiting<P>>()
    private val line = MutableStateFlow<Adding?>(null)

    /** What **Stop** cancels. Each one is used once: what is picked after a **Stop** gets the next one. */
    private val stopSignal = MutableStateFlow(CancellationSignal())

    /** Held while the phone-only number is read or written. */
    private val asking = Mutex()
    private var hasLooked = false

    /** The line of adding, or null while there is none. */
    val state: StateFlow<Adding?> = line.asStateFlow()

    /** True while files are added. */
    val isBusy: Boolean get() = line.value?.isRunning == true

    /**
     * Call at the start of the app. If it stopped while it added files, the
     * line says that some may be missing. Only the first call looks: from
     * then on the number is that of this run.
     */
    suspend fun lookForInterrupted(): Unit = asking.withLock {
        if (hasLooked) return
        hasLooked = true
        val files = phone.adding()
        if (files > 0) line.update { (it ?: Adding()).copy(interrupted = files) }
    }

    /** The user [picked] files while [place] was open. Behind an earlier pick they wait. */
    fun add(picked: FilesPicked, place: P) {
        if (picked.files.isEmpty()) return
        val begins = synchronized(lock) {
            val wasBusy = isBusy
            waiting += picked.files.map { Waiting(it, place) }
            line.update { before ->
                val line = before ?: Adding()
                line.copy(
                    asked = line.asked + picked.files.size,
                    tooManyPicked = line.tooManyPicked + picked.tooMany,
                    now = line.now ?: FileBeingAdded(number = line.asked + 1),
                )
            }
            !wasBusy
        }
        scope.launch(work) {
            // The number first: it waits neither for the files before these nor for an unlock.
            lookForInterrupted()
            keepAsked()
            if (begins) addAll()
        }
    }

    /** **Stop**: the file that is being added is not, nor are those that wait. */
    fun stop() {
        val signal = synchronized(lock) {
            if (!isBusy) return
            waiting.clear()
            line.update { it?.copy(isStopped = true) }
            stopSignal.getAndUpdate { CancellationSignal() }
        }
        signal.cancel()
    }

    /** **Close** of a line that says something. While files are added it does nothing. */
    fun close() {
        synchronized(lock) {
            if (line.value?.isRunning != false) return
            line.value = null
        }
        scope.launch(work) { keepAsked() }
    }

    /** Stores how many files the line stands for now: 0 once it is gone. False if the phone refused it. */
    private suspend fun keepAsked(): Boolean = asking.withLock { phone.keepAdding(line.value?.let { it.asked + it.interrupted } ?: 0) }

    private suspend fun addAll() {
        var last: Adding?
        do {
            addWaiting()
            val isFlushed = flush()
            // Another pick may have come while the database was flushed.
            last = synchronized(lock) { if (waiting.isEmpty()) endLine(isFlushed) else null }
        } while (last == null)
        if (!last.hasNews) {
            keepAsked()
            allAdded(last.added, last.hereAlready)
        }
        ended()
    }

    /** Ends the adding, and returns the line as it ended. It goes, unless it says something that the user must see and close. */
    private fun endLine(isFlushed: Boolean): Adding {
        val last = checkNotNull(line.value) { "It is there while files are added" }
        val end = last.copy(now = null, isNotConfirmed = last.isHere > 0 && !isFlushed)
        line.value = when {
            end.hasNews -> end
            end.interrupted > 0 -> Adding(interrupted = end.interrupted)
            else -> null
        }
        return end
    }

    private suspend fun addWaiting() {
        while (true) {
            val (next, signal) = synchronized(lock) {
                val next = waiting.removeFirstOrNull() ?: return
                line.update { it?.copy(now = FileBeingAdded(number = it.asked - waiting.size)) }
                next to stopSignal.value
            }
            // Why a file is not added is no news once the user stopped it: a provider that was stopped gave no facts to judge.
            val end = addOne(next, signal).let { if (it is End.Refused && isStopped(signal)) End.Stopped else it }
            line.update { line ->
                when (end) {
                    End.Added -> line?.copy(added = line.added + 1)
                    End.HereAlready -> line?.copy(hereAlready = line.hereAlready + 1)
                    is End.Refused -> line?.copy(notAdded = line.notAdded + NotAdded(line.now?.name.orEmpty(), end.why))
                    End.Stopped -> line
                }
            }
        }
    }

    /** How the adding of one file ended. */
    private sealed interface End {
        data object Added : End

        data object HereAlready : End

        data object Stopped : End

        class Refused(val why: AddProblem) : End
    }

    /** Ends the writing of a file that the look of the app does not want, so that nothing of it is kept. */
    private class NotWanted(val end: End) : RuntimeException()

    /** True once **Stop** was pressed for the file that got [signal]. It is true a moment before the signal itself says so. */
    private fun isStopped(signal: CancellationSignal): Boolean = stopSignal.value !== signal

    private suspend fun addOne(next: Waiting<P>, signal: CancellationSignal): End {
        // The next file starts only while the app is on the screen and not locked. A Stop ends the wait too.
        combine(fileKeysUsable, stopSignal) { usable, current -> usable || current !== signal }.first { it }
        if (isStopped(signal)) return End.Stopped
        val facts = writer.facts(next.file, signal)
        if (isStopped(signal)) return End.Stopped
        val record = app.recordOf(facts, next.place)
        line.update { it?.copy(now = it.now?.copy(name = app.nameOf(record), size = facts.size)) }
        // The phone may have refused the number when the file was picked. Without it nobody would hear of a stop of the app.
        if (!keepAsked()) return End.Refused(AddProblem.NOT_STORED)
        return try {
            app.problemOf(record)?.let { return End.Refused(it) }
            write(next.file, facts.size, record, signal)
        } catch (_: SQLException) {
            End.Refused(AddProblem.NOT_STORED)
        }
    }

    private suspend fun write(file: PickedFile, saidSize: Long?, record: R, signal: CancellationSignal): End {
        var found = record
        val written = try {
            writer.write(file, saidSize, signal, look = { found = look(record, it, signal) }) { bytes ->
                line.update { it?.copy(now = it.now?.copy(written = bytes)) }
            }
        } catch (ended: NotWanted) {
            return ended.end
        }
        return when (written) {
            PickedFileWritten.Stopped -> End.Stopped
            is PickedFileWritten.Refused -> End.Refused(problemOf(written.problem))
            is PickedFileWritten.Kept -> writeRecord(written.file, found, signal)
        }
    }

    /** The record of a file that is to be added. Else it throws [NotWanted]. */
    private suspend fun look(record: R, content: NewContent, signal: CancellationSignal): R =
        when (val looked = lookOf(record, content, signal)) {
            is Looked.Add -> looked.record
            // Also after a Stop: what the app wrote about the file that is here stays.
            Looked.HereAlready -> throw NotWanted(End.HereAlready)
            is Looked.Refuse -> throw NotWanted(End.Refused(looked.problem))
        }

    /**
     * What the app finds. A read that ended early must not leave this as
     * what it is, such as one that the app itself cancelled at a lock: it
     * would end the adding of all files without a word. Here it says that
     * the file could not be stored. After a **Stop** that is no news.
     */
    private suspend fun lookOf(record: R, content: NewContent, signal: CancellationSignal): Looked<R> = try {
        app.look(record, content, signal)
    } catch (ended: OperationCanceledException) {
        throw IOException(ended)
    } catch (ended: CancellationException) {
        // It is never the end of this adding: that waits for the file (NewFileWriter.write).
        throw IOException(ended)
    }

    /** The last step. Once the record is being written, the file is added, also if a **Stop** comes. */
    private suspend fun writeRecord(file: NewFile, record: R, signal: CancellationSignal): End {
        var isAdded = false
        try {
            if (isStopped(signal)) return End.Stopped
            isAdded = app.write(file, record)
        } finally {
            if (!isAdded) app.drop(file)
        }
        if (!isAdded) return End.Refused(AddProblem.TOO_MANY)
        finish(file, record, signal)
        return End.Added
    }

    /** Waits for [FilesToAdd.added], in a job of its own: nothing that happens there changes that the file is added. A **Stop** ends the wait. */
    private suspend fun finish(file: NewFile, record: R, signal: CancellationSignal) {
        val isOver = MutableStateFlow(false)
        scope.launch(work) { app.added(file, record) }.invokeOnCompletion { isOver.value = true }
        combine(isOver, stopSignal) { over, current -> over || current !== signal }.first { it }
    }

    /** Flushes what was written of the files. It is tried again twice, and not in the background: the line waits for it. */
    private suspend fun flush(): Boolean {
        if (line.value?.isHere == 0) return true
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
