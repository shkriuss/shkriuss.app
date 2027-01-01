package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import android.os.OperationCanceledException
import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.crypto.StreamLength
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Why a picked file was not written ([PickedFileWriter.write]). The app gives the words. */
enum class PickedFileProblem {
    /** It has more bytes than the app takes for one file. */
    TOO_LARGE,

    /** With it, less room would stay free on the phone than the app leaves. */
    NO_ROOM,

    /** It ended before the size that its provider gave. */
    INCOMPLETE,

    /** Its provider could not give it, or stopped giving it. */
    NOT_READ,

    /** The phone could not store it: it may be full. */
    NOT_STORED,

    /** No new file key can be sealed now, until the recovery key is entered. */
    KEYS_NOT_USABLE,
}

/** How the writing of a picked file ended ([PickedFileWriter.write]). */
sealed interface PickedFileWritten {
    /**
     * Its stream is stored, and [FileRecords] keeps it until the app writes
     * its record or drops it. A stop that came after the last byte was read
     * can end so too: whoever still lets the user stop it then looks at the
     * signal right before the record is written.
     */
    class Kept(val file: NewFile) : PickedFileWritten

    /** It is not added, for [problem]. Nothing of it is kept. */
    class Refused(val problem: PickedFileProblem) : PickedFileWritten

    /** The user stopped it. Nothing of it is kept. */
    data object Stopped : PickedFileWritten
}

/**
 * Writes a picked file of any size as a new file of the app, encrypted,
 * through [NewFileWriter] ("Adding a file" and "Room" in
 * docs/architecture/large-files.md). Only a small piece of it is in memory
 * at a time.
 *
 * The user may delete the original once the app says that the file was
 * added. So a file that ended before the size its provider gave is refused,
 * and so is one whose last read failed. Of one whose provider gave no size,
 * nobody can tell.
 */
class PickedFileWriter(
    private val records: FileRecords,
    files: FileCrypto,
    private val fileKeysUsable: Flow<Boolean>,
    fileKeys: Mutex,
    private val work: CoroutineContext,
    /** The most bytes that the app takes for one file. */
    private val mostBytes: Long,
    /** The bytes of the phone that the app leaves free. */
    private val keepFree: Long,
    /**
     * The bytes that are free now where a folder is, or 0 if Android cannot
     * tell: then nothing is added. Android could make more room from the
     * caches of other apps, but only what is free already keeps [keepFree]
     * free.
     */
    private val freeBytes: (File) -> Long = File::getUsableSpace,
) {
    private val writer = NewFileWriter(records, files, fileKeysUsable, fileKeys)

    /**
     * Writes [picked]. [saidSize] is the size that its provider gave
     * ([PickedFacts.size]), or null. [written] gets the bytes written so
     * far, on the thread that writes: it must be quick.
     *
     * It waits until the app may use its file keys, or until [stop]. Once
     * the key of the file is made, the file is finished also if the app
     * locks or leaves the screen, or if the caller is cancelled. Only [stop]
     * ends it: then its provider is no longer waited for, and nothing of the
     * file stays. Each call needs a [stop] of its own.
     *
     * One file is written at a time. A second call waits for the first, and
     * so does its [stop], which is heard once its turn comes.
     *
     * [look] may read all of the file before it is kept ([NewFileWriter.write]).
     * What it throws is thrown on, and nothing of the file is kept. But an
     * [IOException] is [PickedFileProblem.NOT_STORED]. It must listen to
     * [stop] itself: a file that was stopped meanwhile is not kept either.
     *
     * Call it in a scope that lives as long as the app, as [NewFileWriter]
     * needs it too: a caller that is cancelled never hears of the file that
     * was finished, and cannot drop it before the next start.
     */
    suspend fun write(
        picked: PickedFile,
        saidSize: Long?,
        stop: CancellationSignal,
        look: suspend (NewContent) -> Unit = {},
        written: (bytes: Long) -> Unit = {},
    ): PickedFileWritten = withContext(work) {
        var end: PickedFileWritten? = null
        while (end == null) end = tryOnce(picked, saidSize, stop, look, written)
        end
    }

    /** What the provider of [picked] says of it. Nothing once [stop] is cancelled: it is not waited for then. */
    suspend fun facts(picked: PickedFile, stop: CancellationSignal): PickedFacts = withContext(work) {
        try {
            ProviderThread(stop).use { provider -> provider.ask { picked.facts(stop) } }
        } catch (_: OperationCanceledException) {
            PickedFacts()
        }
    }

    /** One try of [write]: null if the app locked just before the key, and the file is to be tried again once it may use the keys. */
    private suspend fun tryOnce(
        picked: PickedFile,
        saidSize: Long?,
        stop: CancellationSignal,
        look: suspend (NewContent) -> Unit,
        written: (Long) -> Unit,
    ): PickedFileWritten? {
        awaitKeysOrStop(stop)
        if (stop.isCanceled) return PickedFileWritten.Stopped
        if (saidSize != null && saidSize > mostBytes) return PickedFileWritten.Refused(PickedFileProblem.TOO_LARGE)
        if (!hasRoomFor(saidSize)) return PickedFileWritten.Refused(PickedFileProblem.NO_ROOM)
        val end = try {
            writer.write(
                look = { content ->
                    look(content)
                    endIfStopped(stop)
                },
                content = { output -> copy(picked, saidSize, output, stop, written) },
            )
        } catch (refused: NotCopied) {
            return if (refused.problem == null) PickedFileWritten.Stopped else PickedFileWritten.Refused(refused.problem)
        }
        return when (end) {
            is FileWritten.Kept -> PickedFileWritten.Kept(end.file)
            FileWritten.Locked -> null
            FileWritten.KeysNotUsable -> PickedFileWritten.Refused(PickedFileProblem.KEYS_NOT_USABLE)
            FileWritten.NotStored -> PickedFileWritten.Refused(PickedFileProblem.NOT_STORED)
        }
    }

    /** Waits until the app may use its file keys, or until [stop] is cancelled: nobody has to unlock the app to stop a file. */
    private suspend fun awaitKeysOrStop(stop: CancellationSignal) {
        val isStopped = MutableStateFlow(false)
        // It is called at once if the signal is cancelled already.
        stop.setOnCancelListener { isStopped.value = true }
        try {
            merge(fileKeysUsable, isStopped).first { it }
        } finally {
            stop.setOnCancelListener(null)
        }
    }

    /**
     * Copies all of [picked] into [output]. An [IOException] that leaves it
     * is one of [output]. Whatever else ends it early is a [NotCopied].
     */
    private fun copy(picked: PickedFile, saidSize: Long?, output: OutputStream, stop: CancellationSignal, written: (Long) -> Unit) {
        // Both again, now that its turn has come: the file before it took some of the room, and the user may not want this one any more.
        endIfStopped(stop)
        if (!hasRoomFor(saidSize)) throw NotCopied(PickedFileProblem.NO_ROOM)
        ProviderThread(stop).use { provider ->
            val input = reading(stop) { provider.open(picked) }
            val count = copyAll({ buffer -> reading(stop) { provider.ask { input.read(buffer) } } }, output, written)
            if (saidSize != null && count < saidSize) throw NotCopied(PickedFileProblem.INCOMPLETE)
        }
    }

    private fun copyAll(readInto: (ByteArray) -> Int, output: OutputStream, written: (Long) -> Unit): Long {
        val buffer = ByteArray(BUFFER)
        var count = 0L
        var lookAgainAt = LOOK_EVERY
        while (true) {
            val read = readInto(buffer)
            if (read < 0) return count
            count += read
            if (count > mostBytes) throw NotCopied(PickedFileProblem.TOO_LARGE)
            if (count >= lookAgainAt) {
                lookAgainAt = count + LOOK_EVERY
                if (freeRoom() < keepFree) throw NotCopied(PickedFileProblem.NO_ROOM)
            }
            output.write(buffer, 0, read)
            written(count)
        }
    }

    /** True if [keepFree] stays free with a file of [saidSize], or with an empty one if nothing is known. */
    private fun hasRoomFor(saidSize: Long?): Boolean = freeRoom() - StreamLength.of(saidSize ?: 0) >= keepFree

    /** The folder of the streams is made with the first file. The one it is in is always there. */
    private fun freeRoom(): Long = freeBytes(checkNotNull(records.store.folder.parentFile))

    /** Asks the provider for something. It is another app, and can fail in its own way. */
    private fun <T> reading(stop: CancellationSignal, ask: () -> T): T = try {
        ask()
    } catch (_: IOException) {
        throw notRead(stop)
    } catch (_: RuntimeException) {
        throw notRead(stop)
    }

    private fun endIfStopped(stop: CancellationSignal) {
        if (stop.isCanceled) throw NotCopied(null)
    }

    /** Why the provider gave nothing: after a stop its answer does not matter. */
    private fun notRead(stop: CancellationSignal) = NotCopied(if (stop.isCanceled) null else PickedFileProblem.NOT_READ)

    /** Ends the copy of a file, for [problem], or because the user stopped it. */
    private class NotCopied(val problem: PickedFileProblem?) : RuntimeException()

    private companion object {
        const val BUFFER = 64 * 1024

        /** The free room is looked at again after so many bytes. */
        const val LOOK_EVERY = 64L * 1024 * 1024
    }
}
