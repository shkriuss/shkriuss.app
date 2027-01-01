package app.shkriuss.feature.repairs

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteDriver
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.money.Money
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.RepairsDatabase
import app.shkriuss.feature.repairs.data.ThingEntity
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.robolectric.Shadows.shadowOf

internal val context: Context get() = ApplicationProvider.getApplicationContext()

/** The day of the examples in the specification: Thursday. */
internal val TODAY: LocalDate = LocalDate.of(2026, 12, 24)

/** 12:00 UTC on [TODAY]. */
internal val NOON: Long = TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

/** One year after [TODAY] at 09:00: "Fri, 24 Dec 2027". */
internal val NEXT_YEAR = NextOne(TODAY.plusYears(1), 9 * 60)

/** A wrapped key with the right start and a length that a record may hold. Nothing opens it. */
internal val SOME_KEY: ByteArray = ByteArray(173) { it.toByte() }.also { byteArrayOf(0x53, 0x48, 0x4B, 1, 4).copyInto(it) }

/** What an entry holds. A test names only what it is about. */
internal fun content(
    thing: String = OTHER,
    title: String = "Oil change",
    kind: EntryKind = EntryKind.REPAIR,
    day: LocalDate = TODAY,
    cost: Money? = null,
    note: String = "",
    next: NextOne? = null,
) = EntryContent(thing, kind, title, day, cost, note, next)

internal fun gel(minor: Long) = Money(minor, "GEL")

/**
 * The records of Repairs on a database in memory, with the streams in a
 * folder of the test. Its clock stands still at [NOON] until a test moves
 * it, and its `id`s are counted. [close] ends it.
 */
internal class TestRepairs(
    val database: RepairsDatabase = memoryDatabase(),
    private val ids: IdSource = TestIdSource(),
    val clock: TestClock = TestClock(NOON),
    reminders: NextOneWrites? = null,
    /** The phone on which the streams are: each [PhoneContext] has its own. */
    phone: Context = context,
) {
    /** The next ones that each write moved, unless real reminders follow the writes. */
    val moves = LinkedBlockingQueue<Map<String, NextOne?>>()

    /** From when the reminders of each of [moves] count. */
    val movesBegan = LinkedBlockingQueue<Long>()
    val store = StreamStore(RepairsDatabase.file(phone))

    /** What was done around the records, in order: `changed` and `cut`. */
    val done = LinkedBlockingQueue<String>()

    /** What the next cuts of the write-ahead file answer. */
    @Volatile
    var canCut = true

    val repository = RepairsRepository(
        database,
        clock,
        ids,
        store,
        reminders ?: NotedMoves { began, moved ->
            movesBegan += began
            moves += moved
        },
        checkpoint = {
            done += "cut"
            canCut
        },
        changed = { done += "changed" },
    )

    /** What was done since the last look. */
    fun doneSince(): List<String> = buildList { done.drainTo(this) }

    fun addThing(name: String): String = runBlocking { checkNotNull(repository.addThing(name)) }

    fun add(content: EntryContent = content(), photos: List<NewFile> = emptyList(), logged: LoggedEntry? = null): String = runBlocking {
        repository.newEntryId().also { check(repository.addEntry(it, content, photos, logged)) { "Repairs is full" } }
    }

    fun change(id: String, changes: EntryChanges): Written = runBlocking { repository.changeEntry(id, changes, FreeTurns) }

    fun entry(id: String): Entry? = runBlocking { repository.findEntry(id) }

    fun thingRow(id: String): ThingEntity = runBlocking { checkNotNull(database.things().find(id)) }

    fun entryRow(id: String): EntryEntity = runBlocking { checkNotNull(database.entries().find(id)) }

    fun photoRow(id: String): PhotoEntity = runBlocking { checkNotNull(database.photos().find(id)) }

    /** A new photo as the form holds one, with a stream of the right length. */
    fun newPhoto(size: Long = 3_000): NewFile {
        val file = NewFile(repository.files.reserveFileId(), size, SOME_KEY)
        writeStream(file.id, size)
        repository.files.keepNewFile(file)
        return file
    }

    fun writeStream(id: String, size: Long = 3_000) {
        store.folder.mkdirs()
        store.stream(id).writeBytes(ByteArray(Math.toIntExact(StreamLength.of(size))))
    }

    /** The names of the files among the streams. */
    fun streams(): Set<String> = store.folder.list().orEmpty().toSet()

    /** A record comes from another phone and wins. */
    fun <T : Record<T>> take(dao: RecordDao<T>, row: T) = runBlocking {
        val writer = RecordWriter(database, dao, clock, TestIdSource())
        check(writer.takeFromSync(row) { _, _ -> error("Both have one time") }.answer == SyncTake.TAKEN) { "The stored one is newer" }
    }

    /** Until [acceptWrites], no row of [table] can be written, as on a full phone. */
    fun refuseWrites(table: String) = WRITES.forEach { sql("CREATE TRIGGER full_${table}_$it BEFORE $it ON $table BEGIN SELECT RAISE(ABORT, 'full'); END") }

    fun acceptWrites(table: String) = WRITES.forEach { sql("DROP TRIGGER full_${table}_$it") }

    /** Until [bringBack], no row of [table] can be read, as while the storage fails. */
    fun hide(table: String) = sql("ALTER TABLE $table RENAME TO ${table}_away")

    /** Ends [hide]. What failed is read again once something is written. */
    fun bringBack(table: String) {
        sql("ALTER TABLE ${table}_away RENAME TO $table")
        database.writeTo(table)
    }

    fun sql(statement: String) = runBlocking { database.useWriterConnection { it.executeSQL(statement) } }

    /** Repairs after Android stopped it and started it again: what is stored, and nothing that was in memory. */
    fun startedAgain() = TestRepairs(database, ids)

    fun close() {
        database.close()
        store.folder.deleteRecursively()
    }

    companion object {
        private val WRITES = listOf("INSERT", "UPDATE")

        /** It is open before anything uses it: a first user that is cancelled would leave the next one without tables. */
        fun memoryDatabase(driver: SQLiteDriver = SystemSqliteDriver()): RepairsDatabase =
            inMemoryTestDatabaseBuilder<RepairsDatabase>(context).setDriver(driver).addCallback(SecureDelete).build()
                .also { runBlocking { it.entries().tryTables() } }
    }
}

/** No reminders. [note] gets what each write moved, and from when that counts. */
internal class NotedMoves(private val note: (began: Long, moved: Map<String, NextOne?>) -> Unit = { _, _ -> }) : NextOneWrites {
    override suspend fun <T> following(began: Long, comingBack: suspend () -> Map<String, NextOne>, write: suspend (MovedNextOnes) -> T): T {
        val moved = comingBack().toMutableMap<String, NextOne?>()
        return write(moved).also { if (moved.isNotEmpty()) note(began, moved) }
    }
}

/** The thing [id], or Other, as its screen reads it now. */
internal suspend fun RepairsRepository.currentThing(id: String): StoredThing = checkNotNull(thing(id).first().getOrThrow())

/** The fields of a record that changed [later] milliseconds after this one, on another phone, which also deleted it if [deleted]. */
internal fun RecordFields.after(later: Long, deleted: Boolean = false) =
    copy(updatedAt = updatedAt + later, deletedAt = (updatedAt + later).takeIf { deleted })

/** Turns while no **Undo** is open. */
internal object FreeTurns : UndoTurns {
    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(emptySet())
}

/**
 * Where the work of a test runs: at once where it is, or on other threads
 * ([onThreads]), as in the app. After [stop], work waits for [go]: a test
 * can press something in between.
 */
internal class StoppableWork(val onThreads: Boolean = false) : CoroutineDispatcher() {
    /** What waits for [go]. Its lock also guards [isStopped]: nothing may come to the list as [go] empties it. */
    private val held = ArrayList<Pair<CoroutineContext, Runnable>>()

    @Volatile
    private var isStopped = false

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = isStopped || onThreads

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val waits = synchronized(held) { isStopped.also { if (it) held += context to block } }
        when {
            waits -> Unit
            onThreads -> Dispatchers.IO.dispatch(context, block)
            else -> block.run()
        }
    }

    /** True while something waits for [go]. */
    val isHolding: Boolean get() = synchronized(held) { held.isNotEmpty() }

    fun stop() = synchronized(held) { isStopped = true }

    fun go() {
        val waited = synchronized(held) {
            isStopped = false
            held.toList().also { held.clear() }
        }
        waited.forEach { (context, block) -> dispatch(context, block) }
    }
}

/**
 * All that the ViewModels need: the records of [TestRepairs], real keys,
 * one snackbar, and a maker of photos that needs no image. The work runs on
 * [work], and [close] ends it.
 */
internal class TestScreens(
    onThreads: Boolean = false,
    val repairs: TestRepairs = TestRepairs(),
    val keys: SoftwareKeysApp = SoftwareKeysApp(File(context.filesDir, "keys"), RepairsServices.APP_NAME),
) {
    val work = StoppableWork(onThreads)
    val repository: RepairsRepository = repairs.repository
    val scope = CoroutineScope(SupervisorJob() + work)

    private val ended = AtomicInteger()

    /** How often a form or an Undo ended, which lets the move of the file keys go on. */
    val ends: Int get() = ended.get()
    val snackbars = RepairsSnackbars(repository, scope, work) { ended.incrementAndGet() }

    /** What the phone says. [PhoneNow.check] reads it. */
    @Volatile
    var zone: ZoneId = ZoneOffset.UTC

    @Volatile
    var language: Locale = Locale.UK
    val now = PhoneNow(repairs.clock, scope, { zone }, { language }) { awaitCancellation() }

    /** True while Repairs is on the screen and unlocked. */
    val isUnlocked = MutableStateFlow(true)
    val camera = PhotoCamera(File(context.noBackupFilesDir, "camera"), "app.shkriuss.repairs.camera")

    /** What becomes of a photo from the camera or the picker. */
    @Volatile
    var maker: (PhotoSource) -> Made = { if (it.isEmpty()) Made.Nothing else Made.Photo(ByteArray(PHOTO_SIZE) { 1 }) }

    /** Runs each time a photo that is made asks whether Repairs is unlocked: at its start, and just before it is written. */
    @Volatile
    var whenPhotoLooks: () -> Unit = {}
    var mostBytes = RepairsLimits.MOST_PHOTO_BYTES
    val reader = StreamReader(repository.files, keys.crypto, isUnlocked, work)
    private val models = StartedModels()
    private val owner = ViewModelStore()

    private fun <T : ViewModel> started(model: T): T = models.started(model).also { owner.put("${owner.keys().size}", it) }

    fun things() = started(ThingsViewModel(repository, now, work))

    fun next() = started(NextViewModel(repository, now, work))

    fun settings() = started(SettingsViewModel(repository, work))

    fun thing(saved: SavedStateHandle = SavedStateHandle()) = started(ThingViewModel(repository, snackbars, now, saved, scope, work))

    fun thingDialog() = started(ThingDialogViewModel(repository, scope, work))

    private val asked = AtomicInteger()

    /** How often a Save left an entry with a next one, which asks for notifications. */
    val asks: Int get() = asked.get()

    fun form(saved: SavedStateHandle = SavedStateHandle()): EntryFormViewModel {
        val unlocked = isUnlocked.onStart { whenPhotoLooks() }
        val adds = PhotoAdds(repository.files, keys.crypto.files, unlocked, Mutex(), work, mostBytes) { maker(it) }
        return started(
            EntryFormViewModel(repository, adds, camera, reader, snackbars, now, saved, scope, work, isUnlocked, { asked.incrementAndGet() }) { ended.incrementAndGet() },
        )
    }

    /** The screens end for good, as after a swipe out of Recents. */
    fun leave() = owner.clear()

    /** Android stops Repairs. What it does next, it does from [repairs]' files with what Android kept. */
    fun stop() {
        work.go()
        models.end()
        scope.finish()
    }

    fun close() {
        stop()
        repairs.close()
    }

    companion object {
        /** The bytes of a photo that [maker] makes. */
        const val PHOTO_SIZE = 3_000
    }
}

/** The entry form that Android would find here if it stopped Repairs now. It follows each change a moment later. */
internal val SavedStateHandle.keptForm: KeptForm? get() = get<Bundle>("entryForm")?.let(KeptForm::of)

/** What a new run of Repairs finds of this after a stop: Android wrote it down and read it again. */
internal fun SavedStateHandle.afterAStop(): SavedStateHandle {
    val parcel = Parcel.obtain()
    try {
        val kept = Bundle()
        keys().forEach { key ->
            when (val value = get<Any>(key)) {
                is Bundle -> kept.putBundle(key, value)
                is String -> kept.putString(key, value)
                is Int -> kept.putInt(key, value)
                null -> Unit
                else -> error("Android is given $value")
            }
        }
        parcel.writeBundle(kept)
        parcel.setDataPosition(0)
        return SavedStateHandle.createHandle(checkNotNull(parcel.readBundle(context.classLoader)), null)
    } finally {
        parcel.recycle()
    }
}

/** Cancels what runs here and waits for its end: a wipe that began goes on, and must still find its database open. */
internal fun CoroutineScope.finish() {
    val job = coroutineContext.job
    runBlocking { withTimeout(WAIT) { job.cancelAndJoin() } }
}

/** Lets the main thread and the others work until [holds], for [WAIT] at most. */
internal fun waitUntil(what: () -> String = { "It did not come" }, holds: () -> Boolean) {
    val end = System.nanoTime() + WAIT * 1_000_000
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (holds()) return
        check(System.nanoTime() < end, what)
        Thread.sleep(1)
    }
}

/** The first value from now on that [fits]. */
internal fun <T> StateFlow<T>.waitFor(fits: (T) -> Boolean): T {
    var last = value
    waitUntil({ "It stayed at $last" }) { fits(value.also { last = it }) }
    return last
}

/** Fails if [holds] ends within a quarter of a second: what must not happen could still be on its way. */
internal fun staysSo(holds: () -> Boolean) {
    val end = System.nanoTime() + 250_000_000
    while (System.nanoTime() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        check(holds()) { "It did not stay so" }
        Thread.sleep(1)
    }
}

/** The value that shows. */
internal val <T> Loaded<T>.shown: T get() = (this as Loaded.Ready<T>).value

/** Only a fault takes this long. One flush of a file can take seconds while other programs write to the disk, and a photo takes several. */
internal const val WAIT = 30_000L
