package app.shkriuss.feature.shelf

import android.content.Context
import android.content.ContextWrapper
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.FaultyStorage
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.jpeg
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The time of the phones of the backup tests, in milliseconds since 1970 UTC. */
internal val NOW: Long = LocalDateTime.of(2026, 12, 16, 13, 5).toInstant(ZoneOffset.UTC).toEpochMilli()

/** The app's context, with a no-backup files folder of its own in [folder]: one phone's streams, capture files and staging. */
private class PhoneContext(base: Context, private val folder: File) : ContextWrapper(base) {
    override fun getNoBackupFilesDir(): File = folder.apply { mkdirs() }
}

/**
 * One phone with Shelf: the real [ShelfServices] on a database in memory,
 * with software keys, and with its streams and its staging in [folder], so
 * that two phones in one test never share a file. Shelf is on the screen,
 * and unlocked unless the test gives its own [gateOpen]. The `id`s are
 * random: two phones never make the same one. Close it at the end of the
 * test.
 */
internal class ShelfPhone(
    private val folder: File,
    val clock: TestClock = TestClock(NOW),
    work: CoroutineContext = Dispatchers.IO,
    gateOpen: Flow<Boolean> = flowOf(true),
    val database: ShelfDatabase = memoryDatabase(),
) : AutoCloseable {
    /** Where the streams of the photos are read from. A test makes its reads fail. */
    val storage = FaultyStorage()

    /** The keys of the phone, with no recovery key yet. */
    val keys = SoftwareKeysApp(File(folder, "shk-keys"), ShelfServices.APP_NAME)
    private val phone = PhoneContext(context, File(folder, "no-backup"))
    val services = ShelfServices(
        phone,
        ShelfDatabase.file(phone),
        database,
        clock,
        IdSource.RandomUuid,
        keys.crypto,
        gateOpen,
        work,
        zone = { ZoneOffset.UTC },
        openStream = storage::open,
    ).also { it.onScreen(true) }
    val repository = services.repository
    val store = repository.files.store
    private val look = FilesLook(repository.files, services.reader, services.fileKeysUsable, work)

    /** Where a restore puts the backup aside until it is done. */
    val stagingFolder = File(folder, "no-backup/shk-restore")

    /** The records and photos of this phone, with the sweep that comes after a restore: for what `Backups` cannot show. */
    fun content(afterRestore: suspend () -> Unit = { repository.sweep() }) =
        ShelfBackupContent(database, repository.files, clock, IdSource.RandomUuid, look, afterRestore)

    /** Gives the phone its keys from [recoveryKey], or from a new one, and returns it. */
    fun giveKeys(recoveryKey: RecoveryKey = keys.crypto.setup.createRecoveryKey()): RecoveryKey {
        keys.crypto.setup.storeDerivedKeys(recoveryKey)
        return recoveryKey
    }

    /** A new photo of the form, made from [bytes] with a real key, as **Take a photo** or **Choose photos** makes it. */
    fun newPhoto(bytes: ByteArray = jpeg()): NewFile = runBlocking { (services.adds.make(TestSource(bytes)) { 0L } as PhotoAdded.Kept).photo }

    /** A new photo of [size] bytes whose stream has the right length and whose key has the right shape, and which nothing opens. */
    fun blankPhoto(size: Long): NewFile {
        val id = repository.files.reserveFileId()
        store.folder.mkdirs()
        // Each stream has bytes of its own.
        store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()) { (it + id.hashCode()).toByte() })
        return NewFile(id, size, WRAPPED_KEY).also(repository.files::keepNewFile)
    }

    /** Saves an item with a photo made from each of [photos], as its form does. Then a millisecond passes. Returns its `id`. */
    fun item(content: ItemContent, vararg photos: ByteArray): String = itemWith(content, photos.map(::newPhoto))

    fun item(name: String, vararg photos: ByteArray): String = item(content(name), *photos)

    private fun itemWith(content: ItemContent, photos: List<NewFile>): String = runBlocking {
        repository.newItemId().also {
            check(repository.addItem(it, content, photos))
            clock.advanceBy(1)
        }
    }

    fun place(name: String): String = runBlocking { checkNotNull(repository.addPlace(name)) }.also { clock.advanceBy(1) }

    /** The photos of the item [itemId] that are not deleted, in their order. */
    fun photosOf(itemId: String): List<Photo> = runBlocking { repository.findItem(itemId) }?.photos.orEmpty()

    fun delete(itemId: String): Undo = runBlocking { checkNotNull(repository.deleteItem(itemId)) }

    /** **Save** of the item [id] with [edit]. */
    fun change(id: String, edit: ItemEdit) = runBlocking { check(repository.changeItem(id, edit, NoUndo) == Written.WRITTEN) }

    /** The stored JPEG of [photo], decrypted, as **Save a copy** writes it. */
    fun read(photo: Photo): ByteArray = runBlocking { services.reader.open(photo.id).use { it.readBytes() } }

    fun stateOf(photo: Photo): FileState = runBlocking { services.reader.stateOf(photo.id, photo.size) }

    /** The stream of [photo] as it is stored, encrypted. */
    fun stream(photo: Photo): File = store.stream(photo.id)

    /** Every record, deleted ones too, without the change numbers, which are only this phone's own. */
    fun everything(): Set<Record<*>> = database.everything()

    /** Stores [key] as the wrapped key of the photo [id], as damage on the disk could. */
    fun damageKey(id: String, key: ByteArray) = runBlocking {
        database.useWriterConnection { it.executeSQL("UPDATE photo SET wrappedKey = x'${key.toHex()}' WHERE id = '$id'") }
    }

    override fun close() {
        services.scope.end()
        database.close()
    }
}

/** Every record of this database, deleted ones too, without the change numbers, which are only this phone's own. */
internal fun ShelfDatabase.everything(): Set<Record<*>> = buildSet {
    places().all().mapTo(this) { it.copy(changeNumber = 0) }
    items().all().mapTo(this) { it.copy(changeNumber = 0) }
    photos().all().mapTo(this) { it.copy(changeNumber = 0) }
}

/** Collects what Shelf lists into a backup. */
internal open class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** The `id` and the bytes of each file, in the order they were listed. */
    val files = mutableListOf<Pair<String, ByteArray>>()

    /** How many files were left out, once it was said. */
    var leftOut: Long? = null

    /** How many bytes the files have together, once it was said. */
    var bytes: Long? = null

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) {
        files += id to content.readBytes().also { check(it.size.toLong() == length) { "Another length than was said" } }
    }

    override fun filesLeftOut(count: Long) {
        check(leftOut == null) { "It was said twice" }
        leftOut = count
    }

    override fun fileBytes(total: Long) {
        bytes = total
    }
}

/** What a backup holds that this Shelf need not have written: [records], then a File entry with its `id` and its bytes for each of [files]. */
internal fun handMade(
    records: List<BackupRecord>,
    files: List<Pair<String, ByteArray>> = emptyList(),
    dataVersion: Int = ShelfBackupContent.DATA_VERSION,
): OtherContent = OtherContent(dataVersion, records, files)

/** A checked backup with [records] and [files], whose streams are put aside in [staging] each time they are asked for. */
internal class ListedBackup(
    private val records: List<BackupRecord>,
    private val files: List<Pair<String, ByteArray>>,
    private val staging: File,
) : CheckedBackup {
    override val dataVersion = ShelfBackupContent.DATA_VERSION
    override val madeAt = NOW
    override val recordCount = records.size.toLong()
    override val fileCount = files.size.toLong()

    override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

    override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = files.forEach { (id, bytes) -> action(StagedFile(id, bytes)) }

    private inner class StagedFile(override val id: String, bytes: ByteArray) : CheckedFile {
        private val aside = File(staging.apply { mkdirs() }, id).apply { writeBytes(bytes) }
        override val length = bytes.size.toLong()

        override fun open(): InputStream = aside.inputStream()

        override fun moveTo(target: File) = check(aside.renameTo(target))
    }
}

/** The fields of a record made at [NOW] and changed [later] milliseconds after, or deleted then if [deleted]. */
internal fun fieldsOf(id: String, later: Long = 0, deleted: Boolean = false): RecordFields =
    RecordFields(id, NOW, NOW + later, if (deleted) NOW + later else null)

/** These bytes in hexadecimal. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** The bytes written here in hexadecimal. Spaces only separate the fields. */
internal fun String.fromHex(): ByteArray = filterNot { it == ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
