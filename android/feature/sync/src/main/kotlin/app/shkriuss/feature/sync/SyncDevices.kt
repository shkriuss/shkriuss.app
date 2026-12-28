package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.DeviceId
import app.shkriuss.core.crypto.DeviceKeyGoneException
import app.shkriuss.core.crypto.DeviceNames
import app.shkriuss.core.crypto.SyncKeys
import app.shkriuss.core.data.Clock
import app.shkriuss.core.sync.SyncId
import java.io.IOException
import java.text.Collator

/**
 * Reads the list of devices and keeps the removed ones removed
 * (docs/architecture/sync-protocol.md, `heads`, points 4 to 6): every
 * device this phone knows was removed and that is in again is removed
 * again, which means the server was put back. A device whose removal the
 * server never confirmed (`removing`) is removed again too, with no
 * put-back: its request may never have arrived. So is one the list does
 * not name, which the server answers `00` too. Devices the list shows as
 * removed join the IDs this phone remembers, up to 10,000 with the ones
 * still being removed.
 */
internal class DeviceList(private val store: SyncStateStore, private val server: SyncServer, private val clock: Clock) {
    /** The `devicesAt` that this read wrote, or null when it wrote none. */
    var writtenAt: Long? = null
        private set

    /**
     * The list. [revision] is the one `heads` named, or null when the list
     * is read without it. [before] is the stored revision before `heads`
     * or this read: one that a device action writes meanwhile is newer, and
     * stays. [beforeRequest] runs before each request: a run ends there
     * when Android stopped its job. Throws [EndRun] for an answer that ends
     * it.
     */
    fun read(session: Session, revision: Long?, before: Long = store.now().revision, beforeRequest: () -> Unit = {}): List<ListedDevice> {
        beforeRequest()
        // Only a removal confirmed before the list was asked for: the server may have made the list before a later one.
        val removedBefore = store.now().removed
        val devices = SyncRun.valueOf(server.devices(session))
        passed(session)
        val state = store.now()
        val thisPhone = state.deviceId?.hex
        val inAgain = devices.filter { !it.removed && it.id.hex in removedBefore }
        // A removal the server never confirmed, or confirmed only while the list was on its way: it may not have
        // reached the server before the list was made, so a device that is in is no put-back.
        val stillIn = devices.filter { !it.removed && it.id.hex !in removedBefore && (it.id.hex in state.removing || it.id.hex in state.removed) }
        // The put-back is kept before the removals that answer it: if the answer to one is lost, the next list finds the
        // device removed, and nothing else would show that the server was put back. As when `heads` finds one, a list
        // read before it no longer counts (putBackSeen); the write below sets `devicesAt` again.
        if (inAgain.isNotEmpty()) store.update { if (it.isJoinedWith(session)) it.copy(putBack = true, devicesAt = null) else it }
        var latest = revision ?: state.revision
        // A waiting removal of a device the list does not name: the server may be put back to before that device joined.
        // It is sent too, and its `00` keeps the ID, so a later copy of the server that holds the device is a put-back.
        val notNamed = state.removing.filter { id -> devices.none { it.id.hex == id } }.mapNotNull(SyncId::ofHex)
        ((inAgain + stillIn).map { it.id } + notNamed).forEach {
            beforeRequest()
            // The highest revision of these removals: one put back between two of them is still found at the next `heads`.
            latest = maxOf(latest, SyncRun.valueOf(server.removeDevice(session, it)))
            passed(session)
        }
        // Each removal above was answered `00`: the server confirmed it. So every waiting removal the list read is here.
        val newlyRemoved = (devices.filter { it.removed && it.id.hex != thisPhone } + stillIn).map { it.id.hex } + notNamed.map { it.hex }
        if ((state.removed + newlyRemoved).size > SyncState.MOST_REMOVED) throw EndRun(Reason.Fault)
        var full = false
        val at = clock.nowMillis()
        var wrote = false
        store.update {
            // From the state as it is now: an ID that Remove added meanwhile stays, and counts against the limit too.
            val removed = it.removed + newlyRemoved
            val removing = it.removing - removed
            when {
                !it.isJoinedWith(session) -> it
                removed.size + removing.size > SyncState.MOST_REMOVED -> it.also { full = true }
                else -> it.copy(
                    removed = removed,
                    removing = removing,
                    // A put-back found by `heads` lowers the revision, but not past one that a device action wrote meanwhile.
                    revision = if (it.revision == before) latest else maxOf(it.revision, latest),
                    devicesAt = at,
                    putBack = it.putBack || inAgain.isNotEmpty(),
                ).also { wrote = true }
            }
        }
        if (wrote) writtenAt = at
        // More removed devices than Sync keeps: a fault (spec, Problems), also when a Remove meanwhile made them so.
        if (full) throw EndRun(Reason.Fault)
        val removedNow = (inAgain + stillIn).map { it.id }
        return devices.map { device -> if (device.id in removedNow) device.asRemoved() else device }
    }

    /**
     * A request passed: the fault, the clock and the failed runs no longer
     * hold (spec, Problems), also when a later removal fails, and also when
     * another action found them while this list was read.
     */
    private fun passed(session: Session) {
        if (store.now().let { it.afterPassedRequest() != it }) {
            store.update { if (it.isJoinedWith(session)) it.afterPassedRequest() else it }
        }
    }

    private fun ListedDevice.asRemoved() = ListedDevice(id, publicKey, removed = true, addedAt, seenDay, sealedName)
}

/** A list that Devices read: its [rows], and [readAt], the `devicesAt` that the read wrote, for the put-back line. */
data class DeviceListing(val rows: List<DeviceRow>, val readAt: Long?)

/** One device of the list as Devices shows it. [name] is null for a name this phone cannot open. */
data class DeviceRow(val id: SyncId, val name: String?, val thisPhone: Boolean, val addedAt: Long, val seenDay: Long)

/** The answer of an action of Devices or of **Close the server** that talks to the server. */
sealed interface DeviceAnswer<out T> {
    data class Done<T>(val value: T) : DeviceAnswer<T>

    /** The server could not be reached. Nothing changed but what the action keeps by itself. */
    data object Unreachable : DeviceAnswer<Nothing>

    /** Any other answer: the problem it means is written, and Apps shows it. */
    data object Problem : DeviceAnswer<Nothing>

    /** Sync could not save, or the keys cannot be used now. Nothing changed. */
    data object NotSaved : DeviceAnswer<Nothing>
}

/**
 * The actions of Devices and of **Close the server** (docs/apps/sync/
 * spec.md, "Devices" and "Settings"), each with the writes of "Stopped
 * between two writes" in their order.
 */
class SyncDevices(
    private val store: SyncStateStore,
    private val server: SyncServer,
    private val keys: SyncKeys,
    private val scheduler: Scheduler,
    private val problems: ProblemWriter,
    private val clock: Clock,
) {
    /** Close, its resend at start, its Cancel and Leave, one at a time. */
    private val joinLock = Any()

    /**
     * The devices that are in, in the order of Devices (docs/apps/sync/
     * spec.md, "Devices", point 2): this phone first, then the others by
     * name in the phone's language order, ties by when added, then device
     * ID. A name that does not open counts as [unreadableName], the text
     * the screen shows for it. Also keeps the removed ones removed.
     */
    fun list(unreadableName: String): DeviceAnswer<DeviceListing> = withSession { session ->
        val read = DeviceList(store, server, clock)
        val devices = read.read(session, revision = null)
        val thisPhone = store.now().deviceId
        val rows = devices.filter { !it.removed }.map { device ->
            val name = try {
                DeviceId.ofBytes(device.id.toBytes())?.let { keys.openName(it, device.sealedName) }
            } catch (_: BlobException) {
                null
            }
            DeviceRow(device.id, name, device.id == thisPhone, device.addedAt, device.seenDay)
        }
        val collator = Collator.getInstance()
        val sorted = rows.sortedWith(
            compareByDescending<DeviceRow> { it.thisPhone }
                .thenComparator { first, second -> collator.compare(first.name ?: unreadableName, second.name ?: unreadableName) }
                .thenBy { it.addedAt }
                .thenBy { it.id.hex },
        )
        DeviceListing(sorted, read.writtenAt)
    }

    /**
     * **Rename**: seals [name], sends `devices/name`, then stores the name
     * and the revision. Only in [madeIn], the join it was pressed in.
     */
    fun rename(name: String, madeIn: SyncState): DeviceAnswer<Unit> {
        require(DeviceNames.isValid(name)) { "Not a name a device can have" }
        return withSession(madeIn) { session ->
            val sealed = keys.sealName(session.key.deviceId, name)
            val revision = SyncRun.valueOf(server.renameDevice(session, sealed))
            store.update { if (it.isJoinedWith(session)) it.copy(name = name, revision = keptRevision(it, revision)) else it }
        }
    }

    /**
     * **Remove** another device: its ID goes into `removing` before the
     * request, so a request that did not arrive is made again, and into
     * `removed` once the server answered `00`. Only an ID in `removed` that
     * is in again means a put-back. The ID and the request are for [madeIn],
     * the join this Remove was pressed in: after a Leave or a new join,
     * nothing is marked and nothing is sent.
     */
    fun remove(id: SyncId, madeIn: SyncState): DeviceAnswer<Unit> {
        if (id == madeIn.deviceId) return DeviceAnswer.Problem
        return try {
            withSession<Unit>(madeIn = madeIn) { session ->
                // The limit is checked in the write itself, so that an ID that another write added meanwhile counts too.
                var full = false
                val marked = store.update {
                    when {
                        !it.isJoinedWith(session) || id.hex in it.removed || id.hex in it.removing -> it
                        // More removed devices than Sync keeps: a fault, as for a list that shows more (spec, Problems).
                        it.removed.size + it.removing.size >= SyncState.MOST_REMOVED -> it.also { full = true }
                        else -> it.copy(removing = it.removing + id.hex)
                    }
                }
                if (full) throw EndRun(Reason.Fault)
                if (!marked.isJoinedWith(session)) throw JoinChanged()
                val revision = SyncRun.valueOf(server.removeDevice(session, id))
                store.update {
                    if (it.isJoinedWith(session)) {
                        // Only while it still waits: a list may have confirmed it meanwhile. Whatever else took it out,
                        // the IDs that Sync keeps stay within their limit.
                        val removed = if (id.hex in it.removing) it.removed + id.hex else it.removed
                        it.copy(removed = removed, removing = it.removing - id.hex, revision = keptRevision(it, revision))
                    } else {
                        it
                    }
                }
            }
        } catch (_: JoinChanged) {
            DeviceAnswer.Problem
        }
    }

    /** A Leave or a new join came while an action went: it stops there. */
    private class JoinChanged : Exception("The join changed")

    /**
     * **Show the code**: a new device code, which voids the one before. Only
     * in [madeIn], the join it was pressed in: a request of an earlier join
     * that waited voids no code of the new one.
     */
    fun deviceCode(madeIn: SyncState): DeviceAnswer<DeviceCode> = withSession(madeIn) { session -> SyncRun.valueOf(server.enrolCode(session)) }

    /**
     * **Leave the server**: the list of devices, which sends again each
     * **Remove** that did not reach the server, then `devices/remove` of
     * this phone, then the server's values go, then the keys. With
     * [anyway], after "Could not reach the server", no request is made.
     * Another problem keeps the join, unless the server no longer holds
     * this phone: Apps shows it, and **Join again** forgets the server. A
     * Leave waits for a close whose request is on its way: that request
     * could still close the server after the Leave. Only in [madeIn], the
     * join it was pressed in: after a new join meanwhile, nothing is sent
     * and nothing is forgotten.
     */
    fun leave(anyway: Boolean, madeIn: SyncState): DeviceAnswer<Unit> = synchronized(joinLock) { leaveLocked(anyway, madeIn) }

    private fun leaveLocked(anyway: Boolean, madeIn: SyncState): DeviceAnswer<Unit> {
        val before = store.now()
        // The same server and device key, whatever the stage: a close that ended while this Leave waited still lets it leave.
        if (!before.isSameServerAndKeyAs(madeIn)) return DeviceAnswer.Problem
        if (!anyway) {
            // A Remove that did not reach the server is only in `removing`, which a Leave forgets: the list sends it again
            // first, so that a lost phone does not stay in the account. If it cannot, the join stays.
            when (withSession(madeIn) { session -> DeviceList(store, server, clock).read(session, revision = null) }) {
                is DeviceAnswer.Done -> Unit
                DeviceAnswer.Unreachable -> return DeviceAnswer.Unreachable
                DeviceAnswer.NotSaved -> return DeviceAnswer.NotSaved
                // A server that no longer holds this phone takes no removal from it: Leave only forgets.
                DeviceAnswer.Problem -> if (!serverLetGo(store.now())) return DeviceAnswer.Problem
            }
            val removed = withSession(madeIn) { session -> SyncRun.valueOf(server.removeDevice(session, session.key.deviceId.toSyncId())) }
            if (removed is DeviceAnswer.Unreachable || removed is DeviceAnswer.NotSaved) return removed
            // Any other problem left this phone in the server's list: the join stays, and Apps shows the problem.
            if (removed is DeviceAnswer.Problem && !serverLetGo(store.now())) return removed
        }
        return try {
            // Only the server and key this Leave was for: a join that started meanwhile, after another Leave, is kept.
            forgetServer(store, keys, scheduler) { it.isSameServerAndKeyAs(before) }
            DeviceAnswer.Done(Unit)
        } catch (_: CouldNotSaveException) {
            DeviceAnswer.NotSaved
        }
    }

    /** The server no longer holds this phone: it removed it, does not know it, or was closed. Leave then only forgets. */
    private fun serverLetGo(state: SyncState): Boolean =
        state.stage == Stage.STOPPED && state.stop in setOf(Stop.REMOVED, Stop.NOT_A_DEVICE, Stop.CLOSED)

    private fun SyncState.isSameServerAndKeyAs(other: SyncState): Boolean = address == other.address &&
        serverId == other.serverId && deviceAlias == other.deviceAlias && deviceId == other.deviceId

    /**
     * **Close the server**: `closing` first, then `account/delete`. The
     * answer `00`, or a `06` while `closing` is set, ends the close: Sync
     * stops for good with this server, and `closing` stays until the user
     * has read its dialog ([closeRead]).
     * Only for [madeIn], the join that the user confirmed the close in: a
     * close never goes to another server.
     */
    fun close(madeIn: SyncState): DeviceAnswer<Unit> = synchronized(joinLock) { closeLocked(madeIn) }

    private fun closeLocked(madeIn: SyncState): DeviceAnswer<Unit> = withSession(madeIn) { session ->
        // `closing` and `account/delete` are both for the server of this one session, read once.
        var marked = false
        store.update {
            if (it.isJoinedWith(session)) {
                marked = true
                it.copy(closing = true)
            } else {
                it
            }
        }
        if (marked) deleteAccount(session)
    }

    /**
     * At a start that finds `closing` set on a joined phone, the close of
     * [madeIn] got no answer, or Sync stopped before its request left:
     * `account/delete` goes again, for the same join, until the server
     * answers `00` or `06` (docs/apps/sync/spec.md, "If Sync stops in
     * between").
     */
    fun closeAgain(madeIn: SyncState): DeviceAnswer<Unit> = synchronized(joinLock) {
        withSession(madeIn) { session ->
            if (store.now().let { it.closing && it.isJoinedWith(session) }) deleteAccount(session)
        }
    }

    /**
     * **Cancel** of a close that waits for the server: nothing sends it
     * again. It cannot call back a request that left: one that is on its
     * way now is waited for, and if it ends the close, the dialog of the
     * close stays. Only for [madeIn], the join whose close Settings showed.
     * False if it could not be stored: the close still waits.
     */
    fun cancelClose(madeIn: SyncState): Boolean = synchronized(joinLock) {
        try {
            store.update { if (it.closeWaits && it.isSameServerAndKeyAs(madeIn)) it.copy(closing = false) else it }
            true
        } catch (_: CouldNotSaveException) {
            false
        }
    }

    private fun deleteAccount(session: Session) {
        when (val answer = server.deleteAccount(session)) {
            is ServerAnswer.Done, ServerAnswer.Closed -> problems.stop(Stop.CLOSED, session)
            else -> SyncRun.fail(answer)
        }
    }

    /** **OK** in the dialog of a close. */
    fun closeRead() {
        store.update { it.copy(closing = false) }
    }

    /**
     * Devices shows the list it read at [readAt], after the put-back was
     * found: its line no longer waits. Only while `devicesAt` is still that
     * read's: a run that finds a put-back clears it, and then writes its own
     * when it reads the list, so a list that Devices read before a later
     * put-back does not count.
     */
    fun putBackSeen(readAt: Long?) {
        if (readAt == null) return
        store.update { if (it.putBack && it.devicesAt == readAt) it.copy(putBack = false) else it }
    }

    /**
     * The revision to keep after an action that answered [revision]. A lower
     * one than Sync knows means the server was put back: the higher one is
     * kept, so that the next `heads` finds the put-back and the removed
     * devices are removed again (sync-protocol.md, `heads`, point 5).
     */
    private fun keptRevision(state: SyncState, revision: Long): Long = maxOf(state.revision, revision)

    /**
     * [action] with the session of a joined phone, and only of the join
     * [madeIn] when it is given. Lost keys stop sync, and any answer that
     * ends it writes its problem.
     */
    private fun <T> withSession(madeIn: SyncState? = null, action: (Session) -> T): DeviceAnswer<T> {
        val state = store.now()
        if (state.stage != Stage.JOINED) return DeviceAnswer.Problem
        if (madeIn != null && !state.isSameDeviceAs(madeIn)) return DeviceAnswer.Problem
        val session = try {
            SyncRun.sessionOf(state, keys)
        } catch (_: BlobException) {
            return DeviceAnswer.NotSaved
        } catch (_: CouldNotSaveException) {
            return DeviceAnswer.NotSaved
        }
        return try {
            if (session == null) {
                problems.stop(Stop.KEYS_GONE, onlyIf = { it.isSameDeviceAs(state) })
                return DeviceAnswer.Problem
            }
            val done = action(session)
            // A request passed: the fault, the clock and the failed runs no longer hold (spec, Problems).
            store.update { if (it.isJoinedWith(session)) it.afterPassedRequest() else it }
            DeviceAnswer.Done(done)
        } catch (end: EndRun) {
            if (end.reason is Reason.Unreachable) return DeviceAnswer.Unreachable
            try {
                problems.write(end.reason, failedRunsBefore = null, session = session)
            } catch (_: CouldNotSaveException) {
                // Apps shows the problem at the next request.
            }
            DeviceAnswer.Problem
        } catch (_: DeviceKeyGoneException) {
            try {
                problems.stop(Stop.KEYS_GONE, session)
                DeviceAnswer.Problem
            } catch (_: CouldNotSaveException) {
                // The stop is written at the next request or start.
                DeviceAnswer.NotSaved
            }
        } catch (_: BlobException) {
            DeviceAnswer.NotSaved
        } catch (_: CouldNotSaveException) {
            DeviceAnswer.NotSaved
        }
    }
}

/**
 * Asks for the periodic work only while the phone is joined and [stillJoined]
 * holds, under the store's lock: a Leave, a cancel or a stop, which cancel
 * the work after their write, come before this or after it, never in
 * between.
 */
internal fun schedulePeriodicWhile(store: SyncStateStore, scheduler: Scheduler, stillJoined: (SyncState) -> Boolean) {
    store.update {
        if (it.stage == Stage.JOINED && stillJoined(it)) scheduler.schedulePeriodic()
        it
    }
}

/**
 * Forgets the server, for **Leave**, **Join again** and **Join another
 * server**: `stage` 0 and the server's values go in one write, then the
 * works are cancelled and the device key and the name key are deleted.
 * The setting, the addresses whose setup code waits to be deleted, and
 * the unread dialog of a close that ended stay. A close that got no answer
 * goes with its join, so that no start sends it to another server. Only a
 * state that [onlyIf] takes is forgotten; false when it did not take it,
 * and nothing changed. While the state file could not be read there is no
 * server to forget here, and the keys and the works may be those of the
 * join in the file: they stay.
 */
internal fun forgetServer(store: SyncStateStore, keys: SyncKeys, scheduler: Scheduler, onlyIf: (SyncState) -> Boolean = { true }): Boolean {
    var alias: Int? = null
    var forgot = false
    store.update {
        if (!onlyIf(it)) {
            it
        } else {
            alias = it.deviceAlias
            forgot = true
            val closeEnded = it.stage == Stage.STOPPED && it.stop == Stop.CLOSED
            SyncState(closing = it.closing && closeEnded, deleteSetupCode = it.deleteSetupCode, filesOnMobile = it.filesOnMobile)
        }
    }
    if (!forgot) return false
    if (!store.wasRead) return true
    scheduler.cancel()
    deleteKeys(keys, alias)
    return true
}

/**
 * Deletes the device key under [alias] and the name key. One that cannot go
 * now, because the Keystore or the storage fails, goes at the next start.
 */
internal fun deleteKeys(keys: SyncKeys, alias: Int?) {
    try {
        alias?.let(keys::deleteDeviceKey)
        keys.deleteNameKey()
    } catch (_: IOException) {
        // At the next start, a state that names no key deletes what is left.
    }
}

/** The same 16 bytes as a [SyncId]. */
internal fun DeviceId.toSyncId(): SyncId = SyncId(toBytes())
