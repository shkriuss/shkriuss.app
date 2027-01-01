package app.shkriuss.feature.reminders

import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckResult
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.backup.RestoreResult
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.OlderTexts
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Reminders' records in a backup (docs/apps/reminders/spec.md, "Backup
 * contents"): the byte layout of the spec's two examples, the list of
 * every record, the restore by the rule "the newest edit wins", what a
 * restore refuses, and a whole backup written and restored through
 * `Backups` of core/backup.
 */
@RunWith(RobolectricTestRunner::class)
class RemindersBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database: RemindersDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30))
    private val ids = TestIdSource()
    private val repository = RemindersRepository(database, clock, ids, RemindersTime(clock) { UTC }, emptyBook(), work = Dispatchers.Unconfined)
    private val content = RemindersBackupContent(database, clock, ids)
    private val others = mutableListOf<RemindersDatabase>()

    @After
    fun closeTheDatabases() {
        database.close()
        others.forEach { it.close() }
    }

    private fun otherDatabase(): RemindersDatabase = memoryDatabase().also { others += it }

    /** Record fields of a backup. Their IDs are not those the repository of the test hands out. */
    private fun fields(number: Long, updatedAt: Long = 1_000 + number, deletedAt: Long? = null) =
        RecordFields(TestIdSource.idNumber(100 + number), 1_000, updatedAt, deletedAt)

    private fun row(
        title: String = "Pills",
        repeat: Int = 1,
        weekdays: Int = 0,
        day: Int = MONDAY.toEpochDay().toInt(),
        minute: Int = 540,
        fields: RecordFields = fields(1),
    ) = ReminderEntity(fields, 0, title = title, day = day, minuteOfDay = minute, repeat = repeat, weekdays = weekdays)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray = replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** What a database holds, deleted records included, without the change numbers. */
    private fun everything(of: RemindersDatabase): List<String> = runBlocking {
        of.reminders().all().map { it.copy(changeNumber = 0).toString() }.sorted()
    }

    private fun listed(): List<BackupRecord> {
        val sink = ListingSink()
        runBlocking { content.list(sink) }
        assertEquals("Reminders leaves no file out", listOf(0L), sink.leftOut)
        return sink.records
    }

    /**
     * Runs Reminders's checks of a backup ([RemindersBackupContent.checker]) over [records]
     * and [files] files, as the check of a backup does before the question.
     */
    private fun check(of: RemindersBackupContent, records: List<BackupRecord>, files: Int = 0) {
        val checks = of.checker(RemindersBackupContent.DATA_VERSION)
        records.forEach { checks.record(it) }
        repeat(files) { checks.file(TestIdSource.idNumber(900L + it), 0) }
        checks.end()
    }

    /** Restores [records], once the check of a backup took them: what a restore takes, the check takes too. */
    private fun restore(into: RemindersBackupContent, records: List<BackupRecord>, files: Int = 0) {
        check(into, records, files)
        runBlocking { into.restore(ListedBackup(records, files)) }
    }

    // The content.

    @Test
    fun theTwoExamplesOfTheSpecAreTheirBytes() {
        // "Call the bank", once, 2026-11-16 at 14:00, and "Gym", every Mon, Wed and Fri at 18:30 from 2026-11-16.
        val bank = row("Call the bank", repeat = 0, minute = 840)
        val gym = row("Gym", repeat = 2, weekdays = 0x15, minute = 1_110, fields = fields(2))

        assertEquals("00 00 00005125 00000348 000d 43616c6c207468652062616e6b".replace(" ", ""), RemindersBackupCodec.encode(bank).content.toHex())
        assertEquals("02 15 00005125 00000456 0003 47796d".replace(" ", ""), RemindersBackupCodec.encode(gym).content.toHex())
        assertEquals("reminder", RemindersBackupCodec.encode(bank).type)
        assertEquals(bank, RemindersBackupCodec.decode(RemindersBackupCodec.encode(bank)))
        assertEquals(gym, RemindersBackupCodec.decode(BackupRecord("reminder", fields(2), "02 15 00005125 00000456 0003 47796d".fromHex())))
    }

    @Test
    fun aTitleIsItsUtf8Bytes() {
        // One bell: four bytes.
        val bell = row("🔔")
        val record = RemindersBackupCodec.encode(bell)
        assertEquals(12 + 4, record.content.size)
        assertEquals("0004f09f9494", record.content.copyOfRange(10, 16).toHex())
        assertEquals(bell, RemindersBackupCodec.decode(record))

        // 200 of them: 800 bytes, the most a title can take.
        val longest = row("🔔".repeat(200))
        assertEquals(12 + 800, RemindersBackupCodec.encode(longest).content.size)
        assertEquals(longest, RemindersBackupCodec.decode(RemindersBackupCodec.encode(longest)))
    }

    // Writing.

    @Test
    fun theBackupListsEveryReminderDeletedOnesTooEachOnce() = runBlocking {
        val kept = repository.add("Pills", pills())!!
        val deleted = repository.add("Gym", gym())!!
        repository.delete(listOf(deleted.id))

        val records = listed()

        assertEquals(listOf("reminder", "reminder"), records.map { it.type })
        val deletedRecord = records.single { it.fields.id == deleted.id }
        assertTrue("a deleted reminder keeps its marker", deletedRecord.fields.deletedAt != null)
        assertEquals("and its full content", 12 + 3, deletedRecord.content.size)
        assertEquals(database.reminders().find(kept.id)!!.record, records.single { it.fields.id == kept.id }.fields)
        assertEquals(1, content.dataVersion)
    }

    // Reading.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatTheBackupHolds() = runBlocking {
        repository.add("Pills", pills())
        repository.delete(listOf(repository.add("Gym", gym())!!.id))
        repository.add("Call the bank", CALL_THE_BANK)
        val other = otherDatabase()

        restore(RemindersBackupContent(other, clock, TestIdSource()), listed())

        assertEquals(everything(database), everything(other))
    }

    @Test
    fun theNewestEditWinsAndTheSameBackupTwiceChangesNothing() = runBlocking {
        val pills = repository.add("Pills", pills())!!
        val backup = listed()
        clock.advanceBy(60_000)
        repository.change(pills.id, "Vitamins", pills())
        val newer = everything(database)

        restore(content, backup)
        assertEquals("the edit after the backup is newer, so it stays", newer, everything(database))

        val other = otherDatabase()
        val otherContent = RemindersBackupContent(other, clock, TestIdSource())
        restore(otherContent, backup)
        val once = runBlocking { other.reminders().all() }
        restore(otherContent, backup)
        assertEquals("nothing is written the second time", once, runBlocking { other.reminders().all() })
    }

    @Test
    fun afterTheRestoreItHandsOnTheRemindersItTookAndOnlyThose() = runBlocking {
        val kept = repository.add("Kept", pills())!!
        val changed = repository.add("Changed", pills())!!
        val backup = listed()
        val stored = backup.first { it.fields.id == changed.id }
        val newer = BackupRecord(stored.type, stored.fields.copy(updatedAt = stored.fields.updatedAt + 60_000), stored.content)
        val gone = RemindersBackupCodec.encode(row(title = "Gone", fields = fields(1, deletedAt = 5_000)))
        val handed = mutableListOf<List<ReminderEntity>>()

        restore(RemindersBackupContent(database, clock, ids) { write -> handed += write() }, backup.map { if (it == stored) newer else it } + gone)

        // "Kept" has the same updatedAt as the backup, so it is not taken. A newer edit and a new record are, deleted or not.
        assertEquals("handed on once, by the transaction", 1, handed.size)
        val handedIds = handed.single().map { it.record.id }
        assertEquals(setOf(changed.id, gone.fields.id), handedIds.toSet())
        assertTrue(kept.id !in handedIds)
        assertTrue("each as it was written, so a deleted one says so", handed.single().single { it.record.id == gone.fields.id }.record.deletedAt != null)
    }

    @Test
    fun aRestoreThatIsRefusedHandsOnNothing() {
        val handed = mutableListOf<List<ReminderEntity>>()
        val refusing = RemindersBackupContent(database, clock, ids) { write -> handed += write() }
        val good = RemindersBackupCodec.encode(row())

        assertThrows(UnreadableBackupException::class.java) {
            runBlocking { refusing.restore(ListedBackup(listOf(good, BackupRecord("task", fields(2), good.content)), 0)) }
        }

        assertEquals(emptyList<List<ReminderEntity>>(), handed)
    }

    @Test
    fun aRecordOfAnotherTypeStopsTheRestoreAndNothingChanges() {
        val good = RemindersBackupCodec.encode(row())
        assertRefused(listOf(good, BackupRecord("task", fields(2), good.content)))
    }

    @Test
    fun aContentOfAnotherLengthStopsTheRestore() {
        val good = RemindersBackupCodec.encode(row())
        listOf(
            good.content + 0,
            good.content.copyOf(good.content.size - 1),
            good.content.copyOf(11),
            ByteArray(0),
        ).forEach { assertRefused(listOf(BackupRecord("reminder", good.fields, it))) }
    }

    @Test
    fun aValueOutsideItsLimitsStopsTheRestore() {
        listOf(
            row(repeat = 5),
            row(repeat = -1),
            row(day = -1),
            row(day = ReminderLimits.DAYS.last + 1),
            row(minute = -1),
            row(minute = 1_440),
            row(repeat = 2, weekdays = 0),
            row(repeat = 2, weekdays = 128),
            row(repeat = 1, weekdays = 1),
            row(repeat = 0, weekdays = 0x15),
        ).forEach { assertRefused(listOf(RemindersBackupCodec.encode(it))) }
    }

    @Test
    fun aTitleOutsideItsLimitsStopsTheRestore() {
        listOf("Two\nlines", " Two\nlines", "x".repeat(201))
            .forEach { assertRefused(listOf(RemindersBackupCodec.encode(row(title = it)))) }
    }

    @Test
    fun aTitleThatIsNotUtf8StopsTheRestore() {
        // n = 2, then a lone continuation byte and a byte that never occurs in UTF-8.
        listOf("01 00 00005125 0000021c 0002 80ff", "01 00 00005125 0000021c 0003 eda080").forEach { hex ->
            assertRefused(listOf(BackupRecord("reminder", fields(1), hex.fromHex())))
        }
    }

    @Test
    fun theFirstAndTheLastDayAreRestored() = runBlocking {
        restore(content, listOf(RemindersBackupCodec.encode(row(day = 0)), RemindersBackupCodec.encode(row(day = ReminderLimits.DAYS.last, fields = fields(2)))))

        assertEquals(listOf(0, ReminderLimits.DAYS.last), database.reminders().all().map { it.day }.sorted())
    }

    @Test
    fun aRecordTimeThatNoRecordCanHoldStopsTheRestore() {
        val id = TestIdSource.idNumber(101)
        listOf(
            RecordFields(id, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = Long.MAX_VALUE),
        ).forEach { assertRefused(listOf(RemindersBackupCodec.encode(row(fields = it)))) }
    }

    @Test
    fun remindersThatAnOlderVersionStampedOutsideTheLimitsAreRepairedSoTheBackupCanBeUsed() = runBlocking {
        val (early, late, deleted, kept) = listOf(fields(1), fields(2), fields(3, deletedAt = 1_500), fields(4))
        val writer = RecordWriter(database, database.reminders(), clock, TestIdSource())
        writer.takeFromBackup(row(fields = early))
        writer.takeFromBackup(row(title = "Gym", fields = late))
        writer.takeFromBackup(row(title = "Bank", fields = deleted))
        writer.takeFromBackup(row(title = "Tea", fields = kept))
        val last = RecordTimes.LAST_MILLIS
        // What Reminders 1.0.1 could store while the clock was before 1970 or past the year 9999.
        database.useWriterConnection {
            it.executeSQL("UPDATE reminder SET createdAt = -60000, updatedAt = -60000 WHERE id = '${early.id}'")
            it.executeSQL("UPDATE reminder SET updatedAt = ${Long.MAX_VALUE} WHERE id = '${late.id}'")
            it.executeSQL("UPDATE reminder SET updatedAt = ${last + 1}, deletedAt = ${last + 1} WHERE id = '${deleted.id}'")
        }
        assertThrows("the backup cannot be used", UnreadableBackupException::class.java) { check(content, listed()) }
        val keptBefore = database.reminders().find(kept.id)

        assertEquals(3, repository.repairRecordsOutsideLimits())

        val stored = database.reminders().all().associateBy { it.record.id }
        assertEquals(RecordFields(early.id, 0, 0, null), stored.getValue(early.id).record)
        val now = clock.nowMillis
        assertEquals("a time past the year 9999 becomes now", RecordFields(late.id, 1_000, now, null), stored.getValue(late.id).record)
        assertEquals(RecordFields(deleted.id, 1_000, now, now), stored.getValue(deleted.id).record)
        assertEquals("a reminder within the limits is left alone", keptBefore, stored.getValue(kept.id))
        assertEquals("nothing else changes", row(fields = RecordFields(early.id, 0, 0, null)), stored.getValue(early.id).copy(changeNumber = 0))
        assertEquals("new change numbers, so sync sends them", listOf(5L, 6L, 7L), listOf(early, late, deleted).map { stored.getValue(it.id).changeNumber })
        assertEquals("no entry moves", emptyMap<String, ReminderEntry>(), repository.entries.value)

        val other = otherDatabase()
        restore(RemindersBackupContent(other, clock, TestIdSource()), listed())
        assertEquals(everything(database), everything(other))

        assertEquals("nothing is left to repair", 0, repository.repairRecordsOutsideLimits())
    }

    @Test
    fun titlesThatAnOlderVersionStoredOutsideTheLimitsAreRepairedSoTheBackupCanBeUsed() = runBlocking {
        val (spaced, empty, deleted, kept) = listOf(fields(1), fields(2), fields(3, updatedAt = 1_500, deletedAt = 1_500), fields(4))
        val writer = RecordWriter(database, database.reminders(), clock, TestIdSource())
        listOf(spaced, empty, deleted).forEach { writer.takeFromBackup(row(fields = it)) }
        writer.takeFromBackup(row(title = "\uFEFFTea\u0001 \uFEFF", fields = kept))
        // What SQLite made of "U+FEFF Gym" and of a lone U+FEFF.
        olderTitle(spaced.id, " Gym")
        olderTitle(empty.id, "")
        olderTitle(deleted.id, "\u3000Bank")
        val keptBefore = database.reminders().find(kept.id)

        assertEquals(3, repository.repairRecordsOutsideLimits())

        val stored = database.reminders().all().associateBy { it.record.id }
        assertEquals(listOf("Gym", "?", "Bank"), listOf(spaced, empty, deleted).map { stored.getValue(it.id).title })
        assertEquals("the edit times stay, so a later edit elsewhere wins", listOf(spaced, empty, deleted), listOf(spaced, empty, deleted).map { stored.getValue(it.id).record })
        assertEquals("new change numbers, so sync sends them", setOf(5L, 6L, 7L), setOf(spaced, empty, deleted).map { stored.getValue(it.id).changeNumber }.toSet())
        assertEquals("a title within the limits is left alone", keptBefore, stored.getValue(kept.id))
        val other = otherDatabase()
        restore(RemindersBackupContent(other, clock, TestIdSource()), listed())
        assertEquals(everything(database), everything(other))
        assertEquals("nothing is left to repair", 0, repository.repairRecordsOutsideLimits())
    }

    @Test
    fun everyTitleThatAnOlderVersionCouldStoreIsWithinTheLimitsAfterTheRepair() = runBlocking {
        val typed = OlderTexts.typed(300).map { TitleRules.clean(TitleRules.oneLine(it)) }.filter { TitleRules.isStored(it) }
        val writer = RecordWriter(database, database.reminders(), clock, TestIdSource())
        OlderTexts.stored(typed).forEachIndexed { index, title ->
            val fields = fields(1_000L + index)
            writer.takeFromBackup(row(fields = fields))
            olderTitle(fields.id, title)
        }
        val broken = database.reminders().all().count { !TitleRules.isStored(it.title) }
        assertTrue("$broken of ${typed.size} are outside the limits", broken > typed.size / 4)

        assertEquals(broken, repository.repairRecordsOutsideLimits())

        assertEquals(emptyList<String>(), database.reminders().all().map { it.title }.filterNot { TitleRules.isStored(it) })
    }

    @Test
    fun aTitleThatStartsWithAnInvisibleCharacterIsStoredAsTypedAndItsBackupCanBeUsed() = runBlocking {
        val titles = listOf("\uFEFF Gym", "\uFEFF", "\uFFFE Gym")
        titles.forEach { repository.add(it, Schedule(Repeat.ONCE, MONDAY, 600)) }

        assertEquals(titles, database.reminders().all().map { it.title })
        check(content, listed())
    }

    @Test
    fun aBackupThatAnOlderVersionMadeWithSuchATitleIsRestoredWithTheTitleCleaned() = runBlocking {
        val titles = mapOf(1L to " Gym", 2L to "", 3L to "\u3000Bank\u00A0", 4L to "Tea")
        val records = titles.map { (number, title) -> RemindersBackupCodec.encode(row(title = title, fields = fields(number))) }
        check(content, records)

        restore(content, records)

        assertEquals(listOf("Gym", "?", "Bank", "Tea"), database.reminders().all().sortedBy { it.record.updatedAt }.map { it.title })
        assertEquals("the edit times stay", titles.keys.map { fields(it) }, database.reminders().all().map { it.record }.sortedBy { it.updatedAt })
        records.take(3).forEach { record ->
            assertThrows("sync takes it as it is, or not at all", UnreadableBackupException::class.java) { RemindersBackupCodec.decode(record) }
        }
    }

    private suspend fun olderTitle(id: String, title: String) =
        database.useWriterConnection { it.executeSQL("UPDATE reminder SET title = ${OlderTexts.sql(title)} WHERE id = '$id'") }

    @Test
    fun aRecordWhoseOwnIdIsNotAVersion4UuidStopsTheRestore() {
        // A version 1 UUID, one with the variant bits of another variant, and one in upper case.
        listOf("0f8fad5b-d9cb-169f-a165-70867728950e", "0f8fad5b-d9cb-469f-7165-70867728950e", "0F8FAD5B-D9CB-469F-A165-70867728950E")
            .forEach { assertRefused(listOf(RemindersBackupCodec.encode(row(fields = RecordFields(it, 1_000, 1_001, null))))) }
    }

    @Test
    fun aReminderThatIsThereTwiceStopsTheRestore() {
        val live = RemindersBackupCodec.encode(row())
        // The same ID again, with a newer deletion: the question counted one reminder, and the restore would end with none.
        val deleted = RemindersBackupCodec.encode(row(fields = fields(1, updatedAt = 5_000, deletedAt = 5_000)))
        assertRefused(listOf(live, deleted))
    }

    @Test
    fun aFileStopsTheRestore() {
        assertRefused(listOf(RemindersBackupCodec.encode(row())), files = 1)
    }

    @Test
    fun anotherDataVersionStopsTheRestore() {
        val backup = object : CheckedBackup by ListedBackup(listOf(RemindersBackupCodec.encode(row())), 0) {
            override val dataVersion = 2
        }
        assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(backup) } }
        assertThrows("the check refuses it too", UnreadableBackupException::class.java) { content.checker(2) }
    }

    /** The check of a backup and the restore both fail with [UnreadableBackupException], and the database is as it was. */
    private fun assertRefused(records: List<BackupRecord>, files: Int = 0) {
        runBlocking { repository.add("Already here", pills()) }
        val before = everything(database)
        assertThrows("the check refuses it", UnreadableBackupException::class.java) { check(content, records, files) }
        assertThrows("the restore refuses it", UnreadableBackupException::class.java) {
            runBlocking { content.restore(ListedBackup(records, files)) }
        }
        assertEquals("nothing changed", before, everything(database))
    }

    // A whole backup through core/backup.

    @Test
    fun aBackupWrittenByOneAppIsRestoredOnAnotherWithTheSameRecoveryKey() = runBlocking {
        repository.add("Pills", pills())
        repository.add("Gym", gym())
        TestDocuments.folder = temporary.newFolder()
        TestDocuments.onOpen = {}
        Robolectric.setupContentProvider(TestDocuments::class.java, TestDocuments.AUTHORITY)
        val document: Uri = TestDocuments.uri("reminders-2026-11-16.shkbackup")
        val keys = SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME)
        val recoveryKey = keys.crypto.setup.createRecoveryKey().also { keys.crypto.setup.storeDerivedKeys(it) }

        val written = backupsOf(keys, content).export(document)
        assertEquals(ExportResult.Written(records = 2, files = 0, filesLeftOut = 0, notDeleted = mapOf("reminder" to 2L), madeAt = clock.nowMillis()), written)

        val newPhone = SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME).also { it.crypto.setup.storeDerivedKeys(recoveryKey) }
        val other = otherDatabase()
        val onTheNewPhone = backupsOf(newPhone, RemindersBackupContent(other, clock, TestIdSource()))
        val shown = (onTheNewPhone.check(document) as CheckResult.Good).backup
        val restored = onTheNewPhone.restore(document, shown)
        assertTrue(restored is RestoreResult.Restored)
        assertEquals(everything(database), everything(other))
    }

    private fun backupsOf(keys: SoftwareKeysApp, content: RemindersBackupContent) =
        Backups(context.contentResolver, keys.crypto.backups, RemindersServices.APP_NAME, content, temporary.newFolder(), clock, Dispatchers.IO)

    /** Collects what Reminders lists into a backup. */
    private class ListingSink : BackupSink {
        val records = mutableListOf<BackupRecord>()
        val leftOut = mutableListOf<Long>()

        override suspend fun record(record: BackupRecord) {
            records += record
        }

        override suspend fun file(id: String, length: Long, content: InputStream) = error("Reminders lists no files")

        override fun filesLeftOut(count: Long) {
            leftOut += count
        }
    }

    /** A checked backup that holds [records] and, as far as its counts say, [files] files. */
    private class ListedBackup(private val records: List<BackupRecord>, private val files: Int) : CheckedBackup {
        override val dataVersion = 1
        override val madeAt = 0L
        override val recordCount = records.size.toLong()
        override val fileCount = files.toLong()

        override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

        override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = Unit
    }
}
