package app.shkriuss.feature.budget

import android.net.Uri
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric

/** Sets up the documents of the test's file picker, as files in [folder] (`TestDocuments` of `core/testing`). */
internal fun pickerDocumentsIn(folder: File) {
    TestDocuments.folder = folder
    TestDocuments.onOpen = {}
    Robolectric.setupContentProvider(TestDocuments::class.java, TestDocuments.AUTHORITY)
}

/**
 * Another phone with Budget, set up with the keys of [crypto], on a
 * database of its own and the same [clock]. Its records have other IDs
 * than those of the test's phone. Close it at the end of the test.
 */
internal class AnotherPhone(private val crypto: ShkCrypto, private val clock: TestClock) : AutoCloseable {
    private val database = memoryDatabase()

    /** The categories, entries, limits and settings of the other phone. */
    val repository = BudgetRepository(database, clock, IdSource.RandomUuid, checkpoint = { true }, defaultCurrency = { "GEL" })

    /** Adds an entry of spending in GEL, as the form does. */
    fun add(note: String, minor: Long, categoryId: String = NO_CATEGORY): Entry =
        checkNotNull(runBlocking { repository.addEntry(NewEntry(Kind.SPENDING, gel(minor), categoryId, DEC_16, note)) })

    /** Adds a category of spending, as **New category** does. */
    fun addCategory(name: String): Category = checkNotNull(runBlocking { repository.addCategory(name, Kind.SPENDING) })

    /** Writes a backup of everything it has into the document [to]. */
    fun writeBackup(to: Uri) =
        writeBackup(crypto, BudgetServices.APP_NAME, BudgetBackupContent(database, clock, IdSource.RandomUuid), clock, to)

    override fun close() = database.close()
}

/** Writes a backup of [content] into [to], with the backup keys of [crypto] for the app [appName]. */
internal fun writeBackup(crypto: ShkCrypto, appName: AppName, content: BackupContent, clock: TestClock, to: Uri) {
    val staging = File(context.cacheDir, "staging-of-another-phone").apply { mkdirs() }
    val written = runBlocking {
        Backups(context.contentResolver, crypto.backups, appName, content, staging, clock, Dispatchers.Unconfined).export(to)
    }
    assertTrue("the other phone wrote its backup: $written", written is ExportResult.Written)
}

/** What an app lists into a backup that Budget does not know: [records] of its own types, with data version [dataVersion]. */
internal class OtherContent(override val dataVersion: Int, private val records: List<BackupRecord>) : BackupContent {
    override suspend fun list(into: BackupSink) = records.forEach { into.record(it) }

    override fun checker(dataVersion: Int): BackupChecker = error("Only written, never checked")

    override suspend fun restore(from: CheckedBackup) = error("Only written, never restored")
}

/** A record of the type [type] that is not deleted, with the ID of record [number]. */
internal fun otherRecord(type: String, number: Long): BackupRecord =
    BackupRecord(type, RecordFields("00000000-0000-4000-8000-%012x".format(0xabc000 + number), 1_000, 2_000, null), ByteArray(4))

/** Collects what Budget lists into a backup. */
internal class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** Each count of files left out that was given. */
    val leftOut = mutableListOf<Long>()

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) = error("Budget lists no files")

    override fun filesLeftOut(count: Long) {
        leftOut += count
    }
}

/** A checked backup that holds [records] and, as far as its counts say, [files] files. */
internal class ListedBackup(private val records: List<BackupRecord>, private val files: Int) : CheckedBackup {
    override val dataVersion = BudgetBackupContent.DATA_VERSION
    override val madeAt = 0L
    override val recordCount = records.size.toLong()
    override val fileCount = files.toLong()

    override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

    override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = Unit
}
