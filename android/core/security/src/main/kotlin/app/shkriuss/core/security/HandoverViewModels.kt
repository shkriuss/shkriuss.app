package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.CannotMakeHardwareKeyException
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.HandedOverKeys
import app.shkriuss.core.crypto.KeySetupResult
import app.shkriuss.core.crypto.KeyStatus
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.SignedJoin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A keeper's side of the handover (ADR 0041): the app [asker] asks for its
 * own keys, or, in [HandoverMode.CHECK_WORDS], for four of the words to be
 * checked first. The user allows it, the system prompt of the Recovery
 * guard opens the kept key, and `core/crypto` makes the asker's keys.
 *
 * In [HandoverMode.SIGN_DEVICE] the asker is the Sync app, and [join] is
 * what it asks to be signed (crypto-design.md, "The handover format,
 * version 2"). A keeper signs after the system prompt. An app that does
 * not keep the key, but has keys of the one to sign with, asks for all 24
 * words instead and takes only the words of its own keys.
 *
 * In [HandoverMode.KEYS] and [HandoverMode.SIGN_DEVICE] the recovery key
 * never reaches this object: the prompt step makes the keys or the
 * signature. In [HandoverMode.CHECK_WORDS] the kept key is held from the
 * prompt until the four words are checked, as when the keeper turns its
 * own app lock on, and leaves memory when the screen stops. What is
 * handed over waits here until the screen takes it ([takeGift]).
 *
 * [main] is the main thread. Tests hold its work back.
 */
class HandoverViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val asker: AppName,
    private val mode: HandoverMode,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val random: Random = Random.Default,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val join: DeviceJoinRequest? = null,
) : ViewModel() {
    private val screen = MutableStateFlow<HandoverScreen>(HandoverWorking)

    /** The one state of the screen. */
    val state: StateFlow<HandoverScreen> = screen.asStateFlow()

    @Volatile
    private var requests = 0

    /** The first screen that asks, to show again after a stop dropped what was held. */
    @Volatile
    private var asking: HandoverAsk? = null

    /** The kept recovery key, in [HandoverMode.CHECK_WORDS] only, from the prompt until the words are checked. */
    @Volatile
    private var kept: RecoveryKey? = null

    /** The keys or the signed join, from when they are made until the screen takes them. */
    @Volatile
    private var gift: HandoverGift? = null

    /** Counts the stops that dropped the kept key. Work that began before one keeps nothing. */
    @Volatile
    private var stops = 0

    init {
        require((mode == HandoverMode.SIGN_DEVICE) == (join != null)) { "Only Sign a device signs a join" }
        work {
            val status = crypto.status()
            val first = if (join == null) {
                val id = status.keyId?.toString()
                when {
                    status.keepsRecoveryKey && id != null -> HandoverAsk(mode, id)
                    else -> withoutTheKey()
                }
            } else {
                signingScreen(status, join)
            }
            asking = first as? HandoverAsk
            screen.value = first
        }
    }

    /**
     * The first screen of [HandoverMode.SIGN_DEVICE]: no keys, keys that
     * cannot be read now, keys that are damaged or missing, keys of another
     * recovery key, or what to sign. Only an app that certainly does not
     * keep its recovery key asks for the 24 words; a kept copy that cannot
     * be read now asks to try again.
     */
    private fun signingScreen(status: KeyStatus, join: DeviceJoinRequest): HandoverScreen {
        val own = status.keyId ?: return when {
            status.needsRepair || status.keysAreMissing || status.setupIsUnfinished -> HandoverFailed(damaged = true)
            status.hasDerivedKeys -> HandoverFailed(damaged = false)
            else -> HandoverNoKeys
        }
        val signer = join.keyId ?: own
        if (!crypto.setup.hasKeysOf(signer)) return HandoverOtherKey(signer.toString())
        val withWords = when {
            status.keepsRecoveryKey -> false
            status.keepsOtherKey || crypto.setup.keepsNoRecoveryKey() -> true
            else -> return HandoverFailed(damaged = false)
        }
        return HandoverAsk(mode, signer.toString(), server = join.host, withWords = withWords)
    }

    /**
     * What an app shows that cannot use its kept recovery key: that it keeps
     * another one, or none. "Not kept" only when that is certain. A Keystore
     * that cannot say now asks to try again.
     */
    private fun withoutTheKey(): HandoverScreen = when {
        crypto.setup.keepsOtherKey() -> HandoverKeepsOtherKey
        crypto.setup.keepsNoRecoveryKey() -> HandoverNotKept
        else -> HandoverFailed(damaged = false)
    }

    /** The user allows it: the system prompt of the Recovery guard, or all 24 words in an app that does not keep the key. */
    fun onAllow() {
        val ask = screen.value as? HandoverAsk ?: return
        if (ask.prompt != null) return
        if (ask.withWords) {
            screen.value = HandoverAllWords(WordEntry.empty())
            return
        }
        // Taken now, on the main thread, as on the screen that shows the words: a stop while the prompt is made makes
        // its answer count for nothing.
        val asked = stops
        screen.value = HandoverWorking
        work {
            val step = try {
                when (mode) {
                    HandoverMode.KEYS -> crypto.setup.beginHandOver(asker)
                    HandoverMode.CHECK_WORDS -> crypto.setup.beginReadOwnRecoveryKey()
                    HandoverMode.SIGN_DEVICE -> crypto.setup.beginSignDevice(checkNotNull(join))
                }
            } catch (failed: BlobException) {
                screen.value = if (failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) HandoverFailed(damaged = true) else withoutTheKey()
                return@work
            }
            screen.value = ask.copy(prompt = PromptRequest(++requests, step, asked), note = null)
        }
    }

    /** How the system prompt of [request] ended. A request that is no longer shown is ignored. */
    internal fun onPromptResult(request: PromptRequest, outcome: PromptOutcome) {
        val ask = screen.value as? HandoverAsk ?: return
        if (ask.prompt?.id != request.id) return
        if (outcome != PromptOutcome.SUCCEEDED) {
            screen.value = ask.copy(prompt = null, note = keepNoteOf(outcome))
            work { request.step.cancel() }
            return
        }
        screen.value = HandoverWorking
        work {
            val result = try {
                request.step.finish()
            } catch (failed: BlobException) {
                screen.value = when (failed.answer) {
                    BlobAnswer.DAMAGED_OR_CHANGED -> HandoverFailed(damaged = true)
                    BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY -> HandoverKeepsOtherKey
                    else -> ask.copy(prompt = null, note = KeepNote.FAILED)
                }
                return@work
            }
            // On the main thread, where onStop runs: a stop either comes before this, and nothing is kept, or after it.
            withContext(main) {
                if (request.askedAt != stops) {
                    screen.value = ask.copy(prompt = null)
                    return@withContext
                }
                when (result) {
                    is HandedOverKeys -> {
                        gift = HandoverGift.Keys(result)
                        screen.value = HandoverReady
                    }
                    is SignedJoin -> {
                        gift = HandoverGift.Signed(result)
                        screen.value = HandoverReady
                    }
                    is RecoveryKey -> {
                        kept = result
                        screen.value = HandoverFourWords(confirmPositions(random), List(WORDS_TO_CONFIRM) { "" })
                    }
                    else -> screen.value = HandoverFailed(damaged = false)
                }
            }
        }
    }

    /** The user typed [text] for the answer at [index]. */
    fun onAnswerChange(index: Int, text: String) {
        val four = screen.value as? HandoverFourWords ?: return
        screen.value = four.copy(answers = four.answers.toMutableList().also { it[index] = text }, mismatch = false)
    }

    /** Checks the four answers against the kept key. Right ones make the asker's keys, marked as checked. */
    fun onCheckFour() {
        val four = screen.value as? HandoverFourWords ?: return
        val key = kept ?: return
        screen.value = HandoverWorking
        val asked = stops
        work {
            val checked = crypto.setup.handOverAfterWords(key, four.positions.zip(four.answers).toMap(), asker)
            withContext(main) {
                if (asked != stops) return@withContext
                if (checked == null) {
                    screen.value = four.copy(mismatch = true)
                } else {
                    kept = null
                    gift = HandoverGift.Keys(checked)
                    screen.value = HandoverReady
                }
            }
        }
    }

    /** The user typed [text] for the current one of the 24 words. */
    fun onTyped(text: String) = onWords { WordEntry.typed(it, text) }

    /** The user picked [word] for the current one of the 24 words. */
    fun onWord(word: String) = onWords { WordEntry.picked(it, word) }

    /** The user wants to change the word at [index]. */
    fun onEditWord(index: Int) = onWords { WordEntry.edit(it, index) }

    private fun onWords(change: (EnterWords) -> EnterWords) {
        val all = screen.value as? HandoverAllWords ?: return
        screen.value = all.copy(entry = change(all.entry), notThisApp = false)
    }

    /**
     * Checks the 24 words: each in the list, the checksum, and then that
     * they are the words of this app's own keys. Right ones sign the join.
     */
    fun onCheckAll() {
        val all = screen.value as? HandoverAllWords ?: return
        val request = join ?: return
        when (val result = WordEntry.check(all.entry)) {
            is RecoveryWordsResult.Accepted -> {
                screen.value = HandoverWorking
                val asked = stops
                work {
                    val signed = crypto.setup.signDeviceWithWords(result.recoveryKey, request)
                    withContext(main) {
                        when {
                            asked != stops -> screen.value = all
                            signed == null -> screen.value = all.copy(notThisApp = true)
                            else -> {
                                gift = HandoverGift.Signed(signed)
                                screen.value = HandoverReady
                            }
                        }
                    }
                }
            }
            else -> screen.value = all.copy(entry = WordEntry.problem(all.entry, result), notThisApp = false)
        }
    }

    /**
     * Hands the keys or the signed join to the screen once, which gives
     * them to the asking app and closes. Null if there are none, or they
     * were taken already.
     */
    internal fun takeGift(): HandoverGift? = gift.also { gift = null }

    /**
     * The screen stopped. Unless the phone is only turning
     * ([changingConfigurations]), the kept key and anything not handed over
     * yet leave memory, and the screen asks again. Words being typed stay,
     * as on the screen that enters them.
     */
    fun onStop(changingConfigurations: Boolean) {
        if (changingConfigurations) return
        stops++
        val held = kept != null || gift != null || screen.value is HandoverFourWords || screen.value is HandoverReady
        kept = null
        gift = null
        val first = asking
        if (held && first != null) screen.value = first
    }

    private fun work(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(background) { work() }
            } catch (failed: BlobException) {
                kept = null
                screen.value = HandoverFailed(damaged = failed.answer == BlobAnswer.DAMAGED_OR_CHANGED)
            }
        }
    }

    override fun onCleared() {
        kept = null
        gift = null
        cancelQuietly((screen.value as? HandoverAsk)?.prompt)
    }
}

/**
 * The asking app's side of the handover (ADR 0041): it stores what a
 * keeper handed over, as entered words would be stored
 * ([app.shkriuss.core.crypto.KeySetup.storeHandedOverKeys]), and says how
 * it went. [onAppLockChanged] runs on the main thread when storing turned
 * the app lock off, as in [EnterViewModel].
 */
class GetKeysViewModel internal constructor(
    private val crypto: ShkCrypto,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val onAppLockChanged: () -> Unit = {},
) : ViewModel() {
    private val screen = MutableStateFlow<GetKeysScreen>(GetKeysWorking)

    /** The one state of the screen. */
    val state: StateFlow<GetKeysScreen> = screen.asStateFlow()

    /**
     * True once the keeper's answer reached this model. A model kept
     * across a turn of the phone keeps it, also while the keys are being
     * stored; one made anew after Android ended the process does not.
     */
    internal var answered = false
        private set

    /** What the keeper answered. */
    internal fun onAnswer(answer: KeeperAnswer) {
        answered = true
        when (answer) {
            is KeeperAnswer.Keys -> store(answer.keys)
            KeeperAnswer.Declined -> screen.value = GetKeysClosed
            KeeperAnswer.NotKeeper -> screen.value = GetKeysFailed(GetKeysProblem.NOT_KEEPER)
            KeeperAnswer.Update -> screen.value = GetKeysFailed(GetKeysProblem.UPDATE)
            KeeperAnswer.Unreadable -> screen.value = GetKeysFailed(GetKeysProblem.UNREADABLE)
            KeeperAnswer.NotASuiteApp -> screen.value = GetKeysFailed(GetKeysProblem.NOT_A_SUITE_APP)
            // Answers of Sign a device, which this screen never asks for.
            is KeeperAnswer.Signed, KeeperAnswer.OtherKey -> screen.value = GetKeysFailed(GetKeysProblem.UNREADABLE)
        }
    }

    private fun store(keys: HandedOverKeys) {
        screen.value = GetKeysWorking
        viewModelScope.launch {
            screen.value = try {
                withContext(background) { stored(keys) }
            } catch (failed: BlobException) {
                GetKeysFailed(if (failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) GetKeysProblem.DAMAGED else GetKeysProblem.NOT_NOW)
            } catch (_: CannotMakeHardwareKeyException) {
                GetKeysFailed(GetKeysProblem.CANNOT_MAKE_KEY)
            }
        }
    }

    private suspend fun stored(keys: HandedOverKeys): GetKeysScreen {
        val lockMayBeOn = crypto.appLockMayBeOn()
        val result = try {
            crypto.setup.storeHandedOverKeys(keys)
        } catch (failed: BlobException) {
            // The last step of a write can fail with its file in place: what is stored decides, not the failure.
            when (crypto.setup.isStored(keys)) {
                true -> KeySetupResult.STORED
                false -> throw failed
                null -> return GetKeysFailed(GetKeysProblem.CANNOT_TELL)
            }
        }
        return when (result) {
            KeySetupResult.STORED -> {
                val off = lockMayBeOn && crypto.appLockIsSurelyOff()
                if (off) withContext(Dispatchers.Main.immediate) { onAppLockChanged() }
                GetKeysDone(keys.keyId.toString(), appLockOff = off)
            }
            KeySetupResult.OLDER_RECOVERY_KEY -> GetKeysFailed(GetKeysProblem.OLDER_KEY)
            KeySetupResult.KEY_ID_IN_USE -> GetKeysFailed(GetKeysProblem.KEY_ID_IN_USE)
            KeySetupResult.DIFFERENT_RECOVERY_KEY -> GetKeysFailed(GetKeysProblem.DIFFERENT_KEY, crypto.status().keyId?.toString())
        }
    }
}
