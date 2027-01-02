package app.shkriuss.feature.drive

import android.content.Context
import android.os.CancellationSignal
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.drive.data.DriveDatabase
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.robolectric.Shadows.shadowOf

internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** A wrapped key of the right shape: its start, and a length within the limits. Nothing opens it. */
internal val WRAPPED_KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04) + ByteArray(60) { it.toByte() }

internal const val DAY = 24L * 60 * 60 * 1_000

/** An `id` that no record has, unless a test gives it one. */
internal fun idOf(number: Int): String = "11111111-1111-4111-8111-%012d".format(number)

/**
 * A database of Drive in memory. It is open when this returns: if the first
 * user of a new database is cancelled while Room opens it, the next
 * connection finds no tables.
 */
internal fun memoryDatabase(driver: SQLiteDriver = SystemSqliteDriver()): DriveDatabase =
    inMemoryTestDatabaseBuilder<DriveDatabase>(context).setDriver(driver).addCallback(SecureDelete).build()
    .also { runBlocking { it.folders().tryTables() } }

/** The system SQLite driver, which writes down every statement. */
internal class CountedReads(private val driver: SQLiteDriver = SystemSqliteDriver()) : SQLiteDriver by driver {
    val of = CopyOnWriteArrayList<String>()

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement = connection.prepare(sql).also { of += sql }
        }
    }
}

/** Every record of the table, deleted ones too. */
internal fun <T : Record<T>> RecordDao<T>.all(): List<T> = runBlocking { changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE) }

/** Every write to [table] fails, as when the storage is full. */
internal fun DriveDatabase.refuseWrites(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
)

/** Ends [refuseWrites]. */
internal fun DriveDatabase.acceptWrites(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

internal fun DriveDatabase.sql(vararg statements: String) = runBlocking {
    useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

private const val COUNTER = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < %d) "
private const val NEW_ID = "printf('22222222-2222-4222-8222-%%012d', i), createdAt, updatedAt, deletedAt, 1000000 + i, "

/** Writes the first file again as often as its number says. */
internal const val COPIES_OF_THE_FIRST_FILE = "INSERT INTO file (id, createdAt, updatedAt, deletedAt, changeNumber, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey) " +
    COUNTER + "SELECT " + NEW_ID + "folderId, 'n' || i, mimeType, size, modifiedAt, trashedAt, wrappedKey FROM n, file"

/** Writes the first folder again as often as its number says. */
internal const val COPIES_OF_THE_FIRST_FOLDER = "INSERT INTO folder (id, createdAt, updatedAt, deletedAt, changeNumber, parentId, name, trashedAt) " +
    COUNTER + "SELECT " + NEW_ID + "parentId, 'n' || i, trashedAt FROM n, folder"

/**
 * Stops what runs in this scope and waits until it ended: a write that
 * began runs to its end, also in a scope that is over, and must not find
 * the database closed.
 */
internal fun CoroutineScope.end() {
    // Read here: in the blocks below, `coroutineContext` is their own.
    val job = coroutineContext.job
    runBlocking { checkNotNull(withTimeoutOrNull(30_000) { job.cancelAndJoin() }) { "It did not end" } }
}

/** Waits for a value that [isRight] accepts, while the main thread does its work. */
internal fun <T> StateFlow<T>.await(isRight: (T) -> Boolean): T {
    var seen = value
    eventually({ "The last value was $seen" }) { isRight(value.also { seen = it }) }
    return seen
}

/** Waits until [condition] is true, while the main thread does its work. The limit is only for a fault. */
internal fun eventually(message: () -> String = { "It did not happen" }, condition: () -> Boolean) {
    val end = System.nanoTime() + 30_000_000_000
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

/** What a read of the repository gives now. */
internal fun <T> Flow<Result<T>>.now(): T = runBlocking { first().getOrThrow() }

/** Drive's records on a database in memory, with the streams of the files in a folder of the test. End it with [close]. */
internal class TestDrive(val database: DriveDatabase = memoryDatabase()) {
    val clock = TestClock()
    val store = StreamStore(DriveDatabase.file(context))

    /** Whether the write-ahead file can be cut, at each try. */
    var isCut: () -> Boolean = { true }

    /** How often it was to be cut. */
    @Volatile
    var cuts = 0
    private val ids = TestIdSource()
    val repository = DriveRepository(
        database,
        clock,
        ids,
        store,
        checkpoint = {
            cuts++
            isCut()
        },
    )

    /** Makes the folder [name] in the folder [place], and returns its `id`. */
    fun folder(name: String, place: String = FIRST_LEVEL): String = runBlocking {
        val before = database.folders().live().map { it.id }.toSet()
        check(repository.addFolder(place, name) == NameSaved.DONE)
        database.folders().live().single { it.id !in before }.id
    }

    /** Adds a file with a stream of the right length, which nothing can open, and returns its `id`. */
    fun file(name: String, place: String = FIRST_LEVEL, size: Long = 5, type: String = "application/pdf"): String = runBlocking {
        newFile(size).also { check(repository.addFile(it, PickedRecord(place, name, type, modifiedAt = null))) }.id
    }

    /** A new file whose stream is stored and whose record is not written yet. */
    fun newFile(size: Long = 5): NewFile {
        val id = repository.files.reserveFileId()
        store.folder.mkdirs()
        store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()))
        return NewFile(id, size, WRAPPED_KEY).also(repository.files::keepNewFile)
    }

    fun folderRow(id: String): FolderEntity = runBlocking { checkNotNull(database.folders().find(id)) }

    fun fileRow(id: String): FileEntity = runBlocking { checkNotNull(database.files().find(id)) }

    /** Stores [row] as a restore brings it, with its own times. */
    fun take(row: FolderEntity) = take(database.folders(), row)

    fun take(row: FileEntity) = take(database.files(), row)

    private fun <T : Record<T>> take(dao: RecordDao<T>, row: T) = runBlocking {
        RecordWriter(database, dao, clock, ids).takeFromBackup(row)
    }

    /** A folder of another phone, as a restore brings it. */
    fun takeFolder(id: String, name: String, place: String = FIRST_LEVEL, trashedAt: Long? = null) =
        take(FolderEntity(fields(id), 0, parentId = place, name = name, trashedAt = trashedAt))

    /** A file of another phone, as a restore brings it. */
    fun takeFile(id: String, name: String, place: String = FIRST_LEVEL, size: Long = 5, trashedAt: Long? = null) =
        take(FileEntity(fields(id), 0, place, name, "application/pdf", size, modifiedAt = null, trashedAt, WRAPPED_KEY))

    private fun fields(id: String) = RecordFields(id, createdAt = clock.nowMillis, updatedAt = clock.nowMillis, deletedAt = null)

    /** The names that the folder [place] shows, its folders first, each in the order of their names. */
    fun names(place: String = FIRST_LEVEL): List<String>? = repository.folder(place).now()?.let { open ->
        open.folders.map { it.folder.name }.sorted() + open.files.map { it.name }.sorted()
    }

    /** The names of the rows of the trash, the latest first. */
    fun trash(): List<String> = DriveLists.trash(repository.trash().now()).map { it.name }

    /** The names of the files in the folder of the streams. */
    fun streams(): Set<String> = store.folder.list().orEmpty().toSet()

    fun close() = database.close()
}

/** What the ViewModels of the screens share, on the records of [drive]. End it with [close]. */
internal class TestModels(val drive: TestDrive = TestDrive()) {
    /** Where the writes run that outlive a screen. */
    val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val phone = DriveOnPhone.of(context)
    val language = PhoneLanguage()
    val snackbars = DriveSnackbars(drive.repository, writes, Dispatchers.IO) {}
    private val made = ArrayList<ViewModel>()

    fun files(saved: SavedStateHandle = SavedStateHandle(), wait: suspend (Long) -> Unit = {}): FilesViewModel =
        FilesViewModel(drive.repository, phone, language, saved, Dispatchers.IO, wait).also(made::add)

    /** What the gate of the app lock says. */
    val gateOpen = MutableStateFlow(true)

    fun file(saved: SavedStateHandle = SavedStateHandle(), textOf: (String, Long) -> Flow<FileText?> = { _, _ -> flowOf(null) }): FileViewModel =
        FileViewModel(drive.repository, textOf, gateOpen, saved, Dispatchers.IO).also(made::add)

    fun actions(): ActionsViewModel = ActionsViewModel(drive.repository, snackbars, phone, language, writes, Dispatchers.IO).also(made::add)

    fun trash(wait: suspend (Long) -> Unit = { awaitCancellation() }): TrashViewModel =
        TrashViewModel(drive.repository, snackbars, drive.clock, writes, Dispatchers.IO, wait).also(made::add)

    fun settings(folder: File = drive.store.folder, free: (File) -> Long): SettingsViewModel =
        SettingsViewModel(drive.repository, folder, free, Dispatchers.IO).also(made::add)

    /** Runs [action] while every read and every write waits for its turn. */
    fun whileTheDatabaseWaits(action: () -> Unit) = runBlocking {
        val isHeld = CompletableDeferred<Unit>()
        val isOver = CompletableDeferred<Unit>()
        launch(Dispatchers.IO) {
            // Only a transaction holds the others up: Room hands the connection of Android's SQLite to all at once.
            drive.database.withWriteTransaction {
                isHeld.complete(Unit)
                isOver.await()
            }
        }
        isHeld.await()
        try {
            action()
        } finally {
            isOver.complete(Unit)
        }
    }

    /** Moves the items [ids] to the trash, as another screen does. */
    fun toTrash(vararg ids: String) = runBlocking { checkNotNull(drive.repository.moveToTrash(ids.toList())) }

    fun close() {
        // The work of a screen also needs the main thread to end.
        made.map { it.viewModelScope.coroutineContext.job }.onEach { it.cancel() }.forEach { job -> eventually { job.isCompleted } }
        writes.end()
        drive.close()
    }
}

/** What the screen has of an item that shows, for a ViewModel that gets one. */
internal fun DriveItem.Companion.of(drive: TestDrive, id: String, place: String = FIRST_LEVEL): DriveItem =
    checkNotNull(drive.repository.folder(place).now()).let { open ->
        open.folders.find { it.folder.id == id }?.let { of(it.folder, it.items, place) } ?: of(open.files.single { it.id == id }, place)
    }

/** A picked file with [content], of which its storage app says [facts]. */
internal class Picked(
    private val facts: PickedFacts,
    private val content: ByteArray = ByteArray(5) { 1 },
    private val open: (CancellationSignal) -> InputStream = { ByteArrayInputStream(content) },
) : PickedFile {
    constructor(name: String, content: ByteArray = ByteArray(5) { 1 }) : this(PickedFacts(name = name, mimeType = "application/pdf", size = content.size.toLong()), content)

    override fun facts(stop: CancellationSignal): PickedFacts = facts

    override fun open(stop: CancellationSignal): InputStream = open.invoke(stop)
}
