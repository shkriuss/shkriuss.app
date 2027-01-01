package app.shkriuss.feature.tasks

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
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tasks' records in a backup (docs/apps/tasks/spec.md, "Backup
 * contents"): the byte layout of the spec's example, the list of every
 * record, the restore by the rule "the newest edit wins", what a restore
 * refuses, and a whole backup written and restored through `Backups` of
 * core/backup.
 */
@RunWith(RobolectricTestRunner::class)
class TasksBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database: TasksDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30))
    private val ids = TestIdSource()
    private val repository = TasksRepository(database, clock, ids, TasksTime(clock) { UTC }, emptyBook(), work = Dispatchers.Unconfined)
    private val content = TasksBackupContent(database, clock, ids)
    private val others = mutableListOf<TasksDatabase>()

    @After
    fun closeTheDatabases() {
        database.close()
        others.forEach { it.close() }
    }

    private fun otherDatabase(): TasksDatabase = memoryDatabase().also { others += it }

    /** Record fields of a backup. Their IDs are not those the repository of the test hands out. */
    private fun fields(number: Long, updatedAt: Long = 1_000 + number, deletedAt: Long? = null) =
        RecordFields(TestIdSource.idNumber(100 + number), 1_000, updatedAt, deletedAt)

    private fun listRow(name: String = "Home", fields: RecordFields = fields(50)) = TaskListEntity(fields, 0, name)

    /** By default "Pills": every day from Monday, due Monday at 09:00, in Inbox, open. */
    private fun taskRow(
        title: String = "Pills",
        listId: String = INBOX,
        dueDay: Int? = MONDAY_DAY,
        repeat: Int = Repeat.DAILY.code,
        weekdays: Int = Weekdays.NONE,
        repeatFrom: Int? = MONDAY_DAY,
        remindMinute: Int? = 540,
        doneAt: Long? = null,
        fields: RecordFields = fields(1),
    ) = TaskEntity(fields, 0, listId, title, dueDay, repeat, weekdays, repeatFrom, remindMinute, doneAt)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray = replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** What a database holds, deleted records included, without the change numbers. */
    private fun everything(of: TasksDatabase): List<String> = runBlocking {
        of.lists().all().map { it.copy(changeNumber = 0).toString() } + of.tasks().all().map { it.copy(changeNumber = 0).toString() }
    }.sorted()

    private fun listed(): List<BackupRecord> {
        val sink = ListingSink()
        runBlocking { content.list(sink) }
        assertEquals("Tasks leaves no file out", listOf(0L), sink.leftOut)
        return sink.records
    }

    /**
     * Runs Tasks's checks of a backup ([TasksBackupContent.checker]) over [records]
     * and [files] files, as the check of a backup does before the question.
     */
    private fun check(of: TasksBackupContent, records: List<BackupRecord>, files: Int = 0) {
        val checks = of.checker(TasksBackupContent.DATA_VERSION)
        records.forEach { checks.record(it) }
        repeat(files) { checks.file(TestIdSource.idNumber(900L + it), 0) }
        checks.end()
    }

    /** Restores [records], once the check of a backup took them: what a restore takes, the check takes too. */
    private fun restore(into: TasksBackupContent, records: List<BackupRecord>, files: Int = 0) {
        check(into, records, files)
        runBlocking { into.restore(ListedBackup(records, files)) }
    }

    // The content.

    @Test
    fun theExampleOfTheSpecIsItsBytes() {
        // "Home", and "Call the bank" in Inbox, due 2026-11-16, no reminder, done at 14:05 in Tbilisi.
        val home = listRow("Home")
        val doneAt = monday(14, 5).atZone(TBILISI).toInstant().toEpochMilli()
        val bank = taskRow("Call the bank", repeat = 0, repeatFrom = null, remindMinute = null, doneAt = doneAt)
        val bankHex = "00000000000000000000000000000000 00 00 00005125 ffffffff ffffffff 000001a1e3d130e0 000d 43616c6c207468652062616e6b"

        assertEquals("0004486f6d65", TasksBackupCodec.encode(home).content.toHex())
        assertEquals(bankHex.replace(" ", ""), TasksBackupCodec.encode(bank).content.toHex())
        assertEquals("task_list", TasksBackupCodec.encode(home).type)
        assertEquals("task", TasksBackupCodec.encode(bank).type)
        assertEquals(home, TasksBackupCodec.decodeList(BackupRecord("task_list", home.record, "0004 486f6d65".fromHex())))
        assertEquals(bank, TasksBackupCodec.decodeTask(BackupRecord("task", bank.record, bankHex.fromHex())))
    }

    @Test
    fun aListIdIsTheSixteenBytesOfItsUuidAndEveryValueGoesBothWays() {
        val listId = "0f8fad5b-d9cb-469f-a165-70867728950e"
        // "Gym", every Mon, Wed and Fri from Monday, due Wednesday at 18:30, in a list.
        val gym = taskRow("Gym", listId, MONDAY_DAY + 2, Repeat.WEEKLY.code, 0x15, MONDAY_DAY, 1_110)
        val record = TasksBackupCodec.encode(gym)

        assertEquals("0f8fad5bd9cb469fa16570867728950e 02 15 00005127 00005125 00000456 ffffffffffffffff 0003 47796d".replace(" ", ""), record.content.toHex())
        assertEquals(gym, TasksBackupCodec.decodeTask(record))
    }

    @Test
    fun aNameAndATitleAreTheirUtf8Bytes() {
        // One bell: four bytes.
        val bell = taskRow("🔔")
        val record = TasksBackupCodec.encode(bell)
        assertEquals(40 + 4, record.content.size)
        assertEquals("0004f09f9494", record.content.copyOfRange(38, 44).toHex())
        assertEquals(bell, TasksBackupCodec.decodeTask(record))

        // 200 of them: 800 bytes, the most a title can take. 60 for a name: 240 bytes.
        val longest = taskRow("🔔".repeat(200))
        assertEquals(40 + 800, TasksBackupCodec.encode(longest).content.size)
        assertEquals(longest, TasksBackupCodec.decodeTask(TasksBackupCodec.encode(longest)))
        val longestName = listRow("🔔".repeat(60))
        assertEquals(2 + 240, TasksBackupCodec.encode(longestName).content.size)
        assertEquals(longestName, TasksBackupCodec.decodeList(TasksBackupCodec.encode(longestName)))
    }

    // Writing.

    @Test
    fun theBackupListsEveryListAndTaskDeletedOnesTooEachOnce() = runBlocking {
        val home = repository.addList("Home")!!
        val old = repository.addList("Old")!!
        val kept = repository.addTask(NewTask("Pills", home.id, Due(MONDAY, PILLS, 540)))!!
        val deleted = repository.addTask(NewTask("Gym", INBOX, null))!!
        repository.deleteTask(deleted.id)
        repository.deleteListWithItsTasks(old.id)

        val records = listed()

        assertEquals(listOf("task_list", "task_list", "task", "task"), records.map { it.type })
        val deletedRecord = records.single { it.fields.id == deleted.id }
        assertTrue("a deleted task keeps its marker", deletedRecord.fields.deletedAt != null)
        assertEquals("and its full content", 40 + 3, deletedRecord.content.size)
        assertTrue("a deleted list keeps its marker", records.single { it.fields.id == old.id }.fields.deletedAt != null)
        assertEquals(database.tasks().find(kept.id)!!.record, records.single { it.fields.id == kept.id }.fields)
        assertEquals(1, content.dataVersion)
    }

    // Reading.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatTheBackupHolds() = runBlocking {
        val home = repository.addList("Home")!!
        repository.addTask(NewTask("Pills", home.id, Due(MONDAY, PILLS, 540)))
        repository.deleteTask(repository.addTask(NewTask("Gym", INBOX, Due(day(2), GYM, 1_110)))!!.id)
        repository.addTask(NewTask("Call the bank", INBOX, Due(MONDAY)))!!.also { repository.tick(it.id, MONDAY, Repeat.ONCE) }
        repository.deleteListWithItsTasks(repository.addList("Old")!!.id)
        val other = otherDatabase()

        restore(TasksBackupContent(other, clock, TestIdSource()), listed())

        assertEquals(everything(database), everything(other))
    }

    @Test
    fun theNewestEditWinsAndTheSameBackupTwiceChangesNothing() = runBlocking {
        val home = repository.addList("Home")!!
        val pills = repository.addTask(NewTask("Pills", INBOX, null))!!
        val backup = listed()
        clock.advanceBy(60_000)
        repository.changeTask(pills.id, TaskEdit(title = "Vitamins"))
        repository.renameList(home.id, "House")
        val newer = everything(database)

        restore(content, backup)
        assertEquals("the edits after the backup are newer, so they stay", newer, everything(database))

        val other = otherDatabase()
        val otherContent = TasksBackupContent(other, clock, TestIdSource())
        restore(otherContent, backup)
        val once = everything(other)
        val numbers = runBlocking { other.tasks().all().map { it.changeNumber } + other.lists().all().map { it.changeNumber } }
        restore(otherContent, backup)
        assertEquals("nothing is written the second time", once, everything(other))
        assertEquals(numbers, runBlocking { other.tasks().all().map { it.changeNumber } + other.lists().all().map { it.changeNumber } })
    }

    @Test
    fun aTaskWhoseListIsNotInTheBackupIsTakenAndShowsInInbox() = runBlocking {
        // Only a restore, or later sync, makes such a task (spec, "Data", point 2).
        val gone = "0f8fad5b-d9cb-469f-a165-70867728950e"

        restore(content, listOf(TasksBackupCodec.encode(taskRow(listId = gone))))

        assertEquals("its listId stays as it is", gone, database.tasks().all().single().listId)
    }

    @Test
    fun afterTheRestoreItHandsOnTheTasksItTookAndOnlyThose() = runBlocking {
        repository.addList("Home")
        val kept = repository.addTask(NewTask("Kept", INBOX, null))!!
        val changed = repository.addTask(NewTask("Changed", INBOX, null))!!
        val backup = listed()
        val stored = backup.first { it.fields.id == changed.id }
        val newer = BackupRecord(stored.type, stored.fields.copy(updatedAt = stored.fields.updatedAt + 60_000), stored.content)
        val gone = TasksBackupCodec.encode(taskRow(title = "Gone", fields = fields(1, deletedAt = 5_000)))
        val newList = TasksBackupCodec.encode(listRow("Work"))
        val handed = mutableListOf<List<TaskEntity>>()

        restore(TasksBackupContent(database, clock, ids) { write -> handed += write() }, backup.map { if (it == stored) newer else it } + gone + newList)

        // "Kept" has the same updatedAt as the backup, so it is not taken. A newer edit and a new task are, deleted or not.
        // A list is no task: it is taken, and not handed on.
        assertEquals("handed on once, by the transaction", 1, handed.size)
        val handedIds = handed.single().map { it.record.id }
        assertEquals(setOf(changed.id, gone.fields.id), handedIds.toSet())
        assertTrue(kept.id !in handedIds)
        assertTrue("each as it was written, so a deleted one says so", handed.single().single { it.record.id == gone.fields.id }.record.deletedAt != null)
        assertEquals(listOf("Home", "Work"), database.lists().all().map { it.name }.sorted())
    }

    @Test
    fun aRestoreThatIsRefusedHandsOnNothing() {
        val handed = mutableListOf<List<TaskEntity>>()
        val refusing = TasksBackupContent(database, clock, ids) { write -> handed += write() }
        val good = TasksBackupCodec.encode(taskRow())

        assertThrows(UnreadableBackupException::class.java) {
            runBlocking { refusing.restore(ListedBackup(listOf(good, BackupRecord("reminder", fields(2), good.content)), 0)) }
        }

        assertEquals(emptyList<List<TaskEntity>>(), handed)
    }

    @Test
    fun aRecordOfAnotherTypeStopsTheRestoreAndNothingChanges() {
        val good = TasksBackupCodec.encode(taskRow())
        assertRefused(listOf(good, BackupRecord("reminder", fields(2), good.content)))
    }

    @Test
    fun aContentOfAnotherLengthStopsTheRestore() {
        val task = TasksBackupCodec.encode(taskRow())
        listOf(
            task.content + 0,
            task.content.copyOf(task.content.size - 1),
            task.content.copyOf(39),
            ByteArray(0),
        ).forEach { assertRefused(listOf(BackupRecord("task", task.fields, it))) }
        val list = TasksBackupCodec.encode(listRow())
        listOf(
            list.content + 0,
            list.content.copyOf(list.content.size - 1),
            list.content.copyOf(1),
            ByteArray(0),
        ).forEach { assertRefused(listOf(BackupRecord("task_list", list.fields, it))) }
    }

    @Test
    fun aValueOutsideItsLimitsStopsTheRestore() {
        listOf(
            taskRow(repeat = 5),
            taskRow(repeat = 255),
            taskRow(dueDay = -2),
            taskRow(dueDay = TaskLimits.DAYS.last + 1, repeat = 0, repeatFrom = null),
            taskRow(remindMinute = -2),
            taskRow(remindMinute = 1_440),
            taskRow(doneAt = -2),
            taskRow(doneAt = RecordTimes.LAST_MILLIS + 1),
            // The rules that join two values: a repeat, days, a day to count from or a reminder without a due day.
            taskRow(dueDay = null, repeatFrom = null, remindMinute = null),
            taskRow(dueDay = null, repeat = 0, weekdays = 1, repeatFrom = null, remindMinute = null),
            taskRow(dueDay = null, repeat = 0, repeatFrom = null),
            taskRow(dueDay = null, repeat = 0, remindMinute = null),
            // Days for a repeat other than every week, and none for every week.
            taskRow(repeat = Repeat.WEEKLY.code, weekdays = 0),
            taskRow(repeat = Repeat.WEEKLY.code, weekdays = 128),
            taskRow(weekdays = 1),
            // repeatFrom missing, out of place, or there with no repeat.
            taskRow(repeatFrom = null),
            taskRow(repeatFrom = MONDAY_DAY + 1),
            taskRow(repeat = 0, repeatFrom = MONDAY_DAY),
            // A due day that is not a date of its repeat: Gym is every Mon, Wed and Fri, and Tuesday is none.
            taskRow(dueDay = MONDAY_DAY + 1, repeat = Repeat.WEEKLY.code, weekdays = 0x15),
        ).forEach { assertRefused(listOf(TasksBackupCodec.encode(it))) }
    }

    @Test
    fun aListIdThatIsNeitherZeroNorAVersion4UuidStopsTheRestore() {
        val good = TasksBackupCodec.encode(taskRow()).content
        // A version 1 UUID, and one with the variant bits of another variant.
        listOf("0f8fad5bd9cb169fa16570867728950e", "0f8fad5bd9cb469f716570867728950e").forEach { id ->
            assertRefused(listOf(BackupRecord("task", fields(1), id.fromHex() + good.copyOfRange(16, good.size))))
        }
    }

    @Test
    fun aRecordWhoseOwnIdIsNotAVersion4UuidStopsTheRestore() {
        // A version 1 UUID, one with the variant bits of another variant, and one in upper case.
        listOf("0f8fad5b-d9cb-169f-a165-70867728950e", "0f8fad5b-d9cb-469f-7165-70867728950e", "0F8FAD5B-D9CB-469F-A165-70867728950E")
            .map { RecordFields(it, 1_000, 1_001, null) }
            .forEach { notV4 ->
                assertRefused(listOf(TasksBackupCodec.encode(listRow(fields = notV4))))
                assertRefused(listOf(TasksBackupCodec.encode(taskRow(fields = notV4))))
            }
    }

    @Test
    fun aRecordThatTasks100TookWithAnotherKindOfIdSpoilsEachBackupUntilItIsCopied() = runBlocking {
        // As Tasks 1.0.0 took them from a backup that Tasks did not make: it did not check a record's own ID.
        val version1 = "0f8fad5b-d9cb-169f-a165-70867728950e"
        RecordWriter(database, database.lists(), clock, TestIdSource()).takeFromBackup(listRow(fields = RecordFields(version1, 1_000, 1_001, null)))
        RecordWriter(database, database.tasks(), clock, TestIdSource()).takeFromBackup(taskRow(fields = RecordFields(version1, 1_000, 1_001, null)))
        assertThrows("one that is not deleted stays in, and the check refuses it", UnreadableBackupException::class.java) { check(content, listed()) }

        assertEquals(2, repository.copyRecordsWithOtherIds())

        val records = listed()
        assertEquals("the old ones, deleted now, are left out", listOf("task_list", "task"), records.map { it.type })
        assertFalse(records.any { it.fields.id == version1 })
        val other = otherDatabase()
        restore(TasksBackupContent(other, clock, TestIdSource()), records)
        assertEquals("the copies come back", everything(database).filterNot { version1 in it }, everything(other))
    }

    @Test
    fun recordsThatAnOlderVersionStampedOutsideTheLimitsAreRepairedSoTheBackupCanBeUsed() = runBlocking {
        var pokes = 0
        val repairing = TasksRepository(
            database, clock, ids, TasksTime(clock) { UTC }, emptyBook(), work = Dispatchers.Unconfined, listsChanged = { pokes++ },
        )
        val list = fields(50)
        val (early, late, deleted, kept) = listOf(fields(1), fields(2), fields(3, deletedAt = 1_500), fields(4))
        RecordWriter(database, database.lists(), clock, TestIdSource()).takeFromBackup(listRow(fields = list))
        val taskWriter = RecordWriter(database, database.tasks(), clock, TestIdSource())
        taskWriter.takeFromBackup(taskRow(listId = list.id, fields = early))
        taskWriter.takeFromBackup(taskRow(title = "Milk", fields = late))
        taskWriter.takeFromBackup(taskRow(title = "Bread", fields = deleted))
        taskWriter.takeFromBackup(taskRow(title = "Tea", fields = kept))
        val last = RecordTimes.LAST_MILLIS
        // What Tasks 1.0.0 could store while the clock was before 1970 or past the year 9999.
        database.useWriterConnection {
            it.executeSQL("UPDATE task_list SET createdAt = -1, updatedAt = -1 WHERE id = '${list.id}'")
            it.executeSQL("UPDATE task SET createdAt = -60000, updatedAt = -60000 WHERE id = '${early.id}'")
            it.executeSQL("UPDATE task SET updatedAt = ${Long.MAX_VALUE} WHERE id = '${late.id}'")
            it.executeSQL("UPDATE task SET updatedAt = ${last + 1}, deletedAt = ${last + 1} WHERE id = '${deleted.id}'")
        }
        assertThrows("the backup cannot be used", UnreadableBackupException::class.java) { check(content, listed()) }
        val keptBefore = database.tasks().find(kept.id)

        assertEquals(4, repairing.repairRecordsOutsideLimits())

        assertEquals(RecordFields(list.id, 0, 0, null), database.lists().find(list.id)!!.record)
        assertEquals(RecordFields(early.id, 0, 0, null), database.tasks().find(early.id)!!.record)
        val now = clock.nowMillis
        assertEquals("a time past the year 9999 becomes now", RecordFields(late.id, 1_000, now, null), database.tasks().find(late.id)!!.record)
        assertEquals(RecordFields(deleted.id, 1_000, now, now), database.tasks().find(deleted.id)!!.record)
        assertEquals("a task within the limits is left alone", keptBefore, database.tasks().find(kept.id))
        assertEquals("nothing else changes", taskRow(listId = list.id, fields = RecordFields(early.id, 0, 0, null)),
            database.tasks().find(early.id)!!.copy(changeNumber = 0))
        assertEquals("new change numbers, so sync sends them", listOf(6L, 7L, 8L, 9L), listOf(
            database.lists().find(list.id)!!.changeNumber, database.tasks().find(early.id)!!.changeNumber,
            database.tasks().find(late.id)!!.changeNumber, database.tasks().find(deleted.id)!!.changeNumber,
        ))
        assertEquals("the Sync app is poked once", 1, pokes)

        val other = otherDatabase()
        restore(TasksBackupContent(other, clock, TestIdSource()), listed())
        assertEquals(everything(database), everything(other))

        assertEquals("nothing is left to repair", 0, repairing.repairRecordsOutsideLimits())
        assertEquals(1, pokes)
    }

    @Test
    fun textsThatAnOlderVersionStoredOutsideTheLimitsAreRepairedSoTheBackupCanBeUsed() = runBlocking {
        val (spaced, empty, deleted, kept) = listOf(fields(1), fields(2), fields(3, updatedAt = 1_500, deletedAt = 1_500), fields(4))
        val (list, unnamed) = listOf(fields(50), fields(51))
        store(listOf(list, unnamed).map { listRow(fields = it) }, listOf(spaced, empty, deleted).map { taskRow(listId = list.id, fields = it) })
        store(tasks = listOf(taskRow(title = "\uFEFFTea\u0001 \uFEFF", fields = kept)))
        // What SQLite made of "U+FEFF Home" and of a lone U+FEFF.
        olderName(list.id, " Home")
        olderName(unnamed.id, "")
        olderTitle(spaced.id, " Milk")
        olderTitle(empty.id, "")
        olderTitle(deleted.id, "\u3000Bread")
        val keptBefore = database.tasks().find(kept.id)
        val last = database.tasks().all().maxOf { it.changeNumber }

        assertEquals(5, repository.repairRecordsOutsideLimits())

        assertEquals(listOf("Home", "?"), listOf(list, unnamed).map { database.lists().find(it.id)?.name })
        val stored = listOf(spaced, empty, deleted).map { checkNotNull(database.tasks().find(it.id)) }
        assertEquals(listOf("Milk", "?", "Bread"), stored.map { it.title })
        assertEquals("the edit times stay, so a later edit elsewhere wins", listOf(spaced, empty, deleted), stored.map { it.record })
        assertEquals("nothing else changes", taskRow(title = "Milk", listId = list.id, fields = spaced), stored[0].copy(changeNumber = 0))
        assertTrue("new change numbers, so sync sends them", stored.all { it.changeNumber > last })
        assertEquals("a title within the limits is left alone", keptBefore, database.tasks().find(kept.id))
        val other = otherDatabase()
        restore(TasksBackupContent(other, clock, TestIdSource()), listed())
        assertEquals(everything(database), everything(other))
        assertEquals("nothing is left to repair", 0, repository.repairRecordsOutsideLimits())
    }

    @Test
    fun everyTextThatAnOlderVersionCouldStoreIsWithinTheLimitsAfterTheRepair() = runBlocking {
        val typed = OlderTexts.typed(MANY_TEXTS)
        val names = typed.map { TextRules.NAME.clean(it) }.filter { TextRules.NAME.isStored(it) }
        val titles = typed.map { TextRules.TITLE.clean(it) }.filter { TextRules.TITLE.isStored(it) }
        store(names.indices.map { listRow(fields = fields(10_000L + it)) }, titles.indices.map { taskRow(fields = fields(20_000L + it)) })
        OlderTexts.stored(names).forEachIndexed { index, name -> olderName(fields(10_000L + index).id, name) }
        OlderTexts.stored(titles).forEachIndexed { index, title -> olderTitle(fields(20_000L + index).id, title) }
        val broken = database.lists().all().count { !TaskRules.isStored(it) } to database.tasks().all().count { !TaskRules.isStored(it) }
        assertTrue("$broken are outside the limits", broken.first > names.size / 4 && broken.second > titles.size / 4)

        assertEquals(broken.first + broken.second, repository.repairRecordsOutsideLimits())

        assertEquals(emptyList<String>(), database.lists().all().filterNot { TaskRules.isStored(it) }.map { it.name })
        assertEquals(emptyList<String>(), database.tasks().all().filterNot { TaskRules.isStored(it) }.map { it.title })
    }

    @Test
    fun whatIsTickedOrDeletedBeforeTheRepairIsLeftToTheNextStartSoItsUndoStillWorks() = runBlocking {
        val (ticked, deleted, inList, done) = (1L..4L).map { fields(it) }
        val list = fields(50)
        store(
            listOf(listRow(fields = list)),
            listOf(taskRow(fields = ticked), taskRow(fields = deleted), taskRow(listId = list.id, fields = inList), taskRow(fields = done).copy(doneAt = 1_500)),
        )
        olderName(list.id, " Home")
        val tasks = listOf(ticked, deleted, inList, done).map { it.id }
        tasks.forEach { olderTitle(it, " Milk") }
        val undos = listOfNotNull(
            repository.tick(ticked.id, LocalDate.ofEpochDay(MONDAY_DAY.toLong()), Repeat.DAILY)?.undo,
            repository.deleteTask(deleted.id),
            repository.deleteList(list.id, listOf(inList.id)),
            repository.deleteDone(INBOX, listOf(done.id)),
        )
        assertEquals(4, undos.size)

        assertEquals("each may have an Undo", 0, repository.repairRecordsOutsideLimits())

        assertEquals(tasks, undos.flatMap { undo -> repository.undo(undo).map { it.id } })
        assertEquals(listOf(list.id), database.lists().live().map { it.record.id })
        assertEquals("the ticked task is back on its day", MONDAY_DAY, database.tasks().find(ticked.id)?.dueDay)
        assertEquals("the next start repairs them", 5, nextStart().repairRecordsOutsideLimits())
        assertEquals(List(4) { "Milk" }, tasks.map { database.tasks().find(it)?.title })
    }

    @Test
    fun aTaskDeletedWhileTheRepairRunsIsLeftToTheNextStartSoItsUndoStillBringsItBack() = runBlocking {
        val (first, second) = listOf(fields(1), fields(2))
        store(tasks = listOf(taskRow(fields = first), taskRow(fields = second)))
        olderTitle(first.id, " Milk")
        olderTitle(second.id, " Bread")
        val turns = BeforeATurn()
        val repairing = nextStart(turns)
        // The repair has found both. Right before it writes the first, a tap on Delete deletes the second.
        var undo: Undo? = null
        turns.before = { undo = repairing.deleteTask(second.id) }

        assertEquals(1, repairing.repairRecordsOutsideLimits())

        assertEquals(listOf("Milk", " Bread"), listOf(first, second).map { database.tasks().find(it.id)?.title })
        assertEquals(listOf(second.id), repairing.undo(checkNotNull(undo)).map { it.id })
        assertEquals("the next start repairs it", 1, nextStart().repairRecordsOutsideLimits())
        assertEquals("Bread", database.tasks().find(second.id)?.title)
    }

    /** Tasks after its next start, with the same database. */
    private fun nextStart(turns: Mutex = Mutex()) =
        TasksRepository(database, clock, ids, TasksTime(clock) { UTC }, emptyBook(), turns, work = Dispatchers.Unconfined)

    /** A lock that runs [before] once, right before someone waits for it. */
    private class BeforeATurn(private val turns: Mutex = Mutex()) : Mutex by turns {
        var before: (suspend () -> Unit)? = null

        override suspend fun lock(owner: Any?) {
            before?.also { before = null }?.invoke()
            turns.lock(owner)
        }
    }

    @Test
    fun textsThatStartWithAnInvisibleCharacterAreStoredAsTypedAndTheirBackupCanBeUsed() = runBlocking {
        val texts = listOf("\uFEFF Milk", "\uFEFF", "\uFFFE Milk")
        texts.forEach { repository.addTask(NewTask(it, checkNotNull(repository.addList(it)).id, due = null)) }

        assertEquals(texts, database.lists().all().map { it.name })
        assertEquals(texts, database.tasks().all().map { it.title })
        check(content, listed())
    }

    @Test
    fun aBackupThatAnOlderVersionMadeWithSuchTextsIsRestoredWithTheTextsCleaned() = runBlocking {
        val lists = listOf(" Home", "").mapIndexed { index, name -> TasksBackupCodec.encode(listRow(name = name, fields = fields(50L + index))) }
        val tasks = listOf(" Milk", "", "\u3000Bread\u00A0").mapIndexed { index, title ->
            TasksBackupCodec.encode(taskRow(title = title, listId = fields(50).id, fields = fields(1L + index)))
        }
        check(content, lists + tasks)

        restore(content, lists + tasks)

        assertEquals(listOf("Home", "?"), database.lists().all().sortedBy { it.record.updatedAt }.map { it.name })
        val stored = database.tasks().all().sortedBy { it.record.updatedAt }
        assertEquals(listOf("Milk", "?", "Bread"), stored.map { it.title })
        assertEquals("nothing else changes", taskRow(title = "Milk", listId = fields(50).id, fields = fields(1)), stored[0].copy(changeNumber = 0))
        lists.forEach { assertThrows("sync refuses it", UnreadableBackupException::class.java) { TasksBackupCodec.decodeList(it) } }
        tasks.forEach { assertThrows("sync refuses it", UnreadableBackupException::class.java) { TasksBackupCodec.decodeTask(it) } }
    }

    private suspend fun store(lists: List<TaskListEntity> = emptyList(), tasks: List<TaskEntity> = emptyList()) {
        val listWriter = RecordWriter(database, database.lists(), clock, TestIdSource())
        val taskWriter = RecordWriter(database, database.tasks(), clock, TestIdSource())
        lists.forEach { listWriter.takeFromBackup(it) }
        tasks.forEach { taskWriter.takeFromBackup(it) }
    }

    private suspend fun olderName(id: String, name: String) =
        database.useWriterConnection { it.executeSQL("UPDATE task_list SET name = ${OlderTexts.sql(name)} WHERE id = '$id'") }

    private suspend fun olderTitle(id: String, title: String) =
        database.useWriterConnection { it.executeSQL("UPDATE task SET title = ${OlderTexts.sql(title)} WHERE id = '$id'") }

    @Test
    fun aNameOrATitleOutsideItsLimitsStopsTheRestore() {
        listOf("Two\nlines", " Two\nlines", "x".repeat(201))
            .forEach { assertRefused(listOf(TasksBackupCodec.encode(taskRow(title = it)))) }
        listOf("Two\nlines", " Two\nlines", "x".repeat(61))
            .forEach { assertRefused(listOf(TasksBackupCodec.encode(listRow(name = it)))) }
    }

    @Test
    fun aNameOrATitleThatIsNotUtf8StopsTheRestore() {
        val fixed = TasksBackupCodec.encode(taskRow()).content.copyOf(38).toHex()
        // n = 2, then a lone continuation byte and a byte that never occurs in UTF-8; n = 3, then half of a pair.
        listOf("0002 80ff", "0003 eda080").forEach { title ->
            assertRefused(listOf(BackupRecord("task", fields(1), (fixed + title).fromHex())))
            assertRefused(listOf(BackupRecord("task_list", fields(50), title.fromHex())))
        }
    }

    @Test
    fun theFirstAndTheLastDayAreRestored() = runBlocking {
        val first = taskRow(dueDay = 0, repeatFrom = 0)
        val last = taskRow(dueDay = TaskLimits.DAYS.last, repeat = 0, repeatFrom = null, fields = fields(2))
        restore(content, listOf(TasksBackupCodec.encode(first), TasksBackupCodec.encode(last)))

        assertEquals(listOf(0, TaskLimits.DAYS.last), database.tasks().all().map { it.dueDay }.sortedBy { it })
    }

    @Test
    fun aRecordTimeThatNoRecordCanHoldStopsTheRestore() {
        val id = TestIdSource.idNumber(101)
        listOf(
            RecordFields(id, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = Long.MAX_VALUE),
        ).forEach {
            assertRefused(listOf(TasksBackupCodec.encode(taskRow(fields = it))))
            assertRefused(listOf(TasksBackupCodec.encode(listRow(fields = it))))
        }
    }

    @Test
    fun aRecordThatIsThereTwiceInOneTypeStopsTheRestore() {
        // The same ID again, with a newer deletion: the question counted one task, and the restore would end with none.
        val live = TasksBackupCodec.encode(taskRow())
        val deleted = TasksBackupCodec.encode(taskRow(fields = fields(1, updatedAt = 5_000, deletedAt = 5_000)))
        assertRefused(listOf(live, deleted))
        assertRefused(listOf(TasksBackupCodec.encode(listRow()), TasksBackupCodec.encode(listRow("Work"))))
    }

    @Test
    fun aListAndATaskMayHaveTheSameId() = runBlocking {
        // The spec refuses an ID twice in one type only.
        restore(content, listOf(TasksBackupCodec.encode(listRow(fields = fields(1))), TasksBackupCodec.encode(taskRow(fields = fields(1)))))

        assertEquals(1, database.lists().all().size)
        assertEquals(1, database.tasks().all().size)
    }

    @Test
    fun aFileStopsTheRestore() {
        assertRefused(listOf(TasksBackupCodec.encode(taskRow())), files = 1)
    }

    @Test
    fun anotherDataVersionStopsTheRestore() {
        val backup = object : CheckedBackup by ListedBackup(listOf(TasksBackupCodec.encode(taskRow())), 0) {
            override val dataVersion = 2
        }
        assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(backup) } }
        assertThrows("the check refuses it too", UnreadableBackupException::class.java) { content.checker(2) }
    }

    /** The check of a backup and the restore both fail with [UnreadableBackupException], and the database is as it was. */
    private fun assertRefused(records: List<BackupRecord>, files: Int = 0) {
        runBlocking { repository.addTask(NewTask("Already here", INBOX, null)) }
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
        val home = repository.addList("Home")!!
        repository.addTask(NewTask("Pills", home.id, Due(MONDAY, PILLS, 540)))
        repository.addTask(NewTask("Gym", INBOX, Due(day(2), GYM, 1_110)))
        pickerDocumentsIn(temporary.newFolder())
        val document: Uri = TestDocuments.uri("tasks-2026-11-16.shkbackup")
        val keys = SoftwareKeysApp(temporary.newFolder(), TasksServices.APP_NAME)
        val recoveryKey = keys.crypto.setup.createRecoveryKey().also { keys.crypto.setup.storeDerivedKeys(it) }

        val written = backupsOf(keys, content).export(document)
        assertEquals(
            ExportResult.Written(records = 3, files = 0, filesLeftOut = 0, notDeleted = mapOf("task_list" to 1L, "task" to 2L), madeAt = clock.nowMillis()),
            written,
        )

        val newPhone = SoftwareKeysApp(temporary.newFolder(), TasksServices.APP_NAME).also { it.crypto.setup.storeDerivedKeys(recoveryKey) }
        val other = otherDatabase()
        val onTheNewPhone = backupsOf(newPhone, TasksBackupContent(other, clock, TestIdSource()))
        val shown = (onTheNewPhone.check(document) as CheckResult.Good).backup
        val restored = onTheNewPhone.restore(document, shown)
        assertTrue(restored is RestoreResult.Restored)
        assertEquals(everything(database), everything(other))
    }

    private fun backupsOf(keys: SoftwareKeysApp, content: TasksBackupContent) =
        Backups(context.contentResolver, keys.crypto.backups, TasksServices.APP_NAME, content, temporary.newFolder(), clock, Dispatchers.IO)

    /** Collects what Tasks lists into a backup. */
    private class ListingSink : BackupSink {
        val records = mutableListOf<BackupRecord>()
        val leftOut = mutableListOf<Long>()

        override suspend fun record(record: BackupRecord) {
            records += record
        }

        override suspend fun file(id: String, length: Long, content: InputStream) = error("Tasks lists no files")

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

    private companion object {
        /** Monday 16 November 2026, in days since 1970-01-01. */
        val MONDAY_DAY: Int = MONDAY.toEpochDay().toInt()
        const val MANY_TEXTS = 300
    }
}
