package app.shkriuss.feature.calendar

import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The section Calendars of Settings and the calendar dialog (docs/apps/calendar/spec.md, "Settings" and "The calendar dialog"). */
@RunWith(RobolectricTestRunner::class)
class SettingsAndDialogTest {
    private val parts = CalendarParts()
    private val dialog = parts.dialog()

    @After
    fun close() = parts.close()

    private fun closed() = dialog.state.await { it == null }

    private fun idle(): CalendarDialog = checkNotNull(dialog.state.await { it != null && !it.busy })

    private fun shows(): CalendarMessage? = parts.snackbars.current.value

    private fun calendars(): List<OwnCalendar> = parts.settings().state.await { it.loaded }.calendars

    @Test
    fun theCalendarsAreInTheOrderOfTheLanguageThenTheOlderFirst() {
        fun calendar(id: String, name: String, createdAt: Long = 0) = OwnCalendar(id, name, CalendarColour.BLUE, shown = true, createdAt)
        val calendars = listOf(calendar("1", "Zoo"), calendar("2", "école"), calendar("3", "art"), calendar("5", "Dance", 2), calendar("4", "Dance", 2), calendar("6", "Dance", 1))
        assertEquals(listOf("3", "6", "4", "5", "2", "1"), calendars.inOrder(Locale.FRENCH).map { it.id })
        val georgian = listOf(calendar("1", "ოჯახი"), calendar("2", "ბავშვები"), calendar("3", "სამუშაო"))
        assertEquals(listOf("2", "1", "3"), georgian.inOrder(Locale.forLanguageTag("ka")).map { it.id })
    }

    @Test
    fun aTickHidesACalendarAndTheLineUnderTheSectionSaysSo() {
        val work = parts.addCalendar("Work")
        val settings = parts.settings()
        assertFalse(settings.state.await { it.calendars.size == 1 }.hidesEvents)
        settings.flipShown(work.id)
        assertTrue(settings.state.await { !it.calendars.single().shown }.hidesEvents)
        settings.flipShown(work.id)
        settings.state.await { it.calendars.single().shown }
        settings.flipShown(ShownGroup.FEASTS)
        assertFalse("The feasts hide no event", settings.state.await { !it.groups.feasts }.hidesEvents)
        settings.flipShown(ShownGroup.MINE)
        assertTrue(settings.state.await { !it.groups.mine }.hidesEvents)
    }

    @Test
    fun aTickThatIsRefusedGoesBackAndSaysSo() {
        val work = parts.addCalendar("Work")
        val settings = parts.settings()
        settings.state.await { it.loaded }
        parts.database.refuseWritesTo("calendar")
        parts.database.refuseWritesTo("settings")
        settings.flipShown(work.id)
        assertEquals(CalendarMessage.SettingNotSaved, parts.snackbars.current.await { it != null })
        parts.snackbars.gone(CalendarMessage.SettingNotSaved)
        settings.flipShown(ShownGroup.MINE)
        assertEquals(CalendarMessage.SettingNotSaved, parts.snackbars.current.await { it != null })
        assertTrue(settings.state.value.calendars.single().shown && settings.state.value.groups.mine)
    }

    @Test
    fun aNewCalendarStartsInAFreeColourAndIsSaved() {
        parts.addCalendar("Work", CalendarColour.BLUE)
        dialog.openNew(calendars())
        assertEquals(listOf(false, "", CalendarColour.PURPLE), idle().let { listOf(it.isEdit, it.name, it.colour) })
        dialog.save()
        assertEquals(CalendarProblem.EMPTY, idle().problem)
        dialog.onNameChange("n".repeat(61))
        assertEquals("The words follow the name", CalendarProblem.TOO_LONG, idle().problem)
        dialog.onNameChange(" Family ")
        assertNull(idle().problem)
        dialog.onColourChange(CalendarColour.GREEN)
        dialog.save()
        closed()
        assertEquals(listOf("Family" to CalendarColour.GREEN, "Work" to CalendarColour.BLUE), calendars().map { it.name to it.colour })
    }

    @Test
    fun a21stCalendarIsNotAdded() {
        repeat(20) { parts.addCalendar("Work") }
        dialog.openNew(emptyList())
        dialog.onNameChange("One more")
        dialog.save()
        assertEquals(CalendarProblem.TOO_MANY, idle().problem)
        dialog.onNameChange("Another name")
        assertEquals("Another name does not help", CalendarProblem.TOO_MANY, idle().problem)
        assertEquals("Another name", idle().name)
    }

    @Test
    fun aSaveWritesOnlyWhatChanged() {
        val work = parts.addCalendar("Work")
        dialog.openEdit(work)
        assertTrue(idle().isEdit)
        dialog.onNameChange("Job")
        runBlocking { parts.repository.changeCalendar(work.id, colour = CalendarColour.RED) }
        dialog.save()
        closed()
        assertEquals("Job" to CalendarColour.RED, calendars().single().let { it.name to it.colour })
        val before = runBlocking { parts.database.calendars().every() }
        dialog.openEdit(calendars().single())
        dialog.save()
        closed()
        assertEquals(before, runBlocking { parts.database.calendars().every() })
    }

    @Test
    fun aRefusedSaveKeepsTheDialogWithWhatWasTyped() {
        dialog.openEdit(parts.addCalendar("Work"))
        dialog.onNameChange("Job")
        parts.database.refuseWritesTo("calendar")
        dialog.save()
        assertEquals("Job" to CalendarProblem.COULD_NOT_SAVE, idle().let { it.name to it.problem })
        parts.database.acceptWritesTo("calendar")
        dialog.save()
        closed()
        assertEquals("Job", calendars().single().name)
    }

    @Test
    fun deleteCountsTheEventsAndAsks() {
        val work = parts.addCalendar("Work")
        val id = parts.addStandup(work.id)
        dialog.openEdit(work)
        dialog.delete()
        assertEquals(setOf(id), dialog.state.await { it?.deletes != null }?.deletes)
        dialog.onNameChange("While it asks")
        dialog.save()
        assertEquals("The question takes no change", "Work", idle().name)
        dialog.cancelDelete()
        assertNull(idle().deletes)
        dialog.confirmDelete()
        assertEquals("Only the question deletes", work, idle().stored)

        dialog.delete()
        dialog.state.await { it?.deletes != null }
        val late = parts.addStandup(work.id)
        dialog.confirmDelete()
        closed()
        val message = checkNotNull(parts.snackbars.current.await { it != null })
        assertEquals(Undo.Action.CALENDAR_DELETED, message.offeredUndo?.action)
        assertNull(parts.event(id))
        assertEquals("One that came while it asked stays", "Standup", parts.event(late)?.title)
        parts.snackbars.undo(message)
        eventually { parts.event(id) != null && calendars() == listOf(work) }
    }

    /** A tap on a notification ends the open screen, also while a delete waits for its turn. */
    @Test
    fun aDeleteIsNotLostWhenTheScreenGoesWhileItWaits() {
        val work = parts.addCalendar("Work")
        val id = parts.addStandup(work.id)
        dialog.openEdit(work)
        dialog.delete()
        dialog.state.await { it?.deletes != null }
        parts.whileAnotherWriteHasItsTurn {
            dialog.confirmDelete()
            dialog.viewModelScope.cancel()
        }
        eventually { parts.event(id) == null }
        assertEquals(Undo.Action.CALENDAR_DELETED, parts.snackbars.current.await { it != null }?.offeredUndo?.action)
    }

    @Test
    fun aRefusedDeleteChangesNothingAndSaysSo() {
        val work = parts.addCalendar("Work")
        parts.addStandup(work.id)
        dialog.openEdit(work)
        dialog.delete()
        dialog.state.await { it?.deletes != null }
        parts.database.refuseWritesTo("event")
        dialog.confirmDelete()
        assertEquals(CalendarMessage.CouldNotChange, parts.snackbars.current.await { it != null })
        assertEquals(listOf(work), calendars())
    }

    @Test
    fun theDialogClosesWhenItsCalendarIsDeletedElsewhereAndCancelWritesNothing() {
        val work = parts.addCalendar("Work")
        dialog.openEdit(work)
        dialog.onNameChange("Typed")
        dialog.cancel()
        closed()
        dialog.openEdit(work)
        dialog.openNew(emptyList())
        assertTrue("One dialog at a time", idle().isEdit)
        runBlocking { parts.repository.deleteCalendar(work.id, emptySet()) }
        closed()
        assertNull(shows())
    }
}
