package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.CannotMakeHardwareKeyException
import app.shkriuss.core.crypto.DeviceId
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.DeviceKeyGoneException
import app.shkriuss.core.crypto.DeviceNames
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.crypto.SignedJoin
import app.shkriuss.core.crypto.SyncKeys
import app.shkriuss.core.data.Clock
import app.shkriuss.core.sync.SyncId
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** What the server address step found (docs/apps/sync/spec.md, join step 2). */
sealed interface AddressStep {
    /** The server answered as a sync server of version 1. With no account it takes only a setup code. */
    data class Ready(val hasAccount: Boolean) : AddressStep

    /** "Enter only the address, such as sync.example.workers.dev." */
    data object NotAnAddress : AddressStep

    /** "Could not reach the server. Check the address and that the phone is online." */
    data object Unreachable : AddressStep

    /** "The server's certificate is not one this phone trusts." */
    data object Untrusted : AddressStep

    /**
     * "The server's certificate is not valid at this phone's date and time.
     * …" It names the phone's clock, and not by how much it is off: the
     * certificate may as well have expired.
     */
    data object CertificateDates : AddressStep

    /** "This address does not answer as a sync server." */
    data object NotASyncServer : AddressStep

    /** "Update the Sync app." */
    data object UpdateSync : AddressStep

    /** "Update your server." */
    data object UpdateServer : AddressStep

    /** "This server was closed. Deploy a new server to sync again." */
    data object Closed : AddressStep

    /** "This phone's clock is off by …": the server's clock minus the phone's. */
    data class ClockOff(val offset: Long) : AddressStep

    /** "Sync could not save. Try again." */
    data object NotSaved : AddressStep

    /** **Back**, or another address, while `info` was on its way: its answer changed nothing. */
    data object Changed : AddressStep
}

/** What the setup code step gives. */
sealed interface SetupCodeStep {
    data class Code(val code: String) : SetupCodeStep {
        override fun toString(): String = "Code"
    }

    /** "Delete the setup codes that Sync lists first." */
    data object TooManyWaiting : SetupCodeStep

    data object NotSaved : SetupCodeStep
}

/** What making the device key for join step 6 gives. */
sealed interface KeyStep {
    /** What the data app is asked to sign. */
    data class Request(val request: DeviceJoinRequest) : KeyStep

    /** "Sync could not make a key for this phone. Try again." */
    data object CouldNotMake : KeyStep

    data object NotSaved : KeyStep

    /** **Back**, a cancel or another address while the key was made: nothing was written, and the key is gone. */
    data object Changed : KeyStep
}

/** What `enrol`, or the check of a join whose `enrol` was sent, gave (docs/apps/sync/spec.md, join step 7). */
sealed interface EnrolStep {
    /** Joined. [showedSetupCode] says whether step 8 follows. */
    data class Joined(val showedSetupCode: Boolean) : EnrolStep

    /** `09`. A device code goes back to step 4, a setup code stays at step 5. */
    data object WrongCode : EnrolStep

    /** `0A`: the server's current key ID. */
    data class OtherAccount(val keyId: KeyId) : EnrolStep

    /** `03`: the key was deleted. The join goes back to step 6 with a new key. */
    data object KeyRemoved : EnrolStep

    /** `06`: the join is cancelled. */
    data object Closed : EnrolStep

    /** `04` twice: "The server refused this phone. Try again later." */
    data object Refused : EnrolStep

    /** No answer: "Could not reach the server." */
    data object Unreachable : EnrolStep

    /** The statement is older than 10 minutes: back to step 6. */
    data object TooOld : EnrolStep

    /** The server did not take the `enrol` that was sent: a setup code goes back to step 6, a device code to step 4. */
    data object NotTaken : EnrolStep

    /** The data app's answer is not for what was asked. */
    data object NotForThisJoin : EnrolStep

    /** The join was cancelled or started anew while the request was on its way: its answer changed nothing. */
    data object Changed : EnrolStep

    /** `05`, `01`, an answer that breaks its layout or a refused certificate: the line of step 2 that [line] names. */
    data class Line(val line: AddressStep) : EnrolStep

    /** "Sync could not save. Try again." */
    data object NotSaved : EnrolStep
}

/**
 * The join steps (docs/apps/sync/spec.md, "The join steps"), each with the
 * writes of "Stopped between two writes" in their order. The screens keep
 * a device code and the signed join in memory only: a device code is never
 * stored.
 */
class SyncJoin(
    private val store: SyncStateStore,
    private val server: SyncServer,
    private val keys: SyncKeys,
    private val scheduler: Scheduler,
    private val clock: Clock,
    /** Android's model name, the first name of this phone. */
    private val model: String,
) {
    /** Counts each address entered and each cancel, so that an `info` answer counts only for the newest one. */
    private val attempts = AtomicLong()

    /**
     * Held while a join makes its device key and writes it, from the check
     * of a keeper's answer to its write, and while the start deletes the
     * keys that no state names.
     */
    private val keyWork = Any()

    /** Writes what [change] gives, or nothing for null. True when it wrote. */
    private fun writeIf(change: (SyncState) -> SyncState?): Boolean {
        var applied = false
        store.update { state -> change(state)?.also { applied = true } ?: state }
        return applied
    }

    /**
     * Step 2: checks the address, asks for `info`, and starts the join with
     * it. An answer that comes after **Back**, a cancel or another address
     * changes nothing.
     */
    fun enterAddress(typed: String): AddressStep {
        val attempt = attempts.incrementAndGet()
        val before = store.now()
        // A joined phone leaves its server, or joins again, before it joins another.
        if (before.stage == Stage.JOINED || before.stage == Stage.STOPPED) return AddressStep.NotSaved
        val address = ServerAddress.of(typed) ?: return AddressStep.NotAnAddress
        val info = when (val checked = checkInfo(address)) {
            is InfoCheck.Passed -> checked.info
            is InfoCheck.Failed -> return checked.line
        }
        val joining = before.stage == Stage.JOINING || before.stage == Stage.ENROL_SENT
        val sameServer = joining && before.serverId == info.serverId && before.address == address
        var changed = false
        try {
            store.update { state ->
                if (attempts.get() != attempt || !state.sameJoinAs(before)) {
                    changed = true
                    return@update state
                }
                // A new join starts with no close: a close belongs to the join it was made in.
                val kept = if (sameServer) state else SyncState(deleteSetupCode = state.deleteSetupCode, filesOnMobile = state.filesOnMobile)
                kept.copy(
                    stage = Stage.JOINING,
                    stop = null,
                    joinedAt = clock.nowMillis(),
                    address = address,
                    serverId = info.serverId,
                    limits = info.limits,
                    infoAt = clock.nowMillis(),
                )
            }
        } catch (_: CouldNotSaveException) {
            return AddressStep.NotSaved
        }
        if (changed) return AddressStep.Changed
        // Another server ID drops the old key and the setup code.
        if (!sameServer) deleteKeys(keys, before.deviceAlias)
        return AddressStep.Ready(hasAccount = info.state == ServerState.IN_USE)
    }

    /**
     * Step 3 after Android ended Sync, which keeps no answer of `info`:
     * whether the join's server has an account, from `info` again, with
     * the lines of step 2. Writes nothing. [AddressStep.Changed] when the
     * join is no longer at its first steps, or the address answers with
     * another server ID: step 2 then starts the join again.
     */
    fun serverAccount(): AddressStep {
        val state = store.now()
        if (state.stage != Stage.JOINING) return AddressStep.Changed
        val address = state.address ?: return AddressStep.Changed
        val info = when (val checked = checkInfo(address)) {
            is InfoCheck.Passed -> checked.info
            is InfoCheck.Failed -> return checked.line
        }
        if (info.serverId != state.serverId) return AddressStep.Changed
        return AddressStep.Ready(hasAccount = info.state == ServerState.IN_USE)
    }

    /** `info` of [address], with the checks of step 2: the versions, a closed server and the phone's clock. */
    private fun checkInfo(address: String): InfoCheck {
        val info = when (val answer = server.info(address)) {
            is ServerAnswer.Done -> answer.value
            ServerAnswer.UntrustedCertificate -> return InfoCheck.Failed(AddressStep.Untrusted)
            ServerAnswer.CertificateDates -> return InfoCheck.Failed(AddressStep.CertificateDates)
            ServerAnswer.Unreachable -> return InfoCheck.Failed(AddressStep.Unreachable)
            // A redirect or another HTTP status: "This address does not answer as a sync server."
            is ServerAnswer.Version ->
                return InfoCheck.Failed(if (answer.lowest > ServerInfo.VERSION) AddressStep.UpdateSync else AddressStep.UpdateServer)
            else -> return InfoCheck.Failed(AddressStep.NotASyncServer)
        }
        when {
            info.lowest > ServerInfo.VERSION -> return InfoCheck.Failed(AddressStep.UpdateSync)
            info.highest < ServerInfo.VERSION -> return InfoCheck.Failed(AddressStep.UpdateServer)
            info.state == ServerState.CLOSED -> return InfoCheck.Failed(AddressStep.Closed)
        }
        val offset = info.clock - clock.nowMillis()
        if (abs(offset) > CLOCK_MARGIN_MILLIS) return InfoCheck.Failed(AddressStep.ClockOff(offset))
        return InfoCheck.Passed(info)
    }

    /** What [checkInfo] found: the server's `info`, or the line of step 2. */
    private sealed interface InfoCheck {
        data class Passed(val info: ServerInfo) : InfoCheck

        data class Failed(val line: AddressStep) : InfoCheck
    }

    /** Step 3: how this phone gets its code. */
    fun chooseCode(kind: CodeKind): Boolean = saved { store.update { it.copy(codeKind = kind) } }

    /**
     * The setup codes made for each address since Sync started, counted
     * under the store's lock. **Done** of a line takes it only when no code
     * was made for its address since the press: a new code keeps its line.
     */
    private val codesMade = ConcurrentHashMap<String, Long>()

    /** How many setup codes were made for [address] since Sync started: what **Done** passes to [setupCodeDeleted]. */
    fun setupCodesMade(address: String): Long = codesMade[address] ?: 0L

    /** Step 5: the setup code of this join, made and stored before it shows. The same code shows again. */
    fun setupCode(): SetupCodeStep {
        val state = store.now()
        val address = state.address ?: return SetupCodeStep.NotSaved
        state.setupCode?.let { return SetupCodeStep.Code(it) }
        if (address !in state.deleteSetupCode && state.deleteSetupCode.size >= SyncState.MOST_SETUP_CODES) return SetupCodeStep.TooManyWaiting
        val code = try {
            keys.newSetupCode()
        } catch (_: BlobException) {
            return SetupCodeStep.NotSaved
        }
        // Only into the join it was made for: a cancel or a new join while the code was made keeps no code of it.
        var ofThisJoin = false
        val made = saved {
            store.update {
                if (!it.sameJoinAs(state)) return@update it
                ofThisJoin = true
                codesMade.merge(address, 1L, Long::plus)
                it.copy(codeKind = CodeKind.SETUP_CODE, setupCode = code, deleteSetupCode = (it.deleteSetupCode + address).distinct())
            }
        }
        if (!made || !ofThisJoin) {
            return SetupCodeStep.NotSaved
        }
        return SetupCodeStep.Code(code)
    }

    /**
     * **Done** of a line to delete a setup code, or of step 8: the address
     * leaves the list, unless a code was made for it since the press, when
     * [madeBefore] codes were made: that newer code keeps its line.
     */
    fun setupCodeDeleted(address: String, madeBefore: Long): Boolean = saved {
        store.update { if (setupCodesMade(address) != madeBefore) it else it.copy(deleteSetupCode = it.deleteSetupCode - address) }
    }

    /**
     * Step 6: the device key of this join, made here if it has none, and
     * what a data app is asked to sign. [keyId] names an older recovery key
     * after `0A`.
     */
    fun joinRequest(keyId: KeyId? = null): KeyStep {
        val attempt = attempts.get()
        try {
            val state = store.now()
            if (state.stage != Stage.JOINING) return KeyStep.NotSaved
            val address = state.address ?: return KeyStep.NotSaved
            val serverId = state.serverId ?: return KeyStep.NotSaved
            // The Keystore can take a while: each write is for this join only, so Back or another address meanwhile is kept.
            fun ofThisJoin(now: SyncState) = attempts.get() == attempt && now.stage == Stage.JOINING && now.address == address &&
                now.serverId == serverId && now.joinedAt == state.joinedAt
            // From the key number to the device ID, the start's cleanup waits: it never takes a key being made.
            val key = synchronized(keyWork) {
                val alias = state.deviceAlias ?: keys.newDeviceKeyNumber().also { number ->
                    if (!writeIf { if (ofThisJoin(it) && it.deviceAlias == null) it.copy(deviceAlias = number) else null }) return KeyStep.Changed
                }
                val made = keys.makeDeviceKey(alias)
                val id = made.deviceId.toSyncId()
                if (!writeIf { if (ofThisJoin(it) && it.deviceAlias == alias) it.copy(deviceId = id) else null }) {
                    // A key that no state names goes now, or at the next start.
                    try {
                        if (store.now().deviceAlias != alias) keys.deleteDeviceKey(alias)
                    } catch (_: BlobException) {
                        // The next start deletes it: no state names it.
                    }
                    return KeyStep.Changed
                }
                made
            }
            val request = DeviceJoinRequest.of(serverId.toBytes(), address, key.publicKey, keyId) ?: return KeyStep.CouldNotMake
            return KeyStep.Request(request)
        } catch (_: CannotMakeHardwareKeyException) {
            return KeyStep.CouldNotMake
        } catch (_: BlobException) {
            return KeyStep.CouldNotMake
        } catch (_: CouldNotSaveException) {
            return KeyStep.NotSaved
        }
    }

    /**
     * The keeper's answer: the name key is stored, then `stage` 2 and the
     * name, then `enrol` is sent with [code] of the kind chosen at step 3.
     * A statement signed more than 10 minutes ago is [EnrolStep.TooOld],
     * and nothing is written.
     */
    fun takeSignedJoin(signed: SignedJoin, request: DeviceJoinRequest, code: String): EnrolStep {
        if (!signed.isFor(request)) return EnrolStep.NotForThisJoin
        // A statement lives 10 minutes, as the server checks: an answer that came later goes back to step 6, to sign anew.
        if (clock.nowMillis() - signed.time > STATEMENT_LIFE_MILLIS) return EnrolStep.TooOld
        val applied = try {
            // One keeper's answer at a time, from the check to the write: an older answer cannot store its name key over a newer one's.
            synchronized(keyWork) {
                // The keeper can answer after Back or a new join: its answer counts only for the join it was asked for.
                if (!store.now().isJoinOf(request)) return EnrolStep.Changed
                keys.storeNameKey(signed)
                writeIf { if (it.isJoinOf(request)) it.copy(stage = Stage.ENROL_SENT, name = it.name ?: firstName()) else null }
            }
        } catch (_: BlobException) {
            return EnrolStep.NotSaved
        } catch (_: CouldNotSaveException) {
            return EnrolStep.NotSaved
        } catch (_: IOException) {
            // The name key's file could not be written, as on a full phone: "Sync could not save. Try again."
            return EnrolStep.NotSaved
        } catch (_: CannotMakeHardwareKeyException) {
            // Android could make no Background key for the name key now: the same, and the next try makes one.
            return EnrolStep.NotSaved
        }
        // A name key stored for a join that ended meanwhile goes at the next start, or with the next join's own.
        if (!applied) return EnrolStep.Changed
        return enrol(signed, code)
    }

    /** At step 6 of the join that [request] was made for: the same server, address and device key. */
    private fun SyncState.isJoinOf(request: DeviceJoinRequest): Boolean = stage == Stage.JOINING && address == request.address &&
        serverId?.toBytes()?.contentEquals(request.serverId) == true &&
        deviceId == DeviceId.ofPublicKey(request.devicePublicKey).toSyncId()

    /** **Try again** at step 7: the same `enrol`, or back to step 6 when the statement is older than 10 minutes. */
    fun enrolAgain(signed: SignedJoin, code: String): EnrolStep {
        val state = store.now()
        // Only for the join this statement was signed for: a step 7 left open from an earlier join changes nothing.
        when (isSignedFor(state, signed)) {
            null -> return EnrolStep.NotSaved
            false -> return EnrolStep.Changed
            true -> Unit
        }
        if (clock.nowMillis() - signed.time > STATEMENT_LIFE_MILLIS) {
            return when (applyTo(JoinMark.of(state)) { it.copy(stage = Stage.JOINING) }) {
                true -> EnrolStep.TooOld
                false -> EnrolStep.Changed
                null -> EnrolStep.NotSaved
            }
        }
        return enrol(signed, code)
    }

    /**
     * True when [state] is at `stage` 2 with the join that [signed] was
     * signed for: its server, address and device key. A join whose key is
     * gone counts, so that `enrol` sends it back to step 6. Null when the
     * Keystore cannot be used now.
     */
    private fun isSignedFor(state: SyncState, signed: SignedJoin): Boolean? {
        if (state.stage != Stage.ENROL_SENT) return false
        val session = try {
            sessionOrNull(state)
        } catch (_: BlobException) {
            return null
        } ?: return true
        val request = DeviceJoinRequest.of(session.serverId.toBytes(), session.address, session.key.publicKey, null) ?: return false
        return signed.isFor(request)
    }

    private fun enrol(signed: SignedJoin, code: String): EnrolStep {
        val state = store.now()
        if (state.stage != Stage.ENROL_SENT) return EnrolStep.NotSaved
        val mark = JoinMark.of(state)
        val kind = state.codeKind ?: return EnrolStep.NotSaved
        val session = try {
            sessionOrNull(state)
        } catch (_: BlobException) {
            // The Keystore cannot be used now: the key is not gone.
            return EnrolStep.NotSaved
        } ?: return keyRemoved(mark)
        val deviceId = state.deviceId ?: return keyRemoved(mark)
        val name = state.name ?: firstName()
        val answer = try {
            val sealed = keys.sealName(DeviceId.ofBytes(deviceId.toBytes()) ?: return keyRemoved(mark), name)
            server.enrol(session, kind, code, signed, sealed)
        } catch (_: DeviceKeyGoneException) {
            return keyRemoved(mark)
        } catch (_: BlobException) {
            return EnrolStep.NotSaved
        }
        return when (answer) {
            is ServerAnswer.Done -> joined(mark, answer.value, signed.keyId)
            ServerAnswer.WrongCode -> back(mark, EnrolStep.WrongCode)
            is ServerAnswer.OtherAccount -> back(mark, EnrolStep.OtherAccount(answer.keyId))
            ServerAnswer.Removed -> keyRemoved(mark)
            ServerAnswer.Closed -> cancelled(mark, EnrolStep.Closed)
            ServerAnswer.DoesNotCheck -> EnrolStep.Refused
            ServerAnswer.Unreachable -> EnrolStep.Unreachable
            ServerAnswer.UntrustedCertificate -> EnrolStep.Line(AddressStep.Untrusted)
            ServerAnswer.CertificateDates -> EnrolStep.Line(AddressStep.CertificateDates)
            is ServerAnswer.Clock -> EnrolStep.Line(AddressStep.ClockOff(answer.serverTime - clock.nowMillis()))
            is ServerAnswer.Version -> EnrolStep.Line(if (answer.lowest > ServerInfo.VERSION) AddressStep.UpdateSync else AddressStep.UpdateServer)
            else -> EnrolStep.Line(AddressStep.NotASyncServer)
        }
    }

    /**
     * Back at step 7, once the answer to a sent `enrol`, or the check of
     * it, failed: the join goes back before `stage` 2, as when the server
     * did not take it, to sign and send again. That is safe also if the
     * server took it: it answers `00` to a device that is in already,
     * whatever its code. So a join whose statement is gone, as after
     * Android ended Sync, is never stuck at step 7.
     */
    fun leaveSentEnrol(): EnrolStep {
        val state = store.now()
        if (state.stage != Stage.ENROL_SENT) return EnrolStep.Changed
        return back(JoinMark.of(state), EnrolStep.NotTaken)
    }

    /**
     * At a start of Sync with `stage` 2: `enrol` was sent and its answer
     * not seen. `heads`, signed with the join's key, tells whether the
     * server took it.
     */
    fun checkSentEnrol(): EnrolStep {
        val state = store.now()
        if (state.stage != Stage.ENROL_SENT) return EnrolStep.NotSaved
        val mark = JoinMark.of(state)
        val session = try {
            sessionOrNull(state)
        } catch (_: BlobException) {
            return EnrolStep.NotSaved
        } ?: return keyRemoved(mark)
        val answer = try {
            server.heads(session)
        } catch (_: DeviceKeyGoneException) {
            return keyRemoved(mark)
        } catch (_: BlobException) {
            return EnrolStep.NotSaved
        }
        return when (answer) {
            is ServerAnswer.Done -> joined(mark, answer.value.epoch, answer.value.keyId, heads = answer.value)
            // The server did not take it: back to the step before stage 2.
            ServerAnswer.NotADevice -> back(mark, EnrolStep.NotTaken)
            ServerAnswer.Removed -> keyRemoved(mark)
            ServerAnswer.Closed -> cancelled(mark, EnrolStep.Closed)
            is ServerAnswer.Clock -> EnrolStep.Line(AddressStep.ClockOff(answer.serverTime - clock.nowMillis()))
            // The server answered: the lines of step 2, as for `enrol`.
            is ServerAnswer.Version -> EnrolStep.Line(if (answer.lowest > ServerInfo.VERSION) AddressStep.UpdateSync else AddressStep.UpdateServer)
            ServerAnswer.UntrustedCertificate -> EnrolStep.Line(AddressStep.Untrusted)
            ServerAnswer.CertificateDates -> EnrolStep.Line(AddressStep.CertificateDates)
            // An answer that is not the Worker's, or breaks its layout, came from somewhere: as for `enrol`.
            ServerAnswer.NotTheWorker, ServerAnswer.Broken -> EnrolStep.Line(AddressStep.NotASyncServer)
            ServerAnswer.DoesNotCheck -> EnrolStep.Refused
            else -> EnrolStep.Unreachable
        }
    }

    /**
     * At each start: deletes the device keys and the name key that no state
     * names, from the state as it is under the lock of the join's keys. So a
     * join started meanwhile keeps its device key, and a keeper's answer
     * being taken keeps its name key. A join before `stage` 2 has no name
     * key of its own: one found then is an earlier server's whose deletion
     * failed. A phone stopped for good, but for a version stop, needs no
     * name key either. A key that cannot go now goes at the next start.
     * While the state file could not be read, nobody knows which keys it
     * names: none is deleted.
     */
    internal fun cleanUpKeys() {
        synchronized(keyWork) {
            if (!store.wasRead) return
            val state = store.now()
            // A removed phone keeps no key: one whose deletion failed after the `03` goes here.
            val removed = state.stage == Stage.STOPPED && state.stop == Stop.REMOVED
            keys.deleteOtherDeviceKeys(state.deviceAlias.takeIf { state.stage != Stage.NOT_JOINED && !removed })
            try {
                val needsNoNameKey = state.stage == Stage.NOT_JOINED || state.stage == Stage.JOINING || state.stop?.endsTheJoin == true
                if (needsNoNameKey && keys.nameKeyState() != NameKeyState.MISSING) keys.deleteNameKey()
            } catch (_: IOException) {
                // The Keystore or the storage fails now. The next start tries again.
            }
        }
    }

    /**
     * Back at step 2, at the press: an `info` of the address on its way,
     * whose answer has not started the join yet, then starts none.
     */
    fun leaveAddressCheck() {
        attempts.incrementAndGet()
    }

    /**
     * Cancels the join: `stage` 0 and the join's values go in one write,
     * then the device key and the name key. The addresses whose setup code
     * waits to be deleted stay.
     */
    fun cancel(): Boolean {
        attempts.incrementAndGet()
        return saved { forgetServer(store, keys, scheduler) }
    }

    /**
     * At start: cancels the join [stale], a day old, only while it is still
     * the one Sync holds. A new join made meanwhile stays.
     */
    internal fun cancelStale(stale: SyncState): Boolean = saved { forgetServer(store, keys, scheduler) { it.sameJoinAs(stale) } }

    /** The same join, or the same lack of one, as [other]: nothing cancelled, started or sent meanwhile. */
    private fun SyncState.sameJoinAs(other: SyncState): Boolean = stage == other.stage && address == other.address &&
        serverId == other.serverId && joinedAt == other.joinedAt && deviceAlias == other.deviceAlias && deviceId == other.deviceId

    private fun joined(mark: JoinMark, epoch: SyncId, keyId: KeyId, heads: Heads? = null): EnrolStep {
        // A setup code that showed, used or not: also when the user then chose a device code (spec, step 7).
        val showed = store.now().setupCode != null
        val applied = applyTo(mark) {
            it.copy(
                stage = Stage.JOINED,
                epoch = epoch,
                keyId = keyId,
                revision = heads?.revision ?: it.revision,
                joinedAt = null,
                codeKind = null,
                setupCode = null,
            )
        } ?: return EnrolStep.NotSaved
        if (!applied) return EnrolStep.Changed
        // Only while the phone is still this join: a cancel or a Leave meanwhile gets no periodic job after it.
        schedulePeriodicWhile(store, scheduler) { mark.isJoinOf(it) }
        return EnrolStep.Joined(showedSetupCode = showed)
    }

    /** Back to the step before `stage` 2. */
    private fun back(mark: JoinMark, step: EnrolStep): EnrolStep = when (applyTo(mark) { it.copy(stage = Stage.JOINING) }) {
        true -> step
        false -> EnrolStep.Changed
        null -> EnrolStep.NotSaved
    }

    /** `03`: the key is deleted, and the join goes back to step 6 with a new key. */
    private fun keyRemoved(mark: JoinMark): EnrolStep {
        when (applyTo(mark) { it.copy(stage = Stage.JOINING, deviceAlias = null, deviceId = null) }) {
            null -> return EnrolStep.NotSaved
            false -> return EnrolStep.Changed
            true -> Unit
        }
        try {
            mark.alias?.let(keys::deleteDeviceKey)
        } catch (_: BlobException) {
            // The next start deletes it: no state names it.
        }
        return EnrolStep.KeyRemoved
    }

    private fun cancelled(mark: JoinMark, step: EnrolStep): EnrolStep = try {
        if (forgetServer(store, keys, scheduler) { mark.isOf(it) }) step else EnrolStep.Changed
    } catch (_: CouldNotSaveException) {
        EnrolStep.NotSaved
    }

    /**
     * Writes [change] only while the state is still the join of [mark]:
     * true when it did, false when the join changed meanwhile, null when
     * Sync could not save.
     */
    private fun applyTo(mark: JoinMark, change: (SyncState) -> SyncState): Boolean? {
        var applied = false
        val saved = saved {
            store.update {
                if (mark.isOf(it)) {
                    applied = true
                    change(it)
                } else {
                    it
                }
            }
        }
        return if (saved) applied else null
    }

    /** Which join a request was sent for: an answer that comes later counts only for the same join. */
    private class JoinMark(val serverId: SyncId?, val address: String?, val alias: Int?, val deviceId: SyncId?) {
        fun isOf(state: SyncState): Boolean = state.stage == Stage.ENROL_SENT && isJoinOf(state)

        /** The same server and device key, at any stage. */
        fun isJoinOf(state: SyncState): Boolean = state.serverId == serverId &&
            state.address == address && state.deviceAlias == alias && state.deviceId == deviceId

        companion object {
            fun of(state: SyncState): JoinMark = JoinMark(state.serverId, state.address, state.deviceAlias, state.deviceId)
        }
    }

    /** The join's session, or null when its key is gone. Throws [BlobException] when the Keystore cannot be used now. */
    private fun sessionOrNull(state: SyncState): Session? {
        val address = state.address ?: return null
        val serverId = state.serverId ?: return null
        val alias = state.deviceAlias ?: return null
        val key = keys.deviceKey(alias) ?: return null
        if (state.deviceId != null && key.deviceId.toHex() != state.deviceId.hex) return null
        return Session(address, serverId, key)
    }

    /** Android's model name, cut to 40 code points, or "Android device" when that is no name a device can have. */
    internal fun firstName(): String {
        val trimmed = model.trim()
        val cut = if (trimmed.codePointCount(0, trimmed.length) > DeviceNames.LONGEST) {
            trimmed.substring(0, trimmed.offsetByCodePoints(0, DeviceNames.LONGEST)).trim()
        } else {
            trimmed
        }
        return cut.takeIf(DeviceNames::isValid) ?: DEFAULT_NAME
    }

    private fun saved(write: () -> Unit): Boolean = try {
        write()
        true
    } catch (_: CouldNotSaveException) {
        false
    }

    companion object {
        /** The name of a phone whose model name cannot be one. */
        const val DEFAULT_NAME: String = "Android device"

        /** A clock more than 5 minutes from the server's cannot sync. */
        const val CLOCK_MARGIN_MILLIS: Long = 5 * 60 * 1000L

        /** A join statement is good for 10 minutes from its time. */
        const val STATEMENT_LIFE_MILLIS: Long = 10 * 60 * 1000L

        /** A join left at `stage` 1 for a day is cancelled at the next start. */
        const val JOIN_LIFE_MILLIS: Long = 24 * 60 * 60 * 1000L
    }
}
