package app.shkriuss.feature.drive

import android.database.SQLException
import android.os.CancellationSignal
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.PickedFileProblem
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.PickedFileWritten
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Why a file was not added (docs/apps/drive/spec.md, "Adding files", point 10). */
enum class AddProblem {
    /** "Larger than 4 GB." */
    TOO_LARGE,

    /** "Not enough room. Drive keeps 500 MB of the phone free." */
    NO_ROOM,

    /** "It came incomplete. Try again." */
    INCOMPLETE,

    /** "Could not be read. Pick it again." */
    NOT_READ,

    /** "Could not be saved. The phone may be full." */
    NOT_STORED,

    /** "Drive keeps 50,000 files." */
    TOO_MANY,

    /** No file can be added until the recovery key is entered: "Drive cannot open its files now. Open Recovery key in Settings." */
    KEYS_NOT_USABLE,
}

/** A file that was not added, in the dialog that **Show** opens. Nothing of it is stored. */
data class NotAdded(
    /** Its name, as it would have been stored. */
    val name: String,
    /** Why. */
    val problem: AddProblem,
)

/** The file that is being added now: "Adding 3 of 12". */
data class FileBeingAdded(
    /** Its number among the files that Drive was asked to add, from 1. */
    val number: Int,
    /** Its name, or empty until the storage app has said it. */
    val name: String = "",
    /** The size that the storage app gave, for the progress bar, or null. */
    val size: Long? = null,
    /** How many bytes are written. */
    val written: Long = 0,
)

/**
 * The line of adding, above the list in every folder (docs/apps/drive/spec.md,
 * "The line of adding"). It goes by itself once all files were added and
 * the database was flushed. Else it stays until **Close**.
 */
data class Adding(
    /** How many files Drive was asked to add since the line came. */
    val asked: Int = 0,
    /** How many of them are added. */
    val added: Int = 0,
    /** The file that is being added, or the last one while the database is flushed. Null once all of that ended. */
    val now: FileBeingAdded? = null,
    /** The files that were not added, for **Show**, but for those that a **Stop** dropped. */
    val notAdded: List<NotAdded> = emptyList(),
    /** How many files of a pick were too many: "Drive takes 1,000 files at a time. 200 files were not added." */
    val tooManyPicked: Int = 0,
    /** True after **Stop**: "Stopped. 3 of 12 files were added." */
    val isStopped: Boolean = false,
    /** True if the flush failed: "12 files were added, but the phone could not confirm it. Keep the originals for now." */
    val isNotConfirmed: Boolean = false,
    /** How many files Drive was adding when it stopped last time: "Some may be missing." 0 if it did not. */
    val interrupted: Int = 0,
) {
    /** True while files are added or the database is flushed after them: the line has **Stop**, and no **Close**. */
    val isRunning: Boolean get() = now != null

    /** True if the files that were asked for since the line came are not all added and flushed. */
    internal val hasNews: Boolean
        get() = notAdded.isNotEmpty() || tooManyPicked > 0 || isStopped || isNotConfirmed
}

/**
 * Adds picked files, one after the other, in the order they were picked
 * (docs/apps/drive/spec.md, "Adding files"). It lives as long as the app.
 * The files that wait are in memory only. So that the user hears of it if
 * Android stops Drive meanwhile, the phone keeps how many files were asked
 * for, from before the first one until the line goes.
 *
 * It says that files were added only once the database is flushed: the
 * user may delete the originals next.
 */
class DriveAdds(
    private val repository: DriveRepository,
    private val writer: PickedFileWriter,
    private val phone: DriveOnPhone,
    private val fileKeysUsable: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
    private val about: PickedNames,
    /** Called with how many files were added, once all of them were, and the line is gone. */
    private val allAdded: (files: Int) -> Unit,
    /** Called each time the adding ended, in whatever way: what had to wait for it goes on. */
    private val ended: suspend () -> Unit = {},
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** One picked file that waits, and the folder that was open. */
    private class Waiting(val file: PickedFile, val folderId: String)

    /** Held for each change of [waiting] with the line, never while anything is read or written. */
    private val lock = Any()
    private val waiting = ArrayDeque<Waiting>()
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
     * Call at the start of the app. If Drive stopped while it added files,
     * the line says that some may be missing. Only the first call looks:
     * from then on the number is that of this run.
     */
    suspend fun lookForInterrupted(): Unit = asking.withLock {
        if (hasLooked) return
        hasLooked = true
        val files = phone.adding()
        if (files > 0) line.update { (it ?: Adding()).copy(interrupted = files) }
    }

    /**
     * The user [picked] files while the folder [folderId] was open, or the
     * [FIRST_LEVEL]. Behind an earlier pick they wait.
     */
    fun add(picked: FilesPicked, folderId: String) {
        if (picked.files.isEmpty()) return
        val begins = synchronized(lock) {
            val wasBusy = isBusy
            waiting += picked.files.map { Waiting(it, folderId) }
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
            allAdded(last.added)
        }
        ended()
    }

    /** Ends the adding, and returns the line as it ended. It goes, unless it says something that the user must see and close. */
    private fun endLine(isFlushed: Boolean): Adding {
        val last = checkNotNull(line.value) { "It is there while files are added" }
        val end = last.copy(now = null, isNotConfirmed = last.added > 0 && !isFlushed)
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
            val end = addOne(next, signal)
            line.update { line ->
                when (end) {
                    End.Added -> line?.copy(added = line.added + 1)
                    is End.Refused -> line?.copy(notAdded = line.notAdded + NotAdded(line.now?.name.orEmpty().ifEmpty { about.noName() }, end.why))
                    End.Stopped -> line
                }
            }
        }
    }

    /** How the adding of one file ended. */
    private sealed interface End {
        data object Added : End

        data object Stopped : End

        class Refused(val why: AddProblem) : End
    }

    /** True once **Stop** was pressed for the file that got [signal]. It is true a moment before the signal itself says so. */
    private fun isStopped(signal: CancellationSignal): Boolean = stopSignal.value !== signal

    private suspend fun addOne(next: Waiting, signal: CancellationSignal): End {
        // The next file starts only while Drive is on the screen and not locked. A Stop ends the wait too.
        combine(fileKeysUsable, stopSignal) { usable, current -> usable || current !== signal }.first { it }
        if (isStopped(signal)) return End.Stopped
        val facts = writer.facts(next.file, signal)
        val record = recordOf(facts, next.folderId)
        line.update { it?.copy(now = it.now?.copy(name = record.name, size = facts.size)) }
        // The phone may have refused the number when the file was picked. Without it nobody would hear of a stop of Drive.
        if (!keepAsked()) return End.Refused(AddProblem.NOT_STORED)
        return try {
            if (repository.isFull()) return End.Refused(AddProblem.TOO_MANY)
            val end = writer.write(next.file, facts.size, signal) { written -> line.update { it?.copy(now = it.now?.copy(written = written)) } }
            when (end) {
                PickedFileWritten.Stopped -> End.Stopped
                is PickedFileWritten.Refused -> End.Refused(problemOf(end.problem))
                is PickedFileWritten.Kept -> writeRecord(end.file, record, signal)
            }
        } catch (_: SQLException) {
            End.Refused(AddProblem.NOT_STORED)
        }
    }

    /** The last step. Once the record is being written, the file is added, also if a **Stop** comes. */
    private suspend fun writeRecord(file: NewFile, record: PickedRecord, signal: CancellationSignal): End {
        var isAdded = false
        try {
            if (isStopped(signal)) return End.Stopped
            isAdded = repository.addFile(file, record)
            return if (isAdded) End.Added else End.Refused(AddProblem.TOO_MANY)
        } finally {
            if (!isAdded) repository.files.drop(file)
        }
    }

    private fun recordOf(facts: PickedFacts, folderId: String): PickedRecord {
        val name = DriveNames.ofPicked(facts.name, about.noName())
        return PickedRecord(
            folderId = folderId,
            name = name,
            mimeType = DriveTypes.ofPicked(facts.mimeType, name, about.typeOfEnding),
            // 0 is what many storage apps say when they do not know.
            modifiedAt = facts.modifiedAt?.takeIf { it > 0 && RecordTimes.allows(it) },
        )
    }

    /** Flushes the records of the added files. It is tried again twice, and not in the background: the line waits for it. */
    private suspend fun flush(): Boolean {
        if (line.value?.added == 0) return true
        for (pause in FLUSH_PAUSES) {
            if (repository.flush()) return true
            wait(pause)
        }
        return repository.flush()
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

/** What Drive needs to name a picked file and its type when the storage app says nothing useful. */
class PickedNames(
    /** The name of a file that has none, in the language of the phone: "File". */
    val noName: () -> String,
    /** The type that Android's own list has for the ending of a name, without its dot. */
    val typeOfEnding: (ending: String) -> String?,
)
