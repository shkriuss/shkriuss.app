package app.shkriuss.feature.drive

import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.StreamReader
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** The copy that is being saved, for the dialog "Saving a copy". */
data class Copying(
    /** Which copy it is since Drive started. */
    internal val number: Int,
    /** How much of it is written, in whole percent. */
    val percent: Int = 0,
)

/**
 * **Save a copy** of a file, the only way out of Drive
 * (docs/apps/drive/spec.md, "Saving a copy"): one copy at a time, with
 * **Stop**. It lives as long as the app, so a copy goes on when the screen
 * goes. The snackbar says how it ended.
 */
class DriveCopies(
    private val reader: StreamReader,
    private val states: FileStates,
    private val snackbars: DriveSnackbars,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val copy = MutableStateFlow<Copying?>(null)

    /** The copies that have not ended, the newest last. A stopped one is among them until its storage app lets go. Only the main thread uses them. */
    private val running = ArrayList<Job>()
    private var copies = 0

    /** The copy that is being saved, or null. */
    val state: StateFlow<Copying?> = copy.asStateFlow()

    /** Saves a copy of the file [id] of [size] bytes into [target]. While another one is saved, it does nothing. Call it on the main thread. */
    fun save(id: String, size: Long, target: CopyTarget) {
        val now = Copying(number = copies + 1)
        if (!copy.compareAndSet(null, now)) return
        copies++
        running.removeAll { it.isCompleted }
        val before = running.toList()
        running += scope.launch(work) {
            // A storage app can hold the end of a stopped copy up. This one waits for it under its own dialog, where Stop ends it too.
            before.joinAll()
            val result = reader.saveCopy(id, size, StoppableTarget(target, now.number)) { written -> written(now.number, written, size) }
            val isStopped = copy.getAndUpdate { if (it?.number == now.number) null else it }?.number != now.number
            if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) states.foundDamaged(id)
            if (!isStopped) snackbars.tell(DriveMessage.Copied(result))
        }
    }

    /**
     * **Stop**: the dialog goes at once, also if the storage app does not
     * answer. What is written by then stays in the document.
     */
    fun stop() {
        if (copy.getAndUpdate { null } == null) return
        running.lastOrNull()?.cancel()
        snackbars.tell(DriveMessage.CopyStopped)
    }

    private fun isStopped(number: Int): Boolean = copy.value?.number != number

    /** Shows how much of the copy [number] is [written]. After a **Stop** it ends the copy. */
    private fun written(number: Int, written: Long, size: Long) {
        // A file is never empty here: then nothing is written.
        val percent = (written * PERCENT / size.coerceAtLeast(1)).toInt().coerceAtMost(PERCENT)
        copy.update { if (it?.number == number) it.copy(percent = percent) else it }
        if (isStopped(number)) throw CancellationException("The copy was stopped")
    }

    /** A document that a stopped copy no longer opens: to open it cuts off what it held. */
    private inner class StoppableTarget(private val target: CopyTarget, private val number: Int) : CopyTarget by target {
        override fun open(): OutputStream {
            if (isStopped(number)) throw CancellationException("The copy was stopped")
            return target.open()
        }
    }

    private companion object {
        const val PERCENT = 100
    }
}
