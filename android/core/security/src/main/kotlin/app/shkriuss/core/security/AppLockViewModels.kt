package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.CannotMakeHardwareKeyException
import app.shkriuss.core.crypto.KeyStatus
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.WordsProof
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a prompt that did not succeed leaves as a note. Gone, for example after a turn of the phone, leaves none. */
internal fun keepNoteOf(outcome: PromptOutcome): KeepNote? = when (outcome) {
    PromptOutcome.CANCELLED -> KeepNote.CANCELLED
    PromptOutcome.FAILED -> KeepNote.FAILED
    else -> null
}

/** Throws a step away that nobody will finish. A step that was used already is left alone. */
internal fun cancelQuietly(request: PromptRequest?) {
    try {
        request?.step?.cancel()
    } catch (_: IllegalStateException) {
        // The step was used already.
    } catch (_: BlobException) {
        // An unused key is deleted at the next start.
    }
}

/**
 * The lock screen of [AppLockGate]: one system prompt of the Lock key,
 * one unlock ("Unlock" in crypto-design.md). The prompt shows by itself
 * once for each lock, and after that from the button. When the file keys
 * are in memory, [watcher] is told on the main thread. The unlock counts
 * only if the app has not locked since the prompt was asked for
 * ([AppLockWatcher.unlocked]). An unlock that cannot start has the
 * watcher read the state again: a Lock key that Android has just called
 * permanently invalidated is gone, and the app lock is reset. While the
 * state of the app lock cannot be read, the prompt has no key and only
 * opens the gate ([onUnlock]).
 */
class UnlockViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val watcher: AppLockWatcher,
    private val background: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val screen = MutableStateFlow(LockScreen())

    /** The one state of the lock screen. */
    val state: StateFlow<LockScreen> = screen.asStateFlow()

    @Volatile
    private var requests = 0
    private var shownFor = -1

    /** The app locked for the [lock]th time. The prompt shows by itself once for each lock. */
    fun onLocked(lock: Int) {
        if (lock == shownFor) return
        shownFor = lock
        onUnlock()
    }

    /**
     * Starts the system prompt that unlocks the app. While the state of the
     * app lock cannot be read (`AppLock.isStateCertain`), no Lock key can be
     * named: the prompt then has no key, and its answer only opens the
     * gate. The file keys stay where they are.
     */
    fun onUnlock() {
        val now = screen.value
        if (now.prompt != null || now.working) return
        screen.value = LockScreen(working = true, unsure = now.unsure)
        // The watcher's mark from before the prompt shows. It goes with this request.
        val mark = watcher.unlockMark()
        work {
            val unsure = !crypto.appLock.isStateCertain()
            val step = if (unsure) null else crypto.appLock.beginUnlock()
            screen.value = LockScreen(prompt = UnlockRequest(++requests, step, mark), unsure = unsure)
        }
    }

    /** How the system prompt of [request] ended. A request that is no longer shown is ignored. */
    internal fun onPromptResult(request: UnlockRequest, outcome: PromptOutcome) {
        val current = screen.value.prompt
        if (current == null || current.id != request.id) return
        val unsure = request.step == null
        if (outcome != PromptOutcome.SUCCEEDED) {
            screen.value = LockScreen(note = if (outcome == PromptOutcome.FAILED) LockNote.FAILED else null, unsure = unsure)
            work { request.step?.cancel() }
            return
        }
        screen.value = LockScreen(working = true, unsure = unsure)
        work {
            request.step?.finish()
            // Every lock runs on the main thread. So does this, and the watcher decides there whether the unlock counts.
            withContext(Dispatchers.Main.immediate) {
                screen.value = LockScreen(unsure = unsure)
                watcher.unlocked(request.askedAt)
            }
        }
    }

    private fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(background) { work() }
            } catch (failed: BlobException) {
                val note = if (failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) LockNote.DAMAGED else LockNote.NOT_NOW
                screen.value = LockScreen(note = note, unsure = screen.value.unsure)
                // The Lock key may have turned out gone just now, for example permanently invalidated. Then the app lock
                // reads as reset, and the watcher shows its notice and the way to the words.
                if (note == LockNote.NOT_NOW) watcher.refresh()
            }
        }
    }

    override fun onCleared() {
        try {
            screen.value.prompt?.step?.cancel()
        } catch (_: IllegalStateException) {
            // The step was used already.
        } catch (_: BlobException) {
            // An unused key is deleted at the next start.
        }
    }
}

/**
 * The app lock screen: turn the app lock on or off, when it locks, the
 * notification text, and screenshots. While the app lock is on, nothing
 * shows before a system prompt in this opening of the screen, and again
 * after the app locked while the screen was away. Closing that prompt
 * closes the screen. So whoever is handed the open app cannot turn the
 * lock off, pick a longer time or show the text of notifications.
 *
 * The prompt is the unlock of the Lock key, so it also unlocks the app.
 * It counts only if the app has not locked since it was asked for
 * ([AppLockWatcher.unlocked]). Otherwise the screen asks again.
 *
 * While nobody can tell whether the app lock is on, and it may be, no
 * setting shows: the screen says that the key file is damaged and leads
 * to the words.
 */
class AppLockViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val watcher: AppLockWatcher,
    private val background: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val screen = MutableStateFlow<AppLockScreen>(AppLockLoading)

    /** The one state of the screen. */
    val state: StateFlow<AppLockScreen> = screen.asStateFlow()

    @Volatile
    private var requests = 0

    /** True once a prompt in this opening of the screen succeeded, and the app has not locked since. */
    @Volatile
    private var opened = false

    /** Reads the keys again. The screen calls it each time it comes to the front. */
    fun refresh() {
        val now = screen.value
        if (now is AppLockClosed || (now is AppLockAsking && now.prompt != null)) return
        work { screen.value = keysNow() }
    }

    /**
     * What the screen shows, from the keys as they are now. One read of
     * the app lock decides and gives the state shown: a read that fails
     * between two would make the state look certainly off.
     */
    private fun keysNow(): AppLockScreen {
        val status = crypto.status()
        val appLock = crypto.appLock.read()
        return when {
            // Nobody can tell whether the app lock is on: no setting can be judged, and only the words repair the file.
            crypto.appLockMayBeOnUnseen(appLock) -> AppLockDamaged
            appLock.state == AppLockState.ON && (!opened || appLock.isLocked) -> {
                opened = false
                AppLockAsking()
            }
            else -> settingsOf(status, appLock.state, crypto.appLock.canTurnOn())
        }
    }

    /** Starts the system prompt that opens the screen. The screen calls it while it asks and no prompt is open. */
    fun onAsk() {
        val now = screen.value as? AppLockAsking ?: return
        if (now.prompt != null) return
        // The watcher's mark from before the prompt shows. It goes with this request.
        val mark = watcher.unlockMark()
        work {
            val step = crypto.appLock.beginUnlock()
            screen.value = AppLockAsking(PromptRequest(++requests, step, mark))
        }
    }

    /** How the system prompt of [request] ended. Closed or failed: the screen closes. Gone: it asks again. */
    internal fun onPromptResult(request: PromptRequest, outcome: PromptOutcome) {
        val current = (screen.value as? AppLockAsking)?.prompt
        if (current == null || current.id != request.id) return
        when (outcome) {
            PromptOutcome.SUCCEEDED -> {
                screen.value = AppLockLoading
                work {
                    request.step.finish()
                    // Every lock runs on the main thread. So does this, and the watcher decides there whether the unlock counts.
                    val counts = withContext(Dispatchers.Main.immediate) {
                        watcher.unlocked(request.askedAt).also { counted ->
                            if (counted) opened = true
                            // The app locked after the prompt was asked for: nothing shows, and the screen asks again.
                            if (!counted && screen.value == AppLockLoading) screen.value = AppLockAsking()
                        }
                    }
                    if (counts) screen.value = keysNow()
                }
            }
            PromptOutcome.GONE -> {
                screen.value = AppLockAsking()
                work { request.step.cancel() }
            }
            else -> {
                screen.value = AppLockClosed
                work { request.step.cancel() }
            }
        }
    }

    /** Turns the app lock off, while it is open. The screen asks first. */
    fun onTurnOff() {
        if (screen.value !is AppLockSettingsScreen) return
        screen.value = AppLockLoading
        viewModelScope.launch {
            try {
                withContext(background) { crypto.appLock.turnOff() }
                watcher.turnedOff()
            } catch (_: BlobException) {
                showAfterFailedTurnOff()
                return@launch
            } catch (_: IllegalStateException) {
                // The app lock is off already. The refresh shows that.
            }
            refresh()
        }
    }

    /**
     * A turn-off that failed can have put the new key file in place all the
     * same: storage can fail right after that. So the keys are read again,
     * and that one read decides. The app lock shows as on, with the note
     * that it failed, only if the key file says so. If the app lock is off,
     * it went off because the user turned it off, and the watcher hears of
     * it like that. If the keys cannot be read now either, no setting shows.
     */
    private fun showAfterFailedTurnOff() = work {
        val now = keysNow()
        if (now is AppLockSettingsScreen && now.state == AppLockState.OFF) {
            withContext(Dispatchers.Main.immediate) { watcher.turnedOff() }
        }
        screen.value = if (now is AppLockSettingsScreen && now.state == AppLockState.ON) now.copy(turnOffFailed = true) else now
    }

    /** The user chose when the app locks. */
    fun onLockAfter(choice: LockAfter) {
        val settings = screen.value as? AppLockSettingsScreen ?: return
        watcher.lockAfter = choice
        screen.value = settings.copy(lockAfter = choice)
    }

    /** The user turned the screenshot block on or off. */
    fun onBlockScreenshots(on: Boolean) {
        val settings = screen.value as? AppLockSettingsScreen ?: return
        watcher.blocksScreenshots = on
        screen.value = settings.copy(blockScreenshots = on)
    }

    /** The user turned the text of notifications on or off. */
    fun onNotificationText(on: Boolean) {
        val settings = screen.value as? AppLockSettingsScreen ?: return
        watcher.showsNotificationText = on
        screen.value = settings.copy(notificationText = on)
    }

    private fun settingsOf(status: KeyStatus, state: AppLockState, canTurnOn: Boolean) = AppLockSettingsScreen(
        state = state,
        cannotTurnOn = when {
            state != AppLockState.OFF || canTurnOn -> null
            !status.hasScreenLock -> CannotTurnOn.NO_SCREEN_LOCK
            status.setupIsUnfinished -> CannotTurnOn.SETUP_UNFINISHED
            !status.hasDerivedKeys -> CannotTurnOn.NO_RECOVERY_KEY
            // Before the move, which a missing key file stops until the words bring it back.
            status.keysAreMissing -> CannotTurnOn.KEYS_MISSING
            status.fileKeyMoveIsPending -> CannotTurnOn.FILE_KEYS_MOVING
            else -> CannotTurnOn.NOT_NOW
        },
        lockAfter = watcher.lockAfter,
        blockScreenshots = watcher.blocksScreenshots,
        notificationText = watcher.showsNotificationText,
        showsNotifications = watcher.showsNotifications,
    )

    private fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(background) { work() }
            } catch (failed: BlobException) {
                screen.value = if (failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) AppLockDamaged else AppLockFailed
            }
        }
    }

    override fun onCleared() {
        cancelQuietly((screen.value as? AppLockAsking)?.prompt)
    }
}

/**
 * Turning the app lock on ("Turning it on" in crypto-design.md): the plain
 * warning, then the check of the words, then one system prompt that makes
 * the key of the app lock.
 *
 * - An app that keeps the recovery key reads it after one prompt and asks
 *   for four of the words, at positions picked at random. A wrong word is
 *   named, and the words are never shown.
 * - An app that does not keep it asks for all 24 words, on the screen of
 *   "Enter your recovery key". Words that give this app's own `record`
 *   key are the proof. The key is not kept here.
 *
 * The recovery key is dropped right after the check. A kept key that was
 * read is also dropped when the screen stops, as "Show the words" drops
 * the words: the phone's screen turns off, or another app comes to the
 * front. A turn of the phone does not count. On the way back the prompt
 * asks again. An error that ends the turn-on drops it too.
 *
 * [onTurnedOn] runs on the main thread when the app lock is on, with the
 * mark that [unlockMark] gave on the main thread before the last prompt
 * showed, as for an unlock. The app counts as unlocked only if it has not
 * locked since (`AppLockWatcher.turnedOn`): leaving the app after the
 * prompt was answered leaves it locked. It runs also when the screen
 * closed after the prompt was answered and before the app lock was
 * stored.
 *
 * [main] is the main thread. Tests hold its work back.
 */
class TurnOnViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val unlockMark: () -> Int,
    private val onTurnedOn: (mark: Int) -> Unit,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val random: Random = Random.Default,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val suite: SuiteApps = SuiteApps.None,
) : ViewModel() {
    private val screen = MutableStateFlow<TurnOnScreen>(TurnOnWorking)

    /** The warning as it first showed, to come back to after a keeper was asked. */
    @Volatile
    private var intro: TurnOnIntro? = null

    /** The keeper that checks the words now, an application ID. It survives a turn of the phone. */
    @Volatile
    internal var checkingAt: String? = null
        private set

    /** A keeper's answer that came before the warning was read again, when Android made this screen anew. On the main thread. */
    private var waiting: Pair<String, KeeperAnswer>? = null

    /** The one state of the screen. */
    val state: StateFlow<TurnOnScreen> = screen.asStateFlow()

    @Volatile
    private var requests = 0

    /** The kept recovery key, from the prompt that read it until the four words are checked. */
    @Volatile
    private var kept: RecoveryKey? = null

    /** The proof that the words were checked, kept for a new try of the last prompt. It holds nothing secret. */
    @Volatile
    private var proof: WordsProof? = null

    /** True while a prompt that read the kept key finishes, until [kept] is set on the main thread. */
    @Volatile
    private var reading = false

    /** Counts the stops that dropped the kept key. Work that began before one keeps nothing. */
    @Volatile
    private var stops = 0

    /** True when the screen stopped while the kept key was in memory: the prompt asks again on the way back. */
    private var askOnReturn = false

    init {
        work {
            val first = if (crypto.appLock.canTurnOn()) {
                // Also while the kept copy cannot be read: then the prompt's step says so, and asks for all 24 words.
                val keeper = !crypto.setup.keepsNoRecoveryKey() && !crypto.setup.keepsOtherKey()
                // Only the apps that keep this app's own recovery key can check its words.
                val keyId = if (keeper) null else crypto.status().keyId?.toString()
                val keepers = keyId?.let { id -> suite.keepers().filter { it.keyId == id } }.orEmpty()
                TurnOnIntro(keeper, keepers)
            } else {
                TurnOnFailed(TurnOnProblem.NOT_ALLOWED)
            }
            // On the main thread, where the keeper's answer comes: it may have come already.
            withContext(main) {
                intro = first as? TurnOnIntro
                val answer = waiting
                waiting = null
                if (answer != null && intro != null) onKeeperAnswer(answer.first, answer.second) else screen.value = first
            }
        }
    }

    /**
     * The user lets [keeper] check four words. The screen opens the
     * keeper's handover screen and hands its answer to [onKeeperAnswer].
     * False, with nothing changed, when the warning no longer shows, as on
     * a second tap: then the screen asks no keeper.
     */
    fun onCheckAtKeeper(keeper: KeeperApp): Boolean {
        if (screen.value !is TurnOnIntro) return false
        checkingAt = keeper.packageName
        screen.value = TurnOnWorking
        return true
    }

    /**
     * What [keeper] answered, on the main thread. Keys marked "words
     * checked" whose `record` is this app's own are the proof; then the
     * last prompt follows. Any other answer goes back to the warning, with
     * a note unless the user only said no. An answer that comes before the
     * warning was read, after Android made the screen anew, waits for it.
     */
    internal fun onKeeperAnswer(keeper: String, answer: KeeperAnswer) {
        checkingAt = null
        val back = intro
        if (back == null) {
            waiting = keeper to answer
            return
        }
        val label = back.keepers.firstOrNull { it.packageName == keeper }?.label ?: keeper
        when (answer) {
            is KeeperAnswer.Keys -> work {
                val checked = crypto.setup.checkWordsAtKeeper(answer.keys)
                if (checked == null) {
                    screen.value = back.copy(keeperFailed = label)
                } else {
                    proof = checked
                    beginLocking()
                }
            }
            KeeperAnswer.Declined -> screen.value = back
            else -> screen.value = back.copy(keeperFailed = label)
        }
    }

    /** The user read the warning. */
    fun onContinue() {
        val intro = screen.value as? TurnOnIntro ?: return
        if (intro.keeper) onRead() else screen.value = TurnOnAllWords(WordEntry.empty())
    }

    /** Starts the system prompt that reads the kept recovery key. */
    fun onRead() {
        screen.value = TurnOnWorking
        work {
            val step = try {
                crypto.setup.beginReadOwnRecoveryKey()
            } catch (_: BlobException) {
                // The kept copy is gone or damaged. All 24 words are the proof instead.
                screen.value = TurnOnAllWords(WordEntry.empty(), keptUnreadable = true)
                return@work
            }
            screen.value = TurnOnReading(prompt = PromptRequest(++requests, step))
        }
    }

    /** How the system prompt of [request] ended. A request that is no longer shown is ignored. */
    internal fun onPromptResult(request: PromptRequest, outcome: PromptOutcome) {
        when (val now = screen.value) {
            is TurnOnReading -> if (now.prompt?.id == request.id) readEnded(request, outcome)
            is TurnOnLocking -> if (now.prompt?.id == request.id) lockEnded(request, outcome)
            else -> Unit
        }
    }

    private fun readEnded(request: PromptRequest, outcome: PromptOutcome) {
        if (outcome != PromptOutcome.SUCCEEDED) {
            screen.value = TurnOnReading(note = keepNoteOf(outcome))
            work { request.step.cancel() }
            return
        }
        screen.value = TurnOnWorking
        val asked = stops
        reading = true
        work {
            var read: RecoveryKey? = null
            try {
                read = request.step.finish() as RecoveryKey
            } catch (failed: BlobException) {
                screen.value = when (failed.answer) {
                    // Of no use for the check: damaged, or not this app's recovery key. All 24 words are the proof instead.
                    BlobAnswer.DAMAGED_OR_CHANGED, BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY ->
                        TurnOnAllWords(WordEntry.empty(), keptUnreadable = true)
                    else -> TurnOnReading(note = KeepNote.FAILED)
                }
            } finally {
                // No key came, so a stop has nothing to drop. A key that came is kept, or not, on the main thread below.
                if (read == null) reading = false
            }
            val key = read ?: return@work
            // On the main thread, where onStop runs: a stop comes either before this, and the key is not kept, or after it,
            // and drops the kept key. No stop can come between the check and the keeping.
            withContext(main) {
                reading = false
                // The screen stopped while the key was read: keep nothing, and ask again on the way back.
                if (asked == stops) {
                    kept = key
                    screen.value = TurnOnFourWords(confirmPositions(random), List(WORDS_TO_CONFIRM) { "" })
                }
            }
        }
    }

    /** The user typed [text] for the answer at [index]. */
    fun onAnswerChange(index: Int, text: String) {
        val four = screen.value as? TurnOnFourWords ?: return
        screen.value = four.copy(answers = four.answers.toMutableList().also { it[index] = text }, mismatch = false)
    }

    /** Checks the four answers against the kept key. */
    fun onCheckFour() {
        val four = screen.value as? TurnOnFourWords ?: return
        val key = kept ?: return
        screen.value = TurnOnWorking
        val asked = stops
        work {
            val checked = crypto.setup.checkFourWords(key, four.positions.zip(four.answers).toMap())
            // The screen stopped during the check: the key is gone, and the prompt asks again on the way back.
            if (asked != stops) return@work
            if (checked == null) {
                screen.value = four.copy(mismatch = true)
            } else {
                kept = null
                proof = checked
                beginLocking()
            }
        }
    }

    /**
     * The screen stopped. Unless the phone is only turning
     * ([changingConfigurations]), the kept recovery key leaves memory, and
     * the screen goes back to the step before the prompt that read it.
     */
    fun onStop(changingConfigurations: Boolean) {
        if (changingConfigurations || (kept == null && !reading)) return
        stops++
        kept = null
        askOnReturn = true
        screen.value = TurnOnReading()
    }

    /** The screen starts again. If the kept key was dropped when it stopped, the prompt asks again. */
    fun onStart() {
        if (!askOnReturn) return
        askOnReturn = false
        onRead()
    }

    /** The user typed [text] for the current one of the 24 words. */
    fun onTyped(text: String) = onWords { WordEntry.typed(it, text) }

    /** The user picked [word] for the current one of the 24 words. */
    fun onWord(word: String) = onWords { WordEntry.picked(it, word) }

    /** The user wants to change the word at [index]. */
    fun onEditWord(index: Int) = onWords { WordEntry.edit(it, index) }

    private fun onWords(change: (EnterWords) -> EnterWords) {
        val all = screen.value as? TurnOnAllWords ?: return
        screen.value = all.copy(entry = change(all.entry), notThisApp = false)
    }

    /** Checks the 24 words: each in the list, the checksum, and then that they give this app's own keys. */
    fun onCheckAll() {
        val all = screen.value as? TurnOnAllWords ?: return
        when (val result = WordEntry.check(all.entry)) {
            is RecoveryWordsResult.Accepted -> {
                screen.value = TurnOnWorking
                work {
                    val checked = crypto.setup.checkAllWords(result.recoveryKey)
                    if (checked == null) {
                        screen.value = all.copy(notThisApp = true)
                    } else {
                        proof = checked
                        beginLocking()
                    }
                }
            }
            else -> screen.value = all.copy(entry = WordEntry.problem(all.entry, result), notThisApp = false)
        }
    }

    /** Asks for the last prompt again, after it was closed. */
    fun onLockAgain() {
        if (proof == null) return
        screen.value = TurnOnWorking
        work { beginLocking() }
    }

    private suspend fun beginLocking() {
        val checked = proof ?: return
        val step = crypto.appLock.beginTurnOn(checked)
        // The watcher's mark from before the prompt shows, taken on the main thread. It goes with this request.
        withContext(main) { screen.value = TurnOnLocking(prompt = PromptRequest(++requests, step, unlockMark())) }
    }

    private fun lockEnded(request: PromptRequest, outcome: PromptOutcome) {
        if (outcome != PromptOutcome.SUCCEEDED) {
            screen.value = TurnOnLocking(note = keepNoteOf(outcome))
            work { request.step.cancel() }
            return
        }
        screen.value = TurnOnWorking
        work {
            try {
                request.step.finish()
            } catch (_: BlobException) {
                // Storage can fail right after the new key file is in place. Then the app lock is on, and only a new read tells.
                if (!isOnNow()) {
                    screen.value = TurnOnLocking(note = KeepNote.FAILED)
                    return@work
                }
            }
            proof = null
            // The mark from before the prompt showed. If the app locked after it, also after the prompt was answered, it stays locked.
            // The app lock is on now, so the app hears of it also if Back closed the screen meanwhile: the text of the shown
            // notifications must go, and the app must stay locked if it locked since.
            withContext(NonCancellable + main) { onTurnedOn(request.askedAt) }
            screen.value = TurnOnDone
        }
    }

    /** True if the key file says that the app lock is on. False also if it cannot be read now. */
    private fun isOnNow(): Boolean = try {
        crypto.appLock.state() == AppLockState.ON
    } catch (_: BlobException) {
        false
    }

    private fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(background) { work() }
            } catch (failed: BlobException) {
                val problem = if (failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) TurnOnProblem.DAMAGED else TurnOnProblem.NOT_NOW
                failedWith(problem)
            } catch (_: CannotMakeHardwareKeyException) {
                failedWith(TurnOnProblem.CANNOT_MAKE_KEY)
            } catch (_: IllegalStateException) {
                // The app lock may not be turned on now, or the file-key keyset changed meanwhile. Nothing was changed.
                failedWith(TurnOnProblem.NOT_ALLOWED)
            }
        }
    }

    /** The turn-on ended with [problem]. The kept recovery key leaves memory first: only Done is left to tap. */
    private fun failedWith(problem: TurnOnProblem) {
        kept = null
        screen.value = TurnOnFailed(problem)
    }

    override fun onCleared() {
        kept = null
        proof = null
        when (val now = screen.value) {
            is TurnOnReading -> cancelQuietly(now.prompt)
            is TurnOnLocking -> cancelQuietly(now.prompt)
            else -> Unit
        }
    }
}
