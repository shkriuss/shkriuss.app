package app.shkriuss.feature.repairs

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.testing.FaultyStorage
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.TestSource
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.io.File
import java.io.InputStream
import java.time.ZoneOffset
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

/** The app's context on a phone of its own: its photos, its database file and its small files are in [folder]. */
internal class PhoneContext(private val folder: File) : ContextWrapper(context) {
    override fun getNoBackupFilesDir(): File = File(folder, "no-backup").apply { mkdirs() }

    override fun getDatabasePath(name: String): File = File(folder, name)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("${folder.name}-$name", mode)
}

/** The app class of the tests with a whole phone. `core/notify` starts only in a [NotifyHost]. */
internal class PhoneTestApp : Application(), NotifyHost {
    override lateinit var notify: Notify
}

/**
 * A phone with Repairs on it, as the app class makes it: the real
 * [RepairsServices], on a database in memory, with real keys, and all its
 * files in [folder], so that two phones of one test share nothing. Repairs is
 * on the screen. Its `id`s are random, as on two real phones.
 */
internal class RepairsPhone(
    private val folder: File,
    val clock: TestClock = TestClock(NOON),
    work: CoroutineContext = Dispatchers.IO,
    /** True while the app lock lets the screens show. */
    gateIsOpen: Flow<Boolean> = flowOf(true),
    val database: RepairsDatabase = TestRepairs.memoryDatabase(),
) {
    /** Where the streams of the photos are read from. A test makes its reads fail. */
    val storage = FaultyStorage()
    val keysFolder = File(folder, "shk-keys")
    val keys = SoftwareKeysApp(keysFolder, RepairsServices.APP_NAME)
    val crypto get() = keys.crypto
    val phone = PhoneContext(folder)
    val services = RepairsServices(
        phone,
        RepairsDatabase.file(phone),
        database,
        clock,
        IdSource.RandomUuid,
        crypto,
        gateIsOpen,
        Intent(),
        { notify },
        work,
        { ZoneOffset.UTC },
        storage::open,
    ).also { it.onScreen(true) }

    /** Its thread is the one of the write, so the alarms are set when that returns. */
    val notify: Notify by lazy {
        val reminders = services.reminders
        Notify(context, listOf(RepairsReminders.CHANNEL), reminders, reminders, clock, { false }, worker = { it.run() }, buttons = reminders, review = reminders)
    }
    val repository get() = services.repository
    val store get() = repository.files.store

    /** The records of this phone, for a test that looks at them or makes them come from elsewhere. */
    val records = TestRepairs(database, TestIdSource(), clock, NotedMoves(), phone)

    /** Where a restore has the backup aside until it is done. */
    val aside = File(phone.noBackupFilesDir, "shk-restore")

    /** This phone gets its recovery key: that of another phone, or a new one. */
    fun giveKeys(recoveryKey: RecoveryKey = crypto.setup.createRecoveryKey()): RecoveryKey {
        crypto.setup.storeDerivedKeys(recoveryKey)
        return recoveryKey
    }

    /** A new photo of the form with the picture [bytes], with a real key. */
    fun newPhoto(bytes: ByteArray): NewFile {
        val adds = PhotoAdds(repository.files, crypto.files, flowOf(true), Mutex(), Dispatchers.IO, RepairsLimits.MOST_PHOTO_BYTES) { Made.Photo(bytes) }
        return (runBlocking { adds.make(TestSource()) { 0 } } as PhotoAdded.Kept).photo
    }

    fun addThing(name: String): String = runBlocking { checkNotNull(repository.addThing(name)) }

    /** Saves a new entry with these pictures, a moment after what was saved before. */
    fun add(content: EntryContent = content(), vararg pictures: ByteArray): String = runBlocking {
        val photos = pictures.map(::newPhoto)
        val id = repository.newEntryId().also { check(repository.addEntry(it, content, photos, null)) { "Repairs is full" } }
        clock.advanceBy(1)
        id
    }

    /** The shown photos of the entry [id], in photo order. */
    fun photosOf(id: String): List<Photo> = checkNotNull(records.entry(id)).photos

    /** The picture of [photo], decrypted. */
    fun read(photo: Photo): ByteArray = runBlocking { services.reader.open(photo.id).use { it.readBytes() } }

    fun stateOf(photo: Photo): FileState = runBlocking { services.reader.stateOf(photo.id, photo.size) }

    fun stream(photo: Photo): File = store.stream(photo.id)

    /** The step that a backup into [document] ends with. */
    fun backUp(document: Uri, show: (BackupStep) -> Unit = {}): BackupStep = runBlocking { services.backups.write(document, show) }

    /** The step that a restore of [document] ends with. The user answers its question with **Restore**. */
    fun restore(document: Uri): BackupStep = runBlocking {
        when (val question = services.backups.look(document) {}) {
            is BackupStep.Question -> services.backups.restore(document, question) {}
            else -> question
        }
    }

    /** What this phone puts into a backup, for a test that writes one by hand. */
    fun contentOfABackup(): List<BackupRecord> = database.everything().map(RepairsBackupCodec::encode)

    /** What the backups of [services] put in and take out, on the same photos, for a test that hands over a backup of its own. */
    fun backupContent(): RepairsBackupContent {
        val look = FilesLook(repository.files, services.reader, services.fileKeysUsable, Dispatchers.IO)
        return RepairsBackupContent(database, repository.files, clock, IdSource.RandomUuid, look, services.reminders) { repository.sweep() }
    }

    fun close() {
        services.scope.finish()
        database.close()
    }
}

/** A picture of [size] bytes for each [number]. No Repairs looks into the picture of a photo that is stored. */
internal fun picture(number: Int, size: Int = 3_000) = ByteArray(size) { (it * 7 + number).toByte() }

/** Every record of this database, deleted ones too, without the change numbers, which are only this phone's own. */
internal fun RepairsDatabase.everything(): Set<Record<*>> = runBlocking {
    val all = Int.MAX_VALUE
    (
        things().changedSince(BEFORE_FIRST_CHANGE, all).map { it.withRecord(it.record, 0) } +
            entries().changedSince(BEFORE_FIRST_CHANGE, all).map { it.withRecord(it.record, 0) } +
            photos().changedSince(BEFORE_FIRST_CHANGE, all).map { it.withRecord(it.record, 0) }
        ).toSet()
}

/**
 * What Repairs puts into a backup and takes out of one, on the records of a
 * test, with the sweep that comes after a restore. No photo of [TestRepairs]
 * opens with a key, so none is looked into.
 */
internal fun TestRepairs.backupContent(reminders: NextOneWrites = NotedMoves(), afterRestore: suspend () -> Unit = { repository.sweep() }): RepairsBackupContent {
    val keys = SoftwareKeysApp(File(context.filesDir, "keys"), RepairsServices.APP_NAME)
    val reader = StreamReader(repository.files, keys.crypto, flowOf(true), Dispatchers.Unconfined)
    val look = FilesLook(repository.files, reader, flowOf(true), Dispatchers.Unconfined)
    return RepairsBackupContent(database, repository.files, clock, TestIdSource(), look, reminders, afterRestore)
}

/** Collects what Repairs lists into a backup. */
internal class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** The bytes of each stream, by the `id` of its photo, in the order they were listed. */
    val files = linkedMapOf<String, ByteArray>()
    var leftOut = 0L

    /** How many bytes of streams were announced. */
    var bytes = 0L

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) {
        check(files.put(id, content.readBytes().also { check(it.size.toLong() == length) }) == null)
    }

    override fun fileBytes(total: Long) {
        bytes += total
    }

    override fun filesLeftOut(count: Long) {
        leftOut += count
    }

    /** This list as a backup that a restore takes. */
    fun checked() = ListedBackup(records, files.toList())
}

internal fun RepairsBackupContent.listed(): ListingSink = ListingSink().also { runBlocking { list(it) } }

/** A checked backup that holds [records], then a stream for each of [files], with the `id` of its photo. */
internal class ListedBackup(
    private val records: List<BackupRecord>,
    private val files: List<Pair<String, ByteArray>> = emptyList(),
    override val dataVersion: Int = RepairsBackupContent.DATA_VERSION,
    /** Runs each time the streams are listed, with how often they were before: first for their checks, then to move them in. */
    private val beforeFiles: (Int) -> Unit = {},
) : CheckedBackup {
    private var lists = 0
    override val madeAt = 0L
    override val recordCount = records.size.toLong()
    override val fileCount = files.size.toLong()

    override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

    override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) {
        beforeFiles(lists++)
        files.forEach { (id, bytes) -> action(MemoryFile(id, bytes)) }
    }

    private class MemoryFile(override val id: String, private val bytes: ByteArray) : CheckedFile {
        override val length = bytes.size.toLong()

        override fun open(): InputStream = bytes.inputStream()

        override fun moveTo(target: File) = target.writeBytes(bytes)
    }
}

/** These bytes in hexadecimal. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** The bytes written here in hexadecimal. Spaces only separate the fields. */
internal fun String.fromHex(): ByteArray = filterNot { it == ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** Record fields that are not deleted, with times that no test compares. */
internal fun fieldsOf(id: String): RecordFields = RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = null)

/** The same fields after an edit [later] milliseconds later, which deleted the record if [deleted]. */
internal fun <T : Record<T>> T.changed(later: Long = 1, deleted: Boolean = false): T = withRecord(record.after(later, deleted), 0)

/** A new `id` that no [TestIdSource] counts. */
internal fun randomId(): String = UUID.randomUUID().toString()

/** A stored photo of the entry [entry]. */
internal fun photoOf(id: String, entry: String, position: Int = 0, size: Long = 3_000) = PhotoEntity(fieldsOf(id), 0, entry, position, size, SOME_KEY)
