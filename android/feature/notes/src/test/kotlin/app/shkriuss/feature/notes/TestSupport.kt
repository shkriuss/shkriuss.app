package app.shkriuss.feature.notes

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.notes.data.AttachmentDao
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteDao
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import app.shkriuss.feature.notes.data.SecureDelete
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The context of the Robolectric app. */
internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** The time of the spec's examples: Tuesday 24 November 2026 at 09:30 UTC. */
internal val THE_TIME: Long = LocalDateTime.of(2026, 11, 24, 9, 30).toInstant(ZoneOffset.UTC).toEpochMilli()

/** A Notes database in memory, on the system SQLite driver, with `secure_delete` on. Close it at the end of the test. */
internal fun memoryDatabase(): NotesDatabase = inMemoryTestDatabaseBuilder<NotesDatabase>(context).addCallback(SecureDelete).build()

/** Every note, deleted ones too. A test holds few. */
internal suspend fun NoteDao.every(): List<NoteEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** Every file, deleted ones too. A test holds few. */
internal suspend fun AttachmentDao.every(): List<AttachmentEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** A database in memory that does its reads and writes on [work], so that a test can hold them ([HoldableWork]). */
internal fun memoryDatabaseOn(work: CoroutineDispatcher): NotesDatabase =
    inMemoryTestDatabaseBuilder<NotesDatabase>(context).addCallback(SecureDelete).setQueryCoroutineContext(work).build()

/** The cryptography of a Notes app with software keys, its keyset files in [folder], with no recovery key yet. */
internal fun cryptoIn(folder: File): SoftwareKeysApp = SoftwareKeysApp(folder, NotesServices.APP_NAME)

/** Gives [crypto] its keys from a new recovery key: the move of the file keys is then pending if files were added before. */
internal fun ShkCrypto.getRecoveryKey() {
    setup.storeDerivedKeys(setup.createRecoveryKey())
}

/** What one test of the files needs: a database, a clock, the IDs, a folder of streams and the repository on them. */
internal class Phone(
    folder: File,
    val database: NotesDatabase = memoryDatabase(),
    /** The folder of streams. A test passes one whose flush fails. */
    val store: NoteFileStore = NoteFileStore(File(folder, "attachments")),
    /** Told of each stream that sync moved in, as the reader of the files is in Notes. */
    streamMovedIn: (fileId: String) -> Unit = {},
) : AutoCloseable {
    val clock = TestClock(THE_TIME)
    val ids = TestIdSource()
    val repository = NotesRepository(database, clock, ids, store, streamMovedIn = streamMovedIn)

    /** Makes a note with [title] and [body], and returns its `id`. */
    fun note(title: String = "Trip", body: String = ""): String = runBlocking {
        val id = repository.reserveNoteId()
        check(repository.save(id, title, body) == Saved.WRITTEN)
        id
    }

    override fun close() = database.close()
}

/** A file the picker gives, with [bytes] as its content. [failRead] makes the read fail after that many bytes. */
internal class TestPick(
    private val name: String? = "ticket.jpg",
    private val type: String? = "image/jpeg",
    val bytes: ByteArray = ByteArray(2_400) { it.toByte() },
    private val failOpen: Boolean = false,
    private val failRead: Int? = null,
    private val size: Long? = bytes.size.toLong(),
) : PickedFile {
    override fun name(): String? = name

    override fun type(): String? = type

    override fun reportedSize(): Long? = size

    override fun open(): InputStream {
        if (failOpen) throw IOException("Android stopped Notes meanwhile")
        val failAt = failRead ?: return ByteArrayInputStream(bytes)
        return object : InputStream() {
            private var read = 0

            override fun read(): Int {
                if (read >= failAt) throw IOException("The provider stopped")
                return if (read < bytes.size) bytes[read++].toInt() and 0xff else -1
            }
        }
    }
}

/** A file of [count] bytes that the picker gives without holding them in memory. */
internal class LongPick(private val count: Long, private val name: String = "film.mp4") : PickedFile {
    override fun name(): String = name

    override fun type(): String = "video/mp4"

    override fun reportedSize(): Long = count

    override fun open(): InputStream = object : InputStream() {
        private var left = count

        override fun read(): Int = if (left-- > 0) 7 else -1

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (left <= 0) return -1
            val now = minOf(length.toLong(), left).toInt()
            buffer.fill(7, offset, offset + now)
            left -= now
            return now
        }
    }
}

/**
 * Where **Save a copy** writes in a test: the bytes. [startsEmpty] is
 * false for a document that held something before, such as a file the
 * user chose to replace.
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
 * Documents of a storage app for the tests of [PickedDocument] and
 * [ChosenDocument]: a query answers the columns in [answers], or throws
 * while [queryFails]. Asked for a type, it counts the question in
 * [typeAsked] and fails with the address in its message, as a broken
 * storage app can. A document opens as a file in [folder]. Asked through
 * Android's call to delete a document, it counts the question in
 * [deleteAsked] and fails with the file's path in its message, as
 * Android's own storage app does when a delete fails. A test registers it
 * with Robolectric
 * (`Robolectric.setupContentProvider(AnsweringDocuments::class.java, AnsweringDocuments.AUTHORITY)`)
 * and sets the companion back.
 */
internal class AnsweringDocuments : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor {
        if (queryFails) throw IllegalStateException("The storage app failed")
        val asked = columns.orEmpty().filter { it in answers }
        return MatrixCursor(asked.toTypedArray()).apply { addRow(asked.map { answers[it] }.toTypedArray()) }
    }

    override fun getType(uri: Uri): String? {
        typeAsked.incrementAndGet()
        throw IllegalStateException("No type for $uri")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(folder, checkNotNull(uri.lastPathSegment)), ParcelFileDescriptor.parseMode(mode))

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != DELETE_DOCUMENT) return super.call(method, arg, extras)
        deleteAsked.incrementAndGet()
        val document = extras?.getParcelable(DOCUMENT_URI, Uri::class.java)
        throw IllegalStateException("Failed to delete /storage/emulated/0/Download/${document?.lastPathSegment}")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, where: String?, arguments: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?): Int = 0

    companion object {
        const val AUTHORITY: String = "app.shkriuss.feature.notes.answering"

        /** The value of each column a query can ask for. A column not here is not in the answer. */
        @Volatile
        var answers: Map<String, Any?> = emptyMap()

        /** True to make every query throw. */
        @Volatile
        var queryFails: Boolean = false

        /** How many times the type was asked for. */
        val typeAsked = AtomicInteger()

        /** How many times a delete was asked for. */
        val deleteAsked = AtomicInteger()

        /** The folder that holds the documents' files. A test that opens a document sets it, to a folder of its own. */
        lateinit var folder: File

        /** How `DocumentsContract.deleteDocument` reaches a provider, and the key of the document in it. */
        private const val DELETE_DOCUMENT = "android:deleteDocument"
        private const val DOCUMENT_URI = "uri"

        /** The address of the document [name]: a storage app may put the file's name in it. */
        fun uri(name: String): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build()

        /** Sets everything back, for the next test. */
        fun reset() {
            answers = emptyMap()
            queryFails = false
            typeAsked.set(0)
            deleteAsked.set(0)
        }
    }
}

/**
 * Makes every write to [table] that SQLite would do fail from now on, as
 * when the disk is full: a trigger aborts each insert and update. Room
 * throws an `android.database.SQLException`, and the transaction rolls
 * back.
 */
internal fun NotesDatabase.refuseWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        connection.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** Lets SQLite write to [table] again. */
internal fun NotesDatabase.acceptWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("DROP TRIGGER refuse_insert_$table")
        connection.executeSQL("DROP TRIGGER refuse_update_$table")
    }
}

/** Makes every read of [table] fail from now on: the table is gone. Room throws an `android.database.SQLException`. */
internal fun NotesDatabase.refuseReadsOf(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("DROP TABLE $table") }
}

/**
 * Makes every read of the shown rows of [table] fail until
 * [acceptReadsOfShown], as when the database cannot be read for a moment:
 * the column `deletedAt` has another name. The table stays, so Room can
 * still watch it for writes.
 */
internal fun NotesDatabase.refuseReadsOfShown(table: String) = rename("$table RENAME COLUMN deletedAt TO gone")

/** Ends [refuseReadsOfShown]. No read starts by it: the next write starts one. */
internal fun NotesDatabase.acceptReadsOfShown(table: String) = rename("$table RENAME COLUMN gone TO deletedAt")

/** Runs `ALTER TABLE` with [change], a new name for a table or a column. No read starts by it. */
internal fun NotesDatabase.rename(change: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $change") }
}

/**
 * Runs [start] while Room can read every table but cannot begin to watch
 * one: its own table of what was written has another name meanwhile.
 */
internal fun <T> NotesDatabase.whileRoomCannotStartToWatch(start: () -> T): T {
    rename("room_table_modification_log RENAME TO room_log_away")
    return start().also { rename("room_log_away RENAME TO room_table_modification_log") }
}

/**
 * The ViewModels of one test. [end] stops them before their database
 * closes. The app never closes its database, but here a screen that cannot
 * read would go on trying in a closed one, and its error would fail a
 * later test.
 */
internal class StartedModels {
    private val models = mutableListOf<ViewModel>()

    /** [model], to stop at [end]. */
    fun <T : ViewModel> started(model: T): T = model.also { models += it }

    /** Stops what every model started here does, and waits up to a second until all of it ended. */
    fun end() {
        val jobs = models.map { it.viewModelScope.coroutineContext.job }
        jobs.forEach { it.cancel() }
        runBlocking { withTimeoutOrNull(1_000) { jobs.joinAll() } }
    }
}

/** A write to [table] that leaves its rows as they are: what follows the table reads again. The table holds a row at least. */
internal fun NotesDatabase.writeTo(table: String) = runBlocking {
    withWriteTransaction { executeSQL("UPDATE $table SET id = id") }
}

/** Waits up to ten seconds for a state that [condition] accepts, and returns it. */
internal fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking {
    withTimeout(10_000) { first(condition) }
}

/** Waits up to ten seconds until [condition] is true. */
internal fun eventually(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 10_000
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "Waited ten seconds in vain" }
        Thread.sleep(5)
    }
}

/**
 * Where a test's reads of files' states run: on `Dispatchers.IO`,
 * counting the reads that start. Each read runs in a coroutine of its own,
 * so the reads are the jobs this dispatcher is given. The first read is
 * slow: before it runs, [beforeFirst] runs and the read waits half a
 * second, so that a test can change something while it runs.
 */
internal class CountedReads(private val beforeFirst: () -> Unit) : CoroutineDispatcher() {
    private val reads = ConcurrentHashMap.newKeySet<Job>()
    private val firstSeen = AtomicBoolean()

    /** How many reads have started. */
    val started: Int get() = reads.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        reads += checkNotNull(context[Job])
        val first = firstSeen.compareAndSet(false, true)
        Dispatchers.IO.dispatch(
            context,
            Runnable {
                if (first) {
                    beforeFirst()
                    Thread.sleep(500)
                }
                block.run()
            },
        )
    }
}

/** Checks for a second, or for [millis], that [condition] stays true: for what must not happen, such as a read that would load a key. */
internal fun stays(millis: Long = 1_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < end) {
        check(condition()) { "Changed while it had to stay as it was" }
        Thread.sleep(5)
    }
}

/** A dispatcher whose work waits until the test runs it, so that a test can stop between two steps of a coroutine. */
internal class Held {
    private val queued = LinkedBlockingQueue<Runnable>()

    /** The dispatcher: what it is given waits in a queue. */
    val dispatcher = Executor { queued.add(it) }.asCoroutineDispatcher()

    /** Runs the waiting work, and the work that it gives, until [condition] is true, for up to ten seconds. */
    fun runUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Waited ten seconds in vain" }
            queued.poll(5, TimeUnit.MILLISECONDS)?.run()
        }
    }
}

/**
 * Where a database does its work in a test ([memoryDatabaseOn]): on
 * `Dispatchers.IO`, until the test holds it. What is given to it while it
 * is held waits until the test lets go. So a test can act while a write
 * waits: a coroutine that asks for the write is then sure to wait for it,
 * which it is not when the write may be done before it has asked.
 */
internal class HoldableWork : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Pair<CoroutineContext, Runnable>>()
    private var held = false

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(waiting) {
            if (held) {
                waiting += context to block
                return
            }
        }
        Dispatchers.IO.dispatch(context, block)
    }

    /** From now on, the work that is given waits. */
    fun hold() = synchronized(waiting) { held = true }

    /** The work that waited runs, in its order, and work runs at once again. */
    fun letGo() {
        val ready = synchronized(waiting) {
            held = false
            waiting.toList().also { waiting.clear() }
        }
        ready.forEach { (context, block) -> Dispatchers.IO.dispatch(context, block) }
    }
}

/** The turns of Undo in a test with no snackbar: no Undo is ever open. */
internal object NoUndo : UndoTurns {
    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(emptySet())
}
