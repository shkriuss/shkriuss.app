package app.shkriuss.feature.notes

import android.content.Context
import android.content.ContextWrapper
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestClock
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The app's context, with a no-backup files folder of its own in [folder]: one phone's streams, keys and staging. */
private class PhoneContext(base: Context, private val folder: File) : ContextWrapper(base) {
    override fun getNoBackupFilesDir(): File = folder.apply { mkdirs() }
}

/**
 * One phone with Notes for the tests of backup and restore: the real
 * [NotesServices], on a database in memory, with software keys and its
 * own folder for its streams and its staging, so two phones in one test
 * never share a file. Notes is on the screen and its gate is open, so
 * files are added at once, unless the test gives its own [gateOpen]. Its
 * `id`s are random, so two phones never make the same `id`. [work] runs
 * its work off the test's thread. Close it at the end of the test.
 */
internal class NotesPhone(
    folder: File,
    val clock: TestClock = TestClock(THE_TIME),
    work: CoroutineContext = Dispatchers.IO,
    syncApp: SyncApp = FakeSyncApp(),
    gateOpen: Flow<Boolean> = flowOf(true),
    /** Where the streams of the files are read from. A test makes its reads fail. */
    val storage: FaultyStorage = FaultyStorage(),
) : AutoCloseable {
    /** The folder of the phone's keyset files. */
    val keysFolder = File(folder, "shk-keys")

    /** The keys of the phone, with no recovery key yet. */
    val keys: SoftwareKeysApp = cryptoIn(keysFolder)
    val database = memoryDatabase()
    val services = NotesServices(
        PhoneContext(context, File(folder, "no-backup")),
        NotesDatabase.file(PhoneContext(context, File(folder, "no-backup"))),
        database,
        clock,
        IdSource.RandomUuid,
        keys.crypto,
        gateOpen = gateOpen,
        work = work,
        zone = { ZoneOffset.UTC },
        syncApp = syncApp,
        openStream = storage::open,
    ).also { it.onScreen(true) }
    val repository get() = services.repository
    val store get() = repository.store

    /** Where a restore puts the backup aside until it is done: the staging folder of `Backups`. */
    val stagingFolder = File(folder, "no-backup/shk-restore")

    /** Gives the phone its keys from [recoveryKey], or from a new one, and returns it. */
    fun giveKeys(recoveryKey: RecoveryKey = keys.crypto.setup.createRecoveryKey()): RecoveryKey {
        keys.crypto.setup.storeDerivedKeys(recoveryKey)
        return recoveryKey
    }

    /** Makes a note, as typing in a new note does, and returns its `id`. */
    fun note(title: String, body: String = ""): String = runBlocking {
        val id = repository.reserveNoteId()
        check(repository.save(id, title, body) == Saved.WRITTEN)
        id
    }

    /**
     * Adds [picked] to the note [noteId], one after the other as **Add a
     * file** does, each a millisecond after the one before, so the note
     * lists them in that order. Returns the files of the note.
     */
    fun add(noteId: String, vararg picked: PickedFile): List<AttachmentEntity> {
        picked.forEach { file ->
            services.adds.add(noteId, listOf(file))
            services.adds.adding.await { it.isEmpty() }
            clock.advanceBy(1)
        }
        return filesOf(noteId)
    }

    /** The files of the note [noteId] that are not deleted, oldest first. */
    fun filesOf(noteId: String): List<AttachmentEntity> =
        runBlocking { database.attachments().shownOf(noteId) }.sortedWith(compareBy({ it.record.createdAt }, { it.record.id }))

    /** Every note, deleted ones too. */
    fun notes(): List<NoteEntity> = runBlocking { database.notes().every() }

    /** Every file, deleted ones too. */
    fun files(): List<AttachmentEntity> = runBlocking { database.attachments().every() }

    /** The bytes of the file [row], decrypted, as **Save a copy** writes them. */
    fun read(row: AttachmentEntity): ByteArray = runBlocking { services.reader.open(fileOf(row)).use { it.readBytes() } }

    /** The state of the row of the file [row]. */
    fun stateOf(row: AttachmentEntity): FileState = runBlocking { services.reader.stateOf(fileOf(row)) }

    /** Writes the wrapped key of the file [id] as [key], past `RecordWriter`, as damage on the disk would. */
    fun damageKey(id: String, key: ByteArray) = runBlocking {
        database.useWriterConnection { connection ->
            val hex = key.joinToString("") { "%02x".format(it) }
            connection.executeSQL("UPDATE attachment SET wrappedKey = x'$hex' WHERE id = '$id'")
        }
    }

    override fun close() = database.close()
}

/**
 * The storage of one phone as Notes reads the streams of its files from
 * it, with faults that a test asks for by the file's `id`. Each fault says
 * how many reads of the stream meet it, [ALWAYS] for one that lasts.
 */
internal class FaultyStorage {
    /** The streams whose read fails after its first bytes, as on a bad place of the storage. */
    val failing = ConcurrentHashMap<String, Int>()

    /** The streams of which a read gives one wrong byte, without an error. The stored stream stays as it is. */
    val wrong = ConcurrentHashMap<String, Int>()

    /** The `id` of each stream that was opened, in order. */
    val opened = CopyOnWriteArrayList<String>()

    /** How many streams are open now. */
    val open = AtomicInteger()

    /** Runs before each read of a stream, with its `id`. A test sets it. */
    @Volatile
    var onRead: (fileId: String) -> Unit = {}

    /** Opens [stream] as Notes does, with the faults of its file. */
    fun open(stream: File): InputStream {
        val fails = failing.meetsNow(stream.name)
        val isWrong = wrong.meetsNow(stream.name)
        val input = FileInputStream(stream)
        opened += stream.name
        open.incrementAndGet()
        return object : FilterInputStream(input) {
            private var at = 0L

            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                onRead(stream.name)
                if (fails && at >= FAULT_AT) throw IOException("The storage cannot read this place")
                // Up to the fault first, so that the next read begins at it.
                val most = if (at < FAULT_AT) minOf(length.toLong(), FAULT_AT - at).toInt() else length
                val read = super.read(buffer, offset, most)
                if (read > 0 && isWrong && at == FAULT_AT) buffer[offset] = (buffer[offset].toInt() xor 1).toByte()
                if (read > 0) at += read
                return read
            }

            override fun close() {
                open.decrementAndGet()
                super.close()
            }
        }
    }

    /** True if a read of the stream [fileId] meets this fault now. One time less is left then. */
    private fun ConcurrentHashMap<String, Int>.meetsNow(fileId: String): Boolean {
        val times = this[fileId] ?: return false
        if (times != ALWAYS) if (times <= 1) remove(fileId) else this[fileId] = times - 1
        return true
    }

    companion object {
        /** A fault that every read meets. */
        const val ALWAYS = -1

        /** The byte of the stream that a fault is at. */
        private const val FAULT_AT = 100L
    }
}

/** A picked file of [size] bytes with a pattern that does not repeat at any block size the code uses. */
internal fun picked(name: String, size: Int, type: String = "image/jpeg"): TestPick =
    TestPick(name = name, type = type, bytes = ByteArray(size) { (it % 251).toByte() })

/**
 * What a backup of Notes could hold that this Notes would not write: the
 * [records] as they are, then a File entry for each of [files], with its
 * `id` and its bytes.
 */
internal fun handMade(
    records: List<BackupRecord>,
    files: List<Pair<String, ByteArray>> = emptyList(),
    dataVersion: Int = NotesBackupContent.DATA_VERSION,
): OtherContent = OtherContent(dataVersion, records, files)

/** The record fields of a record made at [THE_TIME] and changed [later] milliseconds after, with the `id` [id]. */
internal fun fieldsOf(id: String, later: Long = 0, deletedAt: Long? = null): RecordFields = RecordFields(id, THE_TIME, THE_TIME + later, deletedAt)
