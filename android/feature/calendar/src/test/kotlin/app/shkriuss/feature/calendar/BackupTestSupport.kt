package app.shkriuss.feature.calendar

import android.net.Uri
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Record
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.io.InputStream
import kotlinx.coroutines.runBlocking

/** Every record of this database, deleted ones too, without the change numbers, which are only this phone's own. */
internal fun CalendarDatabase.everything(): Set<Record<*>> = runBlocking {
    (calendars().every() + events().every() + occurrences().every() + settings().every()).mapTo(HashSet()) { it.withoutChangeNumber() }
}

/** This record with the change number 0, as a backup gives it. */
internal fun <T : Record<T>> Record<T>.withoutChangeNumber(): Record<*> = withRecord(record, 0)

/** Writes a backup of this phone with the keys of [crypto] into the document [to], as Calendar on that phone would. */
internal fun CalendarParts.writeBackup(crypto: ShkCrypto, to: Uri) = writeBackup(crypto, CalendarServices.APP_NAME, backupContent(), clock, to)

/** The records of this phone in a backup, with the sweep that comes after a restore, and with no reminders. */
internal fun CalendarParts.backupContent(): CalendarBackupContent = CalendarBackupContent(database, clock, ids) { write ->
    write()
    repository.sweep()
}

/** Collects what Calendar lists into a backup. */
internal class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** Each count of files left out that was given. */
    val leftOut = mutableListOf<Long>()

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) = error("Calendar lists no files")

    override fun filesLeftOut(count: Long) {
        leftOut += count
    }
}

/** What [CalendarBackupContent.list] gives. */
internal fun CalendarBackupContent.listed(): List<BackupRecord> = ListingSink().also { runBlocking { list(it) } }.records

/** A checked backup that holds [records] and, as far as its counts say, [files] files. */
internal class ListedBackup(
    private val records: List<BackupRecord>,
    files: Int = 0,
    override val dataVersion: Int = CalendarBackupContent.DATA_VERSION,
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

/** These rows as the records of a backup. */
internal fun encoded(vararg rows: Record<*>): List<BackupRecord> = rows.map(CalendarBackupCodec::encode)

/** These bytes in hexadecimal. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** The bytes written here in hexadecimal. Spaces only separate the fields. */
internal fun String.fromHex(): ByteArray = filterNot { it == ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
