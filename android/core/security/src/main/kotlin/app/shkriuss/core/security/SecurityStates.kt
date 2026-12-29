package app.shkriuss.core.security

import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.HardwareKeyKind
import app.shkriuss.core.crypto.SecurityLevel

/** What went wrong in a flow, as the screen says it. No answer carries a key, a word or a cause. */
enum class SecurityProblem {
    /** The Keystore cannot be used now, for example while the phone is locked. Nothing was lost. */
    NOT_NOW,

    /** A key file is damaged, and the words did not repair it. */
    DAMAGED,

    /** Android could not make a hardware key. */
    CANNOT_MAKE_KEY,

    /** The key ID of the words already names another key of this app. Very rare. */
    KEY_ID_IN_USE,

    /** A keyset that seals file keys is damaged. Those files are given up first. */
    FILE_KEYS_DAMAGED,

    /** A setup stopped half way, or key files went missing. The security screen finishes it or starts over. */
    SETUP_UNFINISHED,

    /** The app already has its keys from a recovery key. */
    ALREADY_SET_UP,

    /** Storing the keys failed, and what is stored cannot be read now: they may be stored. The user must keep the words. */
    CANNOT_TELL,
}

/** Whether the recovery key is kept on this phone at the end of a flow. */
enum class Kept {
    /** This app keeps it, behind the system prompt. */
    KEPT,

    /** The user did not keep it this time. */
    NOT_KEPT,

    /** The phone has no screen lock, so no app can keep it. */
    NO_SCREEN_LOCK,
}

/** What the keeping step says under its button. */
enum class KeepNote {
    /** The user closed the system prompt. */
    CANCELLED,

    /** The system prompt ended with an error, for example after too many tries. */
    FAILED,
}

/**
 * One request to show Android's system prompt. Only the module makes
 * one, for one `PromptStep`; a screen in the Catalog never has one.
 *
 * [askedAt] is what its screen noted on the main thread when the prompt
 * was asked for, before it showed: the count of stops of the screen that
 * shows the words, or the app lock's mark of its locks. The answer of
 * the prompt counts only if that has not changed since. It belongs to
 * this one request, so a later request cannot lend an older prompt its
 * own. A screen that needs none leaves it 0.
 */
class PromptRequest internal constructor(
    internal val id: Int,
    internal val step: app.shkriuss.core.crypto.PromptStep<*>,
    internal val askedAt: Int = 0,
) {
    override fun toString(): String = "PromptRequest($id)"
}

/**
 * One request of the lock screen of [AppLockGate] to show the system
 * prompt. [step] unlocks the Lock key. It is null while the state of the
 * app lock cannot be read: the prompt then has no key, and it only opens
 * the gate ([AppLockWatcher]). [askedAt] is the app lock's mark of its
 * locks when the prompt was asked for, as in [PromptRequest].
 */
class UnlockRequest internal constructor(
    internal val id: Int,
    internal val step: app.shkriuss.core.crypto.PromptStep<*>?,
    internal val askedAt: Int,
) {
    override fun toString(): String = "UnlockRequest($id)"
}

/** A screen of the create flow ([CreateRecoveryKeyActivity]). */
sealed interface CreateScreen

/** A screen of the enter flow ([EnterRecoveryKeyActivity]). */
sealed interface EnterScreen

/** The steps the create and the enter flow share: storing, keeping, done, or a failure. */
sealed interface FlowStep : CreateScreen, EnterScreen

/** Waiting for the keys. */
data object FlowWorking : FlowStep

/**
 * The keys are stored, and the recovery key can be kept on this phone.
 * [prompt] is set while the system prompt is open.
 */
data class FlowKeeping(val prompt: PromptRequest? = null, val note: KeepNote? = null) : FlowStep

/**
 * Another app, or several, already keeps this recovery key ([keepers], by
 * name). The user chooses whether to keep it here too, before the system
 * prompt ("Creating it", step 6, in crypto-design.md).
 */
data class FlowKeepAsk(val keepers: List<String>) : FlowStep

/**
 * The flow is done. [kept] is null when nobody can tell now whether this
 * phone keeps the recovery key: it may still keep a copy from before that
 * cannot be read just then. [appLockOff] is true when storing the keys
 * turned the app lock off: a repaired key file of the app lock, or the
 * words after the app lock was reset. The screen then says how to turn it
 * on again. [keptIn] names the other apps that keep this recovery key,
 * when this app does not keep it too or cannot tell: then the paper is not
 * the only copy.
 */
data class FlowDone(val kept: Kept?, val appLockOff: Boolean = false, val keptIn: List<String> = emptyList()) : FlowStep

/**
 * The flow stopped. Nothing was stored, or what was stored is whole. Only
 * [SecurityProblem.CANNOT_TELL] leaves open whether the keys are stored.
 */
data class FlowFailed(val problem: SecurityProblem) : FlowStep

/** What a recovery key is and how to keep it safe, before the words are shown. */
data object CreateIntro : CreateScreen

/** The 24 words. [mismatch] is true after a wrong answer in [CreateConfirm]. */
data class CreateWords(val words: List<String>, val mismatch: Boolean = false) : CreateScreen

/** Four of the words, at [positions] (from 1), with what the user typed for each. */
data class CreateConfirm(val positions: List<Int>, val answers: List<String>) : CreateScreen

/**
 * The words typed so far: [words] holds 24 entries, empty where no word
 * is entered yet. [current] (from 0) is the word being typed, [typed] its
 * letters. [notInList] (from 1) or [doNotBelong] say what the check found.
 */
data class EnterWords(
    val words: List<String>,
    val current: Int,
    val typed: String,
    val notInList: Int? = null,
    val doNotBelong: Boolean = false,
) : EnterScreen {
    /** True when every one of the 24 words is entered. */
    val complete: Boolean get() = words.none { it.isEmpty() }
}

/** The words are an older recovery key of this app. Nothing was stored. */
data object EnterOlderKey : EnterScreen

/**
 * The app has its keys, or those of a setup that stopped, from another
 * recovery key. [keyId] is its public short name, if the app can tell it.
 * Nothing was stored.
 */
data class EnterDifferentKey(val keyId: String?) : EnterScreen

/**
 * The words do not finish an unfinished setup, or bring back what a
 * finished one lost. The user can start over with them.
 * [losesFiles] is true if files of the app that do not open now can then
 * never be opened again.
 */
data class EnterStartOverOffer(val losesFiles: Boolean = false) : EnterScreen

/** A screen of the show flow ([ShowRecoveryKeyActivity]). */
sealed interface ShowScreen

/** Before the prompt. [prompt] is set while the system prompt is open. */
data class ShowIntro(val prompt: PromptRequest? = null, val note: KeepNote? = null) : ShowScreen

/**
 * The 24 words, shown once after one prompt. [otherKeyId] is the short name
 * of their recovery key if it is not the one this app has its keys from:
 * the screen then says so, and offers to enter the app's own words.
 */
data class ShowWords(val words: List<String>, val otherKeyId: String? = null) : ShowScreen

/** This app does not keep the recovery key, or its Recovery guard is gone. */
data object ShowNotKept : ShowScreen

/** The kept recovery key is damaged: two prompts in a row could not open it. The words repair it. */
data object ShowDamaged : ShowScreen

/**
 * The keys cannot be read now, so nobody can tell whether the recovery key
 * is kept, or one prompt could not open the kept key. The user tries again.
 */
data object ShowNotNow : ShowScreen

/** A kept recovery key that is not the one this app has its keys from, as a prompt found out since the app started. */
enum class OtherKeptKey {
    NONE,

    /** Its words did not show yet. Until then nothing takes its place, so the screen offers only to show them. */
    NOT_SHOWN,

    /** Its words showed. They can show again, and the app's own recovery key can take its place. */
    SHOWN,
}

/** Where the recovery key of this app stands. */
enum class RecoveryKeyState {
    /** The app has no recovery key yet. */
    NONE,

    /**
     * A setup stopped half way, or key files went missing, `record` among
     * them ("Unfinished, or a new app" in crypto-design.md).
     */
    UNFINISHED,

    /** The app has its keys from a recovery key. */
    SET_UP,
}

/** One hardware key of the app, and where it lives. */
data class KeyRow(val kind: HardwareKeyKind, val level: SecurityLevel)

/** What the security screen ([SecurityActivity]) shows. Nothing here is secret. */
data class SecurityState(
    val loaded: Boolean = false,
    val recoveryKey: RecoveryKeyState = RecoveryKeyState.NONE,
    /** The public short name of the recovery key, eight hex digits. */
    val keyId: String? = null,
    /** Whether this app keeps the recovery key. Null while the kept copy cannot be read: then nobody can tell. */
    val kept: Kept? = Kept.NOT_KEPT,
    /** Whether this phone keeps another recovery key than the app's instead. [kept] is then [Kept.NOT_KEPT]. */
    val otherKey: OtherKeptKey = OtherKeptKey.NONE,
    val hasScreenLock: Boolean = true,
    val keys: List<KeyRow> = emptyList(),
    /** True if [keys] may lack a key that the app cannot read now. An empty list then does not mean that there is none. */
    val keysUnsure: Boolean = false,
    /**
     * True if the user can start over with a new recovery key: a setup is
     * unfinished, or key files or hardware keys of a finished one are gone,
     * and nothing on this phone brings them back, also no other app
     * ([offersStartOver]).
     */
    val canStartOver: Boolean = false,
    /** True if one of [keepers] keeps the recovery key of this app ([keysComeBackFrom]): nobody needs to start over then. */
    val keysAreInAnotherApp: Boolean = false,
    /** True if files of the app that do not open now can never be opened again after that. */
    val startingOverLosesFiles: Boolean = false,
    val needsRepair: Boolean = false,
    /** True if a key file that the words bring back is missing, though the app has its keys. */
    val keysAreMissing: Boolean = false,
    /** True if Android cannot read a key file now that the words can write again. It may pass in a moment. */
    val canWriteUnreadableAgain: Boolean = false,
    val filesCanBeGivenUp: Boolean = false,
    /** Whether the app lock is on, off, or was reset because the screen lock was removed. */
    val appLock: AppLockState = AppLockState.OFF,
    /** True if nobody can tell whether the app lock is on, because its key file is damaged or cannot be read. */
    val appLockUnsure: Boolean = false,
    /** True if the keys could not be read now. */
    val failed: Boolean = false,
    /** The other apps of the suite on this phone that keep a recovery key (ADR 0041). */
    val keepers: List<KeeperApp> = emptyList(),
) {
    /** The keepers of this app's own recovery key. */
    val ownKeepers: List<KeeperApp> get() = keepers.filter { it.keyId == keyId }

    /**
     * The keepers that the "Get the keys" choices offer (ADR 0041, point
     * 14): those of this app's own recovery key when its short name is
     * known, and every keeper when it is not, as when `record` is
     * damaged. Storing refuses the keys of another recovery key anyway.
     */
    val getKeysKeepers: List<KeeperApp> get() = if (keyId != null) ownKeepers else keepers

    /**
     * True if this phone certainly keeps no words that the user has not
     * seen. Only then does a user without the words of this app need to
     * start over: kept words may bring everything back.
     */
    val keepsNoUnseenWords: Boolean get() = kept != null && kept != Kept.KEPT && otherKey != OtherKeptKey.NOT_SHOWN

    /** True if a key file is damaged, missing or cannot be read, and the 24 words can put that right. */
    val wordsRepair: Boolean get() = needsRepair || keysAreMissing || canWriteUnreadableAgain

    /** True if any key is not protected by hardware. */
    val softwareOnly: Boolean get() = keys.any { it.level == SecurityLevel.SOFTWARE }
}
