package app.shkriuss.sync

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.SignedJoin
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.CourierApps
import app.shkriuss.core.security.KeyApp
import app.shkriuss.core.security.SignDeviceAnswer
import app.shkriuss.core.security.SigningApps
import app.shkriuss.core.sync.ExportedBatch
import app.shkriuss.core.sync.ExportedResult
import app.shkriuss.core.sync.ListedStream
import app.shkriuss.core.sync.StreamFinish
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import app.shkriuss.core.testing.TestClock
import app.shkriuss.feature.sync.CourierAnswer
import app.shkriuss.feature.sync.CourierContext
import app.shkriuss.feature.sync.Couriers
import app.shkriuss.feature.sync.DeviceSigner
import app.shkriuss.feature.sync.HttpRequest
import app.shkriuss.feature.sync.HttpResult
import app.shkriuss.feature.sync.Imported
import app.shkriuss.feature.sync.Limits
import app.shkriuss.feature.sync.Scheduler
import app.shkriuss.feature.sync.Stage
import app.shkriuss.feature.sync.SyncScreenParts
import app.shkriuss.feature.sync.SyncServer
import app.shkriuss.feature.sync.SyncServices
import app.shkriuss.feature.sync.SyncState
import app.shkriuss.feature.sync.SyncStateStore
import app.shkriuss.feature.sync.Transport
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking

/** The phone's time zone in the screenshots: Tbilisi, where 00:00 UTC is 04:00, as in the spec's examples. */
val TBILISI: ZoneId = ZoneId.of("Asia/Tbilisi")

/** A time in Tbilisi, as milliseconds since 1970. */
fun tbilisi(text: String): Long = LocalDateTime.parse(text).atZone(TBILISI).toInstant().toEpochMilli()

/** The time the tests start at: Monday 16 November 2026, 15:00 in Tbilisi. */
val THE_TIME: Long = tbilisi("2026-11-16T15:00")

/** The app class of the test. */
val testApp: TestSyncApp
    get() = ApplicationProvider.getApplicationContext<Application>() as TestSyncApp

/** The words of string [id] of Sync's screens, with [args]. */
fun words(@StringRes id: Int, vararg args: Any): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/** The phone's "Use 24-hour format", as in the spec's examples: "14:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** Big-endian bytes for the answers of [ScreenServer]. */
private class Bytes {
    private val buffer = ByteArrayOutputStream()
    private val out = DataOutputStream(buffer)

    fun u8(value: Int) = apply { out.writeByte(value) }

    fun u16(value: Int) = apply { out.writeShort(value) }

    fun i32(value: Int) = apply { out.writeInt(value) }

    fun i64(value: Long) = apply { out.writeLong(value) }

    fun bytes(value: ByteArray) = apply { out.write(value) }

    fun done(): ByteArray {
        out.flush()
        return buffer.toByteArray()
    }
}

/** One device the server lists. */
class ListedOnServer(val id: SyncId, val publicKey: ByteArray, val addedAt: Long, val seenDay: Long, val sealedName: ByteArray)

/**
 * A sync server in memory, behind [Transport], with the calls the screens
 * make: `info`, `heads`, `enrol`, the list of devices and its actions, a
 * device code and the close. It does not check signatures: the tests of
 * feature/sync and of the server do.
 */
class ScreenServer(private val clock: TestClock) : Transport {
    val address = "https://sync.example.workers.dev"
    val serverId = SyncId(ByteArray(16) { 1 })
    val epoch = SyncId(ByteArray(16) { 2 })
    var keyId = KeyId(0x0a0b0c0d)

    /** Byte 27 of `info`: 0 no account, 1 in use, 2 closed. */
    var serverState = 1
    var clockOffset = 0L
    var unreachable = false
    val devices = mutableListOf<ListedOnServer>()
    val paths = mutableListOf<String>()

    /** A refusal the server gives to each request for a path, by its code alone, such as 9 to `enrol`. */
    val refusals = mutableMapOf<String, Int>()

    /** The path whose next answer waits until [release]: a screen shows what it does while an answer is on its way. */
    @Volatile
    private var holding: String? = null
    private var gate = java.util.concurrent.CountDownLatch(0)

    /** The next request for [path] waits until [release], or 10 seconds. */
    fun holdNext(path: String) {
        gate = java.util.concurrent.CountDownLatch(1)
        holding = path
    }

    /** The answer that waits goes on. */
    fun release() {
        holding = null
        gate.countDown()
    }

    override fun send(request: HttpRequest): HttpResult {
        val path = request.url.removePrefix(address).substringBefore('?')
        paths += path
        if (path == holding) {
            holding = null
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        if (unreachable) return HttpResult.NoAnswer
        refusals[path]?.let { code -> return HttpResult.Answer(200, Bytes().u8(code).done()) }
        val now = clock.nowMillis
        val answer = when (path) {
            "/v1/info" -> Bytes().u8(0).u8(1).u8(1).bytes(serverId.toBytes()).i64(now + clockOffset).u8(serverState).i32(100).i32(524_288).i32(256).done()
            "/v1/heads" -> Bytes().u8(0).bytes(epoch.toBytes()).bytes(keyId.toBytes()).i64(0).u8(0).done()
            "/v1/enrol" -> Bytes().u8(0).bytes(epoch.toBytes()).done()
            "/v1/devices" -> Bytes().u8(0).u16(devices.size).also { out ->
                devices.forEach { out.bytes(it.id.toBytes()).bytes(it.publicKey).u8(1).i64(it.addedAt).i64(it.seenDay).u16(it.sealedName.size).bytes(it.sealedName) }
            }.done()
            "/v1/devices/name", "/v1/devices/remove" -> Bytes().u8(0).i64(1).done()
            "/v1/enrol-code" -> Bytes().u8(0).bytes("ABCD2345".toByteArray()).i64(now + 10 * 60_000).done()
            "/v1/account/delete" -> Bytes().u8(0).done()
            else -> Bytes().u8(4).done()
        }
        return HttpResult.Answer(200, answer)
    }
}

/**
 * The data apps the screens list, each with what it answers to `status`.
 * Only `status` and `compare` answer, and for an app in [streams] also
 * `export` (no batch), `streams` and `writeStream`, so that a run a test
 * starts fetches its files.
 */
class ScreenCouriers : Couriers {
    val answers = linkedMapOf<CourierApp, CourierAnswer<SyncStatus>>()
    var signedOtherwise = listOf<CourierApp>()

    /** The files that an app lists to fetch. */
    val streams = mutableMapOf<CourierApp, List<ListedStream>>()

    override fun find() = CourierApps(answers.keys.toList(), signedOtherwise)

    /** How many times a data app was asked for its `status`. */
    val statusCalls = java.util.concurrent.atomic.AtomicInteger()

    override fun status(app: CourierApp, context: CourierContext) = answers[app].also { statusCalls.incrementAndGet() } ?: CourierAnswer.NoAnswer

    override fun compare(app: CourierApp, context: CourierContext): CourierAnswer<Unit> = CourierAnswer.Done(Unit)

    override fun export(app: CourierApp, context: CourierContext, comparison: Boolean, mostRecords: Int, mostBytes: Int): CourierAnswer<ExportedBatch?> =
        if (app in streams) CourierAnswer.Done(null) else CourierAnswer.NoAnswer

    override fun exported(app: CourierApp, context: CourierContext, token: Long, answer: ByteArray): CourierAnswer<ExportedResult> = CourierAnswer.NoAnswer

    override fun import(app: CourierApp, context: CourierContext, page: ByteArray): CourierAnswer<Imported> = CourierAnswer.NoAnswer

    override fun streams(app: CourierApp, context: CourierContext): CourierAnswer<List<ListedStream>> =
        streams[app]?.let { CourierAnswer.Done(it) } ?: CourierAnswer.NoAnswer

    override fun readStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<InputStream?> = CourierAnswer.NoAnswer

    override fun streamSent(app: CourierApp, context: CourierContext, fileId: ByteArray, hash: ByteArray, fits: Boolean): CourierAnswer<Unit> = CourierAnswer.NoAnswer

    override fun writeStream(app: CourierApp, context: CourierContext, fileId: ByteArray, bytesHere: Long): CourierAnswer<OutputStream?> =
        if (app in streams) CourierAnswer.Done(OutputStream.nullOutputStream()) else CourierAnswer.NoAnswer

    override fun finishStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<StreamFinish> = CourierAnswer.NoAnswer

    override fun streamDeleted(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<Unit> = CourierAnswer.NoAnswer
}

/** Asks Android for nothing: it counts. */
class CountingScheduler : Scheduler {
    var soon = 0

    /** While set, [cancel] waits for it, at most 10 seconds: a test holds a forget between its state write and the deletion of the keys. */
    @Volatile
    var holdCancel: CountDownLatch? = null

    override fun schedulePeriodic() = Unit

    override fun runSoon(asked: Boolean): Boolean {
        soon++
        return true
    }

    override fun cancel() {
        holdCancel?.await(10, TimeUnit.SECONDS)
    }
}

/**
 * What the screens get beside the services: the data apps of join step 6,
 * a call to sign that answers at once with [answer], and the apps opened.
 */
class ScreenParts : SyncScreenParts {
    var apps = SigningApps(listOf(KeyApp("app.shkriuss.water", "Water", "b19d376f", keeps = true)), emptyList())

    /** What the data app answers to a request, or null for no answer yet. */
    var answer: ((DeviceJoinRequest) -> SignDeviceAnswer)? = null
    val asked = mutableListOf<DeviceJoinRequest>()
    val opened = mutableListOf<String>()

    override fun signingApps(): SigningApps = apps

    override fun signer(activity: ComponentActivity, asked: () -> String?, onAnswer: (app: String, answer: SignDeviceAnswer) -> Unit): DeviceSigner =
        DeviceSigner { request ->
            this.asked += request
            val app = asked() ?: return@DeviceSigner
            answer?.let { onAnswer(app, it(request)) }
        }

    override suspend fun open(context: Context, packageName: String): Boolean {
        // As the real check of the certificates, off the main thread.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Thread.sleep(50) }
        opened += packageName
        return true
    }

    /** The phone's time zone: a test changes it as a trip does. */
    var zone: ZoneId = TBILISI

    override fun zone(): ZoneId = zone
}

/**
 * Sync's services for the screens of the tests: its keys on the stand-in
 * for the Keystore, its real preferences file, and a server, data apps and
 * a scheduler in memory, at [THE_TIME]. Water signs joins with the words of
 * its own recovery key.
 */
class TestSync(app: TestSyncApp) {
    val clock = TestClock(THE_TIME)
    val server = ScreenServer(clock)
    val couriers = ScreenCouriers()
    val scheduler = CountingScheduler()
    val parts = ScreenParts()
    val preferences = RefusablePreferences(app.getSharedPreferences(SyncStateStore.FILE, Context.MODE_PRIVATE))
    val store: SyncStateStore = SyncStateStore(preferences)
    private val keys = app.crypto.sync
    val services = SyncServices(store, keys, SyncServer(server, keys, clock), couriers, scheduler, { false }, clock, "Pixel 9 Pro")

    private val water = SoftwareKeysApp(File(app.noBackupFilesDir, "water-keys"), AppName.of("water"))
    private val recoveryKey: RecoveryKey by lazy { water.crypto.setup.createRecoveryKey().also { water.crypto.setup.storeDerivedKeys(it) } }

    /** The join that Water signs for [request], with the words of its own key. */
    fun sign(request: DeviceJoinRequest): SignedJoin = water.crypto.setup.signDeviceWithWords(recoveryKey, request) { clock.nowMillis }!!

    /** Waits for the checks that the app class starts, so that they do not take keys that a test makes. */
    fun startChecksDone() {
        runBlocking { services.scope.coroutineContext[Job]!!.children.forEach { it.join() } }
    }

    /** A joined phone, with its device key and name key, that synced at [syncedAt]. */
    fun joined(syncedAt: Long? = tbilisi("2026-11-16T14:05")): SyncState {
        startChecksDone()
        val alias = keys.newDeviceKeyNumber()
        val key = keys.makeDeviceKey(alias)
        val request = DeviceJoinRequest.of(server.serverId.toBytes(), server.address, key.publicKey)!!
        keys.storeNameKey(sign(request))
        val state = SyncState(
            stage = Stage.JOINED,
            address = server.address,
            serverId = server.serverId,
            epoch = server.epoch,
            keyId = server.keyId,
            deviceAlias = alias,
            deviceId = SyncId(key.deviceId.toBytes()),
            name = "Pixel 9 Pro",
            limits = Limits(100, 524_288, 256),
            infoAt = clock.nowMillis,
            syncedAt = syncedAt,
        )
        server.devices += ListedOnServer(state.deviceId!!, key.publicKey, tbilisi("2026-11-16T10:00"), dayOf("2026-11-16"), keys.sealName(key.deviceId, "Pixel 9 Pro"))
        return store.update { state }
    }

    /** The first millisecond of the UTC day [date]. */
    fun dayOf(date: String): Long = java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
}

/** Sync's real preferences file, whose writes a test can make fail, as a full storage does. */
class RefusablePreferences(private val file: SharedPreferences) : SharedPreferences by file {
    /** True: each commit fails and leaves the file as it was. */
    @Volatile
    var refuseWrites = false

    override fun edit(): SharedPreferences.Editor = Edit(file.edit())

    private inner class Edit(private val edit: SharedPreferences.Editor) : SharedPreferences.Editor by edit {
        override fun commit(): Boolean = !refuseWrites && edit.commit()
    }
}
