package app.shkriuss.feature.sync

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.SyncKeys
import app.shkriuss.core.data.Clock
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.courierPeer
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.SyncStatus
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.shkriuss.core.sync.SyncId
import kotlin.math.abs

/**
 * The app class of Sync implements this, so that the parts Android
 * creates itself, the screen, the job service and the courier provider,
 * reach the one [SyncServices] of the app.
 */
interface SyncHost {
    val sync: SyncServices

    /** What the screen needs from Android beside [sync]. */
    val screenParts: SyncScreenParts
}

/**
 * Everything of Sync but its screens, built once by the app class: the
 * state, the server, the data apps' couriers, the run, the join, the
 * devices and the scheduling. Each part gets what it needs through its
 * constructor.
 */
class SyncServices(
    val store: SyncStateStore,
    private val keys: SyncKeys,
    private val server: SyncServer,
    /** The data apps on this phone, for the runs and for the rows of Apps. */
    val couriers: Couriers,
    private val scheduler: Scheduler,
    /** Whether the network is metered now, for "Files wait for Wi-Fi." on Apps. */
    val network: NetworkState,
    phoneClock: Clock,
    model: String,
    /** The threads of the work that outlives a screen. A test holds them back. */
    work: CoroutineContext = Dispatchers.IO,
) {
    /** The scope of the work that outlives a screen: runs and the checks at start. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** The phone's clock, held to the times Sync can store, for all of Sync and the times the screens show. */
    val clock: Clock = SyncClock(phoneClock)

    private val problems = ProblemWriter(store, keys, scheduler, clock)

    val run: SyncRun = SyncRun(store, server, couriers, keys, network, problems, clock)
    val join: SyncJoin = SyncJoin(store, server, keys, scheduler, clock, model)
    val devices: SyncDevices = SyncDevices(store, server, keys, scheduler, problems, clock)

    /**
     * Call at each start of Sync, after [ShkCrypto.start], before any
     * screen (docs/apps/sync/spec.md, "Stopped between two writes"): the
     * device keys that the state does not name go, a join left for a day
     * is cancelled, a join whose `enrol` was sent asks the server, a joined
     * phone checks its keys, sends a close that got no answer again and
     * asks for its periodic work again, a phone that is not joined has its
     * jobs cancelled, and a phone stopped for a version reads `info` again.
     * A start that cannot read the state file deletes and cancels nothing.
     *
     * Returns the job of the checks. It ends only once every waiter of
     * [awaitStart] was told, so a test that waits for it can then run what
     * a screen was told to do on the main thread.
     */
    fun start(): Job =
        scope.launch {
            try {
                startChecks()
            } catch (_: BlobException) {
                // The Keystore cannot be used now: the next start checks again.
            } catch (_: CouldNotSaveException) {
                // The next start checks again.
            } finally {
                started.complete(Unit)
            }
        }

    private val started = CompletableDeferred<Unit>()

    /** What the start's check of a sent `enrol` gave, until the join steps take it. */
    private val enrolAtStart = AtomicReference<EnrolAtStart?>(null)

    /**
     * What the check at start of a join whose `enrol` was sent gave, once:
     * the join steps show it instead of asking the server again, also when
     * the check ended before they were made. Null when the start made no
     * such check, or its answer was taken.
     */
    fun takeEnrolAtStart(): EnrolAtStart? = enrolAtStart.getAndSet(null)

    /**
     * Waits until the checks of [start] ended. The join steps open after
     * them, from what they left: a join they cancelled, or whose `enrol`
     * they asked about, is not shown as it was before.
     */
    suspend fun awaitStart() = started.await()

    internal fun startChecks() {
        join.cleanUpKeys()
        // Only a joined phone keeps its jobs: a cancel that Android refused, after a Leave or a stop, is tried again. A
        // phone whose state file could not be read may be a joined one.
        store.update {
            if (it.stage != Stage.JOINED && store.wasRead) scheduler.cancel()
            it
        }
        val state = store.now()
        val now = clock.nowMillis()
        when (state.stage) {
            Stage.NOT_JOINED -> Unit
            Stage.JOINING -> {
                val since = state.joinedAt
                if (since == null || since > now || now - since >= SyncJoin.JOIN_LIFE_MILLIS) join.cancelStale(state)
            }
            Stage.ENROL_SENT -> enrolAtStart.set(EnrolAtStart(state, join.checkSentEnrol()))
            Stage.JOINED -> when {
                // Only the state that was read: a Leave or a new join meanwhile, which deletes the keys, is kept.
                keysLost(state) -> problems.stop(Stop.KEYS_GONE, onlyIf = { it.isSameDeviceAs(state) })
                // A close that got no answer goes again. Until one comes, sync goes on as before.
                state.closing -> {
                    devices.closeAgain(state)
                    schedulePeriodicWhileJoinedAs(state)
                }
                else -> schedulePeriodicWhileJoinedAs(state)
            }
            Stage.STOPPED -> if (state.stop == Stop.UPDATE_SYNC || state.stop == Stop.UPDATE_SERVER) checkVersion(state)
        }
    }

    /**
     * Asks for the periodic work while the phone is still joined as [state],
     * under the store's lock: a Leave or a stop, which cancel the work after
     * their write, come before this or after it, never in between.
     */
    internal fun schedulePeriodicWhileJoinedAs(state: SyncState) {
        schedulePeriodicWhile(store, scheduler) { it.isSameDeviceAs(state) }
    }

    /**
     * **Try again** of a problem: a phone stopped for a version reads
     * `info` again; a joined phone asks for a run that skips the 4-hour
     * wait. A phone stopped otherwise, also since the press, asks for
     * nothing: the stop cancelled the jobs, and its problem offers **Join
     * again**. False if Android refused the run: "Could not start a run.
     * Try again."
     */
    fun tryAgain(): Boolean {
        val state = store.now()
        if (state.stage == Stage.STOPPED && (state.stop == Stop.UPDATE_SYNC || state.stop == Stop.UPDATE_SERVER)) {
            scope.launch {
                try {
                    checkVersion(state)
                } catch (_: BlobException) {
                    // The Keystore cannot be used now. The problem stays, and with it Try again.
                } catch (_: CouldNotSaveException) {
                    // Try again once more.
                }
            }
            return true
        }
        return runSoonWhileJoined() != false
    }

    /**
     * **Sync now**. A phone that stopped since the press asks for nothing:
     * the stop cancelled the jobs. False if Android refused: "Could not
     * start a run. Try again."
     */
    fun syncNow(): Boolean = runSoonWhileJoined() != false

    /**
     * Asks for a run soon while this phone is joined, and with [madeIn],
     * in the join of [madeIn], under the store's lock: a stop or a Leave,
     * which cancel the jobs after their write, come before this or after
     * it, never in between. [asked] as [Scheduler.runSoon] takes it: false
     * for a poke. False if Android refused the run; null when nothing was
     * asked for.
     */
    private fun runSoonWhileJoined(madeIn: SyncState? = null, asked: Boolean = true, workFor: String? = null): Boolean? {
        var taken: Boolean? = null
        try {
            store.update {
                if (it.stage == Stage.JOINED && (madeIn == null || it.isSameDeviceAs(madeIn))) {
                    taken = scheduler.runSoon(asked)
                    // The app [workFor] is marked with work in the same write: the run then serves it, also when nothing
                    // else changed since the last one.
                    if (workFor != null) return@update it.withApp(workFor) { app -> app.copy(work = true) }
                }
                it
            }
        } catch (_: CouldNotSaveException) {
            // Only the mark could not be written, as on a full disk: the run is asked for all the same. The app's own
            // status names its work at the day's first run at the latest.
        }
        return taken
    }

    /**
     * [app] still passes the check of `core/security`: it may have been
     * replaced since Apps listed it, by an app of the same name signed
     * otherwise, which is never called (docs/apps/sync/spec.md, "Apps").
     */
    private fun stillPasses(app: CourierApp): Boolean = couriers.find().passed.any { it.packageName == app.packageName }

    /**
     * The `status` of [app] for its row on Apps, a call on the phone with
     * no network. Null while this phone holds no join, so the app has no
     * context to answer for.
     */
    fun statusOf(app: CourierApp): CourierAnswer<SyncStatus>? {
        val context = contextOf(store.now()) ?: return null
        if (!stillPasses(app)) return null
        return couriers.status(app, context)
    }

    /**
     * **Compare** in the dialog of [app] on Apps: `compare`, then a run
     * soon that serves [app], whatever else it finds.
     */
    fun compare(app: CourierApp): CompareResult {
        val askedIn = store.now()
        val context = contextOf(askedIn) ?: return CompareResult.NOT_TAKEN
        if (!stillPasses(app)) return CompareResult.NOT_TAKEN
        if (couriers.compare(app, context) !is CourierAnswer.Done) return CompareResult.NOT_TAKEN
        // The run is for the join the app compares in: after a Leave and a new join meanwhile, nothing is asked for.
        return when (runSoonWhileJoined(askedIn, workFor = app.name.value)) {
            true -> CompareResult.STARTED
            false -> CompareResult.RUN_REFUSED
            null -> CompareResult.NOT_TAKEN
        }
    }

    /** **Files on mobile data**. */
    fun setFilesOnMobile(on: Boolean): Boolean = try {
        store.update { it.copy(filesOnMobile = on) }
        true
    } catch (_: CouldNotSaveException) {
        false
    }

    /** One write of **Files on mobile data** at a time, in the order of the taps, also of a screen made since. */
    private val settingWrites = Mutex()

    /**
     * A tap of **Files on mobile data**, on this scope, so that the tap's
     * value is stored also when its screen goes at once. The writes go one at
     * a time on [work], in the order of the calls: the lock is asked for in
     * the caller's thread. True if the value was stored.
     */
    fun saveFilesOnMobile(on: Boolean, work: CoroutineContext): Deferred<Boolean> =
        scope.async(work, start = CoroutineStart.UNDISPATCHED) {
            settingWrites.withLock { withContext(work) { setFilesOnMobile(on) } }
        }

    /** The removals of Devices that the user confirmed and that have not ended. */
    private val removals = mutableSetOf<Deferred<DeviceAnswer<Unit>>>()

    /**
     * **Remove** of the device [id], confirmed in [madeIn], on this scope:
     * it goes also when Devices is left at once. Until it ends, a Leave
     * waits for it, also one from a screen made since.
     */
    fun removeDevice(id: SyncId, madeIn: SyncState, work: CoroutineContext): Deferred<DeviceAnswer<Unit>> {
        val removal = scope.async(work) { devices.remove(id, madeIn) }
        synchronized(removals) { removals += removal }
        removal.invokeOnCompletion { synchronized(removals) { removals -= removal } }
        return removal
    }

    /**
     * **Leave**, or **Leave anyway** with [anyway], confirmed in [madeIn], on
     * this scope. It waits for each removal confirmed before it: a Leave
     * forgets the server, and with it what a removal still has to send.
     */
    fun leave(anyway: Boolean, madeIn: SyncState, work: CoroutineContext): Deferred<DeviceAnswer<Unit>> {
        val before = synchronized(removals) { removals.toList() }
        return scope.async(work) {
            before.forEach { it.join() }
            devices.leave(anyway, madeIn)
        }
    }

    private val cancelLock = Any()

    /** The cancel of the join that goes, until it has ended. */
    private var going: JoinCancel? = null

    /**
     * Cancels the join, on this scope: it goes also when the screen that
     * asked is left at once, and a screen made since finds it with
     * [joinCancel]. Step 2 then shows [address]. One at a time: while one
     * goes, this gives that one. It is forgotten before its answer comes.
     */
    fun cancelJoin(address: String, work: CoroutineContext): JoinCancel {
        val cancel = synchronized(cancelLock) {
            going?.let { return it }
            val done = scope.async(work, start = CoroutineStart.LAZY) {
                try {
                    join.cancel()
                } finally {
                    synchronized(cancelLock) { going = null }
                }
            }
            JoinCancel(address, done).also { going = it }
        }
        cancel.done.start()
        return cancel
    }

    /** The cancel of the join that goes, also one that a screen left since asked for. Null when none goes. */
    fun joinCancel(): JoinCancel? = synchronized(cancelLock) { going }

    /**
     * At `stop` 4 or 6 of [madeIn], while the phone is still in it: `info`
     * again. When it names version 1, the stop ends and the periodic work
     * is asked for again.
     */
    private fun checkVersion(madeIn: SyncState) {
        val state = store.now()
        // Only the stop it was asked for: after a Join again and a new join since, nothing is checked or written.
        if (!state.isSameDeviceAs(madeIn) || state.stop != madeIn.stop) return
        if (keysLost(state)) {
            problems.stop(Stop.KEYS_GONE, onlyIf = { it.isSameDeviceAs(state) })
            return
        }
        val address = state.address ?: return
        val info = (server.info(address) as? ServerAnswer.Done)?.value ?: return
        val stop = when {
            info.lowest > ServerInfo.VERSION -> Stop.UPDATE_SYNC
            info.highest < ServerInfo.VERSION -> Stop.UPDATE_SERVER
            info.state == ServerState.CLOSED -> Stop.CLOSED
            else -> null
        }
        // Only the state this answer is for: a Leave or a new join while `info` was on its way is kept.
        fun same(now: SyncState) = now.stage == Stage.STOPPED && now.stop == state.stop && now.address == address && now.deviceId == state.deviceId
        // `info` is not signed: only a clock of its own within 5 minutes of the phone's ends the clock line.
        val clockRight = abs(info.clock - clock.nowMillis()) <= SyncJoin.CLOCK_MARGIN_MILLIS
        var joined: SyncState? = null
        var stopped = false
        store.update {
            when {
                !same(it) -> it
                // `info` passed: the fault and the failed runs no longer hold (spec, Problems).
                stop != null -> it.copy(stop = stop).afterPassedRequest(clockRight).also { stopped = true }
                else -> it.copy(stage = Stage.JOINED, stop = null, limits = info.limits, infoAt = clock.nowMillis()).afterPassedRequest(clockRight)
                    .also { now -> joined = now }
            }
        }
        // A closed server ends the join: the name key goes, as at any such stop.
        if (stopped) problems.deleteNameKeyWhileStopped()
        val rejoined = joined ?: return
        // A close that this stop cut off goes again now, as at a start that finds the phone joined.
        if (rejoined.closing) devices.closeAgain(rejoined)
        // Only while the phone is still the join this check read: a Leave just then gets no periodic job after it.
        schedulePeriodicWhile(store, scheduler) { it.address == address && it.deviceId == state.deviceId }
    }

    /** What every courier call of the screens passes: the join's server ID, epoch, device ID and key ID. */
    private fun contextOf(state: SyncState): CourierContext? {
        val serverId = state.serverId ?: return null
        val epoch = state.epoch ?: return null
        val deviceId = state.deviceId ?: return null
        val keyId = state.keyId ?: return null
        if (state.stage != Stage.JOINED && state.stage != Stage.STOPPED) return null
        return CourierContext(serverId, epoch, deviceId, keyId)
    }

    /**
     * True when a joined phone lost what it needs (docs/apps/sync/spec.md,
     * "Data", point 2): a value of the server or of the device key, the
     * device key, a device key that does not give `deviceId`, or the name
     * key.
     */
    private fun keysLost(state: SyncState): Boolean {
        if (SyncRun.sessionOf(state, keys) == null) return true
        val name = keys.nameKeyState()
        return name == NameKeyState.MISSING || name == NameKeyState.LOST
    }

    /**
     * The answer of Sync's own courier provider to the data app [app],
     * which passed the check: `poke` marks it and asks for a run soon;
     * `state` says where this phone stands for it. A call of another
     * version is refused with `UPDATE`; any other call gets nothing, as
     * does an app whose name is longer than an app name, which is no data
     * app.
     */
    fun answer(app: AppName, method: String, extras: Bundle?): Bundle? {
        if (!SyncState.APP_NAME.matches(app.value)) return null
        val version = try {
            extras?.getInt(Courier.VERSION_KEY, 0) ?: 0
        } catch (_: RuntimeException) {
            0
        }
        if (method != Courier.POKE && method != Courier.STATE) return null
        if (version != Courier.VERSION) return Bundle().apply { putString(Courier.REFUSAL, Refusal.UPDATE.name) }
        return when (method) {
            Courier.POKE -> {
                poke(app)
                Bundle()
            }
            else -> Bundle().apply {
                putByteArray(Courier.BYTES, appStateOf(store.now(), app.value, clock.nowMillis(), network.isMetered()).toBytes())
            }
        }
    }

    /**
     * A poke starts no network call by itself: it marks the app and asks
     * Android for a run soon, both only while the phone is joined, under the
     * store's lock, as **Sync now** does. A lost poke loses nothing.
     */
    private fun poke(app: AppName) {
        try {
            store.update { state -> if (state.stage != Stage.JOINED) state else state.withApp(app.value) { it.copy(poked = true) } }
        } catch (_: CouldNotSaveException) {
            // The daily status of every app finds what the poke was for.
        }
        runSoonWhileJoined(asked = false)
    }

    companion object {
        /** The services of the app [context], with the cryptography [crypto] of the app name `sync`. */
        fun create(context: Context, crypto: ShkCrypto): SyncServices {
            val application = context.applicationContext
            val connectivity = application.getSystemService(ConnectivityManager::class.java)
            return SyncServices(
                store = SyncStateStore.open(application),
                keys = crypto.sync,
                server = SyncServer(HttpsTransport(), crypto.sync, Clock.System),
                couriers = AndroidCouriers(application),
                scheduler = JobSchedulerScheduler(application),
                network = NetworkState { connectivity?.isActiveNetworkMetered ?: true },
                phoneClock = Clock.System,
                model = Build.MODEL.orEmpty(),
            )
        }
    }
}

/**
 * Sync's own courier provider, `app.shkriuss.sync.courier` (docs/
 * architecture/sync-protocol.md, "What the Sync app answers"). It is
 * exported with no permission, so any app may call it. It checks the
 * caller first, before it reads anything of the call: a data app of the
 * suite, of the same build kind, signed now with exactly Sync's
 * certificate. A refused caller gets nothing. It holds no data and
 * answers nothing else: no query, no file, no change.
 */
class SyncCourierProvider : ContentProvider() {
    /** Nothing to set up: the app class holds the services. */
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        val caller = try {
            callingPackage
        } catch (_: SecurityException) {
            null
        }
        val app = courierPeer(context, caller) ?: return null
        // The app class, not onCreate: a provider is made before the app class has started.
        val sync = (context.applicationContext as? SyncHost)?.sync ?: return null
        return sync.answer(app, method, extras)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

/** What **Compare** in an app's dialog on Apps did. */
enum class CompareResult {
    /** The app took `compare`, and a run was asked for. */
    STARTED,

    /**
     * The app gave no answer or refused: its row says why after the next
     * `status`. Or this phone no longer holds the join it was asked in.
     */
    NOT_TAKEN,

    /** The app took it, and Android refused the run: "Could not start a run. Try again." */
    RUN_REFUSED,
}

/**
 * A cancel of the join, **Join again** or Back to step 1, that goes on
 * Sync's services: [address] is what step 2 shows after it, and [done]
 * is false if Sync could not save.
 */
class JoinCancel(val address: String, val done: Deferred<Boolean>)

/**
 * The check at start of a join whose `enrol` was sent: the join as it was
 * then, [sent], and the [answer]. The join steps open from [sent] when the
 * check had already moved the join on before they were made.
 */
class EnrolAtStart(val sent: SyncState, val answer: EnrolStep)
