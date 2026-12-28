package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.CannotMakeHardwareKeyException
import app.shkriuss.core.crypto.KeySetupResult
import app.shkriuss.core.crypto.KeyStatus
import app.shkriuss.core.crypto.PromptStep
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.StartOverResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the create and the enter flow share: one screen state, work on a
 * background thread, the step that keeps the recovery key on this phone,
 * and how a failure becomes what the screen says.
 *
 * The recovery key lives in this object only while the flow needs it.
 * It is never put in a saved state, so it survives a turn of the phone
 * but not the end of the screen.
 *
 * Storing can turn the app lock off: a repaired `file-key` that was
 * under the Lock key or whose first bytes could not be read, or new keys
 * after the app lock was reset. The end of the flow then says so, and
 * [onAppLockChanged] runs, on the main thread, so that the app's
 * `AppLockWatcher` knows without a notice of its own.
 */
abstract class FlowViewModel<S : Any> internal constructor(
    protected val crypto: ShkCrypto,
    private val background: CoroutineDispatcher,
    first: S,
    private val suite: SuiteApps = SuiteApps.None,
    private val onAppLockChanged: () -> Unit = {},
) : ViewModel() {
    private val screen = MutableStateFlow(first)

    /** The one state of the screen. */
    val state: StateFlow<S> = screen.asStateFlow()

    /** The recovery key the flow keeps, between storing and keeping. Set on the background thread. */
    @Volatile
    private var keeping: RecoveryKey? = null

    /** The other apps that keep the key now being kept, by name. The done screen names them unless this app surely keeps it. */
    @Volatile
    private var otherKeepers: List<String> = emptyList()

    @Volatile
    private var requests = 0

    /** True once storing the keys turned the app lock off. The end of the flow says so. */
    @Volatile
    private var appLockWentOff = false

    /**
     * Shows [next]. A failure screen has only "Done" and no way back to
     * the words, so every reference to the recovery key is dropped as it
     * shows.
     */
    protected fun show(next: S) {
        if (next is FlowFailed) dropRecoveryKey()
        screen.value = next
    }

    /** Drops every reference to the recovery key. A flow that holds one of its own drops it here too. */
    protected open fun dropRecoveryKey() {
        keeping = null
    }

    /** The screen of the flow for one of the shared steps. */
    protected abstract fun flowScreen(step: FlowStep): S

    /** Runs [work] on the background thread. A failure of the keys becomes [FlowFailed]. */
    protected fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(background) { work() }
            } catch (failed: BlobException) {
                show(flowScreen(FlowFailed(problemOf(failed))))
            } catch (_: CannotMakeHardwareKeyException) {
                show(flowScreen(FlowFailed(SecurityProblem.CANNOT_MAKE_KEY)))
            }
        }
    }

    /** After the keys are stored: notices if that turned the app lock off. [lockMayBeOn] is what [appLockMayBeOn] said before. */
    protected suspend fun noticeAppLock(lockMayBeOn: Boolean) {
        if (!lockMayBeOn || !crypto.appLockIsSurelyOff()) return
        appLockWentOff = true
        withContext(Dispatchers.Main.immediate) { onAppLockChanged() }
    }

    /** True if the screens offer to start over now. Slow when [status] allows it: it asks the other apps. */
    protected fun offersStartOver(status: KeyStatus): Boolean = status.canStartOver && crypto.offersStartOver(status, suite.keepers())

    /**
     * After the keys are stored: keep [key] on this phone, if the phone
     * can. With [askFirst], when another app keeps the same key already,
     * the user is asked first ([FlowKeepAsk]).
     */
    protected suspend fun keep(key: RecoveryKey, askFirst: Boolean = true) {
        keeping = key
        if (askFirst) {
            otherKeepers = suite.keepers().filter { it.keyId == key.keyId.toString() }.map { it.label }
            if (otherKeepers.isNotEmpty() && !crypto.setup.keepsRecoveryKey()) {
                show(flowScreen(FlowKeepAsk(otherKeepers)))
                return
            }
        }
        // The app has its keys from these words by now. A failure here is one of keeping them, and the screen says only that.
        val next = try {
            val step = crypto.setup.beginKeepRecoveryKey(key)
            if (step == null) FlowDone(keptWithNothingToDo(), appLockWentOff) else FlowKeeping(prompt = PromptRequest(++requests, step))
        } catch (_: BlobException) {
            keepingFailed()
        } catch (_: CannotMakeHardwareKeyException) {
            keepingFailed()
        }
        if (next is FlowDone) keeping = null
        show(flowScreen(next))
    }

    /** Why there was nothing to do: the phone has no screen lock, or this app keeps the key already. */
    private fun keptWithNothingToDo(): Kept = when {
        !crypto.hasScreenLock() -> Kept.NO_SCREEN_LOCK
        // The screen lock was set up a moment too late.
        doesNotKeepItsKey() -> Kept.NOT_KEPT
        // Also a kept copy that cannot be read just now: it is still kept.
        else -> Kept.KEPT
    }

    /**
     * What follows when keeping the key cannot begin now, or could not be
     * finished. Only an app that surely keeps none offers another try,
     * which can end with "This phone does not keep it." Any other app may
     * have the copy it kept before, or the new one: a write can fail at its
     * last step, when the file is in place. So its flow is done, and says
     * so, or that nobody can tell, or which other app keeps the key.
     */
    private fun keepingFailed(): FlowStep =
        endAsStored().let { if (it.kept == Kept.NOT_KEPT) FlowKeeping(note = KeepNote.FAILED) else it }

    /** The end of the flow, with what is stored now: this app keeps the key, or surely not, or nobody can tell. */
    private fun endAsStored(): FlowDone = when {
        doesNotKeepItsKey() -> FlowDone(Kept.NOT_KEPT, appLockWentOff, otherKeepers)
        crypto.setup.keepsRecoveryKey() -> FlowDone(Kept.KEPT, appLockWentOff)
        else -> FlowDone(kept = null, appLockWentOff, otherKeepers)
    }

    /** True if this app surely does not keep its own recovery key: it keeps none, or another one. */
    private fun doesNotKeepItsKey(): Boolean = crypto.setup.keepsNoRecoveryKey() || crypto.setup.keepsOtherKey()

    /** The user asks for the system prompt again, after closing it. */
    fun onKeepAgain() {
        val key = keeping ?: return
        work { keep(key, askFirst = false) }
    }

    /** Another app keeps this key already, and the user keeps it here too. */
    fun onKeepHereToo() {
        val key = keeping ?: return
        if (state.value !is FlowKeepAsk) return
        show(flowScreen(FlowWorking))
        work { keep(key, askFirst = false) }
    }

    /**
     * The user does not keep the key here: the paper copy, and the other
     * apps that keep it, if any. Also after **Keep it here too** and a
     * prompt that was closed or failed. This app can still have a copy from
     * before that could not be read when it asked, so the end says what is
     * stored.
     */
    fun onSkipKeeping() {
        keeping = null
        work { show(flowScreen(endAsStored())) }
    }

    /** How the system prompt of [request] ended. A request that is no longer shown is ignored. */
    internal fun onPromptResult(request: PromptRequest, outcome: PromptOutcome) {
        val current = (state.value as? FlowKeeping)?.prompt
        if (current == null || current.id != request.id) return
        promptEnded(request.step, outcome)
    }

    /** The step's prompt ended with [outcome]. The keeping step finishes or is thrown away. */
    private fun promptEnded(step: PromptStep<*>, outcome: PromptOutcome) {
        if (outcome != PromptOutcome.SUCCEEDED) {
            val note = when (outcome) {
                PromptOutcome.CANCELLED -> KeepNote.CANCELLED
                PromptOutcome.FAILED -> KeepNote.FAILED
                else -> null
            }
            show(flowScreen(FlowKeeping(note = note)))
            work { step.cancel() }
            return
        }
        show(flowScreen(FlowWorking))
        work {
            try {
                step.finish()
                keeping = null
                show(flowScreen(FlowDone(Kept.KEPT, appLockWentOff)))
            } catch (_: BlobException) {
                val next = keepingFailed()
                if (next is FlowDone) keeping = null
                show(flowScreen(next))
            } catch (_: IllegalStateException) {
                // The kept file changed after the step began. Nothing was written.
                show(flowScreen(FlowKeeping(note = KeepNote.FAILED)))
            }
        }
    }

    /**
     * What the screen says after storing the keys of [key] ended with
     * [failed]. Null: they are stored all the same, because the last step of
     * a write can fail with its file in place. If nobody can tell, the
     * screen says that, and to keep the words.
     */
    protected fun problemAfter(failed: BlobException, key: RecoveryKey): SecurityProblem? = when (crypto.setup.isStored(key)) {
        true -> null
        false -> problemOf(failed)
        null -> SecurityProblem.CANNOT_TELL
    }

    /** What the screen says for a result of storing the keys. Null: they are stored. */
    protected fun problemOf(result: KeySetupResult): SecurityProblem? = when (result) {
        KeySetupResult.STORED -> null
        KeySetupResult.KEY_ID_IN_USE -> SecurityProblem.KEY_ID_IN_USE
        KeySetupResult.OLDER_RECOVERY_KEY, KeySetupResult.DIFFERENT_RECOVERY_KEY -> SecurityProblem.ALREADY_SET_UP
    }

    /** What the screen says for a result of starting over. Null: the keys are stored. */
    protected fun problemOf(result: StartOverResult): SecurityProblem? = when (result) {
        StartOverResult.STORED -> null
        StartOverResult.NOT_OFFERED -> SecurityProblem.ALREADY_SET_UP
        StartOverResult.KEY_ID_IN_USE -> SecurityProblem.KEY_ID_IN_USE
        StartOverResult.FILE_KEYS_DAMAGED -> SecurityProblem.FILE_KEYS_DAMAGED
    }

    protected fun problemOf(failed: BlobException): SecurityProblem = when (failed.answer) {
        BlobAnswer.DAMAGED_OR_CHANGED -> SecurityProblem.DAMAGED
        else -> SecurityProblem.NOT_NOW
    }

    override fun onCleared() {
        keeping = null
        val pending = (state.value as? FlowKeeping)?.prompt?.step
        try {
            pending?.cancel()
        } catch (_: IllegalStateException) {
            // The step was already used.
        } catch (_: BlobException) {
            // The unused Recovery guard is deleted at the next start.
        }
    }
}
