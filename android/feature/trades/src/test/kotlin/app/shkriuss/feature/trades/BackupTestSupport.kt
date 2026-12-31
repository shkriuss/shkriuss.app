package app.shkriuss.feature.trades

import android.net.Uri
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.trades.data.TradesDatabase
import java.io.InputStream
import kotlinx.coroutines.runBlocking

/** Every record of this database, deleted ones too, without the change numbers, which are only this phone's own. */
internal fun TradesDatabase.everything(): Set<Record<*>> =
    (trades().all().map { it.copy(changeNumber = 0) } + fills().all().map { it.copy(changeNumber = 0) } + settings().all().map { it.copy(changeNumber = 0) })
        .toSet()

/** Writes a backup of this phone with the keys of [crypto] into the document [to], as `Trades` on that phone would. */
internal fun TradesParts.writeBackup(crypto: ShkCrypto, to: Uri) = writeBackup(crypto, TradesServices.APP_NAME, backupContent(), clock, to)

/** The records of this phone in a backup, with the sweep that comes after a restore. */
internal fun TradesParts.backupContent(): TradesBackupContent =
    TradesBackupContent(database, clock, ids, afterRestore = { repository.sweep() })

/** Collects what Trades lists into a backup. */
internal class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** Each count of files left out that was given. */
    val leftOut = mutableListOf<Long>()

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) = error("Trades lists no files")

    override fun filesLeftOut(count: Long) {
        leftOut += count
    }
}

/** What [TradesBackupContent.list] gives. */
internal fun TradesBackupContent.listed(): List<BackupRecord> = ListingSink().also { runBlocking { list(it) } }.records

/** A checked backup that holds [records] and, as far as its counts say, [files] files. */
internal class ListedBackup(
    private val records: List<BackupRecord>,
    files: Int = 0,
    override val dataVersion: Int = TradesBackupContent.DATA_VERSION,
    /** Runs before each record is read, with how many came before it. */
    private val before: (Int) -> Unit = {},
) : CheckedBackup {
    override val madeAt = 0L
    override val recordCount = records.size.toLong()
    override val fileCount = files.toLong()

    override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEachIndexed { index, record ->
        before(index)
        action(record)
    }

    override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = Unit
}

/** These bytes in hexadecimal. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** The bytes written here in hexadecimal. Spaces only separate the fields. */
internal fun String.fromHex(): ByteArray = filterNot { it == ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** Record fields that are not deleted, with times that no test compares. */
internal fun fieldsOf(id: String): RecordFields = RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = null)
