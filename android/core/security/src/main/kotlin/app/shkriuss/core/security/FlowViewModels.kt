package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.KeySetupResult
import app.shkriuss.core.crypto.KeyStatus
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.ShkCrypto
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Creating a recovery key: the words, four of them to confirm, then the
 * keys are stored and the key is kept ("Creating it" in crypto-design.md).
 * With [startOver], an app that lacks keys goes on with those of the new
 * key ([app.shkriuss.core.crypto.KeySetup.startOver]).
 */
class CreateViewModel internal constructor(
    crypto: ShkCrypto,
    private val startOver: Boolean,
    background: CoroutineDispatcher = Dispatchers.IO,
    private val random: Random = Random.Default,
    suite: SuiteApps = SuiteApps.None,
    onAppLockChanged: () -> Unit = {},
) : FlowViewModel<CreateScreen>(crypto, background, FlowWorking, suite, onAppLockChanged) {
    /** The new recovery key, from its making until it is stored. Set on the background thread. */
    @Volatile
    private var key: RecoveryKey? = null

    init {
        work {
            val status = crypto.statusForSetup()
            val startsOver = startOver && offersStartOver(status)
            show(
                // The new key could not be stored, and the user would read that only after writing down 24 words.
                when {
                    status.hasDerivedKeys && !startsOver -> FlowFailed(SecurityProblem.ALREADY_SET_UP)
                    status.setupIsUnfinished && !startsOver -> FlowFailed(SecurityProblem.SETUP_UNFINISHED)
                    status.filesCanBeGivenUp -> FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED)
                    else -> CreateIntro
                },
            )
        }
    }

    override fun flowScreen(step: FlowStep): CreateScreen = step

    /** Makes the recovery key and shows its words. Nothing is stored yet. */
    fun onShowWords() = work {
        val made = key ?: crypto.setup.createRecoveryKey().also { key = it }
        show(CreateWords(made.words()))
    }

    /** The user wrote the words down: ask for four of them, at positions picked at random. */
    fun onWordsWritten() {
        show(CreateConfirm(confirmPositions(random), List(WORDS_TO_CONFIRM) { "" }))
    }

    /** The user typed [text] for the answer at [index]. */
    fun onAnswerChange(index: Int, text: String) {
        val confirm = state.value as? CreateConfirm ?: return
        show(confirm.copy(answers = confirm.answers.toMutableList().also { it[index] = text }))
    }

    /** Checks the four answers. A wrong one goes back to the words; right ones store the keys. */
    fun onCheck() {
        val confirm = state.value as? CreateConfirm ?: return
        val made = key ?: return
        if (!made.hasWordsAt(confirm.positions.zip(confirm.answers).toMap())) {
            show(CreateWords(made.words(), mismatch = true))
            return
        }
        show(FlowWorking)
        work {
            val lockMayBeOn = crypto.appLockMayBeOn()
            val problem = try {
                problemOfStoring(made)
            } catch (failed: BlobException) {
                problemAfter(failed, made)
            }
            if (problem != null) {
                show(FlowFailed(problem))
            } else {
                noticeAppLock(lockMayBeOn)
                key = null
                keep(made)
            }
        }
    }

    /** Stores the keys of the new recovery key [made]. Null: they are stored. */
    private fun problemOfStoring(made: RecoveryKey): SecurityProblem? {
        if (startOver) return problemOf(crypto.setup.startOver(made))
        val result = crypto.setup.storeDerivedKeys(made)
        val stoppedBefore = result == KeySetupResult.DIFFERENT_RECOVERY_KEY && crypto.status().setupIsUnfinished
        return if (stoppedBefore) SecurityProblem.SETUP_UNFINISHED else problemOf(result)
    }

    override fun dropRecoveryKey() {
        key = null
        super.dropRecoveryKey()
    }

    override fun onCleared() {
        key = null
        super.onCleared()
    }
}

/**
 * Entering the 24 words of a recovery key ("Entering it" in
 * crypto-design.md): one word at a time, then the check, then the keys
 * are stored, a damaged or missing keyset is stored again, and the key is
 * kept. With [startOver], an app that lacks keys goes on with those of
 * other words.
 */
class EnterViewModel internal constructor(
    crypto: ShkCrypto,
    private val startOver: Boolean,
    background: CoroutineDispatcher = Dispatchers.IO,
    onAppLockChanged: () -> Unit = {},
    suite: SuiteApps = SuiteApps.None,
) : FlowViewModel<EnterScreen>(crypto, background, WordEntry.empty(), suite, onAppLockChanged) {
    /** The entered recovery key, while the screen offers to start over with it. */
    @Volatile
    private var entered: RecoveryKey? = null

    init {
        // The words could not be stored, and the user would read that only after typing 24 of them.
        work {
            val status = crypto.statusForSetup()
            when {
                status.filesStopEveryKey || (startOver && status.filesCanBeGivenUp) -> show(FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED))
                startOver && !offersStartOver(status) ->
                    show(FlowFailed(if (status.hasDerivedKeys) SecurityProblem.ALREADY_SET_UP else SecurityProblem.SETUP_UNFINISHED))
            }
        }
    }

    override fun flowScreen(step: FlowStep): EnterScreen = step

    /** The user typed [text] for the current word. */
    fun onTyped(text: String) {
        val words = state.value as? EnterWords ?: return
        show(WordEntry.typed(words, text))
    }

    /** The user picked [word] for the current word. The next empty word comes next. */
    fun onWord(word: String) {
        val screen = state.value as? EnterWords ?: return
        show(WordEntry.picked(screen, word))
    }

    /** The user wants to change the word at [index]. */
    fun onEditWord(index: Int) {
        val screen = state.value as? EnterWords ?: return
        show(WordEntry.edit(screen, index))
    }

    /** Checks the 24 words: each in the list, and the checksum. Then the keys are stored. */
    fun onCheck() {
        val screen = state.value as? EnterWords ?: return
        when (val result = WordEntry.check(screen)) {
            is RecoveryWordsResult.Accepted -> store(result.recoveryKey)
            else -> show(WordEntry.problem(screen, result))
        }
    }

    private fun store(key: RecoveryKey) {
        show(FlowWorking)
        work {
            if (startOver) {
                startOverWith(key)
                return@work
            }
            val lockMayBeOn = crypto.appLockMayBeOn()
            val result = try {
                crypto.setup.storeDerivedKeys(key)
            } catch (failed: BlobException) {
                problemAfter(failed, key)?.let { problem ->
                    show(FlowFailed(problem))
                    return@work
                }
                KeySetupResult.STORED
            }
            when (result) {
                KeySetupResult.STORED -> {
                    noticeAppLock(lockMayBeOn)
                    keep(key)
                }
                KeySetupResult.OLDER_RECOVERY_KEY -> show(EnterOlderKey)
                KeySetupResult.KEY_ID_IN_USE -> show(FlowFailed(SecurityProblem.KEY_ID_IN_USE))
                KeySetupResult.DIFFERENT_RECOVERY_KEY -> {
                    val status = crypto.status()
                    when {
                        // The app lacks nothing, or the phone may still keep the right words, or the app lock is on.
                        !offersStartOver(status) -> show(EnterDifferentKey(status.keyId?.toString()))
                        // The right words still repair or bring back a file: nobody is told to give up what they bring back.
                        status.filesCanBeGivenUp && (status.needsRepair || status.hasDerivedKeys) -> show(EnterDifferentKey(status.keyId?.toString()))
                        // Starting over would stop on the damaged file, and its offer says that the files stay.
                        status.filesCanBeGivenUp -> show(FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED))
                        else -> {
                            entered = key
                            show(EnterStartOverOffer(losesFiles = status.startingOverLosesFiles))
                        }
                    }
                }
            }
        }
    }

    private suspend fun startOverWith(key: RecoveryKey) {
        val lockMayBeOn = crypto.appLockMayBeOn()
        val problem = try {
            problemOf(crypto.setup.startOver(key))
        } catch (failed: BlobException) {
            problemAfter(failed, key)
        }
        if (problem != null) {
            show(FlowFailed(problem))
        } else {
            noticeAppLock(lockMayBeOn)
            keep(key)
        }
    }

    /** The words do not bring back what the app lacks: start over with them. */
    fun onStartOverWithThese() {
        val key = entered ?: return
        entered = null
        show(FlowWorking)
        work { startOverWith(key) }
    }

    /** Back to the words, all empty. */
    fun onEnterOther() {
        entered = null
        show(WordEntry.empty())
    }

    override fun dropRecoveryKey() {
        entered = null
        super.dropRecoveryKey()
    }

    override fun onCleared() {
        entered = null
        super.onCleared()
    }
}

/**
 * Showing the kept recovery key again ("Showing it again" in
 * crypto-design.md): one prompt, one showing. The words are dropped when
 * the screen stops: when it closes, the phone turns its screen off, or
 * another app comes to the front. A prompt shows the words only if the
 * screen has not stopped since the prompt was asked for.
 */
class ShowViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val background: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val screen = MutableStateFlow<ShowScreen>(ShowIntro())

    @Volatile
    private var requests = 0

    /** Counts the stops. Read and written on the main thread only. */
    private var stops = 0

    /** The one state of the screen. */
    val state: StateFlow<ShowScreen> = screen.asStateFlow()

    /** Starts the system prompt that opens the kept key. */
    fun onShow() {
        // Taken before the prompt shows, not when its answer arrives: Android can run a stop before it hands a success
        // over. It goes with this request, so a request made after a stop cannot lend its count to an older prompt.
        val asked = stops
        work {
            val step = crypto.setup.beginShowRecoveryKey()
            screen.value = ShowIntro(prompt = PromptRequest(++requests, step, asked))
        }
    }

    /** How the system prompt of [request] ended. */
    internal fun onPromptResult(request: PromptRequest, outcome: PromptOutcome) {
        val current = (screen.value as? ShowIntro)?.prompt
        if (current == null || current.id != request.id) return
        if (outcome != PromptOutcome.SUCCEEDED) {
            screen.value = ShowIntro(note = if (outcome == PromptOutcome.FAILED) KeepNote.FAILED else null)
            work { request.step.cancel() }
            return
        }
        work {
            val key = request.step.finish() as RecoveryKey
            val otherKeyId = if (crypto.setup.isOfAnotherKey(key)) key.keyId.toString() else null
            // The stop runs on the main thread. So does this, and no stop can come between the check and the words.
            val shows = withContext(Dispatchers.Main.immediate) { showUnlessStopped(request, ShowWords(key.words(), otherKeyId)) }
            // Only now: until the user has seen them, these words must not be replaced.
            if (shows && otherKeyId != null) crypto.setup.otherKeyWasShown(key)
        }
    }

    /** Shows [words], the answer to [request]. False if the screen stopped since the prompt was asked for: then nothing shows. */
    private fun showUnlessStopped(request: PromptRequest, words: ShowWords): Boolean {
        if (request.askedAt == stops) {
            screen.value = words
            return true
        }
        // The key is dropped. The prompt of a newer request stays.
        if ((screen.value as? ShowIntro)?.prompt?.id == request.id) screen.value = ShowIntro()
        return false
    }

    /**
     * The screen stopped: the words leave memory. A new prompt shows them
     * again. A prompt that was asked for before the stop shows nothing,
     * whether its answer comes before the stop or after it.
     */
    fun onStop() {
        stops++
        if (screen.value is ShowWords) screen.value = ShowIntro()
    }

    private fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            withContext(background) {
                try {
                    work()
                } catch (failed: BlobException) {
                    // "Not kept" only when that is certain. Storage or a Keystore that cannot say now asks to try again.
                    screen.value = when {
                        failed.answer == BlobAnswer.DAMAGED_OR_CHANGED -> ShowDamaged
                        crypto.setup.keepsNoRecoveryKey() && !crypto.setup.keepsOtherKey() -> ShowNotKept
                        else -> ShowNotNow
                    }
                }
            }
        }
    }

    override fun onCleared() {
        screen.value = ShowIntro()
    }
}

/**
 * The security screen: what [KeyStatus] says, and which other apps of the
 * suite keep a recovery key ([SuiteApps.keepers]), read each time the
 * screen comes to the front.
 */
class SecurityViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val suite: SuiteApps = SuiteApps.None,
) : ViewModel() {
    private val screen = MutableStateFlow(SecurityState())

    /** The one state of the screen. */
    val state: StateFlow<SecurityState> = screen.asStateFlow()

    /** Reads the keys again. */
    fun refresh() {
        viewModelScope.launch {
            screen.value = try {
                withContext(background) { stateOf(crypto.statusForSetup(), suite.keepers()) }
            } catch (_: BlobException) {
                SecurityState(loaded = true, failed = true)
            }
        }
    }

    /**
     * Gives up the files whose keys no words can bring back. The screen
     * asks first, and says that those files never open again.
     */
    fun onGiveUpFiles() {
        viewModelScope.launch {
            try {
                withContext(background) { crypto.setup.giveUpDamagedFileKeys() }
            } catch (_: IllegalStateException) {
                // Nothing is damaged any more. The refresh shows that.
            } catch (_: BlobException) {
                // The refresh shows what is there now.
            }
            refresh()
        }
    }

    private fun stateOf(status: KeyStatus, keepers: List<KeeperApp>) = SecurityState(
        loaded = true,
        recoveryKey = when {
            status.setupIsUnfinished -> RecoveryKeyState.UNFINISHED
            status.hasDerivedKeys -> RecoveryKeyState.SET_UP
            else -> RecoveryKeyState.NONE
        },
        keyId = status.keyId?.toString(),
        kept = when {
            status.keepsRecoveryKey -> Kept.KEPT
            !status.hasScreenLock -> Kept.NO_SCREEN_LOCK
            status.keepsOtherKey || crypto.setup.keepsNoRecoveryKey() -> Kept.NOT_KEPT
            else -> null
        },
        otherKey = when {
            !status.keepsOtherKey -> OtherKeptKey.NONE
            crypto.setup.keepsNoRecoveryKey() -> OtherKeptKey.SHOWN
            else -> OtherKeptKey.NOT_SHOWN
        },
        hasScreenLock = status.hasScreenLock,
        keys = status.hardwareKeys.map { KeyRow(it.kind, it.level) },
        keysUnsure = !status.hardwareKeysAreCertain,
        canStartOver = crypto.offersStartOver(status, keepers),
        keysAreInAnotherApp = crypto.keysComeBackFrom(keepers),
        startingOverLosesFiles = status.startingOverLosesFiles,
        needsRepair = status.needsRepair,
        keysAreMissing = status.keysAreMissing,
        canWriteUnreadableAgain = status.canWriteUnreadableAgain,
        filesCanBeGivenUp = status.filesCanBeGivenUp,
        appLock = status.appLock,
        // Without a screen lock the app lock cannot be on, whatever its file holds.
        appLockUnsure = !status.appLockIsCertain && status.hasScreenLock,
        keepers = keepers,
    )
}
