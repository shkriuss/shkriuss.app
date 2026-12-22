package app.shkriuss.feature.tasks

import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the screens and the form do when the database cannot be read for a
 * moment: each says that it could not open the tasks, and shows its data
 * again once it can be read, with a write or without one. An open list
 * and a form go on following their records. On a real database in memory,
 * whose column or table has another name while its reads must fail.
 */
@RunWith(RobolectricTestRunner::class)
class FailedReadsTest {
    private val database = memoryDatabase()
    private val time = TasksTime(clockAt(monday(9, 30))) { UTC }
    private val work = Dispatchers.Unconfined
    private val repository = TasksRepository(database, clockAt(monday(9, 30)), TestIdSource(), time, emptyBook(), work = work)
    private val scope = CoroutineScope(work)
    private val now = TasksNow(time, scope) { awaitCancellation() }

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }

    private fun today() = models.started(TodayViewModel(repository, time, now, work))

    private fun lists() = models.started(ListsViewModel(repository, now, work) { Locale.ENGLISH })

    private fun list(listId: String) = models.started(ListViewModel(repository, time, now, work)).also { it.open(listId) }

    private fun form() = models.started(TaskFormViewModel(repository, time, now, work))

    private fun add(title: String, due: Due? = null, listId: String = INBOX): Task =
        runBlocking { checkNotNull(repository.addTask(NewTask(title, listId, due))) }

    private fun addList(name: String): TaskList = runBlocking { checkNotNull(repository.addList(name)) }

    /** The reads of the shown rows of [table] fail, and one is asked for. */
    private fun readsFail(table: String) {
        database.refuseReadsOfShown(table)
        database.writeTo(table)
    }

    @Test
    fun todayShowsItsTasksAgainAfterTheyCouldNotBeRead() {
        val pills = add("Pills", Due(MONDAY))
        val today = today()
        today.state.await { it.dueToday.size == 1 }
        readsFail(TaskEntity.TABLE)
        today.state.await { it.failed }

        database.acceptReadsOfShown(TaskEntity.TABLE)
        addList("Home")

        assertEquals(pills, today.state.await { !it.failed }.dueToday.single().task)
    }

    @Test
    fun listsShowThemselvesAgainAfterTheyCouldNotBeRead() {
        val home = addList("Home")
        val lists = lists()
        lists.state.await { it.rows.size == 2 }
        readsFail(TaskListEntity.TABLE)
        lists.state.await { it.failed }

        database.acceptReadsOfShown(TaskListEntity.TABLE)
        add("Dishes", listId = home.id)

        assertEquals(listOf(ListRow(null, 0), ListRow(home, 1)), lists.state.await { !it.failed }.rows)
    }

    @Test
    fun anOpenListShowsItsTasksAgainAfterTheyCouldNotBeReadAndClosesOnceItIsDeleted() {
        val home = addList("Home")
        val dishes = add("Dishes", listId = home.id)
        val list = list(home.id)
        list.state.await { it.open.size == 1 }
        readsFail(TaskEntity.TABLE)
        assertEquals("The list stays open", home.id, list.state.await { it.failed }.listId)

        database.acceptReadsOfShown(TaskEntity.TABLE)
        addList("Work")

        val screen = list.state.await { !it.failed }
        assertEquals(home, screen.list)
        assertEquals(dishes, screen.open.single().task)
        runBlocking { repository.deleteListWithItsTasks(home.id) }
        list.state.await { it.listId == null }
    }

    /** While a screen or the form shows the error, it offers hardly a way to write, so none of them may need a write. */
    @Test
    fun whatCouldNotBeReadShowsItselfAgainWithoutAWrite() {
        val home = addList("Home")
        val pills = add("Pills", Due(MONDAY), home.id)
        val today = today()
        val lists = lists()
        val list = list(home.id)
        val form = form()
        form.openNewIn(home.id)
        today.state.await { it.loaded }
        lists.state.await { it.loaded }
        list.state.await { it.list == home }
        form.state.await { it.list == home }
        form.onTitleChange("Call the bank")
        readsFail(TaskListEntity.TABLE)
        today.state.await { it.failed }
        lists.state.await { it.failed }
        list.state.await { it.failed }
        form.state.await { it.failed }

        database.acceptReadsOfShown(TaskListEntity.TABLE)

        assertEquals(pills, today.state.await { !it.failed }.dueToday.single().task)
        assertEquals(ListRow(home, 1), lists.state.await { !it.failed }.rows.last())
        assertEquals(pills, list.state.await { !it.failed }.open.single().task)
        assertEquals("Call the bank", form.state.await { !it.failed && it.list == home }.form?.title)
    }

    @Test
    fun backClosesAListThatCannotBeReadAndAnotherOneOpensAndShowsItsTasks() {
        val home = addList("Home")
        val bank = add("Call the bank")
        val list = list(home.id)
        list.state.await { it.list == home }
        readsFail(TaskListEntity.TABLE)
        list.state.await { it.failed }

        list.close()
        assertTrue(list.state.await { it.listId == null }.failed)
        list.open(INBOX)
        assertTrue(list.state.await { it.listId == INBOX }.failed)

        database.acceptReadsOfShown(TaskListEntity.TABLE)

        assertEquals(bank, list.state.await { !it.failed }.open.single().task)
    }

    @Test
    fun theQuestionAndTheSnackbarsStayWhileTheDatabaseCannotBeRead() {
        val home = addList("Home")
        val pills = add("Pills", Due(MONDAY), home.id)
        val dishes = add("Dishes", listId = home.id)
        val today = today()
        today.tick(today.state.await { it.dueToday.size == 1 }.dueToday.single())
        val pillsDone = today.state.await { it.snackbar != null }.snackbar
        val list = list(home.id)
        list.tick(list.state.await { it.open.size == 1 }.open.single())
        val dishesDone = checkNotNull(list.state.await { it.snackbar != null && it.done.size == 2 }.snackbar)
        list.askDeleteDone()
        val question = ListQuestion.DeleteDone(home.id, listOf(pills.id, dishes.id))
        assertEquals(question.count, (list.state.await { it.question != null }.question as ListQuestion.DeleteDone).count)

        readsFail(TaskEntity.TABLE)

        assertEquals(pillsDone, today.state.await { it.failed }.snackbar)
        val failed = list.state.await { it.failed }
        assertEquals(dishesDone, failed.snackbar)
        assertEquals(question.ids.toSet(), (failed.question as ListQuestion.DeleteDone).ids.toSet())
        list.cancelQuestion()
        list.state.await { it.failed && it.question == null }

        database.acceptReadsOfShown(TaskEntity.TABLE)
        list.undo(dishesDone)

        assertEquals("Dishes", list.state.await { !it.failed && it.snackbar == null }.open.single().task.title)
    }

    @Test
    fun theFormShowsItsListAgainAfterTheListsCouldNotBeReadAndKeepsWhatIsTyped() {
        val home = addList("Home")
        val form = form()
        form.openNewIn(home.id)
        form.state.await { it.list == home }
        form.onTitleChange("Call the bank")
        readsFail(TaskListEntity.TABLE)
        assertEquals("Call the bank", form.state.await { it.failed }.form?.title)

        database.acceptReadsOfShown(TaskListEntity.TABLE)
        add("Dishes")

        val screen = form.state.await { !it.failed }
        assertEquals(home, screen.list)
        assertEquals(listOf(home), screen.lists)
        assertEquals("Call the bank", screen.form?.title)
    }

    @Test
    fun theFormOfATaskStillClosesWithItAfterTheTasksCouldNotBeRead() {
        val bank = add("Call the bank")
        val form = form()
        form.openEdit(bank)
        form.state.await { it.form != null }
        readsFail(TaskEntity.TABLE)
        stays { form.state.value.form != null }

        database.acceptReadsOfShown(TaskEntity.TABLE)
        runBlocking { repository.deleteTask(bank.id) }

        form.state.await { it.form == null }
    }

    /**
     * Room cannot watch a table that it cannot find, so no read starts.
     * Nothing is written when the database can be read again, so the
     * screens find it by themselves, and then follow each write.
     */
    @Test
    fun screensThatStartWhileTheDatabaseCannotBeReadShowTheirDataOnceItCanAndFollowItsWrites() {
        val home = addList("Home")
        val pills = add("Pills", Due(MONDAY), home.id)
        database.rename("task RENAME TO task_away")
        val today = today()
        val lists = lists()
        val list = list(home.id)
        val newTask = form()
        newTask.openNewIn(home.id)
        val edit = form()
        edit.openEdit(pills)
        today.state.await { it.failed }
        lists.state.await { it.failed }
        list.state.await { it.failed && it.listId == home.id }
        newTask.state.await { it.failed }
        edit.state.await { it.failed }

        database.rename("task_away RENAME TO task")

        assertEquals(pills, today.state.await { !it.failed }.dueToday.single().task)
        assertEquals(ListRow(home, 1), lists.state.await { !it.failed }.rows.last())
        assertEquals(pills, list.state.await { !it.failed }.open.single().task)
        assertEquals(home, newTask.state.await { !it.failed }.list)
        edit.state.await { !it.failed && it.form != null }

        val work = addList("Work")
        add("Dishes", Due(MONDAY), home.id)
        runBlocking { repository.deleteTask(pills.id) }

        today.state.await { screen -> screen.dueToday.singleOrNull()?.task?.title == "Dishes" }
        lists.state.await { it.rows == listOf(ListRow(null, 0), ListRow(home, 1), ListRow(work, 0)) }
        list.state.await { screen -> screen.open.singleOrNull()?.task?.title == "Dishes" }
        newTask.state.await { it.lists == listOf(home, work) }
        edit.state.await { it.form == null }
    }

    /** Room never begins again to watch a table that it once could not. Tasks shown then would follow no write. */
    @Test
    fun aListThatRoomCannotWatchKeepsItsErrorAndNeverShowsOldTasks() {
        val home = addList("Home")
        add("Dishes", listId = home.id)
        val list = database.whileRoomCannotStartToWatch { list(home.id).also { list -> list.state.await { it.failed } } }

        add("Bins", listId = home.id)

        stays(LONGER_THAN_A_NEW_START) { list.state.value.failed }
    }

    /**
     * Only the first read runs into the failure of Room. The others would
     * show tasks once and follow no write: one that starts with it, and
     * one of a later screen.
     */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAlsoOneThatOpensLater() {
        val home = addList("Home")
        add("Pills", Due(MONDAY), home.id)
        val (today, lists) = database.whileRoomCannotStartToWatch {
            Pair(today(), lists()).also { (today, lists) ->
                today.state.await { it.failed }
                lists.state.await { it.failed }
            }
        }
        val list = list(home.id)
        val form = form()
        form.openNewIn(home.id)

        add("Dishes", Due(MONDAY), home.id)

        list.state.await { it.failed }
        form.state.await { it.failed }
        stays(LONGER_THAN_A_NEW_START) {
            today.state.value.failed && lists.state.value.failed && list.state.value.failed && form.state.value.failed
        }
    }

    private companion object {
        /** While the tables cannot be read, the reads start again after two seconds. */
        const val LONGER_THAN_A_NEW_START = 3_000L
    }
}
