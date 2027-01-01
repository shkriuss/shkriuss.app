package app.shkriuss.feature.tasks

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ViewModels of Today, Lists, an open list, the name dialog and the
 * task form, on a real database in memory and a real preferences file,
 * at 09:30 on Monday 16 November 2026, in UTC. Their work runs at once on
 * the thread that starts it, and each test waits for the state it
 * expects: Room's reads come a moment later.
 */
@RunWith(RobolectricTestRunner::class)
class ViewModelsTest {
    private val database: TasksDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30, 15))
    private val time = TasksTime(clock) { UTC }
    private val book = emptyBook()
    private val ids = TestIdSource()
    private val saved = mutableListOf<Task>()
    private val repository = TasksRepository(database, clock, ids, time, book, work = Dispatchers.Unconfined)

    private val waitEnds = Channel<Unit>(Channel.UNLIMITED)
    private val sourceScope = CoroutineScope(Dispatchers.Unconfined)

    /** The one clock of the screens, as `TasksServices` builds it, with a wait that the test ends. */
    private val now = TasksNow(time, sourceScope) { waitEnds.receive() }

    private val models = StartedModels()

    @After
    fun closeTheDatabase() {
        models.end()
        sourceScope.cancel()
        database.close()
    }

    private fun today() = models.started(TodayViewModel(repository, time, now, Dispatchers.Unconfined))

    /** The phone's language, for the order of the lists. */
    private var language: Locale = Locale.ENGLISH

    private fun lists() = models.started(ListsViewModel(repository, now, Dispatchers.Unconfined) { language })

    private fun names() = models.started(ListNameViewModel(repository, Dispatchers.Unconfined))

    private fun list() = models.started(ListViewModel(repository, time, now, Dispatchers.Unconfined))

    private fun form(work: CoroutineContext = Dispatchers.Unconfined) = models.started(TaskFormViewModel(repository, time, now, work) { saved += it })

    private fun add(title: String, due: Due? = null, listId: String = INBOX): Task =
        runBlocking { checkNotNull(repository.addTask(NewTask(title, listId, due))) }

    private fun addList(name: String): TaskList = runBlocking { checkNotNull(repository.addList(name)) }

    private fun find(id: String): Task? = runBlocking { repository.findTask(id) }

    /** Waits until the tasks that are not deleted are as [condition] says. A write starts and returns at once, so a test waits for it. */
    private fun tasksBecome(condition: (List<Task>) -> Boolean): List<Task> = runBlocking {
        withTimeout(5_000) { repository.tasks().map { it.getOrThrow() }.first(condition) }
    }

    /** Moves the clock to [local] and lets the clock of the screens read it, as at a whole minute. */
    private fun clockTo(local: LocalDateTime) {
        clock.setTo(local)
        now.check()
    }

    private fun TaskFormViewModel.openForm(condition: (TaskForm) -> Boolean = { true }): TaskForm =
        state.await { screen -> screen.form?.let(condition) == true }.form!!

    /** Sync brings another phone's version of the task [id]: what [change] makes of it, edited a minute after the stored one. */
    private fun syncBrings(id: String, change: (TaskEntity) -> TaskEntity) = runBlocking {
        val stored = checkNotNull(database.tasks().find(id))
        val came = change(stored).copy(changeNumber = 0, record = stored.record.copy(updatedAt = stored.record.updatedAt + 60_000))
        RecordWriter(database, database.tasks(), TestClock(), TestIdSource()).takeFromSync(came) { _, _ -> 0 }
    }

    @Test
    fun theClockOfTheScreensReadsAgainAtTheNextWholeMinuteWhileItIsObserved() = runBlocking {
        val waits = Channel<Long>(Channel.UNLIMITED)
        val screens = TasksNow(time, sourceScope) { millis ->
            waits.send(millis)
            waitEnds.receive()
        }
        sourceScope.launch { screens.reading.collect {} }
        // Read at 09:30:15: the next read at 09:31:00.
        assertEquals(45_000L, withTimeout(5_000) { waits.receive() })

        clock.setTo(monday(9, 31))
        waitEnds.send(Unit)

        assertEquals(60_000L, withTimeout(5_000) { waits.receive() })
        assertEquals(readingAt(monday(9, 31)), screens.reading.value)
    }

    // Today.

    @Test
    fun todayStartsEmpty() {
        val screen = today().state.await { it.loaded }
        assertTrue(screen.isEmpty)
        assertEquals(MONDAY, screen.today)
    }

    @Test
    fun todayShowsOverdueAndTodayWithTheNamesOfTheirLists() {
        val home = addList("Home")
        val late = add("Late", Due(day(-1)), home.id)
        val pills = add("Pills", Due(MONDAY, PILLS, 540))
        add("Tomorrow", Due(day(1)))
        add("Someday")

        val screen = today().state.await { it.loaded && it.dueToday.isNotEmpty() }

        assertEquals(listOf(TaskRow(late, "Home")), screen.overdue)
        assertEquals(listOf(TaskRow(pills, null)), screen.dueToday)
    }

    @Test
    fun todaySaysWhetherAnOpenTaskHasAReminderToCome() {
        val model = today()
        // Saved at 09:30: a reminder at 09:00 today has passed and counts from now, and Someday has none.
        add("Pills", Due(MONDAY, PILLS, 540))
        add("Someday", Due(day(3)))
        assertFalse(model.state.await { it.loaded && it.dueToday.isNotEmpty() }.reminderToCome)

        val bank = add("Call the bank", Due(day(3), null, 14 * 60))
        assertTrue("one in three days is to come", model.state.await { it.reminderToCome }.reminderToCome)

        runBlocking { repository.tick(bank.id, day(3), Repeat.ONCE) }
        assertFalse("a done task has none", model.state.await { !it.reminderToCome }.reminderToCome)
    }

    @Test
    fun fromMidnightATaskDueTodayIsOverdue() {
        val bank = add("Call the bank", Due(MONDAY))
        val model = today()
        model.state.await { it.dueToday.size == 1 }

        clockTo(day(1).atTime(0, 0, 5))

        val screen = model.state.await { it.overdue.size == 1 }
        assertEquals(listOf(bank.id), screen.overdue.map { it.task.id })
        assertEquals(day(1), screen.today)
    }

    @Test
    fun aTickShowsTaskDoneAndUndoBringsTheTaskBack() {
        val bank = add("Call the bank", Due(MONDAY))
        val model = today()
        val row = model.state.await { it.dueToday.size == 1 }.dueToday.single()

        model.tick(row)

        val done = model.state.await { it.snackbar != null && it.dueToday.isEmpty() }
        assertTrue(done.snackbar is TasksSnackbar.Done)
        model.undo(checkNotNull(done.snackbar))
        model.state.await { it.snackbar == null && it.dueToday.size == 1 }
        assertNull(find(bank.id)!!.doneAt)
    }

    @Test
    fun anUndoPressedOnAnOlderSnackbarUndoesItsOwnTaskAndKeepsTheNewerSnackbar() {
        val bank = add("Call the bank", Due(MONDAY))
        val bins = add("Bins", Due(MONDAY))
        val model = today()
        val rows = model.state.await { it.dueToday.size == 2 }.dueToday
        model.tick(rows.single { it.task.id == bank.id })
        val older = checkNotNull(model.state.await { it.snackbar != null }.snackbar)

        // A second tick shows its snackbar in the moment Undo is pressed on the first.
        model.tick(rows.single { it.task.id == bins.id })
        val newer = checkNotNull(model.state.await { it.snackbar != null && it.snackbar != older }.snackbar)
        model.undo(older)

        val screen = model.state.await { it.dueToday.map { row -> row.task.id } == listOf(bank.id) }
        assertEquals("the newer snackbar stays", newer, screen.snackbar)
        assertNull(find(bank.id)!!.doneAt)
        assertTrue("the task of the newer snackbar stays done", find(bins.id)!!.doneAt != null)
    }

    @Test
    fun anOlderSnackbarThatGoesOrIsUndoneDoesNotTakeANewerOneWithIt() {
        // The snackbar's own flow, not a screen's copy of it, which can come a moment later.
        val snackbar = MutableStateFlow<TasksSnackbar?>(null)
        val rows = RowActions(repository, time, sourceScope, Dispatchers.Unconfined, snackbar)
        val bank = add("Call the bank", Due(MONDAY))
        val ticked = checkNotNull(runBlocking { repository.tick(bank.id, MONDAY, Repeat.ONCE) })
        val older = TasksSnackbar.Done(ticked.undo)
        val newer = TasksSnackbar.TaskAdded()
        snackbar.value = newer

        rows.dismissed(older)
        assertEquals("the newer snackbar stays after the older one goes", newer, snackbar.value)

        rows.undo(older)
        assertEquals("the newer snackbar stays after Undo in the older one", newer, snackbar.value)
        tasksBecome { tasks -> tasks.single().doneAt == null }

        rows.dismissed(newer)
        assertNull(snackbar.value)
    }

    @Test
    fun aTickOnARepeatingTaskShowsItsNextDate() {
        add("Pills", Due(MONDAY, PILLS, 540))
        val model = today()
        val row = model.state.await { it.dueToday.size == 1 }.dueToday.single()

        model.tick(row)

        val snackbar = model.state.await { it.snackbar != null }.snackbar
        assertEquals(day(1), (snackbar as TasksSnackbar.Next).date)
    }

    @Test
    fun aTickTwiceBeforeTheRowShowsTheChangeMovesOneDate() {
        val pills = add("Pills", Due(MONDAY, PILLS))
        val model = today()
        val row = model.state.await { it.dueToday.size == 1 }.dueToday.single()

        model.tick(row)
        model.tick(row)

        tasksBecome { tasks -> tasks.single().due?.day == day(1) }
        assertEquals(day(1), find(pills.id)!!.due!!.day)
    }

    @Test
    fun aTickTheDatabaseRefusesChangesNothingAndSaysSo() {
        val bank = add("Call the bank", Due(MONDAY))
        val model = today()
        val row = model.state.await { it.dueToday.size == 1 }.dueToday.single()
        database.refuseWritesTo(TaskEntity.TABLE)

        model.tick(row)

        assertTrue(model.state.await { it.snackbar != null }.snackbar is TasksSnackbar.CouldNotChange)
        assertTrue(find(bank.id)!!.isOpen)
        assertEquals(1, model.state.value.dueToday.size)
    }

    @Test
    fun aScreenThatCannotReadTheDatabaseSaysSo() {
        database.refuseReadsOf(TaskEntity.TABLE)

        assertTrue(today().state.await { it.loaded }.failed)
        assertTrue(lists().state.await { it.loaded }.failed)
        assertTrue(list().state.await { it.loaded }.failed)
        assertFalse("no task, but not empty either: an error", today().state.await { it.loaded }.isEmpty)
    }

    // Lists.

    @Test
    fun listsAreInboxFirstThenByNameWithTheirOpenCounts() {
        val work = addList("work")
        val home = addList("Home")
        add("Dishes", listId = home.id)
        add("Bins", listId = home.id)
        add("Call the bank")

        val rows = lists().state.await { it.loaded && it.rows.size == 3 && it.rows[1].openCount == 2 }.rows

        assertEquals(listOf(null, home, work), rows.map { it.list })
        assertEquals(listOf(1, 2, 0), rows.map { it.openCount })
    }

    @Test
    fun listsFollowANewLanguageOfThePhoneWhenTheScreenStartsAgain() {
        addList("Zebra")
        addList("Äpfel")
        val model = lists()
        // In English, Ä sorts as A.
        assertEquals(listOf(null, "Äpfel", "Zebra"), model.state.await { it.rows.size == 3 }.rows.map { it.list?.name })

        // In Swedish, Ä comes after Z. The screen starts again after the change, and reads the clock.
        language = Locale.forLanguageTag("sv")
        clockTo(monday(9, 31))

        val rows = model.state.await { it.rows.getOrNull(1)?.list?.name == "Zebra" }.rows
        assertEquals(listOf(null, "Zebra", "Äpfel"), rows.map { it.list?.name })
    }

    // The name dialog.

    @Test
    fun newListSavesAListAndCloses() {
        val model = names()
        model.openNew()
        model.onNameChange("  Home\n")
        model.save()

        model.state.await { it == null }
        assertEquals(listOf("Home"), runBlocking { repository.lists().first().getOrThrow() }.map { it.name })
    }

    @Test
    fun aWrongNameShowsItsWordsAndSavesNothing() {
        val model = names()
        model.openNew()
        model.save()
        assertEquals(NameProblem.EMPTY, model.state.value!!.problem)

        model.onNameChange("h".repeat(61))
        assertEquals(NameProblem.TOO_LONG, model.state.value!!.problem)
        model.onNameChange("h".repeat(60))
        assertNull(model.state.value!!.problem)
    }

    @Test
    fun newListAddsNoListWhile100AreKept() {
        runBlocking { repeat(TaskLimits.MOST_LISTS) { repository.addList("List $it") } }
        val model = names()
        model.openNew()
        model.onNameChange("Number 101")
        model.save()

        assertEquals(NameProblem.TOO_MANY_LISTS, model.state.await { it?.problem != null }!!.problem)
        assertEquals("Number 101", model.state.value!!.name)
    }

    @Test
    fun aNameTheDatabaseRefusesKeepsTheDialogOpenWithTheName() {
        val home = addList("Home")
        database.refuseWritesTo(TaskListEntity.TABLE)
        val model = names()
        model.openRename(home)
        model.onNameChange("House")
        model.save()

        val dialog = model.state.await { it?.problem != null }!!
        assertEquals(NameProblem.COULD_NOT_SAVE, dialog.problem)
        assertEquals("House", dialog.name)
        assertFalse(dialog.saving)
    }

    @Test
    fun aRenameWithNoChangeClosesAndWritesNothing() {
        val home = addList("Home")
        val model = names()
        model.openRename(home)
        model.save()

        assertNull(model.state.value)
        assertEquals(1L, runBlocking { database.lists().find(home.id)!!.changeNumber })
    }

    // One list.

    @Test
    fun aListShowsItsOpenTasksAndItsDoneTasks() {
        val home = addList("Home")
        val dishes = add("Dishes", listId = home.id)
        val bins = add("Bins", listId = home.id)
        runBlocking { repository.tick(bins.id, null, Repeat.ONCE) }
        val model = list()

        model.open(home.id)

        val screen = model.state.await { it.loaded && it.done.size == 1 && it.open.size == 1 }
        assertEquals(home, screen.list)
        assertEquals(listOf(dishes.id), screen.open.map { it.task.id })
        assertEquals(listOf(bins.id), screen.done.map { it.task.id })
        assertTrue(screen.canRenameAndDelete)
        assertTrue(screen.canDeleteDone)
    }

    @Test
    fun aDoneTaskInAListIsDoneOnTheDayOfThePhonesTimeZone() {
        val home = addList("Home")
        val bins = add("Bins", listId = home.id)
        clock.setTo(monday(22, 0))
        runBlocking { repository.tick(bins.id, null, Repeat.ONCE) }
        var zone: ZoneId = UTC
        val zoned = TasksTime(clock) { zone }
        val zonedNow = TasksNow(zoned, sourceScope) { waitEnds.receive() }
        val model = ListViewModel(repository, zoned, zonedNow, Dispatchers.Unconfined)
        model.open(home.id)

        val inUtc = model.state.await { it.done.size == 1 }
        assertEquals(MONDAY, inUtc.doneOn(inUtc.done.single()))
        assertNull(inUtc.doneOn(TaskRow(bins, "Home")))
        // 22:00 in UTC is 02:00 on Tuesday in Tbilisi.
        zone = TBILISI
        zonedNow.check()
        val inTbilisi = model.state.await { it.zone == TBILISI }
        assertEquals(day(1), inTbilisi.doneOn(inTbilisi.done.single()))
    }

    @Test
    fun inboxCannotBeRenamedOrDeleted() {
        add("Call the bank")
        val model = list()
        model.open(INBOX)

        val screen = model.state.await { it.loaded && it.open.size == 1 }
        assertTrue(screen.isInbox)
        assertFalse(screen.canRenameAndDelete)
        model.askDeleteList()
        assertNull(model.state.value.question)
    }

    @Test
    fun aClearedTickOpensTheTaskAgainWithNoSnackbar() {
        val bins = add("Bins")
        runBlocking { repository.tick(bins.id, null, Repeat.ONCE) }
        val model = list()
        model.open(INBOX)
        val row = model.state.await { it.done.size == 1 }.done.single()

        model.reopen(row)

        val screen = model.state.await { it.open.size == 1 }
        assertNull(screen.snackbar)
    }

    @Test
    fun deleteListAsksWithItsCountClosesTheListAndUndoBringsItBack() {
        val home = addList("Home")
        add("Dishes", listId = home.id)
        add("Bins", listId = home.id)
        val model = list()
        model.open(home.id)
        model.state.await { it.open.size == 2 }

        model.askDeleteList()
        val asked = model.state.await { it.question != null }.question as ListQuestion.DeleteList
        assertEquals(home, asked.list)
        assertEquals(2, asked.taskCount)
        model.confirmDelete()

        val closed = model.state.await { it.snackbar != null }
        assertNull(closed.listId)
        assertTrue(closed.snackbar is TasksSnackbar.ListDeleted)
        assertEquals(emptyList<Task>(), tasksBecome { it.isEmpty() })

        model.undo(checkNotNull(closed.snackbar))
        assertEquals(2, tasksBecome { it.size == 2 }.size)
        assertNull("the list stays closed", model.state.value.listId)
    }

    @Test
    fun aTaskThatComesAfterTheDeleteListQuestionStaysAndShowsInInbox() {
        val home = addList("Home")
        val dishes = add("Dishes", listId = home.id)
        val model = list()
        model.open(home.id)
        model.state.await { it.open.size == 1 }
        model.askDeleteList()
        assertEquals(1, (model.state.await { it.question != null }.question as ListQuestion.DeleteList).taskCount)

        // Sync brings a task into Home while the question shows.
        val milk = add("Milk", listId = home.id)
        model.state.await { it.open.size == 2 }
        model.confirmDelete()

        val closed = model.state.await { it.snackbar != null }
        assertEquals(1, (closed.snackbar as TasksSnackbar.ListDeleted).undo.taskCount)
        assertEquals(listOf(milk.id), tasksBecome { it.size == 1 }.map { it.id })
        model.open(INBOX)
        assertEquals(listOf(milk.id), model.state.await { it.listId == INBOX && it.open.isNotEmpty() }.open.map { it.task.id })
        assertTrue(dishes.id !in model.state.value.open.map { it.task.id })
    }

    @Test
    fun afterDeleteListNoScreenShowsItsTasksOutsideTheListForAMoment() {
        val inbox = list()
        inbox.open(INBOX)
        val lists = lists()
        val today = today()
        val inboxStates = CopyOnWriteArrayList<ListScreen>()
        val listsStates = CopyOnWriteArrayList<ListsScreen>()
        val todayStates = CopyOnWriteArrayList<TodayScreen>()
        val recording = CoroutineScope(Dispatchers.Unconfined)
        recording.launch { inbox.state.collect { inboxStates += it } }
        val listsRecorded = recording.launch { lists.state.collect { listsStates += it } }
        val todayRecorded = recording.launch { today.state.collect { todayStates += it } }
        val deleted = mutableSetOf<String>()

        // Each screen reads the tasks and the lists again after the delete. Read apart, the lists may come first.
        try {
            repeat(20) { round ->
                val home = addList("List $round")
                val task = add("Task $round", Due(MONDAY), home.id)
                lists.state.await { screen -> screen.rows.any { it.listId == home.id && it.openCount == 1 } }
                today.state.await { screen -> screen.dueToday.any { it.task.id == task.id && it.listName == home.name } }
                deleted += task.id

                runBlocking { checkNotNull(repository.deleteList(home.id, listOf(task.id))) }

                lists.state.await { screen -> screen.loaded && screen.rows.none { it.listId == home.id } }
                today.state.await { screen -> screen.loaded && screen.dueToday.none { it.task.id == task.id } }
            }
            // Inbox shows the same before and after a delete. Each screen takes the reads in order, so once
            // Inbox shows one more task, it has taken the read after the last delete too.
            listsRecorded.cancel()
            todayRecorded.cancel()
            val last = add("Last")
            inbox.state.await { screen -> screen.open.any { it.task.id == last.id } }
        } finally {
            recording.cancel()
        }

        assertTrue("Inbox showed a task of a deleted list", inboxStates.none { screen -> screen.open.any { it.task.id in deleted } })
        assertTrue("Lists counted a task of a deleted list in Inbox", listsStates.none { screen -> screen.rows.any { it.list == null && it.openCount > 0 } })
        assertTrue("Today showed a task of a deleted list in Inbox", todayStates.none { screen -> screen.dueToday.any { it.task.id in deleted && it.listName == null } })
    }

    @Test
    fun deleteDoneTasksAsksWithItsCountAndUndoBringsThemBack() {
        val dishes = add("Dishes")
        val bins = add("Bins")
        add("Open")
        runBlocking {
            repository.tick(dishes.id, null, Repeat.ONCE)
            repository.tick(bins.id, null, Repeat.ONCE)
        }
        val model = list()
        model.open(INBOX)
        model.state.await { it.done.size == 2 }

        model.askDeleteDone()
        assertEquals(2, (model.state.await { it.question != null }.question as ListQuestion.DeleteDone).count)
        model.confirmDelete()
        // A second press of Delete does nothing: the question closed at the first.
        model.confirmDelete()

        val snackbar = model.state.await { it.snackbar != null }.snackbar as TasksSnackbar.DoneTasksDeleted
        assertEquals(2, snackbar.count)
        assertEquals(1, tasksBecome { it.size == 1 }.size)
        model.undo(snackbar)
        assertEquals(3, tasksBecome { it.size == 3 }.size)
    }

    @Test
    fun aListDeletedElsewhereClosesWithItsQuestionAndStaysClosedWhenItComesBack() {
        val home = addList("Home")
        val model = list()
        model.open(home.id)
        model.state.await { it.listId == home.id && it.list != null }
        model.askDeleteList()
        model.state.await { it.question != null }

        val undo = runBlocking { checkNotNull(repository.deleteListWithItsTasks(home.id)) }
        model.state.await { it.listId == null }
        // Undo on another screen brings the list back: this screen stays on Lists, with no question.
        runBlocking { repository.undo(undo) }
        runBlocking { withTimeout(5_000) { repository.lists().first { it.getOrThrow().isNotEmpty() } } }

        // The screen's own read of the lists comes a moment later. For a second, it must stay closed.
        val until = System.nanoTime() + 1_000_000_000L
        while (System.nanoTime() < until) {
            val screen = model.state.value
            assertNull(screen.listId)
            assertNull(screen.question)
            Thread.sleep(20)
        }
    }

    // The task form.

    @Test
    fun aNewTaskFromTodayIsDueTodayInInboxAndFromAListHasNoDueDay() {
        val home = addList("Home")
        val model = form()

        model.openNewDueToday()
        val fromToday = model.openForm()
        assertEquals(MONDAY, fromToday.date)
        assertEquals(INBOX, fromToday.listId)
        assertFalse(fromToday.remind)

        model.openNewIn(home.id)
        val fromList = model.openForm { it.listId == home.id }
        assertNull(fromList.date)
        assertEquals(home, model.state.await { it.list != null }.list)
    }

    @Test
    fun remindMeStartsAt0900OrAtTheNextFullHourToday() {
        val model = form()
        model.openNewDueToday()
        model.onRemindChange(true)
        assertEquals("09:00 has passed at 09:30: the next full hour", 10 * 60, model.openForm { it.remind }.remindMinute)

        model.onDateChange(day(1))
        model.onRemindChange(false)
        model.onRemindChange(true)
        model.openForm { it.date == day(1) && it.remindMinute == 9 * 60 }
    }

    @Test
    fun removeAlsoRemovesTheRepeatAndTheReminder() {
        val model = form()
        model.openNewDueToday()
        model.onRepeatChange(Repeat.WEEKLY)
        assertEquals("the day of the date", Weekdays.of(DayOfWeek.MONDAY), model.openForm { it.repeat == Repeat.WEEKLY }.weekdays)
        model.onRemindChange(true)
        model.openForm { it.remind }

        model.removeDate()

        val open = model.openForm { it.date == null }
        assertEquals(Repeat.ONCE, open.repeat)
        assertFalse(open.remind)
        // Without a due date there is no repeat or reminder to choose.
        model.onRepeatChange(Repeat.DAILY)
        model.onRemindChange(true)
        model.onTitleChange("Last change")
        val after = model.openForm { it.title == "Last change" }
        assertEquals(Repeat.ONCE, after.repeat)
        assertFalse(after.remind)
    }

    @Test
    fun everyWeekAfterRemoveAndANewDateSelectsTheDayOfThatDate() {
        val gym = add("Gym", Due(MONDAY, repeat(Repeat.WEEKLY, MONDAY, DayOfWeek.MONDAY)))
        val model = form()
        model.openEdit(gym)
        model.openForm()

        model.removeDate()
        model.onDateChange(day(1))
        model.onRepeatChange(Repeat.WEEKLY)

        // The form as the task opened is weekly too, so wait for the new date as well.
        val weekly = model.openForm { it.repeat == Repeat.WEEKLY && it.date == day(1) }
        assertEquals("Tuesday, the day of the new date", Weekdays.of(DayOfWeek.TUESDAY), weekly.weekdays)
        model.save()
        model.state.await { it.form == null }
        val saved = tasksBecome { it.single().due?.day != MONDAY }.single()
        assertEquals("first due on that Tuesday", Due(day(1), repeat(Repeat.WEEKLY, day(1), DayOfWeek.TUESDAY)), saved.due)
    }

    @Test
    fun aRepeatShowsItsFirstThreeDates() {
        val model = form()
        model.openNewDueToday()
        model.onRepeatChange(Repeat.WEEKLY)
        model.onDayChange(DayOfWeek.WEDNESDAY, true)
        model.onDayChange(DayOfWeek.FRIDAY, true)

        assertEquals(listOf(MONDAY, day(2), day(4)), model.state.await { it.dates.size == 3 }.dates)
    }

    @Test
    fun saveAddsTheTaskShowsTaskAddedAndCloses() {
        val model = form()
        model.openNewDueToday()
        model.onTitleChange("  Call the bank ")
        model.onRemindChange(true)
        model.onTimeChange(LocalTime.of(14, 0))

        model.save()

        val screen = model.state.await { it.form == null && it.snackbar != null }
        assertTrue(screen.snackbar is TasksSnackbar.TaskAdded)
        val task = tasksBecome { it.size == 1 }.single()
        assertEquals("Call the bank", task.title)
        assertEquals(Due(MONDAY, null, 14 * 60), task.due)
        assertEquals(listOf(task), saved)
    }

    @Test
    fun aWrongFieldShowsItsWordsAndSaveWritesNothing() {
        val model = form()
        model.openNewDueToday()
        model.onRepeatChange(Repeat.WEEKLY)
        model.onDayChange(DayOfWeek.MONDAY, false)
        model.save()

        val checked = model.openForm { it.titleError != null }
        assertEquals(TextProblem.EMPTY, checked.titleError)
        assertTrue(checked.daysError)
        model.onTitleChange("x".repeat(201))
        model.openForm { it.titleError == TextProblem.TOO_LONG }
        assertEquals(emptyList<Task>(), runBlocking { repository.tasks().first().getOrThrow() })
    }

    @Test
    fun aReminderMomentThatHasPassedIsRefusedByThePickerAndAtSave() {
        val model = form()
        model.openNewDueToday()
        model.onTitleChange("Call the bank")
        model.onRemindChange(true)
        assertTrue(model.timeHasPassed(LocalTime.of(9, 30)))
        assertFalse(model.timeHasPassed(LocalTime.of(9, 31)))

        // The form stayed open past 10:00.
        clock.setTo(monday(10, 0, 5))
        model.save()

        assertTrue(model.openForm { it.timeError }.timeError)
    }

    @Test
    fun aChangeOfTheTitleOrTheListAloneKeepsAReminderThatPassed() {
        val bank = add("Call the bank", Due(MONDAY, null, 9 * 60))
        val home = addList("Home")
        val model = form()
        model.openEdit(bank)
        model.onTitleChange("Call the bank again")
        model.onListChange(home.id)

        model.save()

        model.state.await { it.form == null }
        val stored = tasksBecome { it.single().title == "Call the bank again" }.single()
        assertEquals(home.id, stored.listId)
        assertEquals(Due(MONDAY, null, 9 * 60), stored.due)
        assertNull("an edit shows no snackbar", model.state.value.snackbar)
    }

    @Test
    fun aSaveWithNoChangeClosesAndWritesNothing() {
        val bank = add("Call the bank", Due(MONDAY, null, 9 * 60))
        val model = form()
        model.openEdit(bank)
        model.openForm()
        model.save()

        model.state.await { it.form == null }
        assertEquals(1L, runBlocking { database.tasks().find(bank.id)!!.changeNumber })
        assertEquals(emptyList<Task>(), saved)
    }

    @Test
    fun theFormOfATaskInAListThatIsGoneShowsInboxAndKeepsItsListIdOnSave() {
        val home = addList("Home")
        val bank = add("Call the bank", listId = home.id)
        database.deleteOnlyTheList(home.id, clock)
        val model = form()
        model.openEdit(bank)

        assertNull(model.state.await { it.form != null && it.lists.isEmpty() }.list)
        model.onTitleChange("Call mum")
        model.save()

        assertEquals(home.id, tasksBecome { it.single().title == "Call mum" }.single().listId)
    }

    @Test
    fun aNewTaskWhile5000AreKeptIsRefused() {
        runBlocking { repeat(TaskLimits.MOST_TASKS) { repository.addTask(NewTask("Task $it", INBOX, null)) } }
        val model = form()
        model.openNewIn(INBOX)
        model.onTitleChange("One more")
        model.save()

        assertTrue(model.openForm { it.limitError }.limitError)
    }

    @Test
    fun aNewReminderTimeOnATaskWhoseDueDateSyncRemovedKeepsTheFormOpenAndAsksForADate() {
        val pills = add("Pills", Due(day(1), repeat(Repeat.DAILY, day(1)), 9 * 60))
        val model = form()
        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        model.onTimeChange(LocalTime.of(10, 0))
        model.openForm { it.remindMinute == 10 * 60 }
        // Meanwhile another phone removed the due date, and with it the repeat and the reminder.
        syncBrings(pills.id) { it.copy(dueDay = null, repeat = Repeat.ONCE.code, weekdays = Weekdays.NONE, repeatFrom = null, remindMinute = null) }

        model.save()

        val open = model.openForm { it.dueDateGone == DueDateNeededFor.REMINDER }
        assertNull("the form shows no due date, as stored now", open.date)
        assertEquals(Repeat.ONCE, open.repeat)
        assertEquals(Weekdays.NONE, open.weekdays)
        assertFalse(open.remind)
        assertEquals("what was typed stays", "Vitamins", open.title)
        val stored = checkNotNull(find(pills.id))
        assertNull("nothing is written: no due date comes back", stored.due)
        assertEquals("Pills", stored.title)
        assertEquals(emptyList<Task>(), saved)

        // A new due date and a reminder: the next Save writes them, and the words go.
        model.onDateChange(day(2))
        assertNull(model.openForm { it.date == day(2) }.dueDateGone)
        model.onRemindChange(true)
        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().title == "Vitamins" }.single()
        assertEquals(Due(day(2), null, 9 * 60), after.due)
    }

    @Test
    fun aReminderTimeThatPassedOnTheDueDateSyncMovedKeepsTheFormOpenWithThatDate() {
        val pills = add("Pills", Due(day(1), null, 10 * 60))
        val model = form()
        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        // 09:00 tomorrow is still to come, so the form takes it.
        model.onTimeChange(LocalTime.of(9, 0))
        model.openForm { it.remindMinute == 9 * 60 }
        // Meanwhile another phone moved the task to today, where 09:00 has passed at 09:30.
        syncBrings(pills.id) { it.copy(dueDay = MONDAY.toEpochDay().toInt()) }

        model.save()

        val open = model.openForm { it.timeError }
        assertEquals("the form shows the due date as stored now", MONDAY, open.date)
        assertEquals(Due(MONDAY, null, 10 * 60), open.stored?.due)
        assertEquals("the time stays as typed", 9 * 60, open.remindMinute)
        assertEquals("Vitamins", open.title)
        val stored = checkNotNull(find(pills.id))
        assertEquals("nothing is written", Due(MONDAY, null, 10 * 60), stored.due)
        assertEquals("Pills", stored.title)
        assertEquals(emptyList<Task>(), saved)

        // A time still to come today: the next Save writes it, on today.
        model.onTimeChange(LocalTime.of(11, 0))
        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().title == "Vitamins" }.single()
        assertEquals(Due(MONDAY, null, 11 * 60), after.due)
    }

    @Test
    fun aNewDayAloneOnEveryWeekIsSavedAsTheFormGivesIt() {
        val gym = add("Gym", Due(MONDAY, repeat(Repeat.WEEKLY, MONDAY, DayOfWeek.MONDAY)))
        val model = form()
        model.openEdit(gym)
        model.onDayChange(DayOfWeek.WEDNESDAY, true)
        val open = model.openForm { Weekdays.has(it.weekdays, DayOfWeek.WEDNESDAY) }

        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { Weekdays.has(it.single().due?.repeat?.weekdays ?: Weekdays.NONE, DayOfWeek.WEDNESDAY) }.single()
        assertEquals(FormRules.dueOf(open), after.due)
        assertEquals(Due(MONDAY, repeat(Repeat.WEEKLY, MONDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)), after.due)
    }

    @Test
    fun aRepeatChosenAloneCountsFromTheDueDate() {
        val rent = add("Rent", Due(LocalDate.of(2026, 12, 31)))
        val model = form()
        model.openEdit(rent)
        model.onRepeatChange(Repeat.MONTHLY)
        model.openForm { it.repeat == Repeat.MONTHLY }

        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().due?.repeat != null }.single()
        assertEquals("every month from the 31st", Due(LocalDate.of(2026, 12, 31), repeat(Repeat.MONTHLY, LocalDate.of(2026, 12, 31))), after.due)
    }

    @Test
    fun aNewDateAloneKeepsTheRepeatThatSyncBroughtWhileTheFormWasOpen() {
        val gym = add("Gym", Due(MONDAY))
        val model = form()
        model.openEdit(gym)
        model.onDateChange(day(1))
        model.openForm { it.date == day(1) }
        // Meanwhile another phone made it every Mon, Wed and Fri.
        syncBrings(gym.id) { it.copy(repeat = Repeat.WEEKLY.code, weekdays = GYM.weekdays, repeatFrom = MONDAY.toEpochDay().toInt()) }

        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().due?.repeat?.from == day(1) }.single()
        assertEquals("the repeat that came, counted from the new date", Due(day(2), repeat(Repeat.WEEKLY, day(1), DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)), after.due)
    }

    @Test
    fun aNewRepeatOnATaskWhoseDueDateSyncRemovedKeepsTheFormOpenAndAsksForADateToRepeatIt() {
        val bank = add("Call the bank", Due(MONDAY))
        val model = form()
        model.openEdit(bank)
        model.onTitleChange("Call mum")
        model.onRepeatChange(Repeat.DAILY)
        model.openForm { it.repeat == Repeat.DAILY }
        // Meanwhile another phone removed the due date.
        syncBrings(bank.id) { it.copy(dueDay = null) }

        model.save()

        val open = model.openForm { it.dueDateGone == DueDateNeededFor.REPEAT }
        assertNull("the form shows no due date, as stored now", open.date)
        assertEquals(Repeat.ONCE, open.repeat)
        assertEquals("what was typed stays", "Call mum", open.title)
        val stored = checkNotNull(find(bank.id))
        assertNull("nothing is written: no due date comes back", stored.due)
        assertEquals("Call the bank", stored.title)
        assertEquals(emptyList<Task>(), saved)

        // A new due date and the repeat again: the next Save writes them, and the words go.
        model.onDateChange(day(1))
        assertNull(model.openForm { it.date == day(1) }.dueDateGone)
        model.onRepeatChange(Repeat.DAILY)
        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().title == "Call mum" }.single()
        assertEquals(Due(day(1), repeat(Repeat.DAILY, day(1))), after.due)
    }

    @Test
    fun aTimeThatHasPassedOnTheDueDateASaveGivesShowsThatDueDateWithTheTime() {
        // "Gym" every Friday at 09:00. The date changes to today, Monday: still due Friday, so 09:00 is still to come.
        val gym = add("Gym", Due(day(4), repeat(Repeat.WEEKLY, day(4), DayOfWeek.FRIDAY), 9 * 60))
        val model = form()
        model.openEdit(gym)
        model.onDateChange(MONDAY)
        model.openForm { it.date == MONDAY }
        // Meanwhile another phone made it every day from Friday. Counted from Monday, it is due today, where 09:00 has passed at 09:30.
        syncBrings(gym.id) { it.copy(repeat = Repeat.DAILY.code, weekdays = Weekdays.NONE, repeatFrom = day(4).toEpochDay().toInt()) }

        model.save()

        val open = model.openForm { it.timeError }
        assertEquals("the new date", MONDAY, open.date)
        assertEquals("with the repeat that came", Repeat.DAILY, open.repeat)
        assertEquals("and the time", 9 * 60, open.remindMinute)
        assertEquals("the task as stored now", Due(day(4), repeat(Repeat.DAILY, day(4)), 9 * 60), open.stored?.due)
        assertEquals("nothing is written", Due(day(4), repeat(Repeat.DAILY, day(4)), 9 * 60), find(gym.id)!!.due)
        assertEquals(emptyList<Task>(), saved)

        // A time still to come today: the next Save writes it, with the new date and the repeat that came.
        model.onTimeChange(LocalTime.of(10, 0))
        model.save()

        model.state.await { it.form == null }
        val after = tasksBecome { it.single().due?.day == MONDAY }.single()
        assertEquals(Due(MONDAY, repeat(Repeat.DAILY, MONDAY), 10 * 60), after.due)
    }

    @Test
    fun aSaveTheDatabaseRefusesKeepsTheFormOpenWithWhatWasTyped() {
        database.refuseWritesTo(TaskEntity.TABLE)
        val model = form()
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()

        // The form is a sheet over the bottom of the screen, so it says so itself, not in a snackbar.
        val screen = model.state.await { it.form?.saveFailed == true }
        assertNull(screen.snackbar)
        assertEquals("Call the bank", screen.form!!.title)
        assertFalse(screen.form.saving)
        assertTrue(tasksBecome { it.isEmpty() }.isEmpty())

        // The next Save tries again, and the words go.
        database.acceptWritesTo(TaskEntity.TABLE)
        model.save()
        assertEquals("Call the bank", tasksBecome { it.isNotEmpty() }.single().title)
        // The form closes a moment before the snackbar shows.
        assertTrue(model.state.await { it.form == null && it.snackbar != null }.snackbar is TasksSnackbar.TaskAdded)
    }

    /** A save the database refuses after its sheet was swiped away: the form opens again with what was typed, and says so. */
    @Test
    fun aSaveRefusedAfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        database.refuseWritesTo(TaskEntity.TABLE)
        val gate = Gate()
        val model = form(gate)
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.saveFailed == true && it.opening == 2 }.form!!
        assertEquals(listOf("Call the bank", false), listOf(open.title, open.saving))
        assertTrue(tasksBecome { it.isEmpty() }.isEmpty())
    }

    @Test
    fun aNewTaskRefusedFor5000AfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        runBlocking { repeat(TaskLimits.MOST_TASKS) { repository.addTask(NewTask("Task $it", INBOX, null)) } }
        val gate = Gate()
        val model = form(gate)
        model.openNewIn(INBOX)
        model.onTitleChange("One more")
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.limitError == true && it.opening == 2 }.form!!
        assertEquals(listOf("One more", false), listOf(open.title, open.saving))
    }

    @Test
    fun aDueDateThatSyncRemovedFoundAfterTheSheetWasSwipedAwayOpensTheFormAgainAndAsksForADate() {
        val pills = add("Pills", Due(day(1), repeat(Repeat.DAILY, day(1)), 9 * 60))
        val gate = Gate()
        val model = form(gate)
        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        model.onTimeChange(LocalTime.of(10, 0))
        syncBrings(pills.id) { it.copy(dueDay = null, repeat = Repeat.ONCE.code, weekdays = Weekdays.NONE, repeatFrom = null, remindMinute = null) }
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.dueDateGone == DueDateNeededFor.REMINDER && it.opening == 2 }.form!!
        assertEquals(listOf("Vitamins", null, false), listOf(open.title, open.date, open.saving))
        assertEquals("Pills", checkNotNull(find(pills.id)).title)
    }

    @Test
    fun aReminderTimeThatPassedFoundAfterTheSheetWasSwipedAwayOpensTheFormAgainWithThatDate() {
        val pills = add("Pills", Due(day(1), null, 10 * 60))
        val gate = Gate()
        val model = form(gate)
        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        model.onTimeChange(LocalTime.of(9, 0))
        syncBrings(pills.id) { it.copy(dueDay = MONDAY.toEpochDay().toInt()) }
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.timeError == true && it.opening == 2 }.form!!
        assertEquals(listOf("Vitamins", MONDAY, 9 * 60, false), listOf(open.title, open.date, open.remindMinute, open.saving))
        assertEquals("Pills", checkNotNull(find(pills.id)).title)
    }

    @Test
    fun aRefusedSaveOfASwipedAwaySheetDoesNotOpenAgainAfterAnotherFormOpened() {
        database.refuseWritesTo(TaskEntity.TABLE)
        val gate = Gate()
        val model = form(gate)
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()
        model.dismissSheet()
        model.openNewIn(INBOX)
        model.cancel()
        gate.open()

        model.state.await { it.opening == 2 }
        stays { model.state.value.form == null }
    }

    // "Discard your changes?"

    @Test
    fun aFormWithoutAChangeClosesAtOnce() {
        val gym = add("Gym", Due(day(1), repeat(Repeat.WEEKLY, day(1), DayOfWeek.TUESDAY), 18 * 60))
        val model = form()
        val changes: List<Pair<String, (TaskFormViewModel) -> Unit>> = listOf(
            "nothing" to {},
            "a space at the end" to { it.onTitleChange(it.openForm().title + " ") },
            "typed and erased" to { it.openForm().title.let { title -> it.onTitleChange("Dentist"); it.onTitleChange(title) } },
            "another repeat and back" to { it.openForm().repeat.let { repeat -> it.onRepeatChange(Repeat.MONTHLY); it.onRepeatChange(repeat) } },
        )
        val forms = listOf<() -> Unit>(model::openNewDueToday, { model.openNewIn(INBOX) }, { model.openEdit(gym) })
        for ((change, make) in changes) for (open in forms) {
            open()
            make(model)
            model.dismissSheet()
            assertNull(change, model.state.await { it.form?.asksDiscard != false }.form)
        }
        // A Save that a wrong title stopped is no change either.
        model.openNewIn(INBOX)
        model.save()
        model.openForm { it.titleError != null }
        model.dismissSheet()
        assertNull(model.state.await { it.form?.asksDiscard != false }.form)
    }

    @Test
    fun aFormWithAChangeAsksBeforeItCloses() {
        val home = addList("Home")
        val gym = add("Gym", Due(day(1), repeat(Repeat.WEEKLY, day(1), DayOfWeek.TUESDAY), 18 * 60))
        val milk = add("Milk")
        val model = form()
        val title: (TaskFormViewModel) -> Unit = { it.onTitleChange("Vitamins") }
        val list: (TaskFormViewModel) -> Unit = { it.onListChange(home.id) }
        val date: (TaskFormViewModel) -> Unit = { it.onDateChange(day(3)) }
        val repeat: (TaskFormViewModel) -> Unit = { it.onRepeatChange(Repeat.YEARLY) }
        val day: (TaskFormViewModel) -> Unit = { it.onDayChange(DayOfWeek.FRIDAY, true) }
        val time: (TaskFormViewModel) -> Unit = { it.onTimeChange(LocalTime.of(19, 0)) }
        val forms: List<Pair<() -> Unit, List<(TaskFormViewModel) -> Unit>>> = listOf(
            { model.openNewIn(INBOX) } to listOf(title, list, date),
            model::openNewDueToday to listOf(title, list, date, repeat, TaskFormViewModel::removeDate, { it.onRemindChange(true) }),
            { model.openEdit(milk) } to listOf(title, list, date),
            { model.openEdit(gym) } to listOf(title, list, date, repeat, day, time, TaskFormViewModel::removeDate, { it.onRemindChange(false) }),
        )
        forms.forEachIndexed { form, (open, changes) ->
            changes.forEachIndexed { change, make ->
                open()
                make(model)
                val typed = model.openForm()
                model.dismissSheet()
                val asks = model.state.await { it.form?.asksDiscard != false }.form
                assertEquals("Form $form, change $change", typed.copy(asksDiscard = true), asks)
                model.keepEditing()
                assertEquals(typed, model.openForm { !it.asksDiscard })
                model.dismissSheet()
                model.openForm { it.asksDiscard }
                model.discard()
                model.state.await { it.form == null }
            }
        }
        assertEquals(listOf(gym, milk), listOf(find(gym.id), find(milk.id)))
        assertEquals(2, tasksBecome { true }.size)
    }

    /** The sheet is on its way down then, and a second press or a late one can still come. */
    @Test
    fun underTheQuestionNothingElseOfTheFormCounts() {
        val milk = add("Milk")
        val model = form()
        model.openEdit(milk)
        model.onTitleChange("Vitamins")
        model.discard()
        model.dismissSheet()
        model.dismissSheet()
        val asked = model.openForm { it.asksDiscard }

        model.onTitleChange("Milk")
        model.save()
        model.delete()
        model.cancel()
        stays(300) { model.state.value.form == asked }
        assertEquals(milk, find(milk.id))
    }

    /** The sheet slides for a moment after a swipe, and the save can be refused in it: the form is here still, and must not go without a word. */
    @Test
    fun aSaveRefusedWhileTheSheetStillSlidesDownAsksBeforeTheFormCloses() {
        database.refuseWritesTo(TaskEntity.TABLE)
        val model = form()
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()
        model.openForm { it.saveFailed }
        model.dismissSheet()

        model.openForm { it.asksDiscard }
        model.keepEditing()
        val open = model.state.await { it.form?.asksDiscard == false }
        assertEquals(listOf("Call the bank", true, 1), listOf(open.form?.title, open.form?.saveFailed, open.opening))
    }

    @Test
    fun aFormWhoseSaveWasRefusedAsksAlsoWithItsFirstTitleAgain() {
        val milk = add("Milk")
        database.refuseWritesTo(TaskEntity.TABLE)
        val model = form()
        model.openEdit(milk)
        model.onTitleChange("Vitamins")
        model.save()
        model.openForm { it.saveFailed }
        model.onTitleChange("Milk")
        model.dismissSheet()
        model.openForm { it.asksDiscard }
    }

    /** Sync took the due date away. The form shows what is stored now, and the reminder that the user chose is the change that would be lost. */
    @Test
    fun aFormThatASaveLeftWithNoDueDateAsksToo() {
        val pills = add("Pills", Due(day(1), repeat(Repeat.DAILY, day(1)), 9 * 60))
        val model = form()
        model.openEdit(pills)
        model.onTimeChange(LocalTime.of(10, 0))
        syncBrings(pills.id) { it.copy(dueDay = null, repeat = Repeat.ONCE.code, weekdays = Weekdays.NONE, repeatFrom = null, remindMinute = null) }
        model.save()
        model.openForm { it.dueDateGone == DueDateNeededFor.REMINDER }
        model.dismissSheet()
        model.openForm { it.asksDiscard }
    }

    @Test
    fun aTaskDeletedElsewhereClosesItsFormAlsoUnderTheQuestion() {
        val milk = add("Milk")
        val model = form()
        model.openEdit(milk)
        model.onTitleChange("Vitamins")
        model.dismissSheet()
        model.openForm { it.asksDiscard }
        runBlocking { repository.deleteTask(milk.id) }
        model.state.await { it.form == null }
    }

    @Test
    fun aNewTaskSavedAfterTheSheetWasSwipedAwayStillSaysTaskAdded() {
        val gate = Gate()
        val model = form(gate)
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()
        model.dismissSheet()
        gate.open()

        val screen = model.state.await { it.snackbar != null }
        assertTrue(screen.snackbar is TasksSnackbar.TaskAdded)
        assertEquals(listOf(null, 1), listOf(screen.form, screen.opening))
        assertEquals("Call the bank", tasksBecome { it.isNotEmpty() }.single().title)
    }

    @Test
    fun aSaveIntoAListThatTasks100TookWithAnotherKindOfIdKeepsTheFormOpenWithWhatWasTyped() {
        // A version 1 UUID, which Tasks 1.0.0 took from a backup. The copy under a new ID has not run (spec, "Backup contents", point 5).
        val version1Id = "0f8fad5b-d9cb-169f-a165-70867728950e"
        runBlocking {
            RecordWriter(database, database.lists(), TestClock(), TestIdSource()).takeFromBackup(TaskListEntity(RecordFields(version1Id, 1_000, 2_000, null), 0, "Home"))
        }
        val model = form()
        model.openNewIn(version1Id)
        model.onTitleChange("Sweep")
        model.save()

        // As any refused save: Tasks stays open, and the form says so.
        val screen = model.state.await { it.form?.saveFailed == true }
        assertEquals("Sweep", screen.form!!.title)
        assertFalse(screen.form.saving)
        assertTrue("nothing is written", tasksBecome { it.isEmpty() }.isEmpty())
    }

    @Test
    fun aSecondAddWhileTaskAddedShowsIsASnackbarOfItsOwn() {
        val model = form()
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        model.save()
        val first = checkNotNull(model.state.await { it.form == null && it.snackbar != null }.snackbar)

        model.openNewIn(INBOX)
        model.onTitleChange("Bins")
        model.save()
        val second = checkNotNull(model.state.await { it.form == null && it.snackbar != first }.snackbar)
        assertTrue(second is TasksSnackbar.TaskAdded)
    }

    @Test
    fun saveTakesOnePressAtATime() {
        val held = CountDownLatch(1)
        val slow = TasksRepository(database, clock, { held.await(); ids.newId() }, time, book, work = Dispatchers.Unconfined)
        val model = TaskFormViewModel(slow, time, now, Dispatchers.IO)
        model.openNewIn(INBOX)
        model.onTitleChange("Call the bank")
        // The form has read the lists before the write holds the database.
        model.openForm { it.title == "Call the bank" }

        try {
            model.save()
            model.openForm { it.saving }
            model.save()
            model.cancel()
            assertTrue("the form stays while it writes", model.state.value.form!!.saving)
        } finally {
            held.countDown()
        }

        model.state.await { it.form == null }
        assertEquals(1, tasksBecome { it.isNotEmpty() }.size)
    }

    @Test
    fun deleteClosesTheFormAndUndoBringsTheTaskBack() {
        val bank = add("Call the bank")
        val model = form()
        model.openEdit(bank)

        model.openForm()
        model.delete()
        model.delete()

        val deleted = model.state.await { it.snackbar != null }
        assertTrue(deleted.snackbar is TasksSnackbar.TaskDeleted)
        assertNull(deleted.form)
        tasksBecome { it.isEmpty() }
        model.undo(checkNotNull(deleted.snackbar))
        assertEquals(listOf(bank.id), tasksBecome { it.isNotEmpty() }.map { it.id })
    }

    @Test
    fun aFormOpenOnATaskDeletedElsewhereCloses() {
        val bank = add("Call the bank")
        val model = form()
        model.openEdit(bank)
        model.openForm()

        runBlocking { repository.deleteTask(bank.id) }

        model.state.await { it.form == null }
    }

    @Test
    fun aFormThatCannotReadTheListsSaysSoAndStillTakesWhatIsTyped() {
        database.refuseReadsOf(TaskListEntity.TABLE)
        val model = form()
        model.openNewIn(INBOX)

        assertTrue(model.state.await { it.form != null }.failed)
        model.onTitleChange("Call the bank")
        assertEquals("Call the bank", model.openForm { it.title.isNotEmpty() }.title)
        model.cancel()
        model.state.await { it.form == null }
    }

    @Test
    fun aFormWhoseWatchForADeletedTaskCannotReadTheTasksFailsNothing() {
        // An error that reaches no handler would stop the app.
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
        try {
            database.refuseReadsOf(TaskEntity.TABLE)
            val model = form()
            model.openNewIn(INBOX)
            model.onTitleChange("Call mum")
            assertEquals("Call mum", model.openForm { it.title == "Call mum" }.title)

            // The watch reads the tasks a moment later, on another thread. For a second, nothing may fail.
            val until = System.nanoTime() + 1_000_000_000L
            while (System.nanoTime() < until && uncaught.isEmpty()) Thread.sleep(20)
            assertEquals(emptyList<Throwable>(), uncaught.toList())
            assertEquals("Call mum", model.state.value.form?.title)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun aDoneTaskSaysWhenItWasDone() {
        val bank = add("Call the bank")
        clock.setTo(monday(14, 5))
        val done = runBlocking { repository.tick(bank.id, null, Repeat.ONCE)!!.task }
        val model = form()
        model.openEdit(done)

        assertEquals(MONDAY, model.state.await { it.doneOn != null }.doneOn)
    }

    @Test
    fun aPickedDateIsFromTodayTo2100() {
        val model = form()
        model.openNewIn(INBOX)
        model.onDateChange(LocalDate.of(2001, 1, 1))
        assertEquals(MONDAY, model.openForm { it.date != null }.date)
        model.onDateChange(LocalDate.of(2200, 1, 1))
        model.openForm { it.date == LocalDate.of(2100, 12, 31) }
    }

    @Test
    fun withAClockPast2100TheDatePickerOffersOnlyToday() {
        val today = LocalDate.of(2101, 1, 5)
        clockTo(today.atTime(9, 30))
        val model = form()
        model.openNewIn(INBOX)
        model.onDateChange(today.plusDays(1))
        assertEquals(today, model.openForm { it.date != null }.date)
        model.onDateChange(LocalDate.of(2100, 12, 31))
        assertEquals(today, model.openForm().date)
    }

    @Test
    fun withAClockBefore1970ATaskIsSavedOnTheFirstDayTasksKeeps() {
        clockTo(LocalDateTime.of(1969, 12, 31, 9, 30))
        assertEquals(LocalDate.EPOCH, today().state.value.today)
        val model = form()
        for (repeat in Repeat.entries) {
            model.openNewDueToday()
            assertEquals(LocalDate.EPOCH, model.openForm().date)
            model.onTitleChange(repeat.name)
            model.onRepeatChange(repeat)
            model.save()
            model.state.await { it.form == null }
        }
        // A date picked in a list is held in the same way.
        model.openNewIn(INBOX)
        model.onTitleChange("Picked")
        model.onDateChange(LocalDate.of(1969, 12, 31))
        model.save()
        model.state.await { it.form == null }

        val stored = tasksBecome { it.size == Repeat.entries.size + 1 }
        assertEquals((Repeat.entries.map { it.name } + "Picked").toSet(), stored.map { it.title }.toSet())
        assertEquals(setOf(LocalDate.EPOCH), stored.map { it.due?.day }.toSet())
    }

    @Test
    fun withAClockPastTheYear9999ASaveKeepsTheLastDayTasksKeeps() {
        clockTo(LocalDateTime.of(10_000, 1, 5, 9, 30))
        assertEquals(TaskLimits.LAST_DAY, today().state.value.today)
        val model = form()
        model.openNewDueToday()
        model.onTitleChange("Pills")
        model.onRepeatChange(Repeat.DAILY)
        model.onRemindChange(true)
        model.save()
        // Every time of the last day has passed, and the form says so.
        assertEquals(TaskLimits.LAST_DAY, model.openForm { it.timeError }.date)

        model.onRemindChange(false)
        model.save()
        model.state.await { it.form == null }
        val pills = tasksBecome { it.isNotEmpty() }.single()
        assertEquals(Due(TaskLimits.LAST_DAY, TaskRepeat(Repeat.DAILY, TaskLimits.LAST_DAY)), pills.due)

        // There is no next date, so a tick marks it done.
        runBlocking { repository.tick(pills.id, TaskLimits.LAST_DAY, Repeat.DAILY) }
        assertFalse(find(pills.id)!!.isOpen)
    }

    @Test
    fun eachSaveRefusedForTheTitleAsksTheScreenToShowIt() {
        val model = form()
        model.openNewDueToday()
        model.save()
        assertEquals(1, model.openForm { it.titleError != null }.titleRefusals)
        model.save()
        assertEquals("also with the same words", 2, model.openForm { it.titleRefusals == 2 }.titleRefusals)

        // Every week with no day: another field is wrong, not the title.
        model.onTitleChange("Gym")
        model.onRepeatChange(Repeat.WEEKLY)
        model.onDayChange(DayOfWeek.MONDAY, chosen = false)
        model.save()
        assertEquals(2, model.openForm { it.daysError }.titleRefusals)
    }

    /**
     * Work of a ViewModel that waits until [open], then runs one task at a
     * time on another thread, as on the main thread. A test swipes a sheet
     * away before a Save's write has even started. Holding the database's
     * writer does not wait for sure here: Room finds a connection by the
     * thread first, and with `Dispatchers.Unconfined` a thread can keep a
     * connection that another coroutine holds.
     */
    private class Gate : CoroutineDispatcher() {
        private val after = Dispatchers.Default.limitedParallelism(1)
        private val waiting = ArrayList<Pair<CoroutineContext, Runnable>>()
        private var isOpen = false

        override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(this) {
            if (isOpen) after.dispatch(context, block) else waiting += context to block
        }

        /** Runs the work that waited, in order, and all work from now on. */
        fun open() = synchronized(this) {
            isOpen = true
            waiting.forEach { (context, block) -> after.dispatch(context, block) }
            waiting.clear()
        }
    }
}
