package app.shkriuss.core.backup

import android.net.Uri
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one backup or restore of an app that runs, or whose dialog shows
 * (docs/architecture/backup-format.md, "Work that goes on").
 *
 * It lives as long as the app, not as long as a screen: Android ends the
 * screen for good when the user taps a reminder of the app, and a backup
 * that ended with it would leave a cut file and say nothing. Every screen
 * shows [step], so the next one goes on with the same dialog, behind its
 * own app lock.
 *
 * While a [step] shows, nothing else begins, also not from another screen
 * of the app. [mark] says at the next start of the app what the user was
 * not told before it stopped.
 *
 * In an app with large files, [stop] ends the work ([LargeFiles]). Its
 * dialog goes at once. The work itself ends when it next says how far it
 * is, and a storage app that does not answer can hold that up. The next
 * work waits for it.
 *
 * Call every function but [start] on the main thread. The work runs in a
 * scope of its own in [work].
 */
internal class RunningBackup(
    private val runner: BackupRunner,
    private val mark: BackupMark,
    private val access: PickedAccess,
    work: CoroutineContext,
) {
    private val scope = CoroutineScope(SupervisorJob() + work)
    private val shown = MutableStateFlow<BackupStep?>(null)

    /** The dialog that shows now, or null. */
    val step: StateFlow<BackupStep?> = shown.asStateFlow()

    /** The file picked for a restore, between the question and the restore. It is never shown. */
    @Volatile
    private var picked: Uri? = null

    /** What [close] still does. The next work waits for it, so that it never removes the mark of that one. */
    @Volatile
    private var closing: Job? = null

    /** The work that runs, or that ran last. */
    @Volatile
    private var latest: Work? = null

    /** Completed once [start] has read [mark]. Until then, no [step] can also mean that one is about to show. */
    private val markIsRead = CompletableDeferred<Unit>()

    /** Shows what the user was not told before the app stopped, if anything. It reads a file: call it off the main thread, once. */
    fun start() {
        try {
            mark.read()?.let { untold -> shown.compareAndSet(null, untold) }
        } finally {
            markIsRead.complete(Unit)
        }
    }

    /** Returns once no dialog shows, and [start] has none to show. */
    suspend fun untilNoDialogShows() {
        markIsRead.await()
        step.first { it == null }
    }

    /** Writes a backup into [to], and checks it. */
    fun write(to: Uri) = begin(null, runner.firstStep, to, writing = true) {
        mark.backupBegins()
        runner.write(to, ::show) { leftOut ->
            stopped = BackupStep.WrittenNotChecked(leftOut)
            mark.written(leftOut)
        }
    }

    /** Checks the file [from], and then asks whether to restore it. */
    fun look(from: Uri) = begin(null, runner.firstLook, from, writing = false) { runner.look(from, ::show) }

    /** **Restore** at the question: restores the file that was picked, if it still holds the backup of the question. */
    fun restore() {
        val from = picked ?: return
        val question = shown.value as? BackupStep.Question ?: return
        begin(question, runner.firstOfRestore, from, writing = false) {
            mark.restoreBegins()
            runner.restore(from, question, ::show)
        }
    }

    /** **Stop**: the work ends, if it can be stopped now, and its dialog says so at once. */
    fun stop() {
        latest?.stop()
    }

    /** The dialog that ended closes, or the question before a restore: the file is forgotten. While the app works, nothing closes. */
    fun close() {
        val ended = shown.value
        if (ended == null || ended is BackupStep.Working) return
        val question = picked
        picked = null
        // At once, as [begin] keeps it at once: the next work may be on the same document.
        question?.let(access::giveBack)
        val work = latest
        closing = scope.launch {
            mark.remove()
            // It may have been stopped before it wrote its mark.
            if (work != null && work.wasStopped()) {
                work.job?.join()
                mark.remove()
            }
        }
        shown.value = null
    }

    /**
     * Runs [run] on [document], if [now] still shows, with [first] as its
     * first dialog and what it returns as its last. The access to the
     * document is kept before this returns, while the screen of the tap is
     * there: on another thread, its end could come first.
     */
    private fun begin(now: BackupStep?, first: BackupStep, document: Uri, writing: Boolean, run: suspend Work.() -> BackupStep) {
        if (!shown.compareAndSet(now, first)) return
        val work = Work(document, stopped = if (writing) BackupStep.Stopped else BackupStep.RestoreStopped)
        synchronized(access) {
            latest = work
            access.keep(document, writing)
        }
        val closing = closing
        work.job = scope.launch {
            closing?.join()
            val ended = try {
                work.run()
            } catch (_: StoppedException) {
                null
            }
            if (ended == null || !work.ends()) return@launch giveBackAfterStop(work)
            mark.ended(ended)
            // The question goes on with the file. Every other end is done with it.
            picked = document.takeIf { ended is BackupStep.Question }
            if (picked == null) access.giveBack(document)
            shown.value = ended
        }
    }

    /** Gives the access to the document of [work], which was stopped, back, unless a later work has the same document and needs it. */
    private fun giveBackAfterStop(work: Work) = synchronized(access) {
        if (latest === work || latest?.document != work.document) access.giveBack(work.document)
    }

    /** One backup, look or restore. What touches [state] holds the lock of this. */
    private inner class Work(
        val document: Uri,
        /** What its dialog says after **Stop**. */
        @Volatile var stopped: BackupStep,
    ) {
        var state = WorkState.RUNS

        @Volatile
        var job: Job? = null

        /** Shows [step]. One that equals the step that shows, such as the same percent again, changes nothing. After **Stop** it ends the work. */
        fun show(step: BackupStep) = synchronized(this) {
            if (state == WorkState.STOPPED) throw StoppedException()
            shown.value = step
        }

        /** Shows that it was stopped, if that is possible now. */
        fun stop() = synchronized(this) {
            if (state == WorkState.RUNS && (shown.value as? BackupStep.Working)?.canStop == true) {
                state = WorkState.STOPPED
                shown.value = stopped
            }
        }

        /** The work has ended, and **Stop** comes too late from now on. False if it came before. */
        fun ends(): Boolean = synchronized(this) {
            val runs = state == WorkState.RUNS
            if (runs) state = WorkState.ENDED
            runs
        }

        /** True after **Stop**, also while the work still runs. */
        fun wasStopped(): Boolean = synchronized(this) { state == WorkState.STOPPED }
    }

    private enum class WorkState { RUNS, STOPPED, ENDED }

    /** Ends a work from inside what it tells. A [CancellationException], so no code on the way takes it for a failure. */
    private class StoppedException : CancellationException("The user stopped it")
}
