package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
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
    wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** One picked file that waits, and what was open. */
    private class Waiting<P>(val file: PickedFile, val place: P)

    private val oneFile = OneFileAdd(app, writer, scope, work, wait)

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
            val isFlushed = line.value?.isHere == 0 || oneFile.flush()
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
            val end = addOne(next, signal).let { if (it is FileAdded.Refused && isStopped(signal)) FileAdded.Stopped else it }
            line.update { line ->
                when (end) {
                    FileAdded.Added -> line?.copy(added = line.added + 1)
                    FileAdded.HereAlready -> line?.copy(hereAlready = line.hereAlready + 1)
                    is FileAdded.Refused -> line?.copy(notAdded = line.notAdded + NotAdded(line.now?.name.orEmpty(), end.why))
                    FileAdded.Stopped -> line
                }
            }
        }
    }

    /** True once **Stop** was pressed for the file that got [signal]. It is true a moment before the signal itself says so. */
    private fun isStopped(signal: CancellationSignal): Boolean = stopSignal.value !== signal

    private suspend fun addOne(next: Waiting<P>, signal: CancellationSignal): FileAdded {
        val isStopped = stopSignal.map { it !== signal }
        // The next file starts only while the app is on the screen and not locked. A Stop ends the wait too.
        combine(fileKeysUsable, isStopped) { usable, stopped -> usable || stopped }.first { it }
        if (isStopped(signal)) return FileAdded.Stopped
        val facts = writer.facts(next.file, signal)
        if (isStopped(signal)) return FileAdded.Stopped
        val record = app.recordOf(facts, next.place)
        line.update { it?.copy(now = it.now?.copy(name = app.nameOf(record), size = facts.size)) }
        // The phone may have refused the number when the file was picked. Without it nobody would hear of a stop of the app.
        if (!keepAsked()) return FileAdded.Refused(AddProblem.NOT_STORED)
        return oneFile.add(next.file, facts.size, record, signal, isStopped) { bytes -> line.update { it?.copy(now = it.now?.copy(written = bytes)) } }
    }
}
