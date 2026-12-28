package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.DeviceKeyGoneException
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.crypto.StreamHash
import app.shkriuss.core.crypto.SyncKeys
import app.shkriuss.core.data.Clock
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.sync.ComparisonState
import app.shkriuss.core.sync.ExportedResult
import app.shkriuss.core.sync.ListedStream
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.SendBlock
import app.shkriuss.core.sync.SendResult
import app.shkriuss.core.sync.StreamWork
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Whether the phone's network is metered now. Tests pass their own. */
fun interface NetworkState {
    /** True on a metered network, and when the phone has no network at all. */
    fun isMetered(): Boolean
}

/** What a run does now, for the row of an app on Apps (docs/apps/sync/spec.md, "Apps", point 5). */
enum class RunStep {
    FETCHING,
    SENDING,
    COMPARING,
    SENDING_FILES,
    FETCHING_FILES,
}

/** The app a run serves now, what it does, and for files how far it got: [done] of [total] bytes. */
data class RunProgress(val app: String, val step: RunStep, val done: Long = 0, val total: Long = 0)

/** How a run ended. */
enum class RunEnd {
    /** This phone has not joined, or sync stopped: nothing ran. */
    NOT_JOINED,

    /** A wait holds: the day's limit, or the 4 hours after three failed runs. No request was made. */
    WAITING,

    /** It served every app that needed it, but for those that an answer of their own left out of this run. */
    WORKED,

    /** It ended early: the server could not be reached, refused, or a problem holds. The state says which. */
    ENDED,
}

/**
 * One run (docs/architecture/sync-protocol.md, "When the Sync app runs";
 * docs/apps/sync/spec.md, "When Sync runs" and "Problems"). It asks for
 * `heads`, then serves every data app that needs it, in turn: the fetch
 * and the ordinary batches first, then streams, then the batches of a
 * comparison of everything. Every step can stop and go on: the next run
 * continues where this one ended.
 *
 * One run at a time. Nothing that passes through it is stored: batches,
 * pages and chunks stay in memory and pipes.
 */
class SyncRun(
    private val store: SyncStateStore,
    private val server: SyncServer,
    private val couriers: Couriers,
    private val keys: SyncKeys,
    private val network: NetworkState,
    private val problems: ProblemWriter,
    private val clock: Clock,
) {
    private val oneAtATime = Mutex()
    private val progress = MutableStateFlow<RunProgress?>(null)
    private val going = MutableStateFlow(false)

    /** True while a run goes. */
    val isRunning: StateFlow<Boolean> = going.asStateFlow()

    /** What the run does now, or null between the apps and when no run goes. */
    val now: StateFlow<RunProgress?> = progress.asStateFlow()

    /**
     * One run. [asked] is true for **Sync now** and **Try again**: it
     * skips the 4-hour wait, tries sending on a full server and serves
     * every app. The run asks [stopped] before each request and each
     * courier call, and ends there when Android stopped its job.
     */
    suspend fun run(asked: Boolean, stopped: () -> Boolean = { false }): RunEnd = oneAtATime.withLock {
        withContext(Dispatchers.IO) {
            going.value = true
            try {
                runLocked(asked, stopped)
            } finally {
                progress.value = null
                going.value = false
            }
        }
    }

    private fun runLocked(asked: Boolean, stopped: () -> Boolean): RunEnd {
        if (stopped() || store.now().stage != Stage.JOINED) return RunEnd.NOT_JOINED
        val now = clock.nowMillis()
        val state = try {
            store.update { if (it.stage == Stage.JOINED) it.withWaitsOver(now) else it }
        } catch (_: CouldNotSaveException) {
            return RunEnd.ENDED
        }
        // A Leave or a new join just after the first look: nothing is written over it.
        if (state.stage != Stage.JOINED) return RunEnd.NOT_JOINED
        if (state.dayWait == DayWait.EVERYTHING) return RunEnd.WAITING
        if (state.failedRuns >= SyncState.MOST_FAILED_RUNS && state.retryAt != null && now < state.retryAt && !asked) return RunEnd.WAITING
        val session = try {
            sessionOf(state, keys)
        } catch (_: BlobException) {
            // The Keystore cannot be used now, as before the first unlock. The next run tries.
            return RunEnd.ENDED
        }
        return try {
            if (session == null) throw EndRun(Reason.Stopped(Stop.KEYS_GONE))
            if (keys.nameKeyState() == NameKeyState.MISSING || keys.nameKeyState() == NameKeyState.LOST) throw EndRun(Reason.Stopped(Stop.KEYS_GONE))
            OneRun(session, asked, stopped).go()
            store.update { if (it.isJoinedWith(session)) it.withoutFailedRuns().copy(syncedAt = clock.nowMillis()) else it }
            RunEnd.WORKED
        } catch (_: RunStopped) {
            RunEnd.ENDED
        } catch (end: EndRun) {
            ended(end.reason, session, state)
            RunEnd.ENDED
        } catch (_: DeviceKeyGoneException) {
            ended(Reason.Stopped(Stop.KEYS_GONE), session, state)
            RunEnd.ENDED
        } catch (_: BlobException) {
            // The Keystore cannot be used now, as before the first unlock. The next run tries.
            RunEnd.ENDED
        } catch (_: CouldNotSaveException) {
            RunEnd.ENDED
        }
    }

    /**
     * Writes what [reason] says, only while the phone is still the device
     * of [joined], and joined with [session] when there is one: a Leave or
     * a new join while the run went keeps what it wrote. A write that fails
     * is left: the next run meets the same answer.
     */
    private fun ended(reason: Reason, session: Session?, joined: SyncState) {
        try {
            // From the count the run started with: a request that passed before the failure does not make it the first.
            problems.write(reason, failedRunsBefore = joined.failedRuns, session = session, onlyIf = { it.isSameDeviceAs(joined) })
        } catch (_: CouldNotSaveException) {
            // The next run meets the same answer.
        }
    }

    /** The work of one run, with the session it signs with. */
    private inner class OneRun(private val session: Session, private val asked: Boolean, private val stopped: () -> Boolean) {
        /** The server, which checks for a stop also before it sends a `04` again. */
        private val server = this@SyncRun.server.checkingBeforeRetry(::checkStop)

        /** The couriers, which check for a stop also between the reads of a pipe that a data app fills. */
        private val couriers = this@SyncRun.couriers.checkingBeforeRead(::checkStop)
        private var heads: Heads? = null
        private var apps: List<CourierApp> = emptyList()
        private var sendingStopped = false

        /** True after a lack of CPU time or a `0C` on a file request: the files wait for the next run, with less in each request. */
        private var filesStopped = false

        /** False when an app gave no usable `status` in this run: the first run of the day then comes again. */
        private var everyStatus = true

        /** A courier call of the app being served failed: it is left for this run, and nothing records it as served well. */
        private var appLeft = false

        /** True once a part of a file of the app being served went to the server or came from it. */
        private var filePartMoved = false

        /** The apps that a request with one item failed for: this run does not serve them again. */
        private val leftForOneItem = mutableSetOf<String>()

        /** The apps that got a result `05`: they get no further batch in this run. */
        private val noMoreBatchesFor = mutableSetOf<String>()

        /** Ends the run here when Android stopped its job. */
        private fun checkStop() {
            if (stopped()) throw RunStopped()
        }

        /** The data apps' couriers, after the check that Android has not stopped the job: every courier call goes through here. */
        private fun courier(): Couriers {
            checkStop()
            return couriers
        }

        /**
         * One write of the state, made only while the phone is still joined
         * with this run's session. A Leave, a cancel or a new join while
         * the run went keeps what it wrote.
         */
        private fun write(change: (SyncState) -> SyncState) {
            store.update { if (it.isJoinedWith(session)) change(it) else it }
        }

        fun go() {
            val start = store.now()
            val now = clock.nowMillis()
            if (start.limits == null || !sameUtcDay(start.infoAt, now)) readInfo()
            val heads = readHeads()
            val firstOfDay = !sameUtcDay(store.now().statusAt, now)
            val found = courier().find()
            apps = found.passed.filter(::isAppName).sortedBy { it.name.value }
            // An app that is installed but cannot be called now, as while one of two apps is updated, misses the
            // day's check: it is marked with work, so that it is served, and its status read, once it can be called.
            val uncallable = found.signedOtherwise.filter(::isAppName)
            if (firstOfDay && uncallable.isNotEmpty()) {
                write { state -> uncallable.fold(state) { marked, app -> marked.withApp(app.name.value) { it.copy(work = true) } } }
            }
            // A poke of an app that cannot be called now, that is gone, or whose own 4-hour wait holds, becomes work: it
            // is served once it can be, and it does not make the job run again and again (runsAgain).
            val callable = apps.filterNot { waits(it.name.value) }.map { it.name.value }.toSet()
            if (store.now().apps.any { (name, app) -> app.poked && name !in callable }) {
                write { state ->
                    state.apps.filter { (name, app) -> app.poked && name !in callable }.keys
                        .fold(state) { marked, name -> marked.withApp(name) { it.copy(poked = false, work = true) } }
                }
            }
            val epochMoved = start.epoch != heads.epoch
            // Each app learns the server's current key ID from Sync's calls (sync-protocol.md, "A new recovery key"),
            // so a new one reaches every app, as a new epoch does.
            val keyMoved = start.keyId != heads.keyId
            if (epochMoved || keyMoved) takeEpoch(heads.epoch, heads.keyId)
            // The user may ask because an app has a change that Sync knows nothing of: its poke was lost.
            var toServe = apps.filter { it.name.value in callable && (asked || firstOfDay || epochMoved || keyMoved || needs(it.name.value, heads)) }
            repeat(PASSES) {
                toServe.forEach {
                    checkStop()
                    serve(it)
                }
                // A poke that came while the run served its app marks it again: it is served again before the run ends.
                // One left after the last pass makes the job run again (runsAgain).
                toServe = apps.filter { it.name.value in callable && it.name.value !in leftForOneItem && store.now().app(it.name.value).poked }
                if (toServe.isEmpty()) return@repeat
            }
            // An app whose status failed would else wait a day for the check that finds a lost poke.
            if (firstOfDay && everyStatus) write { it.copy(statusAt = clock.nowMillis()) }
        }

        /**
         * An app name is 1 to 32 letters (sync-protocol.md, "App name"). Any
         * app may name its package `app.shkriuss.` and more letters: one
         * with a longer name is no data app of the suite, and Sync's state
         * could not hold it.
         */
        private fun isAppName(app: CourierApp): Boolean = SyncState.APP_NAME.matches(app.name.value)

        /**
         * Whether [app] needs this run: a poke, work its last `status`
         * named, a server's head that is not the app's cursor when a run
         * last served it, or a server that told this device less than the
         * app's Known then (sync-protocol.md, "When the Sync app runs",
         * point 2).
         */
        private fun needs(app: String, heads: Heads): Boolean {
            val known = store.now().app(app)
            val head = heads.of(app)
            return known.poked || known.work || head.head != known.head || head.told < known.known
        }

        /** The 4-hour wait of [app] after three runs that left it for one item holds, and the user did not ask for this run. */
        private fun waits(app: String): Boolean = !asked && store.now().app(app).retryAt?.let { clock.nowMillis() < it } == true

        /** `info`, and its limits. A version other than 1 stops sync; a closed server too. */
        fun readInfo() {
            checkStop()
            val info = valueOf(server.info(session.address))
            when {
                info.state == ServerState.CLOSED -> throw EndRun(Reason.Stopped(Stop.CLOSED))
                info.lowest > ServerInfo.VERSION -> throw EndRun(Reason.Stopped(Stop.UPDATE_SYNC))
                info.highest < ServerInfo.VERSION -> throw EndRun(Reason.Stopped(Stop.UPDATE_SERVER))
            }
            // `info` is not signed: only a clock of its own within 5 minutes of the phone's ends the clock line.
            passed(clockRight = abs(info.clock - clock.nowMillis()) <= SyncJoin.CLOCK_MARGIN_MILLIS)
            write { it.copy(limits = info.limits, infoAt = clock.nowMillis()) }
        }

        /**
         * `heads`: the revision, and the list of devices when it is due.
         * The epoch and the key ID are taken after, by [takeEpoch]: a run
         * that ends at the list of devices leaves them for the next run.
         */
        private fun readHeads(): Heads {
            // `heads` has no size to halve: a lack of CPU time or a 0C ends the run, as any other failed request does.
            checkStop()
            // The revision before `heads`: one that Rename or Remove writes meanwhile is newer, no put-back, and stays.
            val before = store.now().revision
            val heads = valueOf(server.heads(session))
            passed()
            this.heads = heads
            val state = store.now()
            val putBack = heads.revision < before
            // A list read before the put-back was found does not count: Devices must show one read after it.
            if (putBack) write { it.copy(putBack = true, devicesAt = null) }
            if (heads.revision != before || !sameUtcDay(state.devicesAt, clock.nowMillis())) {
                DeviceList(store, server, clock).read(session, heads.revision, before, ::checkStop)
            }
            return heads
        }

        /**
         * A new epoch or key ID, and in the same write every app marked with
         * work: an app this run does not reach is served at the next run,
         * whose courier calls carry the new values, so that it compares
         * everything or takes the new key.
         */
        private fun takeEpoch(epoch: SyncId, keyId: KeyId? = null) {
            write { state ->
                // Also an app Sync knows but cannot call now, as while it is updated: it is served when it can be.
                val names = apps.map { it.name.value }.toSet() + state.apps.keys
                names.fold(state.copy(epoch = epoch, keyId = keyId ?: state.keyId)) { marked, name -> marked.withApp(name) { it.copy(work = true) } }
            }
        }

        /** A request passed: the clock, the fault and the failed runs no longer hold (spec, Problems). */
        private fun passed(clockRight: Boolean = true) {
            val state = store.now()
            if (state.afterPassedRequest(clockRight) != state) write { it.afterPassedRequest(clockRight) }
        }

        private fun serve(app: CourierApp) {
            var epochs = 0
            while (true) {
                try {
                    serveOnce(app)
                    return
                } catch (moved: EpochMoved) {
                    // Every app compares everything: each courier call from now on carries the new epoch.
                    takeEpoch(moved.epoch)
                    if (++epochs >= MOST_EPOCHS) throw EndRun(Reason.Fault)
                } catch (_: OneItemFailed) {
                    leaveForOneItem(app.name.value)
                    return
                } finally {
                    progress.value = null
                }
            }
        }

        /**
         * The server could not do a request that carried one item of [app]:
         * only this app is left, and the run goes on with the next one. Its
         * row says so. The next run tries again, and after three such runs
         * in a row one every 4 hours, as after three failed runs. A run that
         * moved a part of a file got further, so the count starts again: with
         * many files, a part that fails by chance now and then would else
         * cost 4 hours each time.
         */
        private fun leaveForOneItem(app: String) {
            leftForOneItem += app
            val now = clock.nowMillis()
            write { state ->
                state.withApp(app) {
                    val failed = if (filePartMoved) 1 else minOf(it.failed + 1, SyncState.MOST_FAILED_RUNS)
                    it.copy(work = true, failed = failed, retryAt = if (failed == SyncState.MOST_FAILED_RUNS) now + RETRY_WAIT_MILLIS else null)
                }
            }
        }

        private fun serveOnce(app: CourierApp) {
            val name = app.name.value
            // The poke becomes work: if no status comes, or the job stops, the next run serves the app again.
            write { state -> state.withApp(name) { it.copy(poked = false, work = it.work || it.poked) } }
            appLeft = false
            filePartMoved = false
            val context = courierContext()
            val status = statusOf(app, context) ?: return
            // Nothing of a status of another epoch is kept.
            if (ofAnotherEpoch(status, context)) return
            // What the app has to do is kept before any transfer, so that a run that fails part way serves it again.
            record(name, status, goodNow = false)
            if (!status.isOn || !status.canSyncNow) return
            val heads = this.heads ?: return
            val head = heads.of(name)
            val needsFetch = status.cursor != head.head || head.told < status.known ||
                status.comparison == ComparisonState.FETCHING || status.wantsFetch
            if (needsFetch && !fetchAll(app, context, status)) return
            if (!sendBatches(app, context, comparison = false)) return
            val streamsSent = try {
                moveStreams(app, context) ?: return
            } catch (failed: OneItemFailed) {
                // The records of the app do not wait for a file that the server cannot take or give: not those of the files
                // that went just now, and not those of a comparison, which at a first sync are all of them.
                if (sendBatches(app, context, comparison = false)) sendBatches(app, context, comparison = true)
                throw failed
            }
            if (streamsSent && !sendBatches(app, context, comparison = false)) return
            if (!sendBatches(app, context, comparison = true)) return
            val after = statusOf(app, context) ?: return
            // The last status too: the app is not recorded as served.
            if (ofAnotherEpoch(after, context)) return
            // The app's cursor and Known now, not the head `heads` named before this run sent: the next run serves the app
            // when the server's head is not this cursor, or it told this device less than this Known, also after a
            // put-back (sync-protocol.md, "When the Sync app runs", point 2).
            write { state -> state.withApp(name) { it.copy(head = after.cursor, known = after.known) } }
            record(name, after, goodNow = true)
        }

        /**
         * True for the status of an app that syncs but names another epoch
         * than the one it was given: that breaks the courier contract, and
         * the app is left for this run.
         */
        private fun ofAnotherEpoch(status: SyncStatus, context: CourierContext): Boolean {
            if (!status.isOn || !status.canSyncNow || status.epoch == context.epoch) return false
            everyStatus = false
            return true
        }

        private fun record(name: String, status: SyncStatus, goodNow: Boolean) {
            val work = status.hasOrdinaryChanges || status.hasComparisonRecords || status.hasStreamsToMove ||
                status.comparison != ComparisonState.NONE || status.wantsFetch
            write { state ->
                state.withApp(name) {
                    val known = it.copy(on = status.isOn, work = status.isOn && work)
                    if (goodNow) known.copy(goodAt = clock.nowMillis(), failed = 0, retryAt = null) else known
                }
            }
        }

        private fun courierContext(): CourierContext {
            val state = store.now()
            // A Leave or a new join while the run went: the run ends here, so that no app gets another join's IDs
            // while the server calls still go to this run's server.
            if (!state.isJoinedWith(session) || state.serverId != session.serverId || state.address != session.address) throw RunStopped()
            val serverId = session.serverId
            val epoch = state.epoch ?: throw EndRun(Reason.Stopped(Stop.KEYS_GONE))
            val deviceId = state.deviceId ?: throw EndRun(Reason.Stopped(Stop.KEYS_GONE))
            val keyId = state.keyId ?: throw EndRun(Reason.Stopped(Stop.KEYS_GONE))
            return CourierContext(serverId, epoch, deviceId, keyId)
        }

        /** The app's `status`, or null when it gave none or refused: then it is left for this run. Sync off is recorded. */
        private fun statusOf(app: CourierApp, context: CourierContext): SyncStatus? = when (val answer = courier().status(app, context)) {
            is CourierAnswer.Done -> answer.value.takeIf { it.courierVersion == ServerInfo.VERSION } ?: run {
                everyStatus = false
                null
            }
            is CourierAnswer.Refused -> {
                if (answer.refusal == Refusal.OFF) {
                    write { state -> state.withApp(app.name.value) { it.copy(on = false, work = false) } }
                } else {
                    everyStatus = false
                }
                null
            }
            CourierAnswer.NoAnswer -> {
                everyStatus = false
                null
            }
        }

        /** Fetches every page above the app's cursor and hands each to `import`. False when the app is left for this run. */
        private fun fetchAll(app: CourierApp, context: CourierContext, status: SyncStatus): Boolean {
            val name = app.name.value
            var cursor = status.cursor
            var known = status.known
            progress.value = RunProgress(name, if (status.comparison == ComparisonState.NONE) RunStep.FETCHING else RunStep.COMPARING)
            while (true) {
                checkStop()
                var asked = 0
                val fetched = when (val answer = retrying { server.fetch(session, name, cursor, known, context.epoch, mostRecords().also { asked = it }) }) {
                    is ServerAnswer.Done -> answer.value
                    is ServerAnswer.OtherEpoch -> throw EpochMoved(answer.epoch)
                    ServerAnswer.OutOfCpuTime, ServerAnswer.TooMuch -> throw OneItemFailed()
                    else -> fail(answer)
                }
                passed()
                if (fetched.page.since != cursor || fetched.page.epoch != context.epoch) throw EndRun(Reason.Fault)
                if (!withinLimits(fetched, asked)) throw EndRun(Reason.Fault)
                // A page that says more wait, and moves nothing forward, would be fetched again and again.
                if (fetched.page.more && fetched.page.through <= cursor) throw EndRun(Reason.Fault)
                when (val imported = courier().import(app, context, fetched.bytes)) {
                    is CourierAnswer.Done -> when (val result = imported.value) {
                        is Imported.Taken -> {
                            // A page that is taken moves the cursor to its Through: any other answer is a failed call.
                            if (result.cursor != fetched.page.through) return false
                            cursor = result.cursor
                            known = maxOf(known, fetched.page.through, cursor)
                        }
                        Imported.Dropped -> return false
                    }
                    else -> return false
                }
                if (!fetched.page.more) return true
            }
        }

        /**
         * Whether a page keeps the limits of its request: at most the [asked]
         * records, and more than one record only within the byte limit of
         * `info`. A page that breaks one is a fault (spec, Problems).
         */
        private fun withinLimits(fetched: FetchedPage, asked: Int): Boolean {
            val records = fetched.page.records
            if (records.size > asked) return false
            val bytes = store.now().limits?.bytes ?: Limits.BYTES.last
            return records.size <= 1 || records.sumOf { it.blob.size.toLong() } <= bytes
        }

        /** Sends batches of [comparison] records until the app has none. False when the app is left for this run. */
        private fun sendBatches(app: CourierApp, context: CourierContext, comparison: Boolean): Boolean {
            val name = app.name.value
            var tries = 0
            repeat(MOST_BATCHES) {
                checkStop()
                if (!sendingAllowed() || (comparison && comparisonsWait()) || name in noMoreBatchesFor) return true
                progress.value = RunProgress(name, if (comparison) RunStep.COMPARING else RunStep.SENDING)
                val batch = when (val answer = courier().export(app, context, comparison, mostRecords(), mostBytes())) {
                    is CourierAnswer.Done -> answer.value ?: return true
                    else -> return false
                }
                // A batch of the other kind, or for another epoch, breaks the courier contract: the app is left for this run.
                if (batch.comparison != comparison || batch.epoch != context.epoch) return false
                checkStop()
                when (val answer = server.send(session, name, batch)) {
                    is ServerAnswer.Done -> {
                        passed()
                        tries = 0
                        val sent = answer.value
                        // Full holds until a record is stored (spec, Problems).
                        if (store.now().full && sent.answer.outcomes.any { it.result.hasNumber }) write { it.copy(full = false, fullAt = null) }
                        if (sent.answer.epoch != context.epoch) throw EndRun(Reason.Fault)
                        when (val taken = courier().exported(app, context, batch.token, sent.bytes)) {
                            is CourierAnswer.Done -> if (taken.value == ExportedResult.IGNORED) return false
                            else -> return false
                        }
                        val results = sent.answer.outcomes.map { it.result }
                        if (SendResult.CHANGED_AFTER_CURSOR in results) {
                            // The fetch brings the version that was in the way, and the app's merge decides.
                            val status = statusOf(app, context) ?: return false
                            if (ofAnotherEpoch(status, context)) return false
                            // Sync turned off in the app, or it cannot sync now: no fetch, and the status is kept.
                            if (!status.isOn || !status.canSyncNow) {
                                record(name, status, goodNow = false)
                                return false
                            }
                            if (!fetchAll(app, context, status)) return false
                        }
                        if (SendResult.CHUNKS_BEING_DELETED in results) {
                            noMoreBatchesFor += name
                            return true
                        }
                    }
                    ServerAnswer.Full -> {
                        serverFull()
                        return true
                    }
                    is ServerAnswer.DayLimit -> {
                        if (!answer.comparisonsOnly || !comparison) fail(answer)
                        write { it.withDayWait(DayWait.COMPARISONS, clock.nowMillis()) }
                        return true
                    }
                    ServerAnswer.OutOfCpuTime -> if (!halve() || ++tries > MOST_TRIES) throw OneItemFailed()
                    ServerAnswer.TooMuch -> if (!lessAfterTooMuch() || ++tries > MOST_TRIES) throw OneItemFailed()
                    is ServerAnswer.OtherEpoch -> throw EpochMoved(answer.epoch)
                    else -> fail(answer)
                }
            }
            return true
        }

        private fun sendingAllowed(): Boolean {
            if (sendingStopped) return false
            val state = store.now()
            // A full server: sending is tried once a day, and on Try again.
            return !state.full || asked || !sameUtcDay(state.fullAt, clock.nowMillis())
        }

        private fun comparisonsWait(): Boolean {
            val state = store.now()
            return state.dayWait != null && state.dayWaitUntil != null && clock.nowMillis() < state.dayWaitUntil
        }

        /**
         * Deletes, sends and fetches the streams the app lists. True if a
         * stream is now on the server; null when a courier call failed, so
         * that the app is left for this run.
         */
        private fun moveStreams(app: CourierApp, context: CourierContext): Boolean? {
            val list = when (val answer = courier().streams(app, context)) {
                is CourierAnswer.Done -> answer.value
                else -> return null
            }
            // A stream longer than its chunks can be numbered breaks the courier contract: the app is left for this run.
            if (list.any { it.length > MOST_STREAM_BYTES }) return null
            deleteStreams(app, context, list.filter { it.work == StreamWork.DELETE })
            if (appLeft) return null
            // Asking which chunks the server has moves no chunk, so it goes on any network: only files/send and files/fetch wait.
            val sends = list.filter { it.work == StreamWork.SEND }
            // A full server takes no chunks either: sending is tried once a day, and on Try again.
            val sent = if (sends.isNotEmpty() && !filesStopped && sendingAllowed()) StreamSender(app, context).send(sends) else false
            // A stream whose bytes are all here needs only courier calls to finish, so it goes on any network too.
            val fetches = list.filter { it.work == StreamWork.FETCH }
            if (fetches.isNotEmpty() && !filesStopped && !appLeft) StreamFetcher(app, context).fetch(fetches)
            return if (appLeft) null else sent
        }

        private fun deleteStreams(app: CourierApp, context: CourierContext, deletes: List<ListedStream>) {
            deletes.chunked(fileItems()).forEach { group ->
                checkStop()
                if (filesStopped) return
                val files = group.map { it.fileIdBytes to it.deletedNumber }
                val results = fileValue(server.filesDelete(session, app.name.value, files), files.size) ?: return
                passed()
                group.zip(results).forEach { (stream, result) ->
                    // After NOT_NOW the next run asks again. With no answer from the app, it is left for this run.
                    if (result != DeleteResult.NOT_NOW && courier().streamDeleted(app, context, stream.fileIdBytes) !is CourierAnswer.Done) {
                        appLeft = true
                        return
                    }
                }
            }
        }

        private fun filesMayMove(): Boolean = store.now().filesOnMobile || !network.isMetered()

        /** Sends the chunks that the server lacks, many small streams to one request and one large chunk to one request. */
        private inner class StreamSender(private val app: CourierApp, private val context: CourierContext) {
            private val pending = mutableListOf<Pair<String, OutgoingChunk>>()
            private val left = mutableMapOf<String, Int>()
            private val failed = mutableSetOf<String>()
            private val byId = mutableMapOf<String, ListedStream>()

            /** The hash of each chunk of a stream as the check read it: the read that sends is held to them. */
            private val chunkHashes = mutableMapOf<String, List<ByteArray>>()
            private var total = 0L
            private var done = 0L
            private var stopped = false
            private var anySent = false

            fun send(streams: List<ListedStream>): Boolean {
                val have = mutableListOf<Long>()
                for (group in streams.chunked(fileItems())) {
                    checkStop()
                    have += fileValue(server.filesHave(session, app.name.value, group.map { StreamRef(it.fileIdBytes, it.hash) }), group.size) ?: return false
                    // Each request that passes clears the fault and the clock, also one that a device action found while the run went.
                    passed()
                }
                total = streams.sumOf { it.length }
                streams.zip(have).forEach { (stream, chunksThere) ->
                    checkStop()
                    // A courier call that failed left the app for the run: no more calls to it, and no more chunks of it.
                    if (appLeft) return@forEach
                    val chunks = chunkCount(stream.length)
                    // More chunks than the stream has is no answer the server can give.
                    if (chunksThere > chunks) throw EndRun(Reason.Fault)
                    val first = chunksThere.toInt()
                    done += minOf(stream.length, first.toLong() * CHUNK_BYTES)
                    show()
                    if (first == chunks) {
                        // Every chunk is there already: no chunk moves, so this goes on any network.
                        sent(stream)
                        return@forEach
                    }
                    if (stopped || filesStopped || !filesMayMove()) return@forEach
                    // Damaged bytes never go to the server under the name of the good stream. A stream that could not
                    // be read to its end is no proof of that, and nothing is said about it.
                    when (hashOf(stream)) {
                        HashCheck.FITS -> queue(stream, first, chunks)
                        HashCheck.DOES_NOT_FIT -> if (courier().streamSent(app, context, stream.fileIdBytes, stream.hash, fits = false) !is CourierAnswer.Done) appLeft = true
                        HashCheck.UNREADABLE -> failed += stream.fileId
                        HashCheck.NO_ANSWER -> appLeft = true
                    }
                }
                flush()
                return anySent
            }

            /**
             * Whether the stored stream, read to its end, fits the hash and
             * the length that `streams` named. It does not fit only when it
             * was read past its listed length or its hash differs, or the
             * app says it has no stream. A stream that ends early, no answer
             * and a refusal prove nothing about its bytes. The read stops
             * one byte past the listed length, and when Android stops the job.
             */
            private fun hashOf(stream: ListedStream): HashCheck {
                val input = when (val answer = courier().readStream(app, context, stream.fileIdBytes)) {
                    is CourierAnswer.Done -> answer.value ?: return HashCheck.DOES_NOT_FIT
                    else -> return HashCheck.NO_ANSWER
                }
                return try {
                    input.use {
                        val counting = ChunkHashingInput(it, most = stream.length + 1, beforeRead = ::checkStop)
                        val hash = StreamHash.of(counting)
                        when {
                            counting.count < stream.length -> HashCheck.UNREADABLE
                            counting.count == stream.length && hash.contentEquals(stream.hash) -> {
                                chunkHashes[stream.fileId] = counting.chunkHashes()
                                HashCheck.FITS
                            }
                            else -> HashCheck.DOES_NOT_FIT
                        }
                    }
                } catch (_: IOException) {
                    HashCheck.NO_ANSWER
                }
            }

            /**
             * The stored stream changed after its check: nothing more of it
             * goes, also no chunk of it that waits to be sent, and the app is
             * told it does not fit.
             */
            private fun changedAfterCheck(stream: ListedStream) {
                failed += stream.fileId
                pending.removeAll { (key, _) -> key == stream.fileId }
                if (courier().streamSent(app, context, stream.fileIdBytes, stream.hash, fits = false) !is CourierAnswer.Done) appLeft = true
            }

            private fun queue(stream: ListedStream, first: Int, chunks: Int) {
                val key = stream.fileId
                val answer = courier().readStream(app, context, stream.fileIdBytes)
                if (answer !is CourierAnswer.Done) {
                    appLeft = true
                    return
                }
                // The app no longer has the stream, as when its file was deleted since the check. As below, where a read
                // ends early, only this file waits for the next run.
                val input = answer.value
                if (input == null) {
                    failed += key
                    return
                }
                byId[key] = stream
                left[key] = chunks - first
                try {
                    input.use {
                        // The chunks the server has are read too, and held to what the check read: a change there
                        // means the stored stream no longer fits, though no chunk of it goes.
                        for (number in 0 until first) {
                            val bytes = readFully(it, chunkLength(stream.length, number), ::checkStop) ?: run {
                                failed += key
                                return
                            }
                            if (!StreamHash.of(ByteArrayInputStream(bytes)).contentEquals(chunkHashes[key]?.getOrNull(number))) {
                                changedAfterCheck(stream)
                                return
                            }
                        }
                        for (number in first until chunks) {
                            val length = chunkLength(stream.length, number)
                            val bytes = readFully(it, length, ::checkStop) ?: run {
                                failed += key
                                return
                            }
                            if (pending.isNotEmpty() && (pending.size >= fileItems() || pending.sumOf { (_, chunk) -> chunk.bytes.size } + length > CHUNK_BYTES)) flush()
                            // A request that ran out of CPU time, a metered network or a failed courier call stops the
                            // reading too, so that no more chunks of a large file wait in memory.
                            if (stopped || filesStopped || appLeft || key in failed) return
                            val chunkHash = StreamHash.of(ByteArrayInputStream(bytes))
                            if (!chunkHash.contentEquals(chunkHashes[key]?.getOrNull(number))) {
                                // The stored file changed after the check: none of these bytes go under the stream's name.
                                changedAfterCheck(stream)
                                return
                            }
                            pending += key to OutgoingChunk(stream.fileIdBytes, stream.hash, number, bytes, chunkHash)
                        }
                        // A stream that grew after its check does not fit either.
                        checkStop()
                        if (it.read() >= 0) {
                            changedAfterCheck(stream)
                            return
                        }
                    }
                } catch (_: IOException) {
                    failed += key
                    appLeft = true
                }
            }

            private fun flush() {
                if (pending.isEmpty() || stopped || filesStopped || appLeft) return
                checkStop()
                if (!filesMayMove()) {
                    // The network turned metered: no more chunks in this run.
                    stopped = true
                    return
                }
                progress.value = RunProgress(app.name.value, RunStep.SENDING_FILES, done, total)
                val chunks = pending.toList()
                pending.clear()
                val stored = fileValue(server.filesSend(session, app.name.value, chunks.map { it.second }), chunks.size) ?: run {
                    // A full server: this sender stops reading chunks too.
                    if (sendingStopped) stopped = true
                    return
                }
                passed()
                chunks.zip(stored).forEach { (keyed, isStored) ->
                    val (key, chunk) = keyed
                    if (!isStored) {
                        failed += key
                        return@forEach
                    }
                    filePartMoved = true
                    done += chunk.bytes.size
                    val remaining = (left[key] ?: 0) - 1
                    left[key] = remaining
                    if (remaining == 0 && key !in failed && !appLeft) byId[key]?.let(::sent)
                }
                show()
            }

            private fun sent(stream: ListedStream) {
                if (courier().streamSent(app, context, stream.fileIdBytes, stream.hash, fits = true) is CourierAnswer.Done) anySent = true else appLeft = true
            }

            private fun show() {
                progress.value = RunProgress(app.name.value, RunStep.SENDING_FILES, done, total)
            }
        }

        /** Fetches the chunks of each stream the app wants, writes them through `writeStream` in order, and finishes each. */
        private inner class StreamFetcher(private val app: CourierApp, private val context: CourierContext) {
            private var total = 0L
            private var done = 0L

            fun fetch(streams: List<ListedStream>) {
                total = streams.sumOf { it.length }
                done = streams.sumOf { it.bytesHere }
                streams.forEach { stream ->
                    if (appLeft || filesStopped) return
                    // Only files/fetch waits for a network that is not metered.
                    if (stream.bytesHere < stream.length && !filesMayMove()) return@forEach
                    if (!fetchOne(stream)) return@forEach
                }
            }

            private fun fetchOne(stream: ListedStream): Boolean {
                val out = when (val answer = courier().writeStream(app, context, stream.fileIdBytes, stream.bytesHere)) {
                    // The app does not want this stream now.
                    is CourierAnswer.Done -> answer.value ?: return false
                    else -> {
                        appLeft = true
                        return false
                    }
                }
                val chunks = chunkCount(stream.length)
                var here = stream.bytesHere
                val whole = try {
                    out.use {
                        // A stream whose bytes are all here fetches nothing: it is finished at once.
                        var number = if (here >= stream.length) chunks else (here / CHUNK_BYTES).toInt()
                        while (number < chunks) {
                            checkStop()
                            if (filesStopped || !filesMayMove()) return false
                            val refs = mutableListOf<ChunkRef>()
                            var bytes = 0L
                            while (number < chunks && refs.size < fileItems() && bytes + chunkLength(stream.length, number) <= CHUNK_BYTES) {
                                val length = chunkLength(stream.length, number)
                                refs += ChunkRef(stream.fileIdBytes, stream.hash, number, length)
                                bytes += length
                                number++
                            }
                            progress.value = RunProgress(app.name.value, RunStep.FETCHING_FILES, done, total)
                            val fetched = fileValue(server.filesFetch(session, app.name.value, refs), refs.size) ?: return false
                            passed()
                            for ((ref, chunk) in refs.zip(fetched)) {
                                // A chunk the server lacks: another device must send it first. The app still wants the stream.
                                chunk ?: return false
                                val skip = (here - ref.number.toLong() * CHUNK_BYTES).coerceAtLeast(0).toInt()
                                writeAll(it, chunk, skip)
                                filePartMoved = true
                                done += chunk.size - skip
                                here += chunk.size - skip
                            }
                            // The count moves after each request's chunks are written, not only before the next request.
                            progress.value = RunProgress(app.name.value, RunStep.FETCHING_FILES, done, total)
                        }
                        true
                    }
                } catch (_: IOException) {
                    // The app's pipe failed: a failed courier call leaves the app for this run.
                    appLeft = true
                    false
                }
                if (!whole || here != stream.length) return false
                if (courier().finishStream(app, context, stream.fileIdBytes) !is CourierAnswer.Done) appLeft = true
                return true
            }

            /** Writes [chunk] from [skip] on, in pieces with a check before each, so that a stop of the job ends a slow write too. */
            private fun writeAll(out: OutputStream, chunk: ByteArray, skip: Int) {
                var at = skip
                while (at < chunk.size) {
                    checkStop()
                    val piece = minOf(WRITE_PIECE_BYTES, chunk.size - at)
                    out.write(chunk, at, piece)
                    at += piece
                }
            }
        }

        /** Halves what one request carries, for a lack of CPU time. False when it is down to one record. */
        private fun halve(files: Boolean = false): Boolean {
            val state = store.now()
            val limits = state.limits ?: return false
            // A request halves what it carries, down to one: records for batches and pages, items for file requests.
            val carried = if (files) limits.fileItems else limits.records
            if (state.halved >= SyncState.MOST_HALVINGS || (carried shr state.halved) <= 1) return false
            write { it.copy(halved = it.halved + 1, halvedAt = clock.nowMillis()) }
            return true
        }

        /**
         * The value of the [answer] to a file request that carried [items].
         * After a lack of CPU time or a `0C` the request is not made again
         * as it was: what one request carries is halved, or `info` read
         * again, and the files wait for the next run (null). One that
         * carried one item cannot get smaller, whatever the limit is: it
         * halves nothing and leaves the app for this run. Any other answer
         * ends the run.
         */
        private fun <T> fileValue(answer: ServerAnswer<T>, items: Int): T? = when (answer) {
            is ServerAnswer.Done -> answer.value
            ServerAnswer.OutOfCpuTime -> if (items > 1 && halve(files = true)) null.also { filesStopped = true } else throw OneItemFailed()
            ServerAnswer.TooMuch -> if (items > 1 && lessAfterTooMuch(files = true)) null.also { filesStopped = true } else throw OneItemFailed()
            // A full server takes no more chunks, and fetching goes on (spec, Problems).
            ServerAnswer.Full -> null.also { serverFull() }
            else -> fail(answer)
        }

        /** The server is full: no more sending in this run, and full until a record is stored. */
        private fun serverFull() {
            sendingStopped = true
            write { it.copy(full = true, fullAt = clock.nowMillis()) }
        }

        /**
         * After `0C`: `info` again, and if the limit of what the request
         * carries is not lower, a halving of it. A file request carries
         * items; batches and pages carry records and bytes.
         */
        private fun lessAfterTooMuch(files: Boolean = false): Boolean {
            val before = store.now().limits
            readInfo()
            val after = store.now().limits
            val lower = after != null && before != null &&
                if (files) after.fileItems < before.fileItems else after.records < before.records || after.bytes < before.bytes
            return lower || halve(files)
        }

        /** [call], made again after a lack of CPU time with half as much, and after `0C` with the limits of a new `info`. */
        private fun <T> retrying(call: () -> ServerAnswer<T>): ServerAnswer<T> {
            var tries = 0
            while (true) {
                checkStop()
                val answer = call()
                val again = when (answer) {
                    ServerAnswer.OutOfCpuTime -> halve()
                    ServerAnswer.TooMuch -> lessAfterTooMuch()
                    else -> return answer
                }
                if (!again || ++tries > MOST_TRIES) return answer
            }
        }

        private fun mostRecords(): Int {
            val state = store.now()
            val limits = state.limits ?: Limits(1, Limits.BYTES.first, 1)
            return maxOf(1, limits.records shr state.halved)
        }

        private fun mostBytes(): Int {
            val state = store.now()
            val limits = state.limits ?: Limits(1, Limits.BYTES.first, 1)
            return maxOf(SMALLEST_BYTES, limits.bytes shr state.halved)
        }

        private fun fileItems(): Int {
            val state = store.now()
            val limits = state.limits ?: Limits(1, Limits.BYTES.first, 1)
            return maxOf(1, limits.fileItems shr state.halved)
        }
    }

    /** Thrown inside a run when the server names another epoch: the app is served again with it. */
    private class EpochMoved(val epoch: SyncId) : Exception("Another epoch")

    /** Thrown inside a run when the server could not do a request that carries one item, or no smaller one: the app is left for this run. */
    private class OneItemFailed : Exception("One item could not be sent or fetched")

    /** What reading a stream to its end showed. */
    private enum class HashCheck {
        FITS,
        DOES_NOT_FIT,

        /**
         * The stream ended early, as when the phone's storage cannot read
         * the file. That proves nothing about its bytes: only this file
         * waits. If the app's process ended, the next call to it shows it.
         */
        UNREADABLE,

        /** The app gave no answer, refused, or gave no more bytes for as long as a call may take: it is left for this run. */
        NO_ANSWER,
    }

    /** Thrown inside a run when Android stopped its job. Nothing is written for it. */
    private class RunStopped : Exception("The run was stopped")

    internal companion object {
        /** A stream is cut into chunks of 4 MiB, and one request carries at most that much. */
        const val CHUNK_BYTES: Int = 4_194_304

        /** How much of a fetched chunk goes into an app's pipe between two checks for a stop. */
        private const val WRITE_PIECE_BYTES = 65_536

        /** The longest stream whose chunks [chunkCount] can number. */
        const val MOST_STREAM_BYTES: Long = 2_147_483_647L * CHUNK_BYTES

        /** After three failed runs, one every 4 hours. */
        const val RETRY_WAIT_MILLIS: Long = 4 * 60 * 60 * 1000L

        const val DAY_MILLIS: Long = 24 * 60 * 60 * 1000L

        /** A halving is undone a day after it was made. */
        const val HALVING_UNDONE_MILLIS: Long = DAY_MILLIS

        /** The smallest byte limit a halving gives: one smallest sealed record. */
        const val SMALLEST_BYTES: Int = 50

        /** How often one run serves the apps that poked while it served them. */
        const val PASSES: Int = 3

        /** How many new epochs one run takes for one app before it counts as a fault. */
        const val MOST_EPOCHS: Int = 3

        /** How often one request is made again with less in one run. */
        const val MOST_TRIES: Int = 8

        /** The most batches of one kind one run sends for one app. Android ends a run long before. */
        const val MOST_BATCHES: Int = 10_000

        /** The value of [answer], or the end of the run that it means. */
        fun <T> valueOf(answer: ServerAnswer<T>): T = when (answer) {
            is ServerAnswer.Done -> answer.value
            else -> fail(answer)
        }

        /** The end of the run that a refusal or a failed request means. */
        fun fail(answer: ServerAnswer<*>): Nothing = throw EndRun(
            when (answer) {
                is ServerAnswer.Done -> Reason.Fault
                is ServerAnswer.Version -> when {
                    answer.lowest > ServerInfo.VERSION -> Reason.Stopped(Stop.UPDATE_SYNC)
                    answer.highest < ServerInfo.VERSION -> Reason.Stopped(Stop.UPDATE_SERVER)
                    else -> Reason.Fault
                }
                ServerAnswer.NotADevice -> Reason.Stopped(Stop.NOT_A_DEVICE)
                ServerAnswer.Removed -> Reason.Stopped(Stop.REMOVED)
                ServerAnswer.Closed -> Reason.Stopped(Stop.CLOSED)
                is ServerAnswer.Clock -> Reason.ClockOff(answer.serverTime)
                is ServerAnswer.DayLimit -> if (answer.comparisonsOnly) Reason.Fault else Reason.Wait(DayWait.EVERYTHING)
                ServerAnswer.DayRequestsUsed -> Reason.Wait(DayWait.EVERYTHING)
                ServerAnswer.Unreachable, ServerAnswer.NotTheWorker, ServerAnswer.UntrustedCertificate, ServerAnswer.OutOfCpuTime -> Reason.Unreachable()
                ServerAnswer.CertificateDates -> Reason.Unreachable(certificateDates = true)
                ServerAnswer.Full -> Reason.Full
                else -> Reason.Fault
            },
        )

        /** The session of a joined phone, or null when a value it needs is missing or the device key does not give `deviceId`: lost keys. */
        fun sessionOf(state: SyncState, keys: SyncKeys): Session? {
            val address = state.address ?: return null
            val serverId = state.serverId ?: return null
            val alias = state.deviceAlias ?: return null
            val deviceId = state.deviceId ?: return null
            if (state.epoch == null) return null
            val key = keys.deviceKey(alias) ?: return null
            if (key.deviceId.toHex() != deviceId.hex) return null
            return Session(address, serverId, key)
        }

        /** True if [time] is on the same UTC day as [now]. A time later than now counts as long ago. */
        fun sameUtcDay(time: Long?, now: Long): Boolean = time != null && time <= now && time / DAY_MILLIS == now / DAY_MILLIS

        /** The first moment of the next UTC day after [now]. */
        fun nextUtcMidnight(now: Long): Long = (now / DAY_MILLIS + 1) * DAY_MILLIS

        /** How many chunks a stream of [length] bytes has. */
        fun chunkCount(length: Long): Int = ((length + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()

        /** The length of chunk [number] of a stream of [length] bytes. */
        fun chunkLength(length: Long, number: Int): Int = minOf(CHUNK_BYTES.toLong(), length - number.toLong() * CHUNK_BYTES).toInt()

        /** [length] bytes of [input], or null when it ends first. [beforeRead] runs before each read, so that a stop of the job ends it too. */
        private fun readFully(input: InputStream, length: Int, beforeRead: () -> Unit): ByteArray? {
            val bytes = ByteArray(length)
            var at = 0
            while (at < length) {
                beforeRead()
                val read = input.read(bytes, at, length - at)
                if (read < 0) return null
                at += read
            }
            return bytes
        }
    }
}

/** Why a run ended early, and what it writes. */
internal sealed interface Reason {
    data class Stopped(val stop: Stop) : Reason

    data object Fault : Reason

    /** The server's clock, from its `05`. */
    data class ClockOff(val serverTime: Long) : Reason

    data object Full : Reason

    data class Wait(val kind: DayWait) : Reason

    /** No usable answer. [certificateDates] is true when Android refused the server's certificate for its dates. */
    data class Unreachable(val certificateDates: Boolean = false) : Reason
}

/** Thrown inside a run, and in the other steps that talk to the server, when an answer ends what they do. */
internal class EndRun(val reason: Reason) : Exception("The run ended")

/** True while the phone is joined, and with the device of [session]: a Leave or a new join since makes it false. */
internal fun SyncState.isJoinedWith(session: Session): Boolean = stage == Stage.JOINED && deviceId?.hex == session.key.deviceId.toHex()

/**
 * The same stage, server and device key as [other]: no Leave, join or stop
 * came between. A problem found from [other] is written only then.
 */
internal fun SyncState.isSameDeviceAs(other: SyncState): Boolean = stage == other.stage && address == other.address &&
    serverId == other.serverId && deviceAlias == other.deviceAlias && deviceId == other.deviceId

/**
 * Counts the bytes it passes on, and hashes them chunk by chunk
 * (sync-protocol.md, "Chunks"), so that the read that sends can be held to
 * the bytes that the check read. It ends after [most] bytes, and runs
 * [beforeRead] before each read, so that a stop of the job ends it too.
 */
private class ChunkHashingInput(private val input: InputStream, private val most: Long, private val beforeRead: () -> Unit) : InputStream() {
    var count = 0L
        private set

    private val hashes = mutableListOf<ByteArray>()
    private val chunk = ByteArrayOutputStream()

    override fun read(): Int {
        if (count >= most) return -1
        beforeRead()
        return input.read().also { if (it >= 0) take(byteArrayOf(it.toByte()), 0, 1) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        // Past [most] bytes the stream already does not fit: nothing more is read.
        if (count >= most) return -1
        beforeRead()
        return input.read(buffer, offset, minOf(length.toLong(), most - count).toInt()).also { if (it > 0) take(buffer, offset, it) }
    }

    /** The hash of each chunk read, the last one too. Call it once the stream has ended. */
    fun chunkHashes(): List<ByteArray> {
        endChunk()
        return hashes.toList()
    }

    private fun take(bytes: ByteArray, offset: Int, length: Int) {
        var from = offset
        var rest = length
        while (rest > 0) {
            val part = minOf(rest, SyncRun.CHUNK_BYTES - chunk.size())
            chunk.write(bytes, from, part)
            from += part
            rest -= part
            count += part
            if (chunk.size() == SyncRun.CHUNK_BYTES) endChunk()
        }
    }

    private fun endChunk() {
        if (chunk.size() == 0) return
        hashes += StreamHash.of(ByteArrayInputStream(chunk.toByteArray()))
        chunk.reset()
    }
}

/**
 * This state with a day wait of [kind] until the next 00:00 UTC. A wait of
 * every request that still holds stays: a later answer that only the
 * batches of a comparison wait does not end it.
 */
internal fun SyncState.withDayWait(kind: DayWait, now: Long): SyncState {
    val until = dayWaitUntil
    val everythingWaits = dayWait == DayWait.EVERYTHING && until != null && now < until && until - now <= SyncRun.DAY_MILLIS
    return if (everythingWaits) this else copy(dayWait = kind, dayWaitUntil = SyncRun.nextUtcMidnight(now))
}

/** This state with the waits that are over taken out (docs/apps/sync/spec.md, "The clock or the time zone changes"). */
internal fun SyncState.withWaitsOver(now: Long): SyncState {
    var state = this
    val until = state.dayWaitUntil
    // A day wait ends at 00:00 UTC, and one that ends more than 24 hours ahead is over.
    if (until != null && (now >= until || until - now > SyncRun.DAY_MILLIS)) state = state.copy(dayWait = null, dayWaitUntil = null)
    fun isOver(retry: Long?): Boolean = retry != null && (now >= retry || retry - now > SyncRun.RETRY_WAIT_MILLIS)
    if (isOver(state.retryAt)) state = state.copy(retryAt = null)
    state.apps.filterValues { isOver(it.retryAt) }.keys.forEach { name -> state = state.withApp(name) { it.copy(retryAt = null) } }
    val halvedAt = state.halvedAt
    if (state.halved > 0 && (halvedAt == null || now - halvedAt >= SyncRun.HALVING_UNDONE_MILLIS || halvedAt > now)) {
        state = state.copy(halved = state.halved - 1, halvedAt = now)
    }
    return state
}
