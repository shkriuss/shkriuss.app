package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.SignedJoin
import app.shkriuss.core.security.SignDeviceAnswer
import app.shkriuss.core.security.SigningApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** The steps of docs/apps/sync/spec.md, "The join steps", 1 to 8. */
enum class JoinStep {
    START,
    ADDRESS,
    HOW,
    DEVICE_CODE,
    SETUP_CODE,
    ALLOW,
    JOINING,
    DELETE_SETUP_CODE,
}

/** A line a join step shows under its field or its buttons. */
sealed interface JoinLine {
    /** A line of step 2, which `enrol` and its check also give. */
    data class OfAddress(val step: AddressStep) : JoinLine

    /** "Enter the 8 characters of the code." */
    data object EnterTheCode : JoinLine

    /** "The code is wrong, used or too old." at step 4. */
    data object WrongCode : JoinLine

    /** The same at step 5, with "Check the secret SETUP_CODE in the dashboard: this code, with no spaces." */
    data object WrongSetupCode : JoinLine

    /** "Delete the setup codes that Sync lists first." */
    data object TooManySetupCodes : JoinLine

    /** "Sync could not make a key for this phone. Try again." */
    data object CouldNotMakeKey : JoinLine

    /** "Sync could not save. Try again." */
    data object NotSaved : JoinLine

    /** `REFUSED`: "Sync cannot use Water: one of the two is signed otherwise or not up to date. Update both apps." */
    data class SignRefused(val app: String) : JoinLine

    /** `UPDATE`: "Update both apps, Water and Sync." */
    data class SignUpdate(val app: String) : JoinLine

    /** `NOT_KEEPER`: "Water does not keep the recovery key now." */
    data class NotKeeper(val app: String) : JoinLine

    /** `0A` for a key no app here holds: "This server belongs to another recovery key, with the short name 1a2b3c4d. …" */
    data class OtherAccount(val keyId: String) : JoinLine

    /** `04` twice: "The server refused this phone. Try again later." */
    data object ServerRefused : JoinLine

    /** "Could not reach the server." */
    data object CouldNotReach : JoinLine
}

/** What the join steps show. */
data class JoinScreen(
    val step: JoinStep = JoinStep.START,
    /** The field of step 2. */
    val address: String = "",
    /** The field of step 4. Never stored: Android's saved state does not hold it either. */
    val code: String = "",
    val line: JoinLine? = null,
    /** Counts the lines the steps showed, so that a step scrolls to each, also to one that says the same as the line before. */
    val linesShown: Int = 0,
    /** A call of this step goes: its button does nothing until it ends. */
    val busy: Boolean = false,
    /**
     * False for a server with no account: step 3 offers only a setup code.
     * Null when not known, as after Android ended Sync: step 3 asks `info`
     * again before it shows its rows.
     */
    val hasAccount: Boolean? = null,
    /** The setup code of step 5, once made and stored. */
    val setupCode: String? = null,
    /** The data apps of step 6, once Sync asked them. */
    val apps: SigningApps? = null,
    /** True at step 6 once the device key is made and the request is ready. */
    val canSign: Boolean = false,
    /** Step 7 offers **Try again**. */
    val canTryAgain: Boolean = false,
    /** Back is offered at step 7: false while `enrol`, or the check of it, waits for its answer. */
    val canGoBack: Boolean = true,
    /** The addresses whose setup code waits to be deleted from the Worker, each with its line on step 1. */
    val deleteSetupCode: List<String> = emptyList(),
    /** The address of step 8: the line it ends. */
    val joinedAddress: String? = null,
    /** After `0A` for an older key: Sync asks this data app again, by itself. */
    val askAgain: String? = null,
) {
    /**
     * Back goes to the step before. At step 1 it leaves the app. While a
     * step's work goes it is not offered, and the Back key does nothing:
     * work that ends after the step was left would store what the user
     * went back from. Step 2 is the one exception: Back cancels the check
     * of its address.
     */
    val backOffered: Boolean get() = step != JoinStep.START && (step != JoinStep.JOINING || canGoBack) &&
        (!busy || step == JoinStep.ADDRESS)

    /** This screen with [line], which says what went wrong, counted in [linesShown]. */
    internal fun saying(line: JoinLine): JoinScreen = copy(line = line, linesShown = linesShown + 1)

    /** Without the codes: a log or a crash report never holds them. */
    override fun toString(): String = "JoinScreen($step, busy=$busy, line=$line)"
}

/**
 * The ViewModel of the join steps (docs/apps/sync/spec.md, "The join
 * steps"). Each step calls [SyncJoin], which writes what the spec's
 * "Stopped between two writes" says, in its order. A device code and the
 * keeper's signed join stay in this ViewModel's memory only: neither is
 * stored, and neither goes into the screen's saved state.
 *
 * It opens where the stored state says the join is: at step 2 with the
 * address after a stop at step 3, at step 4 for a device code, at step 5
 * or 6 for a setup code, and at step 7 for a join whose `enrol` was sent,
 * which asks the server whether it took it. A Leave or a **Join again**
 * opens step 1 again.
 */
class JoinViewModel(
    private val services: SyncServices,
    private val parts: SyncScreenParts,
    private val work: CoroutineContext = Dispatchers.IO,
) : ViewModel() {
    private val join = services.join
    private val store = services.store
    private val screen = MutableStateFlow(JoinScreen())

    /** What the steps show. */
    val state: StateFlow<JoinScreen> = screen.asStateFlow()

    /** The device code typed at step 4, in its checked form. Memory only. */
    private var deviceCode: String? = null

    /** The request of step 6, for the device key of this join. */
    private var request: DeviceJoinRequest? = null

    /** The key ID a request names after `0A`, or null for the keeper's own. */
    private var olderKey: KeyId? = null

    /** The keeper's answer, for **Try again** at step 7. Memory only. */
    private var signed: SignedJoin? = null

    /** The data app asked to sign, until it answers. The screen's saved state holds it through [SignDeviceCall][app.shkriuss.core.security.SignDeviceCall]. */
    var asking: String? = null
        private set

    /** The data app that signed last, to ask again after `0A`. */
    private var signedBy: String? = null

    /** Step 6 asks [signedBy] again by itself, once, after `0A` named an older key. */
    private var askOnceMore = false

    /** Counts each move to another step: an answer that comes after a move changes nothing on the screen. */
    private var moves = 0L

    /** The address that step 2 shows after **Join again** or Back to step 1. */
    private var fillIn = ""

    /** A cancel of the join goes, [joinAgain] or Back to step 1: step 1 waits for it. Before `init`, which may set it. */
    private var waitingForCancel = false

    /** The steps opened, once the checks at start ended. */
    private var opened = false

    /**
     * A keeper's answer that came, after Android ended Sync, before step 6
     * could take it: before the steps opened, or before step 6 had its
     * apps, whose names its lines use. Step 6 takes it then.
     */
    private var waiting: Pair<String, SignDeviceAnswer>? = null

    init {
        // A cancel that a screen left since asked for: step 1 waits for it here too.
        services.joinCancel()?.let { waitFor(it) }
        val first = store.now()
        // Until the checks at start ended, a join shows where it was, and its buttons do nothing.
        screen.value = opening(first).let { if (first.stage == Stage.NOT_JOINED) it else it.copy(busy = true) }
        val untouched = moves
        viewModelScope.launch {
            services.awaitStart()
            // Step 1 that the user already left, or Back meanwhile, stays as the user made it.
            if (moves == untouched) open(first, store.now())
            opened = true
            answerThatWaited()
            var before = store.now().stage
            store.state.collect { state ->
                screen.update { it.copy(deleteSetupCode = state.deleteSetupCode) }
                // A Leave or Join again: the steps open at step 1 again.
                if (state.stage == Stage.NOT_JOINED && (before == Stage.JOINED || before == Stage.STOPPED)) restart()
                before = state.stage
            }
        }
    }

    /**
     * Opens the steps where the join is [now], after the checks at start,
     * which found it [seen], or as their check of a sent `enrol` found it,
     * when that check ended before the steps were made. A join whose
     * `enrol` was sent, and that the
     * start found taken, ends at step 8 if it showed a setup code; one that
     * the start found closed shows step 2 with the line of a closed server.
     */
    private fun open(seen: SyncState, now: SyncState) {
        moves++
        val atStart = services.takeEnrolAtStart()
        // The join is being cancelled: what the start found of it is not shown.
        if (waitingForCancel) {
            screen.value = opening(now)
            return
        }
        // The checks at start may have ended before these steps were made: the join as they found it is the one opened.
        val first = if (seen.stage != Stage.ENROL_SENT && atStart != null) atStart.sent else seen
        if (first.stage == Stage.ENROL_SENT && now.stage == Stage.JOINED) {
            // A setup code that showed, used or not.
            if (first.setupCode != null) {
                screen.value = JoinScreen(step = JoinStep.DELETE_SETUP_CODE, joinedAddress = now.address, deleteSetupCode = now.deleteSetupCode)
            } else {
                restart()
            }
            return
        }
        if (first.stage == Stage.ENROL_SENT && now.stage == Stage.NOT_JOINED) {
            val shown = first.address?.let(ServerAddress::shown).orEmpty()
            screen.value = JoinScreen(step = JoinStep.ADDRESS, address = shown, line = JoinLine.OfAddress(AddressStep.Closed), deleteSetupCode = now.deleteSetupCode)
            return
        }
        screen.value = opening(now)
        when {
            // The start asked `heads` already: its answer is shown, and the server is not asked again. Also when it took
            // the join back before `enrol`, as for a key the server removed: step 6 then makes a new key.
            first.stage == Stage.ENROL_SENT && atStart != null && (now.stage == Stage.ENROL_SENT || now.stage == Stage.JOINING) ->
                enrolAnswered(atStart.answer)
            now.stage == Stage.ENROL_SENT -> checkSentEnrol()
            // The same setup code shows again, and the same device key is used.
            screen.value.step == JoinStep.SETUP_CODE -> makeSetupCode()
            screen.value.step == JoinStep.ALLOW -> prepareAllow()
        }
    }

    /** The step the stored state [now] says, as "Stopped between two writes" asks. Step 1 while a cancel goes, busy. */
    private fun opening(now: SyncState): JoinScreen {
        val base = JoinScreen(deleteSetupCode = now.deleteSetupCode)
        if (waitingForCancel) return base.copy(address = fillIn, busy = true)
        val shown = now.address?.let(ServerAddress::shown).orEmpty()
        return when (now.stage) {
            Stage.JOINING -> when (now.codeKind) {
                null -> base.copy(step = JoinStep.ADDRESS, address = shown)
                CodeKind.DEVICE_CODE -> base.copy(step = JoinStep.DEVICE_CODE, address = shown)
                CodeKind.SETUP_CODE -> if (now.deviceId != null) {
                    base.copy(step = JoinStep.ALLOW, address = shown, setupCode = now.setupCode)
                } else {
                    base.copy(step = JoinStep.SETUP_CODE, address = shown, setupCode = now.setupCode)
                }
            }
            Stage.ENROL_SENT -> base.copy(step = JoinStep.JOINING, address = shown, busy = true, canGoBack = false)
            else -> base.copy(address = fillIn)
        }
    }

    /** The join changed under a step, as a cancel at start does: the steps open where it is now, and that step's work starts. */
    private fun reopen() {
        val now = store.now()
        open(now, now)
    }

    /** Step 1 opens anew. While a cancel goes it stays busy until the keys are deleted too, and [waitFor] then opens it again. */
    private fun restart() {
        moves++
        forgetTheJoin()
        asking = null
        screen.value = JoinScreen(address = fillIn, busy = waitingForCancel, deleteSetupCode = store.now().deleteSetupCode)
    }

    /**
     * Step 1 waits, busy, with the address of [cancel], until it has ended,
     * also one that a screen left since asked for. Then it opens anew, or
     * says Sync could not save. [onDone] gets whether it saved.
     */
    private fun waitFor(cancel: JoinCancel, onDone: (Boolean) -> Unit = {}) {
        waitingForCancel = true
        fillIn = cancel.address
        restart()
        viewModelScope.launch {
            val saved = try {
                cancel.done.await()
            } finally {
                waitingForCancel = false
            }
            if (saved) restart() else showLine(JoinLine.NotSaved)
            onDone(saved)
        }
    }

    /**
     * What this ViewModel holds of one join goes, as when a new address
     * starts another: a device code, the request and its key ID after
     * `0A`, and the keeper's answer.
     */
    private fun forgetTheJoin() {
        waiting = null
        deviceCode = null
        request = null
        olderKey = null
        signed = null
        signedBy = null
        askOnceMore = false
    }

    /** Moves to [step] with what [change] sets. An answer on its way to the step before changes nothing. */
    private fun moveTo(step: JoinStep, change: (JoinScreen) -> JoinScreen = { it }) {
        moves++
        waiting = null
        screen.update { change(it.copy(step = step, line = null, busy = false, canSign = false, canTryAgain = false, canGoBack = true, askAgain = null)) }
    }

    /**
     * Runs [call] off the main thread with the step busy, then [then] on
     * the main thread if the step did not move meanwhile. The step's line
     * goes, unless [keepLine].
     */
    private fun <T> busyWith(call: () -> T, keepLine: Boolean = false, then: (T) -> Unit) {
        val at = moves
        screen.update { it.copy(busy = true, line = if (keepLine) it.line else null, canTryAgain = false) }
        viewModelScope.launch {
            val result = withContext(work) { call() }
            if (at != moves) return@launch
            screen.update { it.copy(busy = false) }
            then(result)
        }
    }

    private fun showLine(line: JoinLine, canTryAgain: Boolean = false) {
        screen.update { it.saying(line).copy(canTryAgain = canTryAgain, busy = false) }
    }

    // Step 1.

    /** **Join a server**. It does nothing while a cancel of the join goes. */
    fun start() {
        if (screen.value.step != JoinStep.START || screen.value.busy) return
        moveTo(JoinStep.ADDRESS)
        // Only Join again and Back to step 1 fill in the address: a later Leave opens step 1 with none.
        fillIn = ""
    }

    /** **Done** of a line to delete a setup code: the address leaves the list. */
    fun setupCodeDeleted(address: String) {
        val made = join.setupCodesMade(address)
        viewModelScope.launch {
            if (!withContext(work) { join.setupCodeDeleted(address, made) }) showLine(JoinLine.NotSaved)
        }
    }

    // Step 2.

    /**
     * The field of step 2. It takes no typing while **Next** checks it, so
     * the server asked is the one it shows. It keeps its focus and the
     * keyboard meanwhile.
     */
    fun setAddress(text: String) {
        if (screen.value.busy) return
        screen.update { it.copy(address = text, line = null) }
    }

    /** **Next** at step 2: the address is checked, then the server is asked for `info`. */
    fun enterAddress() {
        val now = screen.value
        if (now.step != JoinStep.ADDRESS || now.busy) return
        if (ServerAddress.of(now.address) == null) {
            showLine(JoinLine.OfAddress(AddressStep.NotAnAddress))
            return
        }
        busyWith({ join.enterAddress(now.address) }) { answer ->
            when (answer) {
                // The field shows the address as it is stored, as after a new start of Sync: lower case, IDNA, no `/`.
                // Nothing of an earlier join goes on to this one, such as its setup code or a key ID after `0A`.
                is AddressStep.Ready -> {
                    forgetTheJoin()
                    moveTo(JoinStep.HOW) {
                        it.copy(
                            hasAccount = answer.hasAccount,
                            address = ServerAddress.of(now.address)?.let(ServerAddress::shown) ?: it.address,
                            setupCode = null,
                            apps = null,
                        )
                    }
                }
                AddressStep.Changed -> Unit
                AddressStep.NotSaved -> showLine(JoinLine.NotSaved)
                else -> showLine(JoinLine.OfAddress(answer))
            }
        }
    }

    // Step 3.

    /** Step 3 opens. After Android ended Sync, which keeps no answer of `info`, it asks the server again. */
    private fun toStep3() {
        moveTo(JoinStep.HOW)
        if (screen.value.hasAccount == null) askAccount()
    }

    /** `info` again for step 3: its rows show once it says whether the server has an account. */
    private fun askAccount() {
        busyWith({ join.serverAccount() }) { answer ->
            when (answer) {
                is AddressStep.Ready -> screen.update { it.copy(hasAccount = answer.hasAccount) }
                // Another server at the address, or the join ended: step 2 starts the join again, with the address filled in.
                AddressStep.Changed -> moveTo(JoinStep.ADDRESS) { it.copy(address = store.now().address?.let(ServerAddress::shown) ?: it.address) }
                AddressStep.Closed -> showLine(JoinLine.OfAddress(answer))
                else -> showLine(JoinLine.OfAddress(answer), canTryAgain = true)
            }
        }
    }

    /** A row of step 3: how this phone gets its code. */
    fun choose(kind: CodeKind) {
        val now = screen.value
        if (now.step != JoinStep.HOW || now.busy || now.hasAccount == null || (kind == CodeKind.DEVICE_CODE && now.hasAccount == false)) return
        busyWith({ join.chooseCode(kind) }) { saved ->
            when {
                !saved -> showLine(JoinLine.NotSaved)
                kind == CodeKind.DEVICE_CODE -> moveTo(JoinStep.DEVICE_CODE) { it.copy(code = "") }
                else -> {
                    moveTo(JoinStep.SETUP_CODE)
                    makeSetupCode()
                }
            }
        }
    }

    // Step 4.

    /** The field of step 4. It takes no typing while the step waits for the checks at start, which open it anew. */
    fun setCode(text: String) {
        if (screen.value.busy) return
        screen.update { it.copy(code = text, line = null) }
    }

    /** **Next** at step 4: the code is checked here, and the server checks it at step 7. */
    fun enterCode() {
        val now = screen.value
        if (now.step != JoinStep.DEVICE_CODE || now.busy) return
        val code = DeviceCodeInput.of(now.code)
        if (code == null) {
            showLine(JoinLine.EnterTheCode)
            return
        }
        deviceCode = code
        moveTo(JoinStep.ALLOW)
        prepareAllow()
    }

    // Step 5.

    /** The setup code of this join, made and stored before it shows. The same code shows again. */
    fun makeSetupCode() {
        if (screen.value.step != JoinStep.SETUP_CODE || screen.value.busy) return
        // Only the code this call gives shows, with Copy and Continue.
        screen.update { it.copy(setupCode = null) }
        busyWith({ join.setupCode() }) { answer ->
            when (answer) {
                is SetupCodeStep.Code -> screen.update { it.copy(setupCode = answer.code) }
                SetupCodeStep.TooManyWaiting -> showLine(JoinLine.TooManySetupCodes)
                SetupCodeStep.NotSaved -> showLine(JoinLine.NotSaved, canTryAgain = true)
            }
        }
    }

    /** **Continue** at step 5. */
    fun continueWithSetupCode() {
        val now = screen.value
        if (now.step != JoinStep.SETUP_CODE || now.busy || now.setupCode == null) return
        moveTo(JoinStep.ALLOW) { it.copy(setupCode = now.setupCode) }
        prepareAllow()
    }

    // Step 6.

    /**
     * Step 6: the device key of this join, made here if it has none, and
     * the data apps that may sign. [keepLine] keeps the line the step
     * shows, such as a refusal.
     */
    fun prepareAllow(keepLine: Boolean = false) {
        if (screen.value.step != JoinStep.ALLOW || screen.value.busy) return
        val keyId = olderKey
        busyWith({ join.joinRequest(keyId) to parts.signingApps() }, keepLine) { (key, apps) ->
            when (key) {
                is KeyStep.Request -> {
                    request = key.request
                    // An app that did not answer, or none with keys: Try again asks the apps again.
                    val askAgain = apps.silent.isNotEmpty() || apps.withKeys.isEmpty()
                    screen.update { it.copy(apps = apps, canSign = true, canTryAgain = askAgain) }
                    answerThatWaited()
                    // After `0A` for an older key, the same app is asked again.
                    // Once, for the `0A` that named the older key: not each time step 6 opens again.
                    if (askOnceMore) {
                        askOnceMore = false
                        signedBy?.takeIf { keyId != null && asking == null }?.let { app -> screen.update { it.copy(askAgain = app) } }
                    }
                }
                KeyStep.CouldNotMake -> showLine(JoinLine.CouldNotMakeKey, canTryAgain = true)
                KeyStep.NotSaved -> showLine(JoinLine.NotSaved, canTryAgain = true)
                KeyStep.Changed -> reopen()
            }
        }
    }

    /**
     * A data app's button at step 6: the request it is asked to sign, or
     * null while a call goes or the request is not ready. The screen hands
     * it to the [DeviceSigner].
     */
    fun sign(app: String): DeviceJoinRequest? {
        val now = screen.value
        val ready = request
        if (now.step != JoinStep.ALLOW || now.busy || ready == null || asking != null) return null
        asking = app
        screen.update { it.copy(busy = true, line = null, askAgain = null) }
        return ready
    }

    /** The screen asked again after `0A`, or chose not to. */
    fun askedAgain() {
        screen.update { it.copy(askAgain = null) }
    }

    /**
     * What [app] answered. After Android ended Sync, the answer comes to a
     * new ViewModel, and waits until step 6 can take it.
     */
    fun signAnswer(app: String, answer: SignDeviceAnswer) {
        asking = null
        val now = screen.value
        if (!opened || (answer !is SignDeviceAnswer.Signed && now.step == JoinStep.ALLOW && now.apps == null)) {
            waiting = app to answer
            return
        }
        screen.update { it.copy(busy = false) }
        val label = labelOf(app)
        when (answer) {
            is SignDeviceAnswer.Signed -> signedWith(app, answer.signed)
            SignDeviceAnswer.Declined -> Unit
            SignDeviceAnswer.NotKeeper -> {
                showLine(JoinLine.NotKeeper(label))
                reloadApps()
            }
            SignDeviceAnswer.Update -> showLine(JoinLine.SignUpdate(label))
            // After a request that named an older key: the line of `0A` for any other key, at step 7.
            SignDeviceAnswer.OtherKey -> olderKey?.let { key ->
                moveTo(JoinStep.JOINING) { it.saying(JoinLine.OtherAccount(key.toString())) }
            } ?: showLine(JoinLine.SignRefused(label))
            SignDeviceAnswer.Refused, SignDeviceAnswer.Unreadable -> showLine(JoinLine.SignRefused(label))
        }
    }

    /** Gives step 6 the answer that [waiting] holds. A line of an answer goes with the step it belongs to. */
    private fun answerThatWaited() {
        val (app, answer) = waiting ?: return
        waiting = null
        if (answer is SignDeviceAnswer.Signed || screen.value.step == JoinStep.ALLOW) signAnswer(app, answer)
    }

    private fun labelOf(app: String): String {
        val apps = screen.value.apps
        return apps?.withKeys?.firstOrNull { it.packageName == app }?.label
            ?: apps?.silent?.firstOrNull { it.packageName == app }?.label
            ?: app
    }

    private fun reloadApps() {
        val at = moves
        viewModelScope.launch {
            val apps = withContext(work) { parts.signingApps() }
            if (at == moves) screen.update { it.copy(apps = apps) }
        }
    }

    private fun signedWith(app: String, answer: SignedJoin) {
        val state = store.now()
        val code = when (state.codeKind) {
            CodeKind.SETUP_CODE -> state.setupCode
            CodeKind.DEVICE_CODE -> deviceCode
            null -> null
        }
        if (state.stage != Stage.JOINING || code == null) {
            // A device code is never stored: after Android ended Sync, it is typed again.
            if (state.stage == Stage.JOINING && state.codeKind == CodeKind.DEVICE_CODE) moveTo(JoinStep.DEVICE_CODE) { it.copy(code = "") }
            return
        }
        signed = answer
        signedBy = app
        moveTo(JoinStep.JOINING) { it.copy(canGoBack = false) }
        val known = request
        busyWith({
            // After Android ended Sync, the request is made again from the same device key.
            val asked = known ?: (join.joinRequest(olderKey) as? KeyStep.Request)?.request
            if (asked == null) EnrolStep.NotForThisJoin else join.takeSignedJoin(answer, asked, code)
        }, then = ::enrolAnswered)
    }

    // Step 7.

    /**
     * **Try again**: at step 3 `info` again, at step 5 the code, at step 6
     * the key and the apps, at step 7 the same `enrol` or the check of the
     * one sent.
     */
    fun tryAgain() {
        val now = screen.value
        if (now.busy) return
        when (now.step) {
            JoinStep.HOW -> askAccount()
            JoinStep.ALLOW -> prepareAllow()
            JoinStep.SETUP_CODE -> makeSetupCode()
            JoinStep.JOINING -> enrolAgain()
            else -> Unit
        }
    }

    private fun enrolAgain() {
        val state = store.now()
        val answer = signed
        val code = if (state.codeKind == CodeKind.SETUP_CODE) state.setupCode else deviceCode
        val asked = request
        screen.update { it.copy(canGoBack = false) }
        when {
            // The keeper's answer was not taken yet: it is taken now.
            state.stage == Stage.JOINING && answer != null && asked != null && code != null ->
                busyWith({ join.takeSignedJoin(answer, asked, code) }, then = ::enrolAnswered)
            state.stage == Stage.ENROL_SENT && answer != null && code != null -> busyWith({ join.enrolAgain(answer, code) }, then = ::enrolAnswered)
            state.stage == Stage.ENROL_SENT -> checkSentEnrol()
            else -> reopen()
        }
    }

    /** A join whose `enrol` was sent and whose answer was not seen: `heads` tells whether the server took it. */
    private fun checkSentEnrol() {
        busyWith({ join.checkSentEnrol() }, then = ::enrolAnswered)
    }

    private fun enrolAnswered(answer: EnrolStep) {
        val kind = store.now().codeKind
        when (answer) {
            is EnrolStep.Joined -> if (answer.showedSetupCode) {
                moveTo(JoinStep.DELETE_SETUP_CODE) { it.copy(joinedAddress = store.now().address) }
            } else {
                restart()
            }
            EnrolStep.WrongCode -> if (kind == CodeKind.SETUP_CODE) {
                moveTo(JoinStep.SETUP_CODE) { it.saying(JoinLine.WrongSetupCode).copy(setupCode = store.now().setupCode) }
            } else {
                deviceCode = null
                moveTo(JoinStep.DEVICE_CODE) { it.saying(JoinLine.WrongCode).copy(code = "") }
            }
            is EnrolStep.OtherAccount -> {
                val keyId = answer.keyId
                if (olderKey != keyId && signedBy != null && signed?.keyId != keyId) {
                    // Perhaps the keeper holds that older key: it is asked again, naming it.
                    olderKey = keyId
                    askOnceMore = true
                    request = null
                    moveTo(JoinStep.ALLOW)
                    prepareAllow()
                } else {
                    screen.update { it.saying(JoinLine.OtherAccount(keyId.toString())).copy(canGoBack = true) }
                }
            }
            EnrolStep.KeyRemoved, EnrolStep.TooOld -> {
                request = null
                moveTo(JoinStep.ALLOW)
                prepareAllow()
            }
            EnrolStep.Closed -> {
                // The join is cancelled: nothing of it goes on to the next address.
                forgetTheJoin()
                moveTo(JoinStep.ADDRESS) { it.saying(JoinLine.OfAddress(AddressStep.Closed)).copy(setupCode = null, apps = null, hasAccount = null) }
            }
            // "Try again later.": no button.
            EnrolStep.Refused -> showJoiningLine(JoinLine.ServerRefused, canTryAgain = false)
            EnrolStep.Unreachable -> showJoiningLine(JoinLine.CouldNotReach)
            // Back to step 6, to sign again. A device code is typed again only when this ViewModel no longer has it.
            EnrolStep.NotTaken -> if (kind == CodeKind.SETUP_CODE || deviceCode != null) {
                moveTo(JoinStep.ALLOW)
                prepareAllow()
            } else {
                moveTo(JoinStep.DEVICE_CODE) { it.copy(code = "") }
            }
            EnrolStep.NotForThisJoin -> {
                request = null
                moveTo(JoinStep.ALLOW) { it.saying(JoinLine.SignRefused(signedBy?.let(::labelOf).orEmpty())) }
                prepareAllow(keepLine = true)
            }
            EnrolStep.Changed -> reopen()
            is EnrolStep.Line -> showJoiningLine(JoinLine.OfAddress(answer.line))
            EnrolStep.NotSaved -> showJoiningLine(JoinLine.NotSaved)
        }
    }

    /** A line at step 7, with **Try again** unless [canTryAgain] is false. Back is offered too: nothing is on its way. */
    private fun showJoiningLine(line: JoinLine, canTryAgain: Boolean = true) {
        screen.update { it.saying(line).copy(canTryAgain = canTryAgain, busy = false, canGoBack = true) }
    }

    // Step 8.

    /** **Done** at step 8: this server's address leaves the list, and Apps opens. */
    fun setupCodeDone() {
        val address = screen.value.joinedAddress ?: return restart()
        val made = join.setupCodesMade(address)
        busyWith({ join.setupCodeDeleted(address, made) }) { saved -> if (saved) restart() else showLine(JoinLine.NotSaved) }
    }

    // Back.

    /**
     * Back: to the step before. Back to step 1 cancels the join. From step
     * 8 it goes to Apps, which keeps the line to delete the setup code.
     * From step 7, once the answer to a sent `enrol` failed, the join goes
     * back before it. False at step 1, where Back leaves the app, and while
     * a step's work goes, where it does nothing.
     */
    fun back(): Boolean {
        val now = screen.value
        // Not while a step's work goes, as `backOffered` says: work that ends after the step was left would store what the user went back from.
        if (!now.backOffered) return false
        when (now.step) {
            JoinStep.START -> return false
            JoinStep.ADDRESS -> {
                // At the press, also while `info` is on its way: its answer then starts no join, also once Sync is left.
                join.leaveAddressCheck()
                // A join that `info` started already is cancelled, also when Sync is left at once. Nothing of it goes on
                // to the next, such as its setup code or a key ID after `0A`. The field keeps what was typed.
                // Step 1 waits for the cancel, so that it cannot take a join started after it.
                waitFor(services.cancelJoin(now.address, work))
            }
            JoinStep.HOW -> moveTo(JoinStep.ADDRESS)
            JoinStep.DEVICE_CODE -> toStep3()
            JoinStep.SETUP_CODE -> toStep3()
            // Not while a data app is asked: its answer would come to another step.
            JoinStep.ALLOW -> if (asking != null) {
                return false
            } else if (store.now().codeKind == CodeKind.DEVICE_CODE) {
                moveTo(JoinStep.DEVICE_CODE)
            } else {
                moveTo(JoinStep.SETUP_CODE) { it.copy(setupCode = store.now().setupCode) }
            }
            JoinStep.JOINING -> when {
                !now.canGoBack -> return false
                // The answer to a sent `enrol` failed: the join goes back before it, to sign and send again.
                store.now().stage == Stage.ENROL_SENT -> busyWith({ join.leaveSentEnrol() }, then = ::enrolAnswered)
                else -> {
                    moveTo(JoinStep.ALLOW)
                    prepareAllow()
                }
            }
            JoinStep.DELETE_SETUP_CODE -> restart()
        }
        return true
    }

    /**
     * **Join again** or **Join another server** on Apps: the server's values
     * go first, then the keys, and step 1 opens. **Join again** keeps the
     * address for step 2. False if Sync could not save.
     *
     * Step 1 can show as soon as the server's values are gone, while the
     * keys are still deleted. Until that ends, the steps are busy and
     * **Join a server** does nothing: step 1 then opens anew, and would
     * take back a step 2 that a tap opened meanwhile. The cancel goes on
     * Sync's services: also when Sync is closed at once, and a screen
     * opened since waits for it too.
     */
    fun joinAgain(keepAddress: Boolean, onDone: (Boolean) -> Unit = {}) {
        // A second press while the first one goes does nothing: it could cancel a join started after the first.
        if (waitingForCancel) return
        val address = if (keepAddress) store.now().address?.let(ServerAddress::shown).orEmpty() else ""
        waitFor(services.cancelJoin(address, work), onDone)
    }
}
