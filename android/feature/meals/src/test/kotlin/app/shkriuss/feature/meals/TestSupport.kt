package app.shkriuss.feature.meals

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.feature.meals.data.MealDao
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoDao
import app.shkriuss.feature.meals.data.PhotoEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The context of the Robolectric app. */
internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** The time of the spec's examples: Wednesday 16 December 2026 at 13:05, in UTC. */
internal val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 12, 16, 13, 5)

/** Wednesday 16 December 2026. */
internal val DEC_16: LocalDate = THE_TIME.toLocalDate()

/** 13:05, in minutes after midnight. */
internal const val FIVE_PAST_ONE: Int = 13 * 60 + 5

/** [time] in UTC, in milliseconds since 1970. */
internal fun millisOf(time: LocalDateTime): Long = time.toInstant(ZoneOffset.UTC).toEpochMilli()

/** A clock at [time], in UTC. */
internal fun clockAt(time: LocalDateTime = THE_TIME): TestClock = TestClock(millisOf(time))

/** Moves [this] clock to [time], in UTC. */
internal fun TestClock.setTo(time: LocalDateTime) {
    nowMillis = millisOf(time)
}

/** A Meals database in memory, on the system SQLite driver or [driver], with `secure_delete` on. Close it at the end of the test. */
internal fun memoryDatabase(driver: SQLiteDriver = SystemSqliteDriver()): MealsDatabase =
    inMemoryTestDatabaseBuilder<MealsDatabase>(context).setDriver(driver).addCallback(SecureDelete).build()

/** The system SQLite driver, which counts how often a statement with [words] in it runs: for what must be read only once. */
internal class CountedReads(private val words: String, private val driver: SQLiteDriver = SystemSqliteDriver()) : SQLiteDriver by driver {
    private val runs = AtomicInteger()

    /** How often such a statement ran so far. */
    val count: Int get() = runs.get()

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                val statement = connection.prepare(sql)
                return if (words in sql) Counted(statement) else statement
            }
        }
    }

    /** Counts each run of [statement], at its first step. */
    private inner class Counted(private val statement: SQLiteStatement) : SQLiteStatement by statement {
        private var started = false

        override fun step(): Boolean {
            if (!started) runs.incrementAndGet()
            started = true
            return statement.step()
        }

        override fun reset() {
            started = false
            statement.reset()
        }
    }
}

/** Every meal, deleted ones too. A test holds few. */
internal suspend fun MealDao.every(): List<MealEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** Every photo, deleted ones too. A test holds few. */
internal suspend fun PhotoDao.every(): List<PhotoEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** The cryptography of a Meals app with software keys, its keyset files in [folder], with no recovery key yet. */
internal fun cryptoIn(folder: File): SoftwareKeysApp = SoftwareKeysApp(folder, MealsServices.APP_NAME)

/** Gives [crypto] its keys from a new recovery key: the move of the file keys is then pending if photos were added before. */
internal fun ShkCrypto.getRecoveryKey() {
    setup.storeDerivedKeys(setup.createRecoveryKey())
}

/** A JPEG of [width] by [height] pixels in [color], as a camera or the picker gives one. */
internal fun jpeg(width: Int = 640, height: Int = 480, color: Int = Color.rgb(200, 120, 40)): ByteArray {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** A PNG of [width] by [height] pixels, all of it in [color], transparent if its alpha is 0. */
internal fun png(width: Int, height: Int, color: Int): ByteArray {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** The size of the image in [bytes], as `ImageDecoder` reads it. */
internal fun sizeOf(bytes: ByteArray): Pair<Int, Int> {
    var size = 0 to 0
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { _, info, _ -> size = info.size.width to info.size.height }
    return size
}

/** A photo that a test gives: [bytes] as the picker or the camera gave them. [fails] makes its read fail, as after a stop. */
internal class TestSource(
    private val bytes: ByteArray = jpeg(),
    override val fromCamera: Boolean = false,
    private val fails: Boolean = false,
) : PhotoSource {
    override fun isEmpty(): Boolean = bytes.isEmpty()

    override fun decoderSource(): ImageDecoder.Source {
        if (fails) throw IOException("Android stopped Meals meanwhile")
        return ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    }
}

/** What one test of the repository needs: a database, a clock, the IDs, a folder of streams and the repository on them. */
internal class Phone(folder: File, val database: MealsDatabase = memoryDatabase()) : AutoCloseable {
    val clock = clockAt()
    val ids = TestIdSource()
    val store = PhotoStore(File(folder, "photos"), File(folder, "camera"))
    val repository = MealsRepository(database, clock, ids, store, checkpoint = { true })

    /** Writes a meal on [day] at [minute], and returns its `id`. */
    fun meal(name: String = "Khachapuri", day: LocalDate = DEC_16, minute: Int = FIVE_PAST_ONE, photos: List<NewPhoto> = emptyList()): String =
        runBlocking { repository.addMeal(NewMeal(MealKind.at(minute), name, DayTime(day, minute), "", photos)) }

    /**
     * A new photo of [size] bytes with a stream of the right length and a
     * key of the right shape, but no real encryption: for the tests of the
     * records, which never open a photo.
     */
    fun newPhoto(size: Long = 2_400): NewPhoto {
        val id = repository.reservePhotoId()
        store.folder.mkdirs()
        store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()))
        return repository.keepNewPhoto(id, size, WRAPPED_KEY)
    }

    override fun close() = database.close()

    companion object {
        /** A wrapped key of the shape blob kind 4 has: its start and a length within the limits. */
        val WRAPPED_KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04) + ByteArray(60) { it.toByte() }
    }
}

/**
 * Where **Save a copy** writes in a test: the bytes. [startsEmpty] is
 * false for a document that held something before.
 */
internal class TestTarget(
    private val failWrite: Boolean = false,
    private val startsEmpty: Boolean = true,
) : CopyTarget {
    val written = ByteArrayOutputStream()

    override fun open(): OutputStream = object : OutputStream() {
        override fun write(byte: Int) {
            if (failWrite) throw IOException("The place is full")
            written.write(byte)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (failWrite) throw IOException("The place is full")
            written.write(bytes, offset, length)
        }
    }

    override fun isEmpty(): Boolean = startsEmpty
}

/**
 * Makes every write to [table] that SQLite would do fail from now on, as
 * when the disk is full: a trigger aborts each insert and update. Room
 * throws an `android.database.SQLException`, and the transaction rolls
 * back.
 */
internal fun MealsDatabase.refuseWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        connection.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** Lets SQLite write to [table] again. */
internal fun MealsDatabase.acceptWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("DROP TRIGGER refuse_insert_$table")
        connection.executeSQL("DROP TRIGGER refuse_update_$table")
    }
}

/**
 * Makes every read of [table] fail until [acceptReadsOf]: the table has another
 * name. Room throws an `android.database.SQLException`, and cannot even
 * start to watch the table.
 */
internal fun MealsDatabase.refuseReadsOf(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $table RENAME TO ${table}_away") }
}

/** Ends [refuseReadsOf]. */
internal fun MealsDatabase.acceptReadsOf(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE ${table}_away RENAME TO $table") }
}

/**
 * Makes every read of the shown rows of [table] fail until
 * [acceptReadsOfShown], as when the database cannot be read for a moment:
 * the column `deletedAt` has another name. The table stays, so Room can
 * still watch it for writes.
 */
internal fun MealsDatabase.refuseReadsOfShown(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $table RENAME COLUMN deletedAt TO gone") }
}

/** Ends [refuseReadsOfShown]. */
internal fun MealsDatabase.acceptReadsOfShown(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $table RENAME COLUMN gone TO deletedAt") }
}

/**
 * Makes Room fail to start to watch any table until [letRoomWatch], while
 * every table can be read: the table in which Room notes the writes has
 * another name.
 */
internal fun MealsDatabase.keepRoomFromWatching() = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE room_table_modification_log RENAME TO room_log_away") }
}

/** Ends [keepRoomFromWatching]. */
internal fun MealsDatabase.letRoomWatch() = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE room_log_away RENAME TO room_table_modification_log") }
}

/** Waits until Room [watches] [table]. What makes a later read fail must not make this start fail. */
internal fun MealsDatabase.awaitWatched(table: String) = eventually { watches(table) }

/** True once Room watches [table] for writes: its triggers are there. */
internal fun MealsDatabase.watches(table: String): Boolean = runBlocking {
    useWriterConnection { connection ->
        connection.usePrepared("SELECT COUNT(*) FROM sqlite_temp_master WHERE type = 'trigger' AND tbl_name = '$table'") {
            it.step()
            it.getLong(0) > 0
        }
    }
}

/** Waits up to ten seconds for a state that [condition] accepts, and returns it. */
internal fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking {
    withTimeout(10_000) { first(condition) }
}

/** Waits up to ten seconds for the end of this work, and returns what it gave. */
internal suspend fun <T> Deferred<T>.awaitEnd(): T = withTimeout(10_000) { await() }

/** Waits up to ten seconds until [condition] is true. */
internal fun eventually(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 10_000
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "Waited ten seconds in vain" }
        Thread.sleep(5)
    }
}

/** Checks for a second, or [millis], that [condition] stays true: for what must not happen. */
internal fun stays(millis: Long = 1_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < end) {
        check(condition()) { "Changed while it had to stay as it was" }
        Thread.sleep(5)
    }
}

/** The turns of Undo in a test with no snackbar: no Undo is ever open. */
internal object NoUndo : UndoTurns {
    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(emptySet())
}

/** A Save in a test with no snackbar. */
internal suspend fun MealsRepository.saveMeal(id: String, changes: MealChanges): Saved = saveMeal(id, changes, NoUndo)
