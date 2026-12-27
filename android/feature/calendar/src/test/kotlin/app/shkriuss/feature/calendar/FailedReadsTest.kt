package app.shkriuss.feature.calendar

import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the screens, the form, the sheet and the dialog do when the database
 * cannot be read for a moment (docs/apps/calendar/spec.md, "A write
 * fails"): a screen says that it could not open the events, without the
 * holidays, and shows them again once they can be read, with a write or
 * without. A column or a table has another name while its reads must fail.
 */
@RunWith(RobolectricTestRunner::class)
class FailedReadsTest {
    private val parts = CalendarParts()

    @After
    fun close() = parts.close()

    /** The reads of the shown rows of [table] fail, and one is asked for. */
    private fun readsFail(table: String) {
        parts.database.refuseReadsOfShown(table)
        parts.database.writeTo(table)
    }

    @Test
    fun theScreensShowTheirDataAgainWithoutAWrite() {
        val work = parts.addCalendar("Work")
        parts.addStandup(work.id)
        val month = parts.month()
        val upcoming = parts.upcoming()
        val settings = parts.settings()
        month.state.await { it.chosen?.events?.size == 1 }
        upcoming.state.await { it.loaded }
        settings.state.await { it.loaded }
        readsFail("calendar")
        assertTrue("The holidays do not show alone", month.state.await { it.failed }.weeks.isEmpty())
        assertTrue(upcoming.state.await { it.failed }.let { it.days.isEmpty() && !it.nothingToCome })
        settings.state.await { it.failed }
        month.nextMonth()
        assertEquals("The month still moves", 12, month.state.await { it.days.month.monthValue == 12 }.days.chosen.monthValue)
        month.today()

        parts.database.acceptReadsOfShown("calendar")

        assertEquals(1, month.state.await { !it.failed && it.chosen?.day == NOV_16 }.chosen?.events?.size)
        assertTrue(upcoming.state.await { !it.failed }.days.isNotEmpty())
        assertEquals(listOf(work), settings.state.await { !it.failed }.calendars)
    }

    @Test
    fun theFormKeepsWhatWasTypedAndTheSheetWhatItShows() {
        val work = parts.addCalendar("Work")
        val id = parts.addStandup(work.id)
        val form = parts.form()
        form.open(FormTarget.Event(id))
        form.state.await { it.calendar == work }
        form.onTitleChange("Typed")
        val sheet = parts.sheet()
        sheet.open(runBlocking { checkNotNull(parts.repository.findOpened(EventRef(id, NOV_16))) }.let { Occurrences.of(it.item, NOV_16, it.calendar, TBILISI) })
        sheet.state.await { it != null }
        readsFail("calendar")
        assertEquals("Typed", form.state.await { it.failed }.form?.fields?.title)
        stays { sheet.state.value?.opened?.item?.title == "Standup" }

        parts.database.acceptReadsOfShown("calendar")
        runBlocking { parts.repository.changeEvent(id, EventEdit(wasAllDay = false, place = "Room 9")) }

        assertEquals("Typed", form.state.await { !it.failed && it.calendar == work }.form?.fields?.title)
        assertEquals("Room 9", sheet.state.await { it?.opened?.item?.place != "Room 2" }?.opened?.item?.place)
    }

    @Test
    fun aFormThatCannotBeReadDoesNotOpenAndSaysSo() {
        val id = parts.addStandup()
        parts.database.rename("event RENAME TO event_away")
        val form = parts.form()
        form.open(FormTarget.Event(id))
        assertEquals(CalendarMessage.CouldNotChange, parts.snackbars.current.await { it != null })
        parts.database.rename("event_away RENAME TO event")
        stays { form.state.value.form == null }
    }

    @Test
    fun aSheetThatCannotBeReadDoesNotComeUpLater() {
        val id = parts.addStandup()
        val row = Occurrences.of(checkNotNull(parts.event(id)), NOV_16, calendar = null, phone = TBILISI)
        val sheet = parts.sheet()
        parts.database.refuseReadsOfShown("calendar")
        sheet.open(row)
        stays { sheet.state.value == null }
        parts.database.acceptReadsOfShown("calendar")
        parts.addCalendar("Work")
        stays { sheet.state.value == null }
        sheet.open(row)
        assertEquals("The next tap opens it", "Standup", sheet.state.await { it != null }?.opened?.item?.title)
    }

    @Test
    fun theDialogStaysOpenWhileItsCalendarCannotBeRead() {
        val work = parts.addCalendar("Work")
        val dialog = parts.dialog()
        dialog.openEdit(work)
        readsFail("calendar")
        stays { dialog.state.value?.stored == work }
        parts.database.acceptReadsOfShown("calendar")
        runBlocking { parts.repository.deleteCalendar(work.id, emptySet()) }
        dialog.state.await { it == null }
    }

    @Test
    fun aScreenThatStartsWhileTheDatabaseCannotBeReadFollowsItsWritesOnceItCan() {
        parts.database.rename("event RENAME TO event_away")
        val month = parts.month()
        month.state.await { it.failed }
        parts.database.rename("event_away RENAME TO event")
        month.state.await { it.loaded && !it.failed }
        parts.addStandup()
        month.state.await { it.chosen?.events?.size == 1 }
    }

    /** Room never begins again to watch a table that it once could not. Events shown then would follow no write. */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAndShowsNothingOld() {
        val month = parts.database.whileRoomCannotStartToWatch { parts.month().also { month -> month.state.await { it.failed } } }
        parts.addStandup()
        month.nextMonth()
        val upcoming = parts.upcoming()
        upcoming.state.await { it.failed }
        stays { month.state.value.failed && upcoming.state.value.failed }
    }
}
