package app.shkriuss.feature.tasks

import android.content.Context
import android.database.SQLException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.systemSqliteDatabaseBuilder
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The repository on a real database in memory and a real preferences
 * file: every write is stamped and only marks deletes, every read leaves
 * deleted records out, the phone-only entries follow each write as the
 * spec's tables say (docs/apps/tasks/spec.md, "Reminders of a task" and
 * "Stopped between two writes"), and a write the database refuses changes
 * nothing.
 */
@RunWith(RobolectricTestRunner::class)
class TasksRepositoryTest {
    private val database: TasksDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30, 15))
    private val time = TasksTime(clock) { UTC }
    private val book = emptyBook()
    private val changes = mutableListOf<TaskChange>()
    private val repository = TasksRepository(database, clock, TestIdSource(), time, book, work = Dispatchers.Unconfined, onChange = { changes += it })

    @After
    fun closeTheDatabase() = database.close()

    private fun now() = time.reading()

    private fun tasks() = runBlocking { repository.tasks().first().getOrThrow() }

    private fun lists() = runBlocking { repository.lists().first().getOrThrow() }

    private fun row(id: String): TaskEntity = runBlocking { checkNotNull(database.tasks().find(id)) }

    private fun listRow(id: String): TaskListEntity = runBlocking { checkNotNull(database.lists().find(id)) }

    /** The stored rows of [ids], in their order, as a restore hands on the tasks it wrote. */
    private fun rows(vararg ids: String): List<TaskEntity> = runBlocking { ids.map { checkNotNull(database.tasks().find(it)) } }

    private fun add(title: String = "Pills", due: Due? = null, listId: String = INBOX): Task =
        runBlocking { checkNotNull(repository.addTask(NewTask(title, listId, due))) }

    private fun addList(name: String = "Home"): TaskList = runBlocking { checkNotNull(repository.addList(name)) }

    private fun tick(task: Task): Tick? = runBlocking { repository.tick(task.id, task.due?.day, task.due?.repeatKind ?: Repeat.ONCE) }

    private fun entryOf(task: Task): TaskEntry = book.entryOf(task.id, runBlocking { repository.findTask(task.id) }?.let(TaskReminders::numberOf))

    /** No two records of the two tables share a change number. */
    private fun changeNumbersAreRight() = runBlocking {
        val numbers = database.lists().all().map { it.changeNumber } + database.tasks().all().map { it.changeNumber }
        assertEquals(numbers.size, numbers.toSet().size)
    }

    // Lists.

    @Test
    fun aListIsStoredWithItsName() {
        val home = addList()

        assertEquals(TaskList(TestIdSource.idNumber(1), "Home", clock.nowMillis), home)
        assertEquals(listOf(home), lists())
        assertEquals(TaskList(home.id, "House", clock.nowMillis), runBlocking { repository.renameList(home.id, "House") })
        assertEquals(2L, listRow(home.id).changeNumber)
        changeNumbersAreRight()
    }

    @Test
    fun newListAddsNoListPast100() = runBlocking {
        repeat(TaskLimits.MOST_LISTS - 1) { repository.addList("List $it") }
        val deleted = checkNotNull(repository.addList("Deleted"))
        repository.deleteListWithItsTasks(deleted.id)
        assertNotNull("a deleted list does not count", repository.addList("Number 100"))

        assertNull(repository.addList("Number 101"))
        assertEquals(TaskLimits.MOST_LISTS, lists().size)
    }

    @Test
    fun aNameOutsideItsLimitsIsNeverWritten() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addList(" Home") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addList("h".repeat(61)) } }
        assertEquals(emptyList<TaskList>(), lists())
    }

    // Adding and changing a task.

    @Test
    fun aTaskIsStoredWithEveryColumnOfTheTable() {
        val home = addList()
        val gym = add("Gym", Due(day(2), GYM, 18 * 60 + 30), home.id)

        val row = row(gym.id)
        assertEquals(home.id, row.listId)
        assertEquals("Gym", row.title)
        assertEquals(20_775, row.dueDay)
        assertEquals(Repeat.WEEKLY.code, row.repeat)
        assertEquals(1 + 4 + 16, row.weekdays)
        assertEquals(20_773, row.repeatFrom)
        assertEquals(18 * 60 + 30, row.remindMinute)
        assertNull(row.doneAt)
        assertEquals(listOf(gym), tasks())
        assertEquals(Task(gym.id, home.id, "Gym", Due(day(2), GYM, 1110), null, clock.nowMillis), gym)
    }

    @Test
    fun aNewTaskWithAReminderCountsFromTheMinuteItIsSaved() {
        val pills = add(due = Due(day(1), PILLS, 540))
        val bank = add("Call the bank")

        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(pills)!!, monday(9, 30)), book.storedOf(pills.id))
        assertEquals("no reminder, no entry", TaskEntry(), book.storedOf(bank.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.ADDED, listOf(pills.id)), TaskChange(TaskChange.Kind.ADDED, listOf(bank.id))), changes)
    }

    @Test
    fun theFormAddsNoTaskPast5000() = runBlocking {
        repeat(TaskLimits.MOST_TASKS - 1) { repository.addTask(NewTask("Task $it", INBOX, null)) }
        val deleted = add("Deleted")
        repository.deleteTask(deleted.id)
        assertNotNull("a deleted task does not count", repository.addTask(NewTask("Number 5000", INBOX, null)))

        assertNull(repository.addTask(NewTask("Number 5001", INBOX, null)))
        assertEquals(TaskLimits.MOST_TASKS, tasks().size)
    }

    @Test
    fun aTaskOutsideItsLimitsIsNeverWritten() {
        listOf(
            NewTask("", INBOX, null),
            NewTask("Gym", "home", null),
            NewTask("Gym", INBOX, Due(day(1), GYM)),
            NewTask("Gym", INBOX, Due(MONDAY, null, 1_440)),
        ).forEach { task -> assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addTask(task) } } }
        assertEquals(emptyList<Task>(), tasks())
    }

    @Test
    fun aNewTimeCountsFromNowAndANewTitleOrListWritesNoEntries() = runBlocking {
        val pills = add(due = Due(day(1), PILLS, 540))
        book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 5L, showingMillis = 6L) }
        changes.clear()

        repository.changeTask(pills.id, TaskEdit(title = "Vitamins", listId = addList().id))
        assertEquals("a new title or list only: nothing more", 5L, entryOf(pills).snoozeMillis)

        clock.setTo(monday(10, 15))
        val later = repository.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(day(1), PILLS, 600), datesChanged = false, reminderChanged = true)))!!
        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(later)!!, monday(10, 15)), book.storedOf(pills.id))

        repository.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(day(1), PILLS, null), datesChanged = false, reminderChanged = true)))
        assertEquals("Remind me turned off: the entries go", TaskEntry(), book.storedOf(pills.id))
        assertEquals(
            listOf(TaskChange.Kind.NEW_TITLE_OR_LIST, TaskChange.Kind.NEW_TIME, TaskChange.Kind.NEW_TIME),
            changes.map { it.kind },
        )
    }

    @Test
    fun aSaveWithNoChangeWritesNothing() = runBlocking {
        val pills = add(due = Due(day(1), PILLS, 540))
        val before = row(pills.id)
        changes.clear()

        repository.changeTask(pills.id, TaskEdit(title = "Pills", due = dueEditOf(Due(day(1), PILLS, 540), datesChanged = true, reminderChanged = true)))

        assertEquals(before, row(pills.id))
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aNewTimeAloneKeepsTheDueDayThatDoneMovedWhileTheFormWasOpen() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        // The form opened on Monday's task; Done on the notification moved it to Tuesday.
        tick(pills)

        val saved = repository.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(MONDAY, PILLS, 600), datesChanged = false, reminderChanged = true)))!!

        assertEquals(Due(day(1), PILLS, 600), saved.due)
    }

    @Test
    fun aReminderTimeOnATaskWhoseDueDateWentWritesNothingAndNeverBringsTheDueDateBack() {
        val bank = add("Call the bank")
        val before = row(bank.id)
        changes.clear()

        // The form showed Monday; meanwhile the stored task has no due day. The time and the title changed in the form.
        val edit = TaskEdit(title = "Call mum", due = dueEditOf(Due(MONDAY, null, 600), datesChanged = false, reminderChanged = true))
        assertThrows(NoDueDateException::class.java) { runBlocking { repository.changeTask(bank.id, edit) } }

        assertEquals("nothing is written, the title neither", before, row(bank.id))
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aReminderTimeThatHasPassedOnTheDueDaySyncMovedMeanwhileWritesNothing() {
        // The form showed tomorrow; meanwhile sync moved the task to today, Monday. At 09:30 the new time 09:00 has passed there.
        val pills = add(due = Due(MONDAY, null, 10 * 60))
        val before = row(pills.id)
        changes.clear()

        val edit = TaskEdit(title = "Vitamins", due = dueEditOf(Due(day(1), null, 9 * 60), datesChanged = false, reminderChanged = true))
        val refused = assertThrows(ReminderPassedException::class.java) { runBlocking { repository.changeTask(pills.id, edit) } }

        assertEquals("the due date as stored now", Due(MONDAY, null, 10 * 60), refused.stored)
        assertEquals("what the save would write: the new time on that due date", Due(MONDAY, null, 9 * 60), refused.due)
        assertEquals("nothing is written, the title neither", before, row(pills.id))
        assertEquals(emptyList<TaskChange>(), changes)
        // A time still to come there is written on that day.
        val later = TaskEdit(due = dueEditOf(Due(day(1), null, 11 * 60), datesChanged = false, reminderChanged = true))
        assertEquals(Due(MONDAY, null, 11 * 60), runBlocking { repository.changeTask(pills.id, later) }!!.due)
    }

    @Test
    fun aDueDateRemovedInTheFormTakesTheReminderThatCameMeanwhileWithIt() = runBlocking {
        // The form showed no reminder; meanwhile the task got one. Only the due date changed in the form: it was removed.
        val pills = add(due = Due(day(1), PILLS, 540))

        val saved = repository.changeTask(pills.id, TaskEdit(due = dueEditOf(null, datesChanged = true, reminderChanged = false)))!!

        assertNull(saved.due)
        assertNull(row(pills.id).remindMinute)
    }

    @Test
    fun aNewDueDateAloneKeepsTheRepeatThatCameMeanwhileCountedFromIt() = runBlocking {
        // The form showed Monday, once; meanwhile sync brought "Gym", every Mon, Wed and Fri. Only the date changed: to Tuesday.
        val gym = add("Gym", Due(MONDAY, GYM))
        val edit = DueEdit(Due(day(1)), dateChanged = true, repeatChanged = false, daysChanged = false, reminderChanged = false)

        val saved = repository.changeTask(gym.id, TaskEdit(due = edit))!!

        assertEquals("the repeat that came, counted from Tuesday", Due(day(2), repeat(Repeat.WEEKLY, day(1), DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)), saved.due)
    }

    @Test
    fun aNewDueDateAloneDoesNotBringBackARepeatThatSyncRemoved() = runBlocking {
        // The form showed "Gym", every Mon, Wed and Fri; meanwhile sync removed the repeat. Only the date changed: to Thursday.
        val gym = add("Gym", Due(MONDAY))
        val form = Due(day(4), repeat(Repeat.WEEKLY, day(3), DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
        val edit = DueEdit(form, dateChanged = true, repeatChanged = false, daysChanged = false, reminderChanged = false)

        val saved = repository.changeTask(gym.id, TaskEdit(due = edit))!!

        assertEquals("the new date, with no repeat", Due(day(3)), saved.due)
    }

    @Test
    fun aNewRepeatAloneCountsFromTheDueDateThatCameMeanwhile() = runBlocking {
        // The form showed Monday; meanwhile sync moved the task to Wednesday. Only the repeat changed: to every day.
        val pills = add(due = Due(day(2)))
        val edit = DueEdit(Due(MONDAY, PILLS), dateChanged = false, repeatChanged = true, daysChanged = false, reminderChanged = false)

        val saved = repository.changeTask(pills.id, TaskEdit(due = edit))!!

        assertEquals("every day from Wednesday: Monday does not come back", Due(day(2), repeat(Repeat.DAILY, day(2))), saved.due)
    }

    @Test
    fun newDaysAloneDoNotBringBackARepeatThatSyncRemoved() = runBlocking {
        // The form showed "Gym" on Wednesday; meanwhile sync removed the repeat. Only the days changed: Tuesday added.
        val gym = add("Gym", Due(day(2)))
        val days = repeat(Repeat.WEEKLY, day(2), DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val edit = DueEdit(Due(day(2), days), dateChanged = false, repeatChanged = false, daysChanged = true, reminderChanged = false)

        val saved = repository.changeTask(gym.id, TaskEdit(title = "Swim", due = edit))!!

        assertEquals(Due(day(2)), saved.due)
        assertEquals("the title is written", "Swim", saved.title)
    }

    @Test
    fun newDaysAloneOnARepeatThatIsNoLongerEveryWeekKeepTheDatesAsStored() = runBlocking {
        // The form showed every Monday; meanwhile sync made it "Rent", every month from Sat 31 Oct, due Mon 30 Nov. Only the days changed.
        val rent = add("Rent", Due(LocalDate.of(2026, 11, 30), RENT))
        val before = row(rent.id)
        changes.clear()
        val days = repeat(Repeat.WEEKLY, LocalDate.of(2026, 11, 30), DayOfWeek.MONDAY, DayOfWeek.TUESDAY)
        val edit = DueEdit(Due(LocalDate.of(2026, 11, 30), days), dateChanged = false, repeatChanged = false, daysChanged = true, reminderChanged = false)

        val saved = repository.changeTask(rent.id, TaskEdit(due = edit))!!

        assertEquals("still every month from 31 Oct: the 31st of each month stays", Due(LocalDate.of(2026, 11, 30), RENT), saved.due)
        assertEquals("nothing is written", before, row(rent.id))
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aNewRepeatOnATaskWhoseDueDateWentWritesNothingAndAsksForADateToRepeatIt() {
        val bank = add("Call the bank")
        val before = row(bank.id)
        changes.clear()

        // The form showed Monday; meanwhile the stored task has no due day. The repeat and the title changed in the form.
        val edit = TaskEdit(title = "Call mum", due = DueEdit(Due(MONDAY, PILLS), dateChanged = false, repeatChanged = true, daysChanged = false, reminderChanged = false))
        val refused = assertThrows(NoDueDateException::class.java) { runBlocking { repository.changeTask(bank.id, edit) } }

        assertTrue("the form asks for a date to repeat the task", refused.forRepeat)
        assertEquals("nothing is written, the title neither", before, row(bank.id))
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aReminderThatHasPassedOnTheDueDayTheSaveGivesWritesNothingAndSaysWhatTheSaveWouldWrite() {
        // The form showed "Gym" every Friday, due Friday at 09:00, and the date changed to today, Monday: still Friday.
        // Meanwhile sync made it every day from Friday. Counted from Monday, it is due today, where 09:00 has passed at 09:30.
        val gym = add("Gym", Due(day(4), repeat(Repeat.DAILY, day(4)), 9 * 60))
        val before = row(gym.id)
        changes.clear()

        val form = Due(day(4), repeat(Repeat.WEEKLY, MONDAY, DayOfWeek.FRIDAY), 9 * 60)
        val edit = TaskEdit(due = DueEdit(form, dateChanged = true, repeatChanged = false, daysChanged = false, reminderChanged = false))
        val refused = assertThrows(ReminderPassedException::class.java) { runBlocking { repository.changeTask(gym.id, edit) } }

        assertEquals("the new date, with the repeat that came", Due(MONDAY, repeat(Repeat.DAILY, MONDAY), 9 * 60), refused.due)
        assertEquals("the due date as stored now", Due(day(4), repeat(Repeat.DAILY, day(4)), 9 * 60), refused.stored)
        assertEquals("nothing is written", before, row(gym.id))
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aSaveIntoAListDeletedInThatMomentPutsTheTaskInInbox() = runBlocking {
        // The form opened on Home, and Home was deleted before its Save.
        val home = addList()
        val bank = add("Call the bank")
        repository.deleteListWithItsTasks(home.id)

        assertEquals(INBOX, repository.addTask(NewTask("Pay rent", home.id, null))!!.listId)
        assertEquals(INBOX, repository.changeTask(bank.id, TaskEdit(listId = home.id))!!.listId)
        // A list that was never stored too: only a restore, or later sync, makes a task whose list is gone.
        assertEquals(INBOX, repository.addTask(NewTask("Gym", "00000000-0000-4000-8000-0000000000ff", null))!!.listId)
    }

    @Test
    fun aTaskWhoseListIsGoneKeepsItsListIdWhenOnlyItsTitleChanges() = runBlocking {
        val home = addList()
        val bank = add("Call the bank", listId = home.id)
        database.deleteOnlyTheList(home.id, clock)

        assertEquals(home.id, repository.changeTask(bank.id, TaskEdit(title = "Call mum"))!!.listId)
    }

    @Test
    fun aDeletedTaskIsNotChanged() = runBlocking {
        val bank = add("Call the bank")
        repository.deleteTask(bank.id)
        assertNull(repository.changeTask(bank.id, TaskEdit(title = "Call mum")))
        assertEquals("Call the bank", row(bank.id).title)
    }

    // Ticks.

    @Test
    fun aTickMarksATaskDoneAndItsEntriesGo() {
        val bank = add("Call the bank", Due(MONDAY, null, 14 * 60))
        changes.clear()
        clock.setTo(monday(14, 5))

        val tick = tick(bank)!!

        assertNull(tick.next)
        assertEquals(clock.nowMillis, row(bank.id).doneAt)
        assertEquals(TaskEntry(), book.storedOf(bank.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.DONE, listOf(bank.id))), changes)
        assertNull("a second tick does not count", tick(bank))
    }

    @Test
    fun aTickMovesARepeatingTaskToItsNextDateAfterTodayAndItCountsFromNow() {
        // "Pills", due Mon 16 Nov, done on Thu 19 Nov: Fri 20 Nov. Monday to Thursday are skipped.
        val pills = add(due = Due(MONDAY, PILLS, 540))
        clock.setTo(MONDAY.plusDays(3).atTime(8, 0))

        val tick = tick(pills)!!

        assertEquals(day(4), tick.next)
        assertEquals(Due(day(4), PILLS, 540), tick.task.due)
        assertTrue("it stays open", tick.task.isOpen)
        assertEquals(20_773, row(pills.id).repeatFrom)
        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(tick.task)!!, MONDAY.plusDays(3).atTime(8, 0)), book.storedOf(pills.id))
        assertEquals(TaskChange.Kind.MOVED, changes.last().kind)
    }

    @Test
    fun theSpecsExamplesOfTheNextDueDay() {
        // "Rent", due Sat 31 Oct, done that day, and each time on its due day.
        var rent = add("Rent", Due(RENT.from, RENT))
        val dues = mutableListOf<LocalDate>()
        repeat(5) {
            clock.setTo(checkNotNull(rent.due).day.atTime(12, 0))
            rent = tick(rent)!!.task
            dues += checkNotNull(rent.due).day
        }
        assertEquals(listOf("2026-11-30", "2026-12-31", "2027-01-31", "2027-02-28", "2027-03-31").map(LocalDate::parse), dues)

        // "Gym", due Wed 18 Nov, done early, on Tue 17 Nov: Fri 20 Nov.
        clock.setTo(MONDAY.plusDays(1).atTime(12, 0))
        val gym = add("Gym", Due(day(2), GYM))
        assertEquals(day(4), tick(gym)!!.next)

        // Every year from Tue 29 Feb 2028: Wed 28 Feb 2029.
        clock.setTo(LocalDate.of(2028, 2, 29).atTime(12, 0))
        val leap = repeat(Repeat.YEARLY, LocalDate.of(2028, 2, 29))
        assertEquals(LocalDate.of(2029, 2, 28), tick(add("Birthday", Due(leap.from, leap)))!!.next)
    }

    @Test
    fun aRepeatingTaskWithNoDateLeftUpTo9999IsDoneInstead() {
        val last = add("Last", Due(TaskLimits.LAST_DAY, repeat(Repeat.DAILY, TaskLimits.LAST_DAY)))
        val tick = tick(last)!!
        assertNull(tick.next)
        assertEquals(clock.nowMillis, tick.task.doneAt)
    }

    @Test
    fun aTickCountsOnlyWhileTheTaskIsOpenWithTheDueDayAndRepeatItsRowShowed() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS))
        tick(pills)!!
        // The second tick carries Monday, the day its row showed: the task moved one date only.
        assertNull(tick(pills))
        assertEquals(day(1), row(pills.id).dueDay?.let { LocalDate.ofEpochDay(it.toLong()) })
        assertNull("another repeat", repository.tick(pills.id, day(1), Repeat.WEEKLY))

        val bank = add("Call the bank")
        repository.deleteTask(bank.id)
        assertNull("a task deleted in that moment", tick(bank))
        assertNull("no such task", repository.tick("00000000-0000-4000-8000-0000000000ff", null, Repeat.ONCE))
    }

    @Test
    fun undoOfATickPutsBackTheDueDayAndTheDoneTimeAndCountsFromNow() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val bank = add("Call the bank")
        val moved = tick(pills)!!
        val done = tick(bank)!!
        clock.setTo(monday(9, 45))

        assertEquals(1, repository.undo(moved.undo).size)
        assertEquals(1, repository.undo(done.undo).size)

        assertEquals(Due(MONDAY, PILLS, 540), repository.findTask(pills.id)!!.due)
        assertNull(repository.findTask(bank.id)!!.doneAt)
        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(pills)!!, monday(9, 45)), book.storedOf(pills.id))
        changeNumbersAreRight()
    }

    // Opening a done task again.

    @Test
    fun aDoneTaskOpenedAgainCountsFromNowForTheNumberItWillHave() = runBlocking {
        val bank = add("Call the bank", Due(day(1), null, 600))
        tick(bank)
        clock.setTo(monday(11, 0))

        val opened = repository.reopen(bank.id)!!

        assertTrue(opened.isOpen)
        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(opened)!!, monday(11, 0)), book.storedOf(bank.id))
        assertEquals(TaskChange.Kind.OPENED_AGAIN, changes.last().kind)
        assertNull("a cleared tick twice opens it once", repository.reopen(bank.id))
    }

    @Test
    fun aClearedTickTwiceKeepsTheMarkOfThePressThatCounted() {
        // A database in a file, so that a read can run while a write is open, as in the app.
        context.deleteDatabase(FILE_DATABASE)
        val fileDatabase = systemSqliteDatabaseBuilder<TasksDatabase>(DatabaseFile(context, FILE_DATABASE, folders = emptyList())).build()
        val inWrite = CompletableDeferred<Unit>()
        val mayCommit = CompletableDeferred<Unit>()
        // The first reopen's write waits, inside its transaction, until the test lets it commit.
        val holdingClock = object : Clock {
            @Volatile var hold = false

            override fun nowMillis(): Long {
                if (hold) {
                    hold = false
                    inWrite.complete(Unit)
                    runBlocking { mayCommit.await() }
                }
                return clock.nowMillis
            }
        }
        val fileRepository = TasksRepository(fileDatabase, holdingClock, TestIdSource(), time, book, work = Dispatchers.Unconfined)
        try {
            runBlocking {
                val bank = checkNotNull(fileRepository.addTask(NewTask("Call the bank", INBOX, Due(MONDAY, null, 10 * 60))))
                checkNotNull(fileRepository.tick(bank.id, MONDAY, Repeat.ONCE))
                holdingClock.hold = true

                val first = async(Dispatchers.IO) { fileRepository.reopen(bank.id, readingAt(monday(9, 59, 50))) }
                inWrite.await()
                // The second press, a minute later, comes while the first is writing.
                val second = async(Dispatchers.IO) { fileRepository.reopen(bank.id, readingAt(monday(10, 0, 5))) }
                delay(300)
                mayCommit.complete(Unit)

                assertNotNull(first.await())
                assertNull(second.await())
                assertEquals("the mark of the press that counted", monday(9, 59), book.entryOf(bank.id, TaskReminders.numberOf(bank)).mark)
            }
        } finally {
            mayCommit.complete(Unit)
            fileDatabase.close()
            context.deleteDatabase(FILE_DATABASE)
        }
    }

    @Test
    fun aClearedTickThatComesWhileATickFinishesKeepsItsMark() {
        val work = HoldingDispatcher()
        val held = TasksRepository(database, clock, TestIdSource(), time, book, work = work)
        val bank = runBlocking { checkNotNull(held.addTask(NewTask("Call the bank", INBOX, Due(MONDAY, null, 10 * 60)))) }

        // The tick's next turn on the lock waits. Another screen clears the tick meanwhile.
        work.holdNext = true
        val tick = thread { runBlocking { held.tick(bank.id, MONDAY, Repeat.ONCE, readingAt(monday(9, 40))) } }
        work.holding.await(5, TimeUnit.SECONDS)
        runBlocking { held.reopen(bank.id, readingAt(monday(9, 41))) }
        work.release.countDown()
        tick.join(5_000)

        // Either the reopen came first and found the task open, or it came after the tick and counts from its press.
        val task = checkNotNull(runBlocking { held.findTask(bank.id) })
        val entry = book.entryOf(task.id, TaskReminders.numberOf(task))
        if (task.isOpen) assertEquals(monday(9, 41), entry.mark) else assertEquals(TaskEntry(), book.storedOf(bank.id))
    }

    @Test
    fun theEntriesOfAnOpeningAgainThatTheDatabaseRefusedCountForNothing() = runBlocking {
        val bank = add("Call the bank", Due(day(1), null, 600))
        tick(bank)
        database.refuseWritesTo(TaskEntity.TABLE)

        assertThrows(SQLException::class.java) { runBlocking { repository.reopen(bank.id) } }

        assertEquals("the task stays done", clock.nowMillis, row(bank.id).doneAt)
        // The entries were written first, for the number the task would have. A done task has none, so they count for nothing.
        assertEquals(TaskReminders.numberOf(Due(day(1), null, 600)), book.storedOf(bank.id).number)
        assertEquals(TaskEntry(), entryOf(bank))
    }

    // Deletes and Undo.

    @Test
    fun aDeleteOnlyMarksTheTaskAndItsEntriesGo() = runBlocking {
        val pills = add(due = Due(day(1), PILLS, 540))

        val undo = repository.deleteTask(pills.id)!!

        assertNotNull(row(pills.id).record.deletedAt)
        assertEquals("Pills", row(pills.id).title)
        assertEquals(emptyList<Task>(), tasks())
        assertEquals(TaskEntry(), book.storedOf(pills.id))
        assertNull("deleted twice", repository.deleteTask(pills.id))

        clock.setTo(monday(9, 50))
        assertEquals(listOf(pills.id), repository.undo(undo).map { it.id })
        assertEquals(TaskEntry.countingFrom(TaskReminders.numberOf(pills)!!, monday(9, 50)), book.storedOf(pills.id))
    }

    @Test
    fun deletingAListDeletesItsTasksOpenAndDoneAndUndoBringsAllBack() = runBlocking {
        val home = addList()
        val work = addList("Work")
        val dishes = add("Dishes", listId = home.id)
        val bins = add("Bins", listId = home.id)
        tick(bins)
        val report = add("Report", listId = work.id)

        val undo = repository.deleteListWithItsTasks(home.id)!!

        assertEquals(listOf(work), lists())
        assertEquals(listOf(report.id), tasks().map { it.id })
        assertEquals(2, undo.taskCount)
        assertEquals(TaskChange.Kind.DELETED, changes.last().kind)
        assertEquals(setOf(dishes.id, bins.id), changes.last().ids.toSet())

        repository.undo(undo)

        assertEquals(setOf(home, work), lists().toSet())
        assertEquals(setOf(dishes.id, bins.id, report.id), tasks().map { it.id }.toSet())
        assertNotNull("the done task comes back done", repository.findTask(bins.id)!!.doneAt)
        changeNumbersAreRight()
    }

    @Test
    fun deleteDoneTasksDeletesThoseThatAreStillDone() = runBlocking {
        val dishes = add("Dishes")
        val bins = add("Bins")
        val open = add("Open")
        tick(dishes)
        tick(bins)
        repository.reopen(bins.id)

        val undo = repository.deleteDone(INBOX, listOf(dishes.id, bins.id, open.id))!!

        assertEquals(1, undo.taskCount)
        assertEquals(setOf(bins.id, open.id), tasks().map { it.id }.toSet())
        assertNull("none is done", repository.deleteDone(INBOX, listOf(open.id)))
    }

    @Test
    fun deleteDoneTasksLeavesADoneTaskThatMovedToAnotherListMeanwhile() = runBlocking {
        val home = addList("Home")
        val work = addList("Work")
        val dishes = add("Dishes", listId = home.id)
        val report = add("Report", listId = home.id)
        tick(dishes)
        tick(report)
        // The question counted both. Then sync, or another window, moves Report to Work.
        repository.changeTask(report.id, TaskEdit(listId = work.id))

        val undo = repository.deleteDone(home.id, listOf(dishes.id, report.id))!!

        assertEquals(1, undo.taskCount)
        assertEquals(listOf(report.id), tasks().map { it.id })
        assertEquals(work.id, row(report.id).listId)
    }

    @Test
    fun deleteDoneTasksInInboxTakesTheDoneTasksOfADeletedList() = runBlocking {
        val home = addList("Home")
        val dishes = add("Dishes", listId = home.id)
        tick(dishes)
        // Home is deleted, and Dishes came into it too late to be counted: it shows in Inbox.
        repository.deleteList(home.id, counted = emptyList())

        assertNull("it no longer shows in Home", repository.deleteDone(home.id, listOf(dishes.id)))
        assertEquals(1, repository.deleteDone(INBOX, listOf(dishes.id))!!.taskCount)
        assertEquals(emptyList<Task>(), tasks())
    }

    @Test
    fun deleteListDeletesOnlyTheTasksItsQuestionCounted() = runBlocking {
        val home = addList("Home")
        val work = addList("Work")
        val dishes = add("Dishes", listId = home.id)
        val bins = add("Bins", listId = home.id)
        val counted = listOf(dishes.id, bins.id)
        // After the question opened, sync brings a new task into Home and moves Bins to Work.
        val milk = add("Milk", listId = home.id)
        repository.changeTask(bins.id, TaskEdit(listId = work.id))

        val undo = repository.deleteList(home.id, counted)!!

        assertEquals("the list and Dishes", 1, undo.taskCount)
        assertEquals(setOf(bins.id, milk.id), tasks().map { it.id }.toSet())
        assertEquals("Milk stays, and shows in Inbox", INBOX, TaskOrder.listIdShown(tasks().single { it.id == milk.id }, lists().map { it.id }.toSet()))
        assertEquals(work.id, row(bins.id).listId)
    }

    @Test
    fun undoActsOnlyOnRecordsThatDidNotChangeSince() = runBlocking {
        val home = addList()
        val dishes = add("Dishes", listId = home.id)
        val bins = add("Bins", listId = home.id)
        val undo = repository.deleteListWithItsTasks(home.id)!!
        // Before Undo, a restore brings Bins back, and an edit changes it.
        RecordWriter(database, database.tasks(), clock, TestIdSource()).restore(bins.id)
        repository.changeTask(bins.id, TaskEdit(title = "Bins out"))

        val back = repository.undo(undo)

        assertEquals("only the task that did not change since", listOf(dishes.id), back.map { it.id })
        assertEquals("Bins out", row(bins.id).title)
        assertEquals("the list did not change since, and comes back", listOf(home), lists())
        // A tick undone twice acts once.
        val tick = tick(repository.findTask(dishes.id)!!)!!
        assertEquals(1, repository.undo(tick.undo).size)
        assertEquals(0, repository.undo(tick.undo).size)
    }

    // After a restore (spec, "Backup contents", point 3).

    @Test
    fun afterARestoreEachTaskItTookCountsFromThenAndOneWithNoReminderKeepsNoEntry() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val bank = add("Call the bank", Due(MONDAY, remindMinute = 600))
        val gym = add("Gym", Due(day(2), GYM, 1_110))
        val dishes = add("Dishes")
        val pillsNumber = checkNotNull(TaskReminders.numberOf(pills.due!!))
        // "Pills" was snoozed and shows. "Gym" came back deleted from the backup, and still had entries here.
        book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 5L, showingMillis = 6L) }
        RecordWriter(database, database.tasks(), clock, TestIdSource()).markDeleted(gym.id)
        // "Dishes" came back with its reminder turned off, and still had the entries of its old reminder here.
        book.update(listOf(dishes.id)) { _, _ -> TaskEntry.countingFrom(pillsNumber, monday(9)) }
        val bankBefore = book.storedOf(bank.id)
        changes.clear()

        // As the backup content hands them on. "Call the bank" was not taken.
        clock.setTo(monday(12, 0, 30))
        val taken = rows(pills.id, gym.id, dishes.id, pills.id)
        repository.restore { taken }

        assertEquals("no snooze and nothing on screen, counted from 12:00", TaskEntry.countingFrom(pillsNumber, monday(12)), book.storedOf(pills.id))
        assertEquals("a deleted one keeps no entry", TaskEntry(), book.storedOf(gym.id))
        assertEquals("nor one with no reminder", TaskEntry(), book.storedOf(dishes.id))
        assertEquals("one that was not taken stays as it was", bankBefore, book.storedOf(bank.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.RESTORED, listOf(pills.id, gym.id, dishes.id))), changes)
    }

    @Test
    fun afterARestoreADoneTaskLosesItsEntries() = runBlocking {
        val bank = add("Call the bank", Due(MONDAY, remindMinute = 600))
        // The restore took it done: a newer edit from another phone.
        RecordWriter(database, database.tasks(), clock, TestIdSource()).update(bank.id) { it.copy(doneAt = 1_000L) }
        assertTrue("its entries are still there", !book.storedOf(bank.id).isEmpty)

        val taken = rows(bank.id)
        repository.restore { taken }

        assertEquals(TaskEntry(), book.storedOf(bank.id))
    }

    @Test
    fun aRestoreThatTookNothingStillLetsTheNotificationsFollow() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val before = book.storedOf(pills.id)
        changes.clear()

        repository.restore { emptyList() }

        assertEquals(before, book.storedOf(pills.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.RESTORED, emptyList())), changes)
    }

    @Test
    fun afterARestoreNothingIsReadFromTheDatabase() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val pillsNumber = checkNotNull(TaskReminders.numberOf(pills.due!!))
        val taken = rows(pills.id)
        book.update(listOf(pills.id)) { _, entry -> entry.copy(snoozeMillis = 5L, showingMillis = 6L) }
        changes.clear()
        // As when the database cannot be read just after the restore wrote: the step still does all of its work.
        database.refuseReadsOf(TaskEntity.TABLE)

        clock.setTo(monday(12, 0, 30))
        repository.restore { taken }

        assertEquals("no snooze and nothing on screen, counted from 12:00", TaskEntry.countingFrom(pillsNumber, monday(12)), book.storedOf(pills.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.RESTORED, listOf(pills.id))), changes)
    }

    @Test
    fun anEditThatComesDuringARestoreWaitsUntilTheRestoreHasWrittenItsEntries() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val taken = rows(pills.id)
        val test = this
        var saving: Deferred<Task?>? = null

        repository.restore {
            // The restore's transaction is written. Before its entries, the user saves Pills with a new reminder time.
            val save = test.async(Dispatchers.Default) {
                repository.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(MONDAY, PILLS, 600), datesChanged = false, reminderChanged = true)))
            }
            saving = save
            // It waits for the restore, however long this gives it.
            withTimeoutOrNull(500) { save.await() }
            taken
        }
        checkNotNull(checkNotNull(saving).await())

        val number = TaskReminders.numberOf(row(pills.id))
        assertNotEquals("the save gave Pills a new reminder number", TaskReminders.numberOf(taken.single()), number)
        assertEquals("the entries are those of the save, which came last", number, book.storedOf(pills.id).number)
    }

    // Records that Tasks 1.0.0 took with another kind of ID (spec, "Backup contents", point 5).

    /** Stores [row] as Tasks 1.0.0 took it from a backup: it did not check a record's own ID. */
    private fun takenByVersion1(row: TaskListEntity) = runBlocking { RecordWriter(database, database.lists(), clock, TestIdSource()).takeFromBackup(row) }

    /** Stores [row] as Tasks 1.0.0 took it from a backup: it did not check a record's own ID. */
    private fun takenByVersion1(row: TaskEntity) = runBlocking { RecordWriter(database, database.tasks(), clock, TestIdSource()).takeFromBackup(row) }

    /** A list with the own ID [id], as a backup holds it. */
    private fun oldList(id: String, name: String = "Home") = TaskListEntity(RecordFields(id, 1_000, 2_000, null), 0, name)

    /** "Pills" with the own ID [id], every day from Monday, due Monday at 09:00, in Inbox, as a backup holds it. */
    private fun oldTask(id: String, title: String = "Pills") =
        TaskEntity(RecordFields(id, 1_000, 2_000, null), 0, INBOX, title, MONDAY_DAY, Repeat.DAILY.code, Weekdays.NONE, MONDAY_DAY, 540, null)

    /** The stored tasks that are not deleted, done ones too, in the order they were written. */
    private fun liveRows(): List<TaskEntity> = runBlocking { database.tasks().all().filter { it.record.deletedAt == null } }

    @Test
    fun aListAndTasksWithAnotherKindOfIdAreCopiedUnderNewIdsAndTheOldOnesMarkedDeleted() = runBlocking {
        val dishes = add("Dishes")
        val oldPills = oldTask(UPPER_CASE_ID)
        val oldBank = TaskEntity(RecordFields(OTHER_VARIANT_ID, 1_000, 2_000, null), 0, INBOX, "Call the bank", MONDAY_DAY, Repeat.ONCE.code, Weekdays.NONE, null, 600, 1_500L)
        takenByVersion1(oldList(VERSION_1_ID))
        takenByVersion1(oldPills)
        takenByVersion1(oldBank)
        val pillsNumber = checkNotNull(TaskReminders.numberOf(oldPills))
        book.update(listOf(UPPER_CASE_ID)) { _, _ -> TaskEntry.countingFrom(pillsNumber, monday(8)) }
        assertThrows("a save into the old list fails as a refused write does, and the form says so", SQLException::class.java) {
            runBlocking { repository.addTask(NewTask("Sweep", VERSION_1_ID, null)) }
        }
        assertThrows("so does a move of a task into it", SQLException::class.java) {
            runBlocking { repository.changeTask(dishes.id, TaskEdit(listId = VERSION_1_ID)) }
        }
        assertEquals("nothing is written", listOf("Dishes", "Pills", "Call the bank"), liveRows().map { it.title })
        assertEquals(INBOX, row(dishes.id).listId)
        val dishesBefore = row(dishes.id)
        changes.clear()

        clock.setTo(monday(12, 0, 30))
        assertEquals("one list and two tasks", 3, repository.copyRecordsWithOtherIds())

        val home = lists().single()
        assertEquals("Home", home.name)
        assertTrue("a version 4 ID", RecordIds.allows(home.id))
        assertNotNull("the old list is marked deleted", listRow(VERSION_1_ID).record.deletedAt)
        val (pills, bank) = liveRows().filter { it.record.id != dishes.id }
        assertEquals("all but the record fields", oldPills.copy(record = pills.record, changeNumber = pills.changeNumber), pills)
        assertEquals("all but the record fields", oldBank.copy(record = bank.record, changeNumber = bank.changeNumber), bank)
        listOf(home.id, pills.record.id, bank.record.id).forEach { id ->
            assertTrue("a version 4 ID", RecordIds.allows(id))
            assertFalse("a new one", id in listOf(VERSION_1_ID, UPPER_CASE_ID, OTHER_VARIANT_ID))
        }
        assertEquals("a new ID and updatedAt, and the old task's createdAt", RecordFields(pills.record.id, 1_000, clock.nowMillis, null), pills.record)
        assertEquals("the same for the list", RecordFields(home.id, 1_000, clock.nowMillis, null), listRow(home.id).record)
        listOf(UPPER_CASE_ID, OTHER_VARIANT_ID).forEach { assertNotNull("the old task is marked deleted", row(it).record.deletedAt) }
        assertEquals("the old task's entries go", TaskEntry(), book.storedOf(UPPER_CASE_ID))
        assertEquals("the copy takes the old task's mark", TaskEntry.countingFrom(pillsNumber, monday(8)), book.storedOf(pills.record.id))
        assertEquals(
            "so the reminder of 09:00, which Tasks has not shown, still shows, late",
            TaskAlarm.Due(now().millisOf(monday(9))),
            TaskReminders.alarmOf(TasksRepository.taskOf(pills), book.storedOf(pills.record.id), now()),
        )
        assertEquals("a done copy keeps no entry", TaskEntry(), book.storedOf(bank.record.id))
        assertEquals(
            "the notifications of the old ones go, and the copies' follow",
            listOf(
                TaskChange(TaskChange.Kind.DELETED, listOf(UPPER_CASE_ID, OTHER_VARIANT_ID)),
                TaskChange(TaskChange.Kind.RESTORED, listOf(pills.record.id, bank.record.id)),
            ),
            changes,
        )
        assertEquals("a record with a version 4 ID stays as it was", dishesBefore, row(dishes.id))
        changeNumbersAreRight()
        assertEquals("a save into the copy works", home.id, repository.addTask(NewTask("Sweep", home.id, null))?.listId)
        assertEquals(
            "a save from a form that still names the old list keeps the task, in Inbox, as for any deleted list",
            INBOX,
            repository.addTask(NewTask("Mop", VERSION_1_ID, null))?.listId,
        )
    }

    @Test
    fun aCopyKeepsItsPlaceAmongTasksWithNoDueDayAndAmongListsOfOneName() = runBlocking {
        val dishes = add("Dishes")
        val newerHome = addList("Home")
        // Both made before "Dishes" and the newer "Home", at 1_000.
        takenByVersion1(row(dishes.id).copy(record = RecordFields(UPPER_CASE_ID, 1_000, 2_000, null), changeNumber = 0, title = "Pills"))
        takenByVersion1(oldList(VERSION_1_ID))
        clock.setTo(monday(12, 0, 30))

        assertEquals(2, repository.copyRecordsWithOtherIds())

        val pills = tasks().single { it.title == "Pills" }
        val home = lists().single { it.id != newerHome.id }
        assertEquals(
            "the oldest first, among tasks with no due day",
            listOf(pills.id, dishes.id),
            TaskOrder.inList(tasks(), lists(), INBOX).open.map { it.task.id },
        )
        assertEquals("the oldest first, among lists of one name", listOf(home.id, newerHome.id), TaskOrder.byName(lists()).map { it.id })
    }

    @Test
    fun aCopyTakesTheSnoozeOfItsOldTaskAndNothingThatWasOnScreen() = runBlocking {
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldPills)
        takenByVersion1(oldTask(VERSION_1_ID, "Vitamins"))
        val number = checkNotNull(TaskReminders.numberOf(oldPills))
        clock.setTo(monday(9, 5))
        val snoozeEnd = now().millisOf(monday(9, 11))
        // "Pills" showed at 09:00 and was snoozed at 09:01. The reminder of "Vitamins" is on screen since 09:00.
        book.update(listOf(UPPER_CASE_ID, VERSION_1_ID)) { id, _ ->
            if (id == UPPER_CASE_ID) {
                TaskEntry(number, monday(9), snoozeMillis = snoozeEnd)
            } else {
                TaskEntry(number, monday(9), showingMillis = now().millisOf(monday(9)))
            }
        }

        assertEquals(2, repository.copyRecordsWithOtherIds())

        val (pills, vitamins) = liveRows()
        assertEquals("the snooze goes on under the new ID", TaskEntry(number, monday(9), snoozeMillis = snoozeEnd), book.storedOf(pills.record.id))
        assertEquals(
            TaskAlarm.Snooze(snoozeEnd),
            TaskReminders.alarmOf(TasksRepository.taskOf(pills), book.storedOf(pills.record.id), now()),
        )
        assertEquals("nothing of a copy is on screen", TaskEntry(number, monday(9)), book.storedOf(vitamins.record.id))
        assertNull(
            "its reminder of 09:00 was shown, so no alarm waits",
            TaskReminders.alarmOf(TasksRepository.taskOf(vitamins), book.storedOf(vitamins.record.id), now()),
        )
        assertEquals("the old tasks' entries go", setOf(pills.record.id, vitamins.record.id), book.entries.value.keys)
    }

    @Test
    fun aCopyWhoseOldTaskHasNoMarkForItsReminderNumberCountsFromTheCurrentMinute() = runBlocking {
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldPills)
        takenByVersion1(oldTask(VERSION_1_ID, "Vitamins"))
        val number = checkNotNull(TaskReminders.numberOf(oldPills))
        // Written for another reminder number, as before a change of the time. "Vitamins" has no entry.
        book.update(listOf(UPPER_CASE_ID)) { _, _ -> TaskEntry(number + 1, monday(8), snoozeMillis = now().millisOf(monday(9, 40))) }
        clock.setTo(monday(12, 0, 30))

        assertEquals(2, repository.copyRecordsWithOtherIds())

        val copies = liveRows().map { it.record.id }
        copies.forEach { assertEquals(TaskEntry.countingFrom(number, monday(12)), book.storedOf(it)) }
        assertEquals("the old task's entries go", copies.toSet(), book.entries.value.keys)
    }

    /**
     * A repository on the same database and the same file of entries, whose
     * book throws right after its write number [write] is in the file, as
     * when Tasks stops at that moment.
     */
    private fun stoppingAfterBookWrite(write: Int, ids: TestIdSource): TasksRepository {
        var writes = 0
        val file = context.getSharedPreferences(TaskBook.FILE, Context.MODE_PRIVATE)
        val stopping = TaskBook(HookedPreferences(file) { if (++writes == write) throw IllegalStateException("Tasks stops here") })
        return TasksRepository(database, clock, ids, time, stopping, work = Dispatchers.Unconfined, onChange = { changes += it })
    }

    /** The book that the next start reads from the file. */
    private fun bookOfTheNextStart() = TaskBook(context.getSharedPreferences(TaskBook.FILE, Context.MODE_PRIVATE))

    @Test
    fun aStopBeforeTheCopiesAreStoredLosesNoReminder() = runBlocking {
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldPills)
        val number = checkNotNull(TaskReminders.numberOf(oldPills))
        book.update(listOf(UPPER_CASE_ID)) { _, _ -> TaskEntry.countingFrom(number, monday(8)) }
        clock.setTo(monday(12, 0, 30))
        val ids = TestIdSource()
        // The copy's entry is in the file, and the transaction of the copy never ends.
        val stopped = stoppingAfterBookWrite(1, ids)

        assertThrows(IllegalStateException::class.java) { runBlocking { stopped.copyRecordsWithOtherIds() } }

        assertEquals("no copy is stored, and the old task is as it was", listOf(oldPills.record), liveRows().map { it.record })
        assertEquals(emptyList<TaskChange>(), changes)
        val bookAfter = bookOfTheNextStart()
        assertEquals("the old task keeps its mark", TaskEntry.countingFrom(number, monday(8)), bookAfter.storedOf(UPPER_CASE_ID))
        val next = TasksRepository(database, clock, ids, time, bookAfter, work = Dispatchers.Unconfined)

        assertEquals(1, next.copyRecordsWithOtherIds())

        val copy = liveRows().single()
        assertEquals("the copy of the next start takes it", TaskEntry.countingFrom(number, monday(8)), bookAfter.storedOf(copy.record.id))
        assertEquals("and the old task's entries go", TaskEntry(), bookAfter.storedOf(UPPER_CASE_ID))
    }

    @Test
    fun theOldTasksEntriesGoOnlyOnceTheCopiesAreStored() = runBlocking {
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldPills)
        val number = checkNotNull(TaskReminders.numberOf(oldPills))
        book.update(listOf(UPPER_CASE_ID)) { _, _ -> TaskEntry.countingFrom(number, monday(8)) }
        clock.setTo(monday(12, 0, 30))
        // The second write of the entries takes the old task's away. Tasks stops right after it.
        val stopped = stoppingAfterBookWrite(2, TestIdSource())

        assertThrows(IllegalStateException::class.java) { runBlocking { stopped.copyRecordsWithOtherIds() } }

        val copy = liveRows().single()
        assertTrue("the copy was stored before that write", RecordIds.allows(copy.record.id))
        assertNotNull("with the old task marked deleted", row(UPPER_CASE_ID).record.deletedAt)
        val bookAfter = bookOfTheNextStart()
        assertEquals("the copy has the old task's mark", mapOf(copy.record.id to TaskEntry.countingFrom(number, monday(8))), bookAfter.entries.value)
    }

    @Test
    fun theCopyFindsNothingTheNextTimeAndOnAPhoneThatNeverTookSuchARecord() = runBlocking {
        val home = addList()
        add("Pills", Due(MONDAY, PILLS, 540), home.id)
        changes.clear()
        assertEquals(0, repository.copyRecordsWithOtherIds())
        takenByVersion1(oldTask(VERSION_1_ID))
        assertEquals(1, repository.copyRecordsWithOtherIds())
        val before = database.lists().all() + database.tasks().all()
        val entriesBefore = book.entries.value
        changes.clear()

        assertEquals(0, repository.copyRecordsWithOtherIds())

        assertEquals("nothing is written", before, database.lists().all() + database.tasks().all())
        assertEquals(entriesBefore, book.entries.value)
        assertEquals(emptyList<TaskChange>(), changes)
    }

    @Test
    fun aListAloneOnlyPokesSyncAndARecordOutsideTheLimitsIsNotCopied() = runBlocking {
        var listWrites = 0
        val own = TasksRepository(database, clock, TestIdSource(), time, book, work = Dispatchers.Unconfined, onChange = { changes += it }, listsChanged = { listWrites++ })
        takenByVersion1(oldList(VERSION_1_ID))
        // Outside the limits of this version, a space at the end: copying it would fail at every start.
        takenByVersion1(oldList(OTHER_VARIANT_ID, "Work "))
        takenByVersion1(oldTask(UPPER_CASE_ID, "Pills "))

        assertEquals(1, own.copyRecordsWithOtherIds())

        assertEquals(listOf("Home", "Work "), lists().map { it.name }.sorted())
        assertNull("the list that was not copied is not deleted", listRow(OTHER_VARIANT_ID).record.deletedAt)
        assertNull("nor the task", row(UPPER_CASE_ID).record.deletedAt)
        assertEquals("only a list was copied: sync is poked once", 1, listWrites)
        assertEquals("and no task changed", emptyList<TaskChange>(), changes)
    }

    @Test
    fun aCopyTheDatabaseRefusesChangesNothingAndTheNextOneCopies() = runBlocking {
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldList(VERSION_1_ID))
        takenByVersion1(oldPills)
        book.update(listOf(UPPER_CASE_ID)) { _, _ -> TaskEntry.countingFrom(checkNotNull(TaskReminders.numberOf(oldPills)), monday(8)) }
        val before = database.lists().all() + database.tasks().all()
        val entriesBefore = book.entries.value
        changes.clear()
        // The list is copied first. The write of the task is the one that is refused.
        database.refuseWritesTo(TaskEntity.TABLE)

        assertThrows(SQLException::class.java) { runBlocking { repository.copyRecordsWithOtherIds() } }

        assertEquals("the copy of the list is rolled back with the rest", before, database.lists().all() + database.tasks().all())
        assertEquals(entriesBefore, book.entries.value)
        assertEquals(emptyList<TaskChange>(), changes)
        database.acceptWritesTo(TaskEntity.TABLE)
        assertEquals("the next one copies both", 2, repository.copyRecordsWithOtherIds())
    }

    @Test
    fun aCopyWhoseEntriesTheDiskRefusesChangesNoRecordAndTheNextOneCopies() = runBlocking {
        val disk = RefusingFile(context.getSharedPreferences("refusing", Context.MODE_PRIVATE).also { check(it.edit().clear().commit()) })
        val refusingBook = TaskBook(disk)
        val refusingRepository = TasksRepository(database, clock, TestIdSource(), time, refusingBook, work = Dispatchers.Unconfined, onChange = { changes += it })
        val oldPills = oldTask(UPPER_CASE_ID)
        takenByVersion1(oldList(VERSION_1_ID))
        takenByVersion1(oldPills)
        val mark = TaskEntry.countingFrom(checkNotNull(TaskReminders.numberOf(oldPills)), monday(8))
        refusingBook.update(listOf(UPPER_CASE_ID)) { _, _ -> mark }
        val before = database.lists().all() + database.tasks().all()
        changes.clear()
        disk.refuse = true

        assertThrows(SQLException::class.java) { runBlocking { refusingRepository.copyRecordsWithOtherIds() } }

        assertEquals("no record changes, the list's copy neither", before, database.lists().all() + database.tasks().all())
        assertEquals("the old task keeps its entries, and the copy has none", mapOf(UPPER_CASE_ID to mark), refusingBook.entries.value)
        assertEquals(emptyList<TaskChange>(), changes)
        disk.refuse = false
        assertEquals("the next one copies both", 2, refusingRepository.copyRecordsWithOtherIds())
        val pills = liveRows().single()
        assertEquals("with the old task's mark, now on disk", mapOf(pills.record.id to mark), TaskBook(disk).entries.value)
    }

    @Test
    fun theQueryOfTheDatabaseFindsExactlyTheIdsThatAreNotAVersion4Uuid() = runBlocking {
        val ids = listOf(
            "00000000-0000-4000-8000-000000000001",
            "f47ac10b-58cc-4372-9567-0e02b2c3d479",
            "f47ac10b-58cc-4372-a567-0e02b2c3d479",
            "f47ac10b-58cc-4372-b567-0e02b2c3d479",
            INBOX,
            VERSION_1_ID,
            OTHER_VARIANT_ID,
            UPPER_CASE_ID,
            "f47ac10b-58cc-4372-a567-0E02b2c3d479",
            "f47ac10b-58cc-4372-c567-0e02b2c3d479",
            "f47ac10b-58cc-4372-a567-0e02b2c3d47",
            "f47ac10b-58cc-4372-a567-0e02b2c3d4790",
            "f47ac10b58cc4372a5670e02b2c3d479",
            "f47ac10b-58cc-4372-a567-0e02b2c3d47g",
            "home",
        )
        ids.forEach { id ->
            takenByVersion1(oldList(id))
            takenByVersion1(oldTask(id))
        }
        // A deleted one is not looked at.
        takenByVersion1(TaskListEntity(RecordFields("old", 1_000, 2_000, 2_000), 0, "Old"))
        takenByVersion1(oldTask("old").let { it.copy(record = it.record.copy(deletedAt = 2_000)) })
        val others = ids.filterNot(RecordIds::allows)
        assertEquals("the first four are version 4 UUIDs", ids.drop(4), others)

        assertEquals(others, database.lists().liveWithOtherIds().map { it.record.id })
        assertEquals(others, database.tasks().liveWithOtherIds().map { it.record.id })
    }

    @Test
    fun anUndoTheDatabaseRefusesLeavesTheEntriesAsTheyWere() = runBlocking {
        val pills = add(due = Due(MONDAY, PILLS, 540))
        val tick = checkNotNull(tick(pills))
        val entriesAfterTheTick = book.entries.value
        assertFalse("the next date has its entries", book.storedOf(pills.id).isEmpty)
        database.refuseWritesTo(TaskEntity.TABLE)

        assertThrows(SQLException::class.java) { runBlocking { repository.undo(tick.undo) } }

        assertEquals("the next date keeps its mark", entriesAfterTheTick, book.entries.value)
        database.acceptWritesTo(TaskEntity.TABLE)
        assertEquals("Undo counts once the database takes it", 1, repository.undo(tick.undo).size)
    }

    @Test
    fun aWriteTheDatabaseRefusesChangesNothing() = runBlocking {
        val home = addList()
        val pills = add(due = Due(MONDAY, PILLS, 540), listId = home.id)
        val tasksBefore = tasks()
        val entriesBefore = book.entries.value
        changes.clear()
        database.refuseWritesTo(TaskEntity.TABLE)

        listOf<suspend () -> Any?>(
            { repository.addTask(NewTask("Gym", INBOX, null)) },
            { repository.changeTask(pills.id, TaskEdit(title = "Vitamins")) },
            { repository.tick(pills.id, MONDAY, Repeat.DAILY) },
            { repository.deleteTask(pills.id) },
            { repository.deleteListWithItsTasks(home.id) },
        ).forEach { write -> assertThrows(SQLException::class.java) { runBlocking { write() } } }

        assertEquals(tasksBefore, tasks())
        assertEquals(listOf(home), lists())
        assertEquals(entriesBefore, book.entries.value)
        assertEquals(emptyList<TaskChange>(), changes)

        database.acceptWritesTo(TaskEntity.TABLE)
        database.refuseWritesTo(TaskListEntity.TABLE)
        assertThrows(SQLException::class.java) { runBlocking { repository.addList("Work") } }
        assertThrows(SQLException::class.java) { runBlocking { repository.renameList(home.id, "House") } }
        assertEquals(listOf(home), lists())
    }

    /** Writes as sync does, past the repository. */
    private val syncWriter = RecordWriter(database, database.tasks(), clock, TestIdSource())

    @Test
    fun everyWriteThatMovesEntriesSaysSoWhileItStillHoldsTheirLock() = runBlocking {
        val turns = Mutex()
        val moved = mutableListOf<String>()
        val own = TasksRepository(
            database,
            clock,
            TestIdSource(),
            time,
            book,
            turns,
            Dispatchers.Unconfined,
            entriesMoved = { ids ->
                assertTrue("said while the lock of the entries is held", turns.isLocked)
                moved += ids
            },
        )
        val home = checkNotNull(own.addList("Home"))
        val pills = checkNotNull(own.addTask(NewTask("Pills", INBOX, Due(MONDAY, PILLS, 10 * 60))))
        val bank = checkNotNull(own.addTask(NewTask("Call the bank", INBOX, Due(MONDAY, null, 11 * 60))))
        own.changeTask(pills.id, TaskEdit(title = "Vitamins", listId = home.id))
        own.renameList(home.id, "House")
        assertEquals("a new title or list, and a list's name, move no entry", listOf(pills.id, bank.id), moved)

        moved.clear()
        own.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(MONDAY, PILLS, 11 * 60), datesChanged = true, reminderChanged = true)))
        val tick = checkNotNull(own.tick(bank.id, MONDAY, Repeat.ONCE))
        own.undo(tick.undo)
        own.tick(bank.id, MONDAY, Repeat.ONCE)
        own.reopen(bank.id)
        own.tick(pills.id, MONDAY, Repeat.DAILY)
        own.deleteTask(bank.id)
        val restored = rows(pills.id)
        own.restore { restored }
        assertEquals(listOf(pills.id, bank.id, bank.id, bank.id, bank.id, pills.id, bank.id, pills.id), moved)

        val milk = checkNotNull(own.addTask(NewTask("Milk", INBOX, Due(MONDAY, null, 9 * 60))))
        own.tick(milk.id, MONDAY, Repeat.ONCE)
        moved.clear()
        own.deleteDone(INBOX, listOf(milk.id))
        assertEquals("Delete done tasks", listOf(milk.id), moved)
        moved.clear()
        own.deleteListWithItsTasks(home.id)
        assertEquals("a deleted list takes the entries of its tasks with it", listOf(pills.id), moved)
    }

    @Test
    fun everyWriteOfAListPokesAndEveryChangeButWhatSyncTookToo() = runBlocking {
        var listWrites = 0
        val own = TasksRepository(database, clock, TestIdSource(), time, book, work = Dispatchers.Unconfined, listsChanged = { listWrites++ })
        val home = checkNotNull(own.addList("Home"))
        own.renameList(home.id, "House")
        own.renameList(home.id, "House")
        assertEquals("a new list and a new name; the same name again writes nothing", 2, listWrites)
        own.undo(checkNotNull(own.deleteListWithItsTasks(home.id)))
        assertEquals("Undo that brought back only a list", 3, listWrites)

        val poking = TaskChange.Kind.entries.filter { TaskChange(it, emptyList()).pokesSync }
        assertEquals(TaskChange.Kind.entries - TaskChange.Kind.SYNCED, poking)
    }

    @Test
    fun aSyncedTaskCountsFromNowOrLosesItsEntries() = runBlocking {
        val pills = add("Pills", Due(MONDAY, PILLS, 10 * 60))
        val bank = add("Call the bank", Due(MONDAY, null, 11 * 60))
        val plants = add("Water the plants", Due(MONDAY, null, 12 * 60))
        book.update(listOf(pills.id, bank.id, plants.id)) { _, entry -> entry.copy(snoozeMillis = 1L, showingMillis = 2L) }
        changes.clear()
        // What sync wrote: Pills as it is, Call the bank done and the plants deleted.
        val (live, open, kept) = rows(pills.id, bank.id, plants.id).map { it.copy(changeNumber = 0) }
        val done = open.copy(record = open.record.copy(updatedAt = open.record.updatedAt + 1), doneAt = 5L)
        val deleted = kept.copy(record = kept.record.copy(updatedAt = kept.record.updatedAt + 1, deletedAt = kept.record.updatedAt + 1))
        listOf(done, deleted).forEach { syncWriter.takeFromSync(it) { _, _ -> 0 } }

        clock.setTo(monday(12, 0, 30))
        repository.afterSync(listOf(SyncedTask(live), SyncedTask(done), SyncedTask(deleted)), stillKept = { true })

        assertEquals("no snooze and nothing on screen, counted from 12:00", TaskEntry.countingFrom(checkNotNull(TaskReminders.numberOf(live)), monday(12)), book.storedOf(pills.id))
        assertEquals("a done one keeps no entry", TaskEntry(), book.storedOf(bank.id))
        assertEquals("a deleted one keeps no entry", TaskEntry(), book.storedOf(plants.id))
        assertEquals(listOf(TaskChange(TaskChange.Kind.SYNCED, listOf(pills.id, bank.id, plants.id))), changes)
    }

    @Test
    fun theStepAfterAPageChecksTheTaskOnlyOnceItHoldsTheLockOfTheEntries() = runBlocking {
        val turns = Mutex()
        val held = TasksRepository(database, clock, TestIdSource(), time, book, turns, Dispatchers.Unconfined)
        val pills = add("Pills", Due(MONDAY, PILLS, 10 * 60))
        val came = rows(pills.id).single().copy(changeNumber = 0)

        // The step after a page waits for the lock, which a handler or a press holds now.
        turns.lock()
        val step = launch(Dispatchers.Default) { held.afterSync(listOf(SyncedTask(came)), stillKept = { true }) }
        Thread.sleep(200)
        // Meanwhile the user gives Pills a new time here. Its write and its entry do not wait for that lock.
        clock.setTo(monday(10))
        repository.changeTask(pills.id, TaskEdit(due = dueEditOf(Due(MONDAY, PILLS, 11 * 60), datesChanged = true, reminderChanged = true)))
        val afterTheEdit = book.storedOf(pills.id)
        clock.setTo(monday(10, 30))
        turns.unlock()
        step.join()

        assertFalse(turns.isLocked)
        assertEquals("the step saw the new time and left the entry of the edit", afterTheEdit, book.storedOf(pills.id))
    }

    private companion object {
        /** The file of the database of the test that needs two connections. */
        const val FILE_DATABASE = "tasks-test.db"

        /** A version 1 UUID, as a backup that Tasks did not make may hold. */
        const val VERSION_1_ID = "0f8fad5b-d9cb-169f-a165-70867728950e"

        /** A version 4 UUID with the variant bits of another variant. */
        const val OTHER_VARIANT_ID = "0f8fad5b-d9cb-469f-7165-70867728950e"

        /** A version 4 UUID in upper case. */
        const val UPPER_CASE_ID = "0F8FAD5B-D9CB-469F-A165-70867728950E"

        /** Monday as the days since 1970 that the table stores. */
        val MONDAY_DAY: Int = MONDAY.toEpochDay().toInt()
    }
}

/**
 * Runs work at once on the thread that asks, except the next piece after
 * [holdNext] is set: that one waits on a thread of its own until
 * [release], and [holding] tells the test it is waiting.
 */
private class HoldingDispatcher : CoroutineDispatcher() {
    /** When true, the next piece of work waits. */
    @Volatile var holdNext = false

    /** Counts down when a piece of work is waiting. */
    val holding = CountDownLatch(1)

    /** Lets the waiting piece of work run. */
    val release = CountDownLatch(1)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (holdNext) {
            holdNext = false
            holding.countDown()
            thread { release.await(); block.run() }
        } else {
            block.run()
        }
    }
}
