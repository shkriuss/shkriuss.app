package app.shkriuss.feature.reminders

import android.database.SQLException
import androidx.room3.executeSQL
import androidx.room3.withWriteTransaction
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.reminders.data.ReminderEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the lists and the form do when the database cannot be read for a
 * moment: each list says that it could not open the reminders, and shows
 * them again once it can be read, with a write or without one. A form
 * goes on following its reminder. On a real database in memory, whose
 * column or table has another name while its reads must fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = NotifyTestApp::class)
class FailedReadsTest {
    private val setup = AlarmsSetup()
    private val database = setup.database
    private val repository = setup.repository
    private val time = setup.services.time
    private val work = Dispatchers.Unconfined
    private val scope = CoroutineScope(work)
    private val now = RemindersNow(time, scope) { awaitCancellation() }

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }

    private fun upcoming() = models.started(UpcomingViewModel(repository, now, work))

    private fun past() = models.started(PastViewModel(repository, now, work))

    private fun form() = models.started(ReminderFormViewModel(repository, time, now, work))

    /** "Pills", every day: upcoming. */
    private fun addPills(): Reminder = runBlocking { checkNotNull(repository.add("Pills", pills())) }

    /** "Call the bank", which showed at 14:00: past. The clock then says 14:00. */
    private fun addPast(): Reminder {
        val bank = setup.add("Call the bank", CALL_THE_BANK, savedAt = monday(8))
        setup.fireAt(monday(14))
        now.check()
        return bank
    }

    /** The reads of the shown reminders fail, and one is asked for. */
    private fun readsFail() {
        database.refuseReadsOfShown(ReminderEntity.TABLE)
        database.writeTo(ReminderEntity.TABLE)
    }

    /** While a list shows the error, it offers hardly a way to write, so it may not need a write. */
    @Test
    fun theListsShowTheirRemindersAgainWithoutAWriteAfterTheyCouldNotBeRead() {
        val bank = addPast()
        val pills = addPills()
        val upcoming = upcoming()
        val past = past()
        upcoming.state.await { it.rows.size == 1 }
        past.state.await { it.rows.size == 1 }
        readsFail()
        assertFalse("It must not say that there are no reminders yet", upcoming.state.await { it.failed }.isEmpty)
        val failed = past.state.await { it.failed }
        assertFalse("It must not say that there are no past reminders", failed.isEmpty)
        assertFalse("Delete all needs reminders that show", failed.canDeleteAll)

        database.acceptReadsOfShown(ReminderEntity.TABLE)

        assertEquals(pills, upcoming.state.await { it.loaded }.rows.single().reminder)
        assertEquals(bank, past.state.await { it.loaded }.rows.single().reminder)
        assertFalse(upcoming.state.value.failed || past.state.value.failed)
    }

    @Test
    fun theListsFollowEachWriteAfterTheyCouldNotBeRead() {
        val pills = addPills()
        val upcoming = upcoming()
        upcoming.state.await { it.rows.size == 1 }
        readsFail()
        upcoming.state.await { it.failed }

        database.acceptReadsOfShown(ReminderEntity.TABLE)
        runBlocking { repository.add("Gym", gym()) }

        upcoming.state.await { it.rows.size == 2 }
        runBlocking { repository.delete(listOf(pills.id)) }
        assertEquals("Gym", upcoming.state.await { it.rows.size == 1 }.rows.single().reminder.title)
    }

    @Test
    fun theQuestionAndTheSnackbarStayWhileTheDatabaseCannotBeRead() {
        val bank = addPast()
        val past = past()
        past.state.await { it.rows.size == 1 }
        past.askDeleteAll()
        past.confirmDeleteAll()
        val deleted = past.state.await { it.snackbar != null }.snackbar
        runBlocking { repository.bringBack(listOf(bank.id)) }
        val pills = addPills()
        past.askDeleteAll()

        readsFail()

        assertEquals(deleted, past.state.await { it.failed }.snackbar)
        database.acceptReadsOfShown(ReminderEntity.TABLE)
        past.undo(checkNotNull(deleted))
        past.state.await { it.loaded && it.snackbar == null }
        assertNotNull(runBlocking { repository.find(pills.id) })
    }

    @Test
    fun theFormStaysOpenWhileTheDatabaseCannotBeReadAndStillClosesWithItsReminder() {
        val pills = addPills()
        val form = form()
        form.openEdit(pills)
        form.onTitleChange("Vitamins")
        form.state.await { it.form?.title == "Vitamins" }
        readsFail()
        stays { form.state.value.form?.title == "Vitamins" }

        database.acceptReadsOfShown(ReminderEntity.TABLE)
        runBlocking { repository.delete(listOf(pills.id)) }

        form.state.await { it.form == null }
    }

    /** The list no longer holds the reminder of the form, and the second look, which would tell why, fails. */
    @Test
    fun theFormStaysOpenWhileTheSecondLookAtItsReminderFails() {
        val pills = addPills()
        // Once a list shows its rows, Room watches the table. It could not start to watch the view below.
        upcoming().state.await { it.rows.size == 1 }
        val form = form()
        form.openEdit(pills)
        form.state.await { it.form != null }

        // In place of the table: a view that lists the reminders, but fails for a deleted one.
        database.rename("reminder RENAME TO reminder_away")
        run("CREATE VIEW reminder AS SELECT *, CASE WHEN deletedAt IS NOT NULL THEN abs(deletedAt - deletedAt + $SMALLEST) END AS fails FROM reminder_away")
        run("UPDATE reminder_away SET deletedAt = updatedAt")
        assertEquals(emptyList<Reminder>(), runBlocking { repository.reminders().first() }.getOrThrow())
        assertThrows(SQLException::class.java) { runBlocking { repository.find(pills.id) } }
        stays { form.state.value.form != null }

        run("DROP VIEW reminder")
        database.rename("reminder_away RENAME TO reminder")
        database.writeTo(ReminderEntity.TABLE)

        form.state.await { it.form == null }
    }

    /** Upcoming then says that it cannot open the reminders. The tap must not close the app. */
    @Test
    fun aTapOnANotificationOpensUpcomingWhileTheDatabaseCannotBeRead() {
        val pills = addPills()
        database.rename("reminder RENAME TO reminder_away")
        val notifications = models.started(NotificationsViewModel(setup.alarms, repository, time, work))

        notifications.tapped(pills.id)
        notifications.showing()

        assertEquals(TappedReminder.Missing, notifications.state.await { it.tapped != null }.tapped)
    }

    /**
     * Room cannot watch a table that it cannot find, so no read starts.
     * Nothing is written when the database can be read again, so the lists
     * find it by themselves, and then follow each write.
     */
    @Test
    fun screensThatStartWhileTheDatabaseCannotBeReadShowTheirRemindersOnceItCanAndFollowItsWrites() {
        val bank = addPast()
        val pills = addPills()
        database.rename("reminder RENAME TO reminder_away")
        val upcoming = upcoming()
        val past = past()
        val form = form()
        form.openEdit(pills)
        upcoming.state.await { it.failed }
        past.state.await { it.failed }

        database.rename("reminder_away RENAME TO reminder")

        assertEquals(pills, upcoming.state.await { it.loaded }.rows.single().reminder)
        assertEquals(bank, past.state.await { it.loaded }.rows.single().reminder)
        assertNotNull(form.state.value.form)

        runBlocking { repository.delete(listOf(pills.id, bank.id)) }

        upcoming.state.await { it.isEmpty }
        past.state.await { it.isEmpty }
        form.state.await { it.form == null }
    }

    /**
     * Room never begins again to watch a table that it once could not.
     * Only the first read runs into that failure. The others would show
     * reminders once and follow no write: one that starts with it, and
     * one of a later screen.
     */
    @Test
    fun onceRoomCannotWatchEveryListKeepsTheErrorAlsoOneThatOpensLater() {
        addPills()
        val upcoming = database.whileRoomCannotStartToWatch { upcoming().also { list -> list.state.await { it.failed } } }
        val past = past()

        runBlocking { repository.add("Gym", gym()) }

        past.state.await { it.failed }
        stays(LONGER_THAN_A_NEW_START) { upcoming.state.value.failed && past.state.value.failed }
    }

    private fun run(sql: String) = runBlocking { database.withWriteTransaction { executeSQL(sql) } }

    private companion object {
        /** The smallest number of SQLite. It has no positive one, so `abs` of it fails. */
        const val SMALLEST = "-9223372036854775808"

        /** While the table cannot be read, the reads start again after two seconds. */
        const val LONGER_THAN_A_NEW_START = 3_000L
    }
}
