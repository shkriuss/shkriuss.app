package app.shkriuss.feature.tasks

import android.content.Context
import android.database.SQLException
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.LocalDateTime
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tasks' records through sync (docs/apps/tasks/spec.md, "Sync"): what goes
 * out of one phone comes into another as it was, through
 * `core/sync-client`, and the entries of this phone follow what came as
 * "Every phone reminds" says. The Sync app and the server are left out: a
 * batch of one phone becomes the page of the other, byte for byte as the
 * server would hand it over.
 */
@RunWith(RobolectricTestRunner::class)
class TasksSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt(monday(8, 0, 15))
    private val random = Random(7)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val databases = mutableListOf<TasksDatabase>()

    @After
    fun closeDatabases() = databases.forEach { it.close() }

    /** One phone with Tasks: its database, its entries, its sync, and what its writes told the notifications. */
    private inner class Phone(crypto: ShkCrypto, name: String) {
        val database = memoryDatabase().also { databases += it }

        /** Runs right after each write of the book's file; a test may set it. */
        var afterBookWrite: () -> Unit = {}
        private val file = context.getSharedPreferences("tasks-$name", Context.MODE_PRIVATE).also { check(it.edit().clear().commit()) }
        val book = TaskBook(HookedPreferences(file) { afterBookWrite() })
        val changes = mutableListOf<TaskChange>()
        var listWrites = 0
        val repository = TasksRepository(
            database,
            clock,
            TestIdSource(),
            TasksTime(clock) { UTC },
            book,
            work = Dispatchers.Unconfined,
            // As TasksServices does: a write of the app's own that moved the entries forgets what sync kept.
            entriesMoved = { content.forget(it) },
            listsChanged = { listWrites++ },
            onChange = { changes += it },
        )

        /** What the step after a fetch gives on; a test may make it fail. */
        var afterFetch: suspend (List<SyncedTask>, (SyncedTask) -> Boolean, () -> Unit) -> Unit = { taken, stillKept, written ->
            repository.afterSync(taken, stillKept = stillKept, written = written)
        }
        val content = TasksSyncContent(database, clock, TestIdSource()) { taken, stillKept, written -> afterFetch(taken, stillKept, written) }
        val client = SyncClient(database, content, SyncKeys.ofSealer(crypto.records), clock, temporary.newFolder())
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), crypto.records.keyIds().current)

        /** How far this phone has fetched: the number of the last record of the last page. */
        var cursor = 0L

        suspend fun records(): List<String> =
            database.lists().all().map { "${it.record} ${it.name}" }.sorted() +
                database.tasks().all().map {
                    "${it.record} ${it.listId} ${it.title} ${it.dueDay} ${it.repeat} ${it.weekdays} ${it.repeatFrom} ${it.remindMinute} ${it.doneAt}"
                }.sorted()

        /** Takes [batch] of another phone as the next page from the server, with [more] pages after it or not. */
        suspend fun take(batch: ByteArray, more: Boolean = false): ImportResult {
            val (page, through) = pageOf(batch, cursor, more)
            return client.import(call, page).also { if (it is ImportResult.Taken) cursor = through }
        }

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: TaskEntity) {
            database.withWriteTransaction { content.take(checkNotNull(content.read(1, TasksBackupCodec.encode(row)))) { _, _ -> 0 } }
        }

        /** The stored row of [task], as another phone would send it: change number 0. */
        suspend fun stored(task: Task): TaskEntity = checkNotNull(database.tasks().find(task.id)).copy(changeNumber = 0)

        /** The entry of [task] as written, also for an old reminder number. */
        fun entryOf(task: Task): TaskEntry = book.storedOf(task.id)
    }

    private val recoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), TasksServices.APP_NAME).crypto.setup.createRecoveryKey() }

    private fun phone(name: String): Phone {
        val crypto = SoftwareKeysApp(temporary.newFolder(), TasksServices.APP_NAME).crypto
        crypto.setup.storeDerivedKeys(recoveryKey)
        return Phone(crypto, name)
    }

    /** A phone with sync on, whose first comparison of everything is over, so what it writes now is ordinary. */
    private suspend fun syncingPhone(name: String): Phone = phone(name).also {
        it.client.setOn(true)
        it.client.status(it.call)
    }

    /** What [phone] sends now. */
    private suspend fun batchOf(phone: Phone): ByteArray {
        val batch = phone.client.export(phone.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(batch is ExportResult.Batch)
        return (batch as ExportResult.Batch).bytes
    }

    /**
     * The page the server gives for [batch] after [since]: the batch's
     * records numbered on from it, and its Through. [more] says that more
     * pages wait.
     */
    private fun pageOf(batch: ByteArray, since: Long, more: Boolean = false): Pair<ByteArray, Long> {
        val records = ByteBuffer.wrap(batch, 50, 4).int
        val through = since + records
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4)
        head.put(0).put(epoch.toBytes()).putLong(since).putLong(through).put(if (more) 1 else 0).putInt(records)
        out.write(head.array())
        var at = 54
        for (number in 1..records) {
            val length = ByteBuffer.wrap(batch, at + 16, 4).int
            out.write(batch, at, 16)
            out.write(ByteBuffer.allocate(8).putLong(since + number).array())
            out.write(batch, at + 16, 4 + length)
            at += 20 + length
        }
        return out.toByteArray() to through
    }

    /** The entry of a task that counts from [mark] for the reminder number of [task] as [phone] stores it now. */
    private suspend fun countingFrom(phone: Phone, task: Task, mark: LocalDateTime): TaskEntry =
        TaskEntry.countingFrom(checkNotNull(TaskReminders.numberOf(phone.stored(task))), mark)

    /** A new due day, repeat and reminder time from the form. */
    private fun dueEdit(due: Due?) = TaskEdit(due = dueEditOf(due, datesChanged = true, reminderChanged = true))

    /** [row] as a later version, one millisecond newer. */
    private fun TaskEntity.newer(): TaskEntity = copy(record = record.copy(updatedAt = record.updatedAt + 1))

    @Test
    fun listsAndTasksComeToAnotherPhoneAsTheyWereAndCountFromWhenItTookThem() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val home = checkNotNull(phone.repository.addList("Home"))
        val pills = checkNotNull(phone.repository.addTask(NewTask("Pills", home.id, Due(MONDAY, PILLS, 9 * 60))))
        val bank = checkNotNull(phone.repository.addTask(NewTask("Call the bank", INBOX, Due(MONDAY))))
        val gym = checkNotNull(phone.repository.addTask(NewTask("Gym", home.id, Due(MONDAY, GYM, 18 * 60))))
        phone.repository.deleteTask(gym.id)
        val batch = batchOf(phone)

        val tablet = phone("tablet")
        tablet.client.setOn(true)
        clock.setTo(monday(8, 10, 30))
        val taken = tablet.take(batch)

        assertEquals(4, (taken as ImportResult.Taken).records)
        assertEquals(phone.records(), tablet.records())
        assertEquals("it counts from 08:10 there, with no snooze", countingFrom(tablet, pills, monday(8, 10)), tablet.entryOf(pills))
        assertEquals("a task with no reminder gets no entry", TaskEntry(), tablet.entryOf(bank))
        assertEquals("a task that came deleted gets no entry", TaskEntry(), tablet.entryOf(gym))
        assertEquals(
            "sync's own change, not one that pokes: after the page, and once more after the last page with nothing left",
            listOf(TaskChange(TaskChange.Kind.SYNCED, listOf(pills.id, bank.id)), TaskChange(TaskChange.Kind.SYNCED, emptyList())),
            tablet.changes,
        )
        assertFalse(tablet.changes.any { it.pokesSync })
        assertEquals("what sync took wrote no list of the tablet's own", 0, tablet.listWrites)
    }

    @Test
    fun aNewTimeADoneThatMovesOrEndsATaskAndADeleteAreFollowedATitleOrListAloneIsNot() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val home = checkNotNull(phone.repository.addList("Home"))
        val pills = checkNotNull(phone.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        val rent = checkNotNull(phone.repository.addTask(NewTask("Rent", INBOX, Due(MONDAY, repeat(Repeat.MONTHLY, MONDAY), 10 * 60))))
        val bank = checkNotNull(phone.repository.addTask(NewTask("Call the bank", INBOX, Due(MONDAY, null, 11 * 60))))
        val gym = checkNotNull(phone.repository.addTask(NewTask("Gym", INBOX, Due(MONDAY, GYM, 18 * 60))))
        val plants = checkNotNull(phone.repository.addTask(NewTask("Water the plants", INBOX, Due(MONDAY, null, 12 * 60))))
        val tablet = phone("tablet")
        tablet.client.setOn(true)
        tablet.take(batchOf(phone))
        // On the tablet each one has an entry of its own: a mark, a snooze, a notification on screen.
        val all = listOf(pills, rent, bank, gym, plants)
        val own = all.associate { it.id to countingFrom(tablet, it, monday(8)).copy(snoozeMillis = 11L, showingMillis = 12L) }
        tablet.book.update(own.keys) { id, _ -> own.getValue(id) }
        tablet.changes.clear()

        clock.setTo(monday(8, 30))
        phone.repository.changeTask(pills.id, dueEdit(Due(MONDAY, PILLS, 10 * 60)))
        phone.repository.tick(rent.id, MONDAY, Repeat.MONTHLY)
        phone.repository.tick(bank.id, MONDAY, Repeat.ONCE)
        phone.repository.changeTask(gym.id, TaskEdit(title = "Gym with Ana", listId = home.id))
        phone.repository.deleteTask(plants.id)
        clock.setTo(monday(8, 40, 5))
        tablet.take(batchOf(phone))

        assertEquals(phone.records(), tablet.records())
        assertEquals("a new time counts from 08:40, as an edit there", countingFrom(tablet, pills, monday(8, 40)), tablet.entryOf(pills))
        assertEquals("Done moved Rent to its next date: it counts from 08:40", countingFrom(tablet, rent, monday(8, 40)), tablet.entryOf(rent))
        assertEquals("a task done there loses its entry", TaskEntry(), tablet.entryOf(bank))
        assertEquals("a new title and list alone leave the entry as it was", own.getValue(gym.id), tablet.entryOf(gym))
        assertEquals("a delete takes the entry", TaskEntry(), tablet.entryOf(plants))
        assertEquals(
            listOf(TaskChange(TaskChange.Kind.SYNCED, listOf(pills.id, rent.id, bank.id, plants.id)), TaskChange(TaskChange.Kind.SYNCED, emptyList())),
            tablet.changes,
        )
    }

    @Test
    fun aTaskOpenAgainOrBackAfterADeleteCountsFromNow() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, null, 9 * 60))))
        val gym = checkNotNull(tablet.repository.addTask(NewTask("Gym", INBOX, Due(MONDAY, null, 18 * 60))))
        tablet.repository.tick(pills.id, MONDAY, Repeat.ONCE)
        tablet.repository.deleteTask(gym.id)
        val done = tablet.stored(pills)
        val deleted = tablet.stored(gym)

        clock.setTo(monday(8, 5))
        // Another phone cleared the tick of Pills, and brought Gym back: both versions are newer.
        tablet.takeOne(done.newer().copy(doneAt = null))
        tablet.takeOne(deleted.copy(record = deleted.record.copy(updatedAt = deleted.record.updatedAt + 1, deletedAt = null)))
        tablet.content.afterImport()

        assertEquals(countingFrom(tablet, pills, monday(8, 5)), tablet.entryOf(pills))
        assertEquals(countingFrom(tablet, gym, monday(8, 5)), tablet.entryOf(gym))
    }

    @Test
    fun theEntriesFollowEachPageNotOnlyTheLast() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val pills = checkNotNull(phone.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        val tablet = phone("tablet")
        tablet.client.setOn(true)
        tablet.take(batchOf(phone))
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(mark = monday(8), snoozeMillis = 11L) }

        clock.setTo(monday(8, 30))
        phone.repository.changeTask(pills.id, dueEdit(Due(MONDAY, PILLS, 10 * 60)))
        clock.setTo(monday(8, 40))
        // The page with the new time, and more pages after it: the entry follows now, not after the last page.
        tablet.take(batchOf(phone), more = true)

        assertEquals(countingFrom(tablet, pills, monday(8, 40)), tablet.entryOf(pills))
    }

    @Test
    fun aNewTitleMadeHereDuringTheFetchStillLetsTheEntriesFollowTheNewTime() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val gym = checkNotNull(tablet.repository.addTask(NewTask("Gym", INBOX, Due(MONDAY, GYM, 18 * 60))))
        val stored = tablet.stored(gym)
        tablet.book.update(listOf(gym.id)) { _, entry -> entry.copy(snoozeMillis = 11L, showingMillis = 12L) }

        // A new time came from another phone; before the entries follow, a form that was open here saves a new title.
        tablet.takeOne(stored.newer().copy(remindMinute = 19 * 60))
        clock.setTo(monday(9, 0, 20))
        tablet.repository.changeTask(gym.id, TaskEdit(title = "Gym with Ana"))
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the new time counts from now, title or not", countingFrom(tablet, gym, monday(9, 5)), tablet.entryOf(gym))
    }

    @Test
    fun ofSeveralVersionsInOneFetchTheLastIsFollowedIfAnyWas() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        val stored = tablet.stored(pills)
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }

        // First a new time, then, in a later page of the same fetch, a new title alone.
        val newTime = stored.newer().copy(remindMinute = 10 * 60)
        tablet.takeOne(newTime)
        tablet.takeOne(newTime.newer().copy(title = "Vitamins"))
        clock.setTo(monday(9, 30))
        tablet.content.afterImport()

        assertEquals(countingFrom(tablet, pills, monday(9, 30)), tablet.entryOf(pills))
    }

    @Test
    fun aPageThatRolledBackAndAChangeMadeHereSinceAreNotFollowed() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        val gym = checkNotNull(tablet.repository.addTask(NewTask("Gym", INBOX, Due(MONDAY, GYM, 18 * 60))))
        tablet.book.update(listOf(pills.id, gym.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        val ownPills = tablet.entryOf(pills)
        val storedPills = tablet.stored(pills)
        val storedGym = tablet.stored(gym)

        // A page that fails after it took a new time for Pills: the whole page rolls back.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                tablet.database.withWriteTransaction {
                    val came = storedPills.newer().copy(remindMinute = 10 * 60)
                    tablet.content.take(checkNotNull(tablet.content.read(1, TasksBackupCodec.encode(came)))) { _, _ -> 0 }
                    error("the disk is full")
                }
            }
        }
        // A new time for Gym is taken; then the user gives Gym another time here, before the step after the fetch.
        tablet.takeOne(storedGym.newer().copy(remindMinute = 20 * 60))
        clock.setTo(monday(9, 0, 20))
        tablet.repository.changeTask(gym.id, dueEdit(Due(MONDAY, GYM, 19 * 60)))
        val afterTheEdit = tablet.entryOf(gym)
        tablet.changes.clear()

        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the page rolled back: Pills keeps its entry", ownPills, tablet.entryOf(pills))
        assertEquals("the edit here already moved Gym's entry", afterTheEdit, tablet.entryOf(gym))
        assertEquals("the notifications still follow", listOf(TaskChange(TaskChange.Kind.SYNCED, emptyList())), tablet.changes)
    }

    @Test
    fun aPageThatRolledBackAfterTwoVersionsThatEndAtTheStoredTimeIsNotFollowed() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        val own = tablet.entryOf(pills)
        val stored = tablet.stored(pills)
        val newTime = stored.newer().copy(remindMinute = 10 * 60)
        val backAgain = newTime.newer().copy(remindMinute = stored.remindMinute)

        // One page brings a new time, then the old time again, and then fails: it rolls back, and the phone keeps the first version.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                tablet.database.withWriteTransaction {
                    listOf(newTime, backAgain).forEach { row ->
                        tablet.content.take(checkNotNull(tablet.content.read(1, TasksBackupCodec.encode(row)))) { _, _ -> 0 }
                    }
                    error("the disk is full")
                }
            }
        }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("nothing of the page was written, so the entry stays", own, tablet.entryOf(pills))
    }

    @Test
    fun aStepAfterAPageThatCannotReadTheDatabaseKeepsWhatCameForTheStepAfterTheLastPage() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        val own = tablet.entryOf(pills)
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))

        // The database refuses the read of the step after the page: the step does nothing, and fails nothing.
        tablet.afterFetch = { _, _, _ -> throw SQLException("cannot read") }
        tablet.content.afterPage()
        assertEquals(own, tablet.entryOf(pills))

        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()
        assertEquals("the step after the last page follows what came", countingFrom(tablet, pills, monday(9, 5)), tablet.entryOf(pills))
    }

    @Test
    fun anEditHereThatEndsAtTheTimeThatCameStillStopsTheStep() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))

        // Before the step, the user moves Pills to 11:00 here, then back to 10:00, and snoozes it: the entry is the user's now.
        clock.setTo(monday(9, 0, 20))
        tablet.repository.changeTask(pills.id, dueEdit(Due(MONDAY, PILLS, 11 * 60)))
        tablet.repository.changeTask(pills.id, dueEdit(Due(MONDAY, PILLS, 10 * 60)))
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        val ownEntry = tablet.entryOf(pills)
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the step leaves the entry that the edits made", ownEntry, tablet.entryOf(pills))
    }

    @Test
    fun aTickAndItsUndoHereStopTheStepToo() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, null, 9 * 60))))
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))

        // Before the step, the user ticks Pills here and taps Undo: it is stored with the time that came, newer, and
        // counts from the Undo. Then the user snoozes it: the entry is the user's now.
        clock.setTo(monday(9, 0, 20))
        val tick = checkNotNull(tablet.repository.tick(pills.id, MONDAY, Repeat.ONCE))
        tablet.repository.undo(tick.undo)
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        val ownEntry = tablet.entryOf(pills)
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the step leaves the entry that the tick and Undo made", ownEntry, tablet.entryOf(pills))
    }

    @Test
    fun aClearedTickThatAVersionFromSyncOvertakesLeavesWhatSyncKept() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, null, 9 * 60))))
        tablet.repository.tick(pills.id, MONDAY, Repeat.ONCE)
        val done = tablet.stored(pills)
        // Another phone opened Pills again with a new time. Its page is written just after the cleared tick here wrote
        // its entries, and before the cleared tick's own write, which then finds the task changed and writes nothing.
        tablet.afterBookWrite = {
            tablet.afterBookWrite = {}
            runBlocking { tablet.takeOne(done.newer().copy(doneAt = null, remindMinute = 10 * 60)) }
        }
        clock.setTo(monday(8, 30))
        assertNull("the cleared tick wrote nothing", tablet.repository.reopen(pills.id))
        assertEquals("the version that came is stored", 10 * 60, tablet.stored(pills).remindMinute)

        clock.setTo(monday(9, 5))
        tablet.content.afterImport()
        assertEquals("sync still follows what came", countingFrom(tablet, pills, monday(9, 5)), tablet.entryOf(pills))
    }

    @Test
    fun aWriteOfThePhonesOwnAfterAPageIsHandedOnKeepsItsEntries() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))
        // Sync has handed on what it kept, and waits for the lock of the entries. Meanwhile the user deletes Pills, taps
        // Undo, and snoozes it. Pills is stored as it came again.
        tablet.afterFetch = { taken, stillKept, written ->
            clock.setTo(monday(9, 5))
            tablet.repository.undo(checkNotNull(tablet.repository.deleteTask(pills.id)))
            tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
            clock.setTo(monday(9, 30))
            tablet.repository.afterSync(taken, stillKept = stillKept, written = written)
        }

        tablet.content.afterImport()

        assertEquals("the entries of Undo, and the snooze", countingFrom(tablet, pills, monday(9, 5)).copy(snoozeMillis = 11L), tablet.entryOf(pills))
    }

    @Test
    fun aStepAfterAPageNeverThrowsForTheCommittedPage() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))

        // A failure that is not the database's, as when a notification cannot be taken away.
        tablet.afterFetch = { _, _, _ -> error("the notification shade failed") }
        tablet.content.afterPage()

        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()
        assertEquals("what came before the failure is still followed", countingFrom(tablet, pills, monday(9, 5)), tablet.entryOf(pills))
    }

    @Test
    fun aStepWhoseNotificationsFailIsNotDoneAgainOverALaterSnooze() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 9 * 60))))
        tablet.takeOne(tablet.stored(pills).newer().copy(remindMinute = 10 * 60))
        // The entries are written, then what lets the notifications follow fails.
        tablet.afterFetch = { taken, stillKept, written ->
            tablet.repository.afterSync(taken, stillKept = stillKept, written = written)
            error("stopped")
        }
        clock.setTo(monday(9, 5))
        assertThrows(IllegalStateException::class.java) { runBlocking { tablet.content.afterImport() } }
        val followed = countingFrom(tablet, pills, monday(9, 5))
        assertEquals(followed, tablet.entryOf(pills))

        // A snooze is set in between. The next step after a fetch does not count the task from now again.
        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        tablet.book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 11L) }
        clock.setTo(monday(9, 30))
        tablet.content.afterImport()
        assertEquals(followed.copy(snoozeMillis = 11L), tablet.entryOf(pills))
    }

    @Test
    fun aTaskWhoseListHasNotComeKeepsItsListAndShowsInInboxUntilItComes() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val home = checkNotNull(phone.repository.addList("Home"))
        val pills = checkNotNull(phone.repository.addTask(NewTask("Pills", home.id, null)))
        val tablet = phone("tablet")

        // The task comes first, the list later.
        tablet.takeOne(phone.stored(pills))
        assertEquals(home.id, tablet.repository.tasks().first().getOrThrow().single().listId)
        assertNull("no list is stored, so the task shows in Inbox", tablet.repository.findList(home.id))
        val list = checkNotNull(phone.database.lists().find(home.id)).copy(changeNumber = 0)
        tablet.database.withWriteTransaction {
            tablet.content.take(checkNotNull(tablet.content.read(1, TasksBackupCodec.encode(list)))) { _, _ -> 0 }
        }

        assertEquals(home.id, tablet.repository.findList(home.id)?.id)
        assertEquals(home.id, tablet.repository.tasks().first().getOrThrow().single().listId)
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aListDeletedOnOnePhoneLeavesATaskAddedToItOnAnotherAsItIs() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val home = checkNotNull(phone.repository.addList("Home"))
        val tablet = syncingPhone("tablet")
        tablet.take(batchOf(phone))

        clock.setTo(monday(9))
        phone.repository.deleteListWithItsTasks(home.id)
        val added = checkNotNull(tablet.repository.addTask(NewTask("Pills", home.id, null)))
        val before = tablet.stored(added)
        tablet.take(batchOf(phone))

        assertNull(tablet.repository.findList(home.id))
        assertEquals("the task is not changed: it shows in Inbox, and keeps its list", before, tablet.stored(added))
    }

    @Test
    fun theChangesOfBothTablesComeLowestChangeNumberFirst() = runBlocking {
        val phone = phone("phone")
        val first = checkNotNull(phone.repository.addTask(NewTask("Pills", INBOX, null)))
        val home = checkNotNull(phone.repository.addList("Home"))
        val last = checkNotNull(phone.repository.addTask(NewTask("Gym", home.id, null)))

        val all = phone.content.changesSince(0, 100)
        assertEquals(listOf(1L, 2L, 3L), all.map { it.changeNumber })
        assertEquals(listOf(first.id, home.id, last.id), all.map { it.id })
        assertEquals(listOf(2L), phone.content.changesSince(1, 1).map { it.changeNumber })
        assertEquals(first.id, phone.content.find(first.id)?.id)
        assertEquals(2L, phone.content.find(home.id)?.changeNumber)
        assertNull(phone.content.find("33333333-3333-4333-8333-000000000001"))
        assertFalse("Tasks wipes nothing", phone.content.wipes)
    }

    @Test
    fun theOldRecordsThatTheCopyMarkedDeletedAreNeverSentAndTheCopiesAre() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        // As Tasks 1.0.0 took them from a backup, before Tasks had sync: it did not check a record's own ID.
        val version1 = "0f8fad5b-d9cb-169f-a165-70867728950e"
        val fields = RecordFields(version1, 1_000, 1_001, null)
        RecordWriter(phone.database, phone.database.lists(), clock, TestIdSource()).takeFromBackup(TaskListEntity(fields, 0, "Home"))
        RecordWriter(phone.database, phone.database.tasks(), clock, TestIdSource())
            .takeFromBackup(TaskEntity(fields, 0, INBOX, "Pills", 20_408, Repeat.DAILY.code, Weekdays.NONE, 20_408, 540, null))
        assertEquals(2, phone.repository.copyRecordsWithOtherIds())

        assertNull("no phone can take the old ones, so sync finds none", phone.content.find(version1))
        val batch = batchOf(phone)
        val tablet = phone("tablet")
        tablet.client.setOn(true)
        val taken = tablet.take(batch)

        assertEquals("the copies", 2, (taken as ImportResult.Taken).records)
        assertEquals(phone.records().filterNot { version1 in it }, tablet.records())
    }

    @Test
    fun aDeletedRecordThatNoPhoneCanTakeLeavesToSendSoNothingWaitsForSync() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        // Deleted already when Tasks 1.0.0 took it. The copy at a start leaves the same behind for one that was not.
        val fields = RecordFields("0f8fad5b-d9cb-169f-a165-70867728950e", 1_000, 1_001, 1_001)
        RecordWriter(phone.database, phone.database.lists(), clock, TestIdSource()).takeFromBackup(TaskListEntity(fields, 0, "Home"))
        assertTrue("its change is still to be looked at", phone.client.status(phone.call).hasOrdinaryChanges)

        val sent = phone.client.export(phone.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))

        assertEquals("sync finds no record to send", ExportResult.NothingToSend, sent)
        assertFalse("it left To send, so the Sync app is not asked to run for it again", phone.client.status(phone.call).hasOrdinaryChanges)
    }

    @Test
    fun aTitleThatAnOlderVersionStoredWronglyComesToOtherPhonesOnceItIsRepairedAndNeverWinsOverANewerEdit() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val milk = checkNotNull(phone.repository.addTask(NewTask("Milk", INBOX, null)))
        val bread = checkNotNull(phone.repository.addTask(NewTask("Bread", INBOX, null)))
        val tablet = syncingPhone("tablet")
        tablet.take(batchOf(phone))
        clock.advanceBy(60_000)
        listOf(milk, bread).forEach { phone.repository.changeTask(it.id, TaskEdit(title = "Two of them")) }
        // What SQLite made of "U+FEFF Two of them" in an older version.
        phone.database.useWriterConnection { it.executeSQL("UPDATE task SET title = ' Two of them'") }
        clock.advanceBy(60_000)
        tablet.repository.changeTask(bread.id, TaskEdit(title = "Three breads"))

        tablet.take(batchOf(phone))
        assertEquals("the tablet skips both as not valid", listOf("Milk", "Three breads"), listOf(milk, bread).map { tablet.stored(it).title })

        // The start of the phone after its update.
        assertEquals(2, phone.repository.repairRecordsOutsideLimits())
        tablet.take(batchOf(phone))
        phone.take(batchOf(tablet))

        assertEquals("the newer edit of the tablet stays", listOf("Two of them", "Three breads"), listOf(milk, bread).map { tablet.stored(it).title })
        assertEquals("and both phones hold the same", tablet.records(), phone.records())
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() {
        val phone = phone("phone")
        val fields = RecordFields("33333333-3333-4333-8333-000000000002", 100, 100, null)
        val title = "Pills".toByteArray()
        val task = { repeat: Int, minute: Int ->
            BackupRecord(
                TaskEntity.TABLE,
                fields,
                ByteBuffer.allocate(40 + title.size)
                    .put(ByteArray(16)).put(repeat.toByte()).put(0)
                    .putInt(20_408).putInt(if (repeat == 0) -1 else 20_408).putInt(minute).putLong(-1)
                    .putShort(title.size.toShort()).put(title).array(),
            )
        }
        val name = "Home".toByteArray()
        val list = BackupRecord(TaskListEntity.TABLE, fields, ByteBuffer.allocate(2 + name.size).putShort(name.size.toShort()).put(name).array())
        assertEquals(fields.id, phone.content.read(1, task(1, 540))?.id)
        assertEquals(fields.id, phone.content.read(1, list)?.id)
        assertNull("a time outside the day", phone.content.read(1, task(1, 1_440)))
        assertNull("a repeat this version does not know", phone.content.read(1, task(5, 540)))
        assertNull("another data version", phone.content.read(2, task(1, 540)))
        assertNull("another type", phone.content.read(1, BackupRecord("reminder", fields, task(1, 540).content)))
        assertNull("another length", phone.content.read(1, BackupRecord(TaskEntity.TABLE, fields, ByteArray(39))))
        assertNull("a list's name with no text", phone.content.read(1, BackupRecord(TaskListEntity.TABLE, fields, ByteArray(2))))
        assertNull("a time no record holds", phone.content.read(1, BackupRecord(TaskEntity.TABLE, fields.copy(updatedAt = -1), task(1, 540).content)))
        val version1 = fields.copy(id = "0f8fad5b-d9cb-169f-a165-70867728950e")
        assertNull("a task whose ID is not a version 4 UUID", phone.content.read(1, BackupRecord(TaskEntity.TABLE, version1, task(1, 540).content)))
        assertNull("a list whose ID is not a version 4 UUID", phone.content.read(1, BackupRecord(TaskListEntity.TABLE, version1, list.content)))
    }
}
