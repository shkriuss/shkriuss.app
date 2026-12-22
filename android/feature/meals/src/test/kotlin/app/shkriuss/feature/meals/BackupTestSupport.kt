package app.shkriuss.feature.meals

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoEntity
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric

/** [THE_TIME] in milliseconds since 1970 UTC: the time every record of these tests is made at. */
internal val NOW: Long = millisOf(THE_TIME)

/** Sets up the documents of the test's file picker, as files in [folder] (`TestDocuments` of `core/testing`). */
internal fun pickerDocumentsIn(folder: File) {
    TestDocuments.folder = folder
    TestDocuments.onOpen = {}
    Robolectric.setupContentProvider(TestDocuments::class.java, TestDocuments.AUTHORITY)
}

/** The app's context, with a no-backup files folder of its own in [folder]: one phone's streams, keys and staging. */
private class PhoneContext(base: Context, private val folder: File) : ContextWrapper(base) {
    override fun getNoBackupFilesDir(): File = folder.apply { mkdirs() }
}

/**
 * One phone with Meals for the tests of backup and restore: the real
 * [MealsServices], on a database in memory, with software keys and its
 * own folder for its streams and its staging, so two phones in one test
 * never share a file. Meals is on the screen and its gate is open, so
 * photos are made at once, unless the test gives its own [gateOpen]. Its
 * `id`s are random, so two phones never make the same `id`. [work] runs
 * its work off the test's thread. [syncApp] stands in for the Sync app.
 * Close it at the end of the test.
 */
internal class MealsPhone(
    folder: File,
    val clock: TestClock = clockAt(),
    work: CoroutineContext = Dispatchers.IO,
    gateOpen: Flow<Boolean> = flowOf(true),
    syncApp: SyncApp = NoSyncApp(),
) : AutoCloseable {
    /** The folder of the phone's keyset files. */
    val keysFolder = File(folder, "shk-keys")

    /** The keys of the phone, with no recovery key yet. */
    val keys: SoftwareKeysApp = cryptoIn(keysFolder)
    val database = memoryDatabase()
    val services = MealsServices(
        PhoneContext(context, File(folder, "no-backup")),
        MealsDatabase.file(PhoneContext(context, File(folder, "no-backup"))),
        database,
        clock,
        IdSource.RandomUuid,
        keys.crypto,
        gateOpen = gateOpen,
        work = work,
        zone = { ZoneOffset.UTC },
        syncApp = syncApp,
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

    /** A new photo of the form, made from [bytes] with a real key, as **Take a photo** or **Choose photos** makes it. */
    fun newPhoto(bytes: ByteArray = jpeg()): NewPhoto = runBlocking {
        when (val made = services.adds.make(TestSource(bytes)) { 0L }) {
            is PhotoAdded.Kept -> made.photo
            else -> error("The photo was not made: $made")
        }
    }

    /**
     * Saves a new meal [name] on [day], with a photo made from each of
     * [photos], as the form's Save does, a millisecond after the meal
     * before. Returns its `id`.
     */
    fun meal(name: String, vararg photos: ByteArray, day: LocalDate = DEC_16, note: String = ""): String = runBlocking {
        val made = photos.map { newPhoto(it) }
        val id = repository.addMeal(NewMeal(MealKind.at(FIVE_PAST_ONE), name, DayTime(day, FIVE_PAST_ONE), note, made))
        clock.advanceBy(1)
        id
    }

    /**
     * Saves a new meal [name] with a photo of [size] bytes for each of
     * [sizes], whose streams have the right length and hold no photo, and
     * whose keys have the right shape and open nothing: for the records
     * and the File entries, which a backup takes byte for byte. Returns
     * the `id` of the meal.
     */
    fun mealWithBlankPhotos(name: String, vararg sizes: Long): String = runBlocking {
        val blank = sizes.map { size ->
            val id = repository.reservePhotoId()
            store.folder.mkdirs()
            store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()) { (it % 251).toByte() })
            repository.keepNewPhoto(id, size, Phone.WRAPPED_KEY)
        }
        val id = repository.addMeal(NewMeal(MealKind.LUNCH, name, DayTime(DEC_16, FIVE_PAST_ONE), "", blank))
        clock.advanceBy(1)
        id
    }

    /** The photos of the meal [mealId] that are not deleted, in photo order. */
    fun photosOf(mealId: String): List<PhotoEntity> =
        runBlocking { database.photos().shownOf(mealId) }.sortedWith(compareBy({ it.record.createdAt }, { it.position }, { it.record.id }))

    /** Every meal, deleted ones too. */
    fun meals(): List<MealEntity> = runBlocking { database.meals().every() }

    /** Every photo, deleted ones too. */
    fun photos(): List<PhotoEntity> = runBlocking { database.photos().every() }

    /** The stored JPEG of the photo [row], decrypted, as **Save a copy** writes it. */
    fun read(row: PhotoEntity): ByteArray = runBlocking { services.reader.open(row.record.id).use { it.readBytes() } }

    /** The state of the photo [row]. */
    fun stateOf(row: PhotoEntity): PhotoState = runBlocking { services.reader.stateOf(row.record.id, row.size) }

    /** Stores [key] as the wrapped key of the photo [id], as damage on the disk could. */
    fun damageKey(id: String, key: ByteArray) = runBlocking {
        database.useWriterConnection { connection ->
            val hex = key.joinToString("") { "%02x".format(it) }
            connection.executeSQL("UPDATE photo SET wrappedKey = x'$hex' WHERE id = '$id'")
        }
    }

    override fun close() {
        services.scope.cancel()
        database.close()
    }
}

/** A Sync app that is not installed, which counts the pokes that reach it. */
internal class NoSyncApp : SyncApp {
    /** How many pokes reached it. */
    val pokes = AtomicInteger()

    override fun passes(): Boolean = false

    override fun state(): SyncAppAnswer = SyncAppAnswer.NotInstalled

    override fun poke(): Boolean {
        pokes.incrementAndGet()
        return true
    }

    override fun openIntent(): Intent? = null
}

/** Writes a backup of [content] into [to], with the backup keys of [keys]. Returns what the writer says it wrote. */
internal fun writeBackup(keys: SoftwareKeysApp, content: BackupContent, clock: TestClock, to: Uri): ExportResult.Written {
    val staging = File(context.cacheDir, "staging-of-another-phone").apply { mkdirs() }
    val written = runBlocking {
        Backups(context.contentResolver, keys.crypto.backups, MealsServices.APP_NAME, content, staging, clock, Dispatchers.Unconfined).export(to)
    }
    assertTrue("the backup was written: $written", written is ExportResult.Written)
    return written as ExportResult.Written
}

/**
 * What a backup of Meals could hold that this Meals would not write: the
 * [records] as they are, then a File entry for each of [files], with its
 * `id` and its bytes.
 */
internal class HandMadeContent(
    private val records: List<BackupRecord>,
    private val files: List<Pair<String, ByteArray>> = emptyList(),
    override val dataVersion: Int = MealsBackupContent.DATA_VERSION,
) : BackupContent {
    override suspend fun list(into: BackupSink) {
        records.forEach { into.record(it) }
        files.forEach { (id, bytes) -> into.file(id, bytes.size.toLong(), ByteArrayInputStream(bytes)) }
    }

    override fun checker(dataVersion: Int): BackupChecker = error("Only written, never checked")

    override suspend fun restore(from: CheckedBackup) = error("Only written, never restored")
}

/** The record fields of a record made at [NOW] and changed [later] milliseconds after, with the `id` [id]. */
internal fun fieldsOf(id: String, later: Long = 0, deletedAt: Long? = null): RecordFields = RecordFields(id, NOW, NOW + later, deletedAt)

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
