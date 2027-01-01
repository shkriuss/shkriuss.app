package app.shkriuss.feature.photos

import android.content.Context
import android.os.CancellationSignal
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.jpeg
import app.shkriuss.feature.photos.data.AlbumEntity
import app.shkriuss.feature.photos.data.AlbumPhotoEntity
import app.shkriuss.feature.photos.data.PhotoEntity
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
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

/** The clock time of [text], such as "2026-12-24T14:05:12". */
internal fun clockTime(text: String): Long = checkNotNull(ClockTime.of(LocalDateTime.parse(text)))

/**
 * A database of Photos in memory. It is open when this returns: if the
 * first user of a new database is cancelled while Room opens it, the next
 * connection finds no tables.
 */
internal fun memoryDatabase(): PhotosDatabase = inMemoryTestDatabaseBuilder<PhotosDatabase>(context).addCallback(SecureDelete).build()
    .also { runBlocking { it.photos().tryTables() } }

/** Every record of the table, deleted ones too. */
internal fun <T : Record<T>> RecordDao<T>.all(): List<T> = runBlocking { changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE) }

/** Every write to [table] fails, as when the storage is full. */
internal fun PhotosDatabase.refuseWrites(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
)

/** Ends [refuseWrites]. */
internal fun PhotosDatabase.acceptWrites(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

internal fun PhotosDatabase.sql(vararg statements: String) = runBlocking {
    useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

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

/** The records of Photos on a database in memory, with the streams of the photos in a folder of the test. End it with [close]. */
internal class TestPhotos(val database: PhotosDatabase = memoryDatabase()) {
    val clock = TestClock()
    val store = StreamStore(PhotosDatabase.file(context))

    /** Whether the write-ahead file can be cut, at each try. */
    @Volatile
    var isCut: () -> Boolean = { true }

    /** How often it was to be cut. */
    @Volatile
    var cuts = 0
    private val ids = TestIdSource()
    val repository = PhotosRepository(
        database,
        clock,
        ids,
        store,
        checkpoint = {
            cuts++
            isCut()
        },
    )

    /** Makes the album [name], and returns its `id`. */
    fun album(name: String): String = runBlocking { (repository.addAlbum(name) as AlbumSaved.Done).albumId }

    /** Adds a photo with a stream of the right length, which nothing can open, and returns its `id`. */
    fun photo(takenAt: Long = 0, album: String? = null, size: Long = 5, type: String = "image/jpeg", name: String = "a.jpg"): String = runBlocking {
        newFile(size).also { check(repository.addPhoto(it, picked(takenAt, album, type, name))) }.id
    }

    /** A new file whose stream is stored and whose record is not written yet. */
    fun newFile(size: Long = 5): NewFile {
        val id = repository.files.reserveFileId()
        store.folder.mkdirs()
        store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()))
        return NewFile(id, size, WRAPPED_KEY).also(repository.files::keepNewFile)
    }

    /** Puts [ids] into the trash. */
    fun trash(vararg ids: String): PhotosUndo.Trashing = runBlocking { checkNotNull(repository.moveToTrash(ids.toList())) }

    fun erase(vararg ids: String) = runBlocking { repository.erase(ids.toList()) }

    fun row(id: String): PhotoEntity = runBlocking { checkNotNull(database.photos().find(id)) }

    /** The `id`s of the timeline, in order. */
    fun timeline(): List<String> = repository.timeline().now().map { it.id }

    /** The `id`s of the trash, in order. */
    fun inTrash(): List<String> = repository.trash().now().map { it.id }

    /** The `id`s of what the album [id] shows, in order. Null if it is not there. */
    fun inAlbum(id: String): List<String>? = repository.album(id).now()?.photos?.map { it.id }

    /** The names of the albums, in no order. */
    fun albumNames(): List<String> = repository.albums().now().map { it.name }

    /** Puts [ids] into the album [album]. */
    fun putInto(album: String, vararg ids: String): AddedToAlbum = runBlocking { checkNotNull(repository.addToAlbum(album, ids.toList())) }

    /** Stores [row] as a restore brings it, with its own times. */
    fun take(row: PhotoEntity) = take(database.photos(), row)

    fun take(row: AlbumEntity) = take(database.albums(), row)

    fun take(row: AlbumPhotoEntity) = take(database.entries(), row)

    private fun <T : Record<T>> take(dao: RecordDao<T>, row: T) = runBlocking {
        RecordWriter(database, dao, clock, ids).takeFromBackup(row)
    }

    /** A photo of another phone, as a restore brings it. */
    fun takePhoto(id: String, takenAt: Long = 0, trashedAt: Long? = null) =
        take(PhotoEntity(fields(id), 0, "a.jpg", "image/jpeg", 5, takenAt, TakenFrom.PHOTO.stored, trashedAt, WRAPPED_KEY))

    /** An album of another phone, as a restore brings it. */
    fun takeAlbum(id: String, name: String) = take(AlbumEntity(fields(id), 0, name))

    /** An entry of another phone, as a restore brings it. */
    fun takeEntry(id: String, album: String, photo: String) = take(AlbumPhotoEntity(fields(id), 0, album, photo))

    private fun fields(id: String) = RecordFields(id, createdAt = clock.nowMillis, updatedAt = clock.nowMillis, deletedAt = null)

    /** The names of the files in the folder of the streams. */
    fun streams(): Set<String> = store.folder.list().orEmpty().toSet()

    fun close() = database.close()
}

/** The ViewModels of the screens, on the records of [photos]. End it with [close], which ends those too. */
internal class TestModels(val photos: TestPhotos = TestPhotos()) {
    /** Where the writes run that outlive a screen. */
    val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val snackbars = PhotosSnackbars(photos.repository, writes, Dispatchers.IO) {}
    private val made = ArrayList<ViewModel>()

    fun timeline(): TimelineViewModel = TimelineViewModel(photos.repository, Dispatchers.IO).also(made::add)

    /** The albums, of which Android keeps in [saved] what is open. */
    fun albums(saved: SavedStateHandle = SavedStateHandle(), languages: Flow<Locale> = flowOf(Locale.UK)): AlbumsViewModel =
        AlbumsViewModel(photos.repository, languages, saved, Dispatchers.IO).also(made::add)

    fun actions(): ActionsViewModel = ActionsViewModel(photos.repository, snackbars, writes, Dispatchers.IO).also(made::add)

    fun trash(times: Flow<PhoneTime> = flowOf(timeAt(photos.clock.nowMillis))): TrashViewModel =
        TrashViewModel(photos.repository, snackbars, times, writes, Dispatchers.IO).also(made::add)

    fun settings(folder: File = photos.store.folder, free: (File) -> Long): SettingsViewModel =
        SettingsViewModel(photos.repository, folder, free, Dispatchers.IO).also(made::add)

    /** Runs [action] while every read and every write waits for its turn. */
    fun whileTheDatabaseWaits(action: () -> Unit) = runBlocking {
        val isHeld = CompletableDeferred<Unit>()
        val isOver = CompletableDeferred<Unit>()
        launch(Dispatchers.IO) {
            // Only a transaction holds the others up: Room hands the connection of Android's SQLite to all at once.
            photos.database.withWriteTransaction {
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

    fun close() {
        // The work of a screen also needs the main thread to end.
        made.map { it.viewModelScope.coroutineContext.job }.onEach { it.cancel() }.forEach { job -> eventually { job.isCompleted } }
        writes.end()
        photos.close()
    }
}

/** What the phone says at [now]. The date counts only for "Today". */
internal fun timeAt(now: Long, today: LocalDate = LocalDate.EPOCH): PhoneTime = PhoneTime(now, today, is24Hour = true, Locale.UK)

/** What the record of a photo says. */
internal fun picked(takenAt: Long = 0, album: String? = null, type: String = "image/jpeg", name: String = "a.jpg") =
    PickedPhoto(album, name, type, TakenTime(takenAt, TakenFrom.FILE))

/** A picked file with [content], of which its storage app says [facts]. */
internal class Picked(
    private val facts: PickedFacts,
    private val content: ByteArray = ByteArray(5) { 1 },
    private val open: (CancellationSignal) -> InputStream = { ByteArrayInputStream(content) },
) : PickedFile {
    constructor(name: String, content: ByteArray = ByteArray(5) { 1 }, type: String = "image/jpeg") :
        this(PickedFacts(name = name, mimeType = type, size = content.size.toLong()), content)

    override fun facts(stop: CancellationSignal): PickedFacts = facts

    override fun open(stop: CancellationSignal): InputStream = open.invoke(stop)
}

/** A picture with these Exif [tags], as a camera writes it. [plain] is a picture without any. */
internal fun pictureWith(vararg tags: Pair<String, String>, plain: ByteArray = jpeg(64, 48)): ByteArray {
    val file = File.createTempFile("picture", null, context.cacheDir)
    try {
        file.writeBytes(plain)
        ExifInterface(file).run {
            tags.forEach { (tag, value) -> setAttribute(tag, value) }
            saveAttributes()
        }
        return file.readBytes()
    } finally {
        file.delete()
    }
}
