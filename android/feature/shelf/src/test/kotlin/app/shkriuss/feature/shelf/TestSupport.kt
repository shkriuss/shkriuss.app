package app.shkriuss.feature.shelf

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.data.UndoTurns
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
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.robolectric.Shadows.shadowOf

internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** What an item holds. The tests say only what they are about. */
internal fun content(name: String = "Folding chair", placeId: String = NO_PLACE, spot: String = "", pieces: Int = 1, note: String = ""): ItemContent =
    ItemContent(name, placeId, spot, pieces, note)

/** A wrapped key of the right shape: its start, and a length within the limits. Nothing opens it. */
internal val WRAPPED_KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04) + ByteArray(60) { it.toByte() }

/**
 * A database of Shelf in memory, on the system SQLite driver or [driver].
 * It is open when this returns: if the first user of a new database is
 * cancelled while Room opens it, the next connection finds no tables.
 */
internal fun memoryDatabase(driver: SQLiteDriver = SystemSqliteDriver()): ShelfDatabase =
    inMemoryTestDatabaseBuilder<ShelfDatabase>(context).setDriver(driver).addCallback(SecureDelete).build()
        .also { runBlocking { it.places().tryTables() } }

/** Every record of the table, deleted ones too. */
internal fun <T : Record<T>> RecordDao<T>.all(): List<T> = runBlocking { changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE) }

internal fun ShelfDatabase.place(id: String): PlaceEntity = runBlocking { checkNotNull(places().find(id)) }

internal fun ShelfDatabase.item(id: String): ItemEntity = runBlocking { checkNotNull(items().find(id)) }

internal fun ShelfDatabase.photo(id: String): PhotoEntity = runBlocking { checkNotNull(photos().find(id)) }

/** Stores [row] with its own times, as a page of sync does with a record that wins. */
internal fun ShelfDatabase.take(row: PlaceEntity) = take(places(), row)

internal fun ShelfDatabase.take(row: ItemEntity) = take(items(), row)

internal fun ShelfDatabase.take(row: PhotoEntity) = take(photos(), row)

private fun <T : Record<T>> ShelfDatabase.take(dao: RecordDao<T>, row: T) = runBlocking {
    val taken = RecordWriter(this@take, dao, TestClock(), TestIdSource()).takeFromSync(row) { _, _ -> error("The same time twice") }
    check(taken.answer == SyncTake.TAKEN) { "The stored record is newer" }
}

/** This record as another phone would send it: changed [later] milliseconds after its last change, and deleted if [deleted]. */
internal fun RecordFields.changed(later: Long = 1, deleted: Boolean = false): RecordFields =
    copy(updatedAt = updatedAt + later, deletedAt = if (deleted) updatedAt + later else null)

/** Every write to [table] fails, as when the storage is full. */
internal fun ShelfDatabase.refuseWrites(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
)

/** Ends [refuseWrites]. */
internal fun ShelfDatabase.acceptWrites(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

internal fun ShelfDatabase.sql(vararg statements: String) = runBlocking {
    useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/**
 * Stops what runs in this scope and waits up to [WAIT] until it
 * ended: a wipe that began runs to its end, also in a scope that is over,
 * and must not find the database closed.
 */
internal fun CoroutineScope.end() {
    // Read here: in the blocks below, `coroutineContext` is their own.
    val job = coroutineContext.job
    runBlocking { checkNotNull(withTimeoutOrNull(WAIT) { job.cancelAndJoin() }) { "It did not end" } }
}

/** Waits up to [WAIT] for a value that [isRight] accepts, while the main thread does its work. */
internal fun <T> StateFlow<T>.await(isRight: (T) -> Boolean): T {
    var seen = value
    eventually({ "The last value was $seen" }) { isRight(value.also { seen = it }) }
    return seen
}

/** Only a fault takes this long. One flush of a file can take seconds while other programs write to the disk, and a photo takes several. */
private const val WAIT = 30_000L

/** Waits up to [WAIT] until [condition] is true, while the main thread does its work. */
internal fun eventually(message: () -> String = { "It did not happen" }, condition: () -> Boolean) {
    val end = System.nanoTime() + WAIT * 1_000_000
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        check(System.nanoTime() < end, message)
        Thread.sleep(2)
    }
}

/** Fails if [condition] becomes false within 300 milliseconds: for what must not happen on another thread. */
internal fun stays(condition: () -> Boolean) {
    val end = System.nanoTime() + 300_000_000
    while (System.nanoTime() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        check(condition()) { "It changed" }
        Thread.sleep(2)
    }
}

/**
 * Runs all work at once where it began, as `Dispatchers.Unconfined` does.
 * After [hold], what begins waits for [release]: so a test can act between
 * a press and the work that follows it.
 */
internal class HeldWork : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    private var isHeld = false

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = synchronized(waiting) { isHeld }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(waiting) { if (isHeld) waiting.addLast(block) else null } ?: block.run()
    }

    fun hold() = synchronized(waiting) { isHeld = true }

    /** With [newestFirst], what began last runs first, as threads of their own can do it. */
    fun release(newestFirst: Boolean = false) = synchronized(waiting) {
        isHeld = false
        (if (newestFirst) waiting.reversed() else waiting.toList()).also { waiting.clear() }
    }.forEach(Runnable::run)
}

/** The turns of Undo where no Undo is ever open. */
internal object NoUndo : UndoTurns {
    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(emptySet())
}

/** Shelf's records on a database in memory, with the streams of the photos in a folder of the test. End it with [close]. */
internal class TestShelf {
    val clock = TestClock()
    val database: ShelfDatabase = memoryDatabase()
    val store = StreamStore(ShelfDatabase.file(context))

    /** How many actions said that they wrote. */
    var changes = 0

    /** Whether the write-ahead file can be cut. */
    var isCut = true

    /** How often it was to be cut. */
    var cuts = 0

    /** Runs each time before it is cut. */
    var beforeCut: () -> Unit = {}
    val repository = ShelfRepository(
        database,
        clock,
        TestIdSource(),
        store,
        checkpoint = {
            cuts++
            beforeCut()
            isCut
        },
        changed = { changes++ },
    )

    /** Stores an item with [photos], and returns its `id`. */
    fun add(content: ItemContent = content(), photos: List<NewFile> = emptyList()): String = runBlocking {
        repository.newItemId().also { check(repository.addItem(it, content, photos)) }
    }

    fun addPlace(name: String): String = runBlocking { checkNotNull(repository.addPlace(name)) }

    fun find(id: String): Item? = runBlocking { repository.findItem(id) }

    /** A new photo with a stream of the right length, which nothing can open: for the tests of the records. */
    fun newPhoto(size: Long = 2_400): NewFile {
        val id = repository.files.reserveFileId()
        putStream(id, size)
        return NewFile(id, size, WRAPPED_KEY).also(repository.files::keepNewFile)
    }

    /** Puts a stream for [size] bytes under [id]. */
    fun putStream(id: String, size: Long = 2_400) {
        store.folder.mkdirs()
        store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()))
    }

    /** The names of the files in the folder of the photos. */
    fun streams(): Set<String> = store.folder.list().orEmpty().toSet()

    fun close() = database.close()
}

/**
 * What the ViewModels of a test work on: [shelf], real keys, and photos
 * that are made at once, each of [photoBytes] bytes. All work runs on
 * [work]. End it with [close].
 */
internal class ShelfParts(private val work: CoroutineDispatcher = HeldWork()) {
    val shelf = TestShelf()
    val repository = shelf.repository
    val database = shelf.database
    val keys = SoftwareKeysApp(File(context.filesDir, "keys"), ShelfServices.APP_NAME)
    val scope = CoroutineScope(SupervisorJob() + work)

    /** How often the move of the file keys was asked to go on. */
    @Volatile
    var movesOfKeys = 0
    val snackbars: ShelfSnackbars = ShelfSnackbars(repository, scope, work) { movesOfKeys++ }

    /** Whether Shelf is on the screen and unlocked. */
    val isUsable = MutableStateFlow(true)
    var camera = newCamera()
        private set

    private fun newCamera() = PhotoCamera(File(context.noBackupFilesDir, "camera"), "app.shkriuss.shelf.camera")

    /** After a stop, Shelf knows nothing of the camera that was open. */
    fun forgetTheCamera() {
        camera = newCamera()
    }

    /** What becomes of a photo. */
    @Volatile
    var make: (PhotoSource) -> Made = { if (it.isEmpty()) Made.Nothing else Made.Photo(ByteArray(PHOTO_BYTES)) }

    /** The most bytes of all photos. */
    var mostBytes = ShelfLimits.MOST_ALL_PHOTO_BYTES
    var locale: Locale = Locale.UK
    val language = PhoneLanguage { locale }
    val reader = StreamReader(repository.files, keys.crypto, isUsable, work)
    private val models = StartedModels()

    /** Waits before a search until the test says so. */
    fun items(wait: suspend (Long) -> Unit = {}) = started(ItemsViewModel(repository, language, work, wait))

    fun places() = started(PlacesViewModel(repository, language, scope, work))

    fun place(saved: SavedStateHandle = SavedStateHandle()) = started(PlaceViewModel(repository, snackbars, language, saved, scope, work))

    fun settings() = started(SettingsViewModel(repository, work))

    fun form(saved: SavedStateHandle = SavedStateHandle()): ItemFormViewModel {
        val adds = PhotoAdds(repository.files, keys.crypto.files, isUsable, Mutex(), work, mostBytes) { make(it) }
        return started(ItemFormViewModel(repository, adds, camera, reader, snackbars, language, saved, scope, work, isUsable) { movesOfKeys++ })
    }

    private fun <T : ViewModel> started(model: T): T = models.started(model)

    /** The screens are gone for good, as after a swipe out of Recents. */
    fun endModels() = models.end()

    fun close() {
        models.end()
        scope.end()
        shelf.close()
    }

    companion object {
        /** The bytes of each photo that the tests make. */
        const val PHOTO_BYTES = 2_400
    }
}

/**
 * True if nothing of a form is kept but its number. The name of the entry
 * stays, with null: AndroidX passes over an empty handle, and keeps the
 * copy of the last turn of the phone in its place.
 */
internal fun SavedStateHandle.keepsNoForm(): Boolean = "itemForm" in keys() && get<Bundle>("itemForm") == null
