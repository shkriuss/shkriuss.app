package app.shkriuss.feature.calendar

import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The event sheet and its dialog (docs/apps/calendar/spec.md, "The event sheet"). */
@RunWith(RobolectricTestRunner::class)
class EventSheetViewModelTest {
    private val parts = CalendarParts()
    private val opensForm = ArrayList<FormTarget>()
    private val sheet = parts.sheet { opensForm += it }

    @After
    fun close() = parts.close()

    /** The occurrences that [day] shows. */
    private fun on(day: LocalDate): List<Occurrence> = runBlocking {
        Occurrences.between(parts.repository.records(day, day).first().getOrThrow(), day, day, parts.zone)
    }

    private fun open(day: String): EventSheet {
        sheet.open(on(day(day)).first())
        return checkNotNull(sheet.state.await { it != null })
    }

    private fun closed() = sheet.state.await { it == null }

    /** Presses **Edit** or **Delete** of an event that repeats, and waits for the dialog: nobody answers one that does not show yet. */
    private fun ask(which: WhichDates) {
        if (which == WhichDates.EDIT) sheet.edit() else sheet.delete()
        sheet.state.await { it?.asks == which }
    }

    private fun shownUndo(): Undo = checkNotNull(parts.snackbars.current.await { it?.offeredUndo != null }?.offeredUndo)

    private fun undo() = parts.snackbars.undo(checkNotNull(parts.snackbars.current.value))

    private fun edit(title: String) = EventEdit(wasAllDay = false, title = title)

    @Test
    fun itShowsWhatIsStoredAndFollowsEachWrite() {
        val work = parts.addCalendar("Work")
        val id = parts.addStandup(work.id)
        val shown = open("2026-11-19")
        assertEquals(listOf("Standup", work, day("2026-11-19")), listOf(shown.opened.item.title, shown.opened.calendar, shown.occurrence.firstDay))
        runBlocking { parts.repository.changeEvent(id, edit("Daily")) }
        assertEquals("Daily", sheet.state.await { it?.opened?.item?.title != "Standup" }?.opened?.item?.title)
    }

    @Test
    fun itSaysTheTimesInTheZoneOfTheEvent() {
        parts.add(newEvent("Call", once(timed(NOV_16, "14:00", "15:00", BERLIN))))
        val zone = open("2026-11-16").ownZone
        assertEquals(OwnZone.OtherTimes("Europe/Berlin", TimesElsewhere(LocalDateTime.parse("2026-11-16T14:00"), LocalDateTime.parse("2026-11-16T15:00"), otherDay = false)), zone)
        parts.zone = ZoneId.of("Europe/Paris")
        parts.now.check()
        assertNull("The same clock time", sheet.state.await { it?.ownZone == null }?.ownZone)
        assertEquals("It moves with the zone of the phone", LocalDateTime.parse("2026-11-16T14:00"), sheet.state.value?.occurrence?.moments?.start?.atZone(parts.zone)?.toLocalDateTime())
    }

    @Test
    fun aZoneThatThePhoneDoesNotKnowIsNamed() {
        parts.add(newEvent("Base", once(Span(NOV_16, NOV_16, Times(840, 900, "Mars/Base")))))
        assertEquals(OwnZone.Unknown("Mars/Base"), open("2026-11-16").ownZone)
    }

    @Test
    fun anEventThatDoesNotRepeatIsEditedAndDeletedWithoutAQuestion() {
        val id = parts.add(newEvent("Dentist", once(allDay(NOV_16))))
        open("2026-11-16")
        sheet.edit()
        closed()
        assertEquals(listOf(FormTarget.Event(id)), opensForm)
        open("2026-11-16")
        sheet.delete()
        closed()
        assertEquals(Undo.Action.EVENT_DELETED, shownUndo().action)
        assertNull(parts.event(id))
        undo()
        eventually { parts.event(id) != null }
    }

    /** A tap on a notification ends the open screen, also while a delete waits for its turn. */
    @Test
    fun aDeleteIsNotLostWhenTheScreenGoesWhileItWaits() {
        val dentist = parts.add(newEvent("Dentist", once(allDay(NOV_16))))
        open("2026-11-16")
        parts.whileAnotherWriteHasItsTurn {
            sheet.delete()
            sheet.viewModelScope.cancel()
        }
        eventually { parts.event(dentist) == null }
        assertEquals(Undo.Action.EVENT_DELETED, shownUndo().action)
    }

    @Test
    fun aDeleteOfOneDateIsNotLostEither() {
        val standup = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.DELETE)
        parts.whileAnotherWriteHasItsTurn {
            sheet.onlyThisDate()
            sheet.viewModelScope.cancel()
        }
        eventually { parts.opened(standup, "2026-11-19") == null }
        assertEquals(Undo.Action.DATE_DELETED, shownUndo().action)
    }

    @Test
    fun editOfARepeatingEventAsksWhichDates() {
        val id = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.EDIT)
        sheet.cancelQuestion()
        assertNull(sheet.state.await { it?.asks == null }?.asks)
        sheet.onlyThisDate()
        assertEquals("Only the dialog answers", emptyList<FormTarget>(), opensForm)
        ask(WhichDates.EDIT)
        sheet.onlyThisDate()
        closed()
        open("2026-11-19")
        ask(WhichDates.EDIT)
        sheet.allDates()
        closed()
        assertEquals(listOf(FormTarget.Date(id, day("2026-11-19")), FormTarget.Event(id)), opensForm)
    }

    @Test
    fun deleteOfOnlyOneDateLeavesTheOthers() {
        val id = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.DELETE)
        sheet.onlyThisDate()
        closed()
        assertEquals(Undo.Action.DATE_DELETED, shownUndo().action)
        assertNull(parts.opened(id, "2026-11-19"))
        assertEquals("Standup", parts.opened(id, "2026-11-30")?.item?.title)
        undo()
        eventually { parts.opened(id, "2026-11-19") != null }
    }

    @Test
    fun aLeaveBetweenThePressOnDeleteAndItsWriteEndsItsUndo() {
        val id = parts.add(newEvent("Dentist", once(allDay(NOV_16))))
        open("2026-11-16")
        // Another write has its turn, so the delete waits. Meanwhile another app comes to the front.
        runBlocking {
            parts.snackbars.inTurn {
                sheet.delete()
                parts.snackbars.endUndo()
                assertEquals("Not deleted yet", "Dentist", parts.event(id)?.title)
            }
        }
        eventually { runBlocking { parts.database.events().find(id) }?.title == "" }
        assertNull("No snackbar comes after the leave", parts.snackbars.current.value)
    }

    @Test
    fun deleteOfAllDatesDeletesTheEvent() {
        val id = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.DELETE)
        sheet.allDates()
        closed()
        assertEquals(Undo.Action.EVENT_DELETED, shownUndo().action)
        assertNull(parts.event(id))
    }

    @Test
    fun onlyThisDateActsOnTheRecordThatCountsNow() {
        val id = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.DELETE)
        runBlocking { parts.repository.changeDate(id, day("2026-11-19"), edit("Changed")) }
        sheet.state.await { it?.opened?.item?.title == "Changed" }
        sheet.onlyThisDate()
        shownUndo()
        undo()
        eventually { parts.opened(id, "2026-11-19")?.item?.title == "Changed" }
    }

    @Test
    fun theSheetAndItsDialogCloseWhenTheirDateIsGone() {
        val id = parts.addStandup()
        open("2026-11-19")
        ask(WhichDates.DELETE)
        runBlocking { parts.repository.deleteDate(id, day("2026-11-19")) }
        closed()
        open("2026-11-30")
        runBlocking { parts.repository.changeEvent(id, EventEdit(wasAllDay = false, timing = STANDUP.copy(repeat = null))) }
        closed()
        assertNull("The dialog of the first is gone too", open("2026-11-16").asks)
        runBlocking { parts.repository.deleteEvent(id) }
        closed()
    }

    @Test
    fun aTapOnARowThatWasDeletedInThatMomentOpensNothing() {
        val id = parts.addStandup()
        val row = on(NOV_16).single()
        runBlocking { parts.repository.deleteEvent(id) }
        sheet.open(row)
        stays { sheet.state.value == null }
        parts.addStandup()
        open("2026-11-16")
    }

    @Test
    fun aChangedDateWithoutItsEventIsEditedAndDeletedAlone() {
        val id = parts.addStandup()
        runBlocking { parts.repository.changeDate(id, day("2026-11-19"), edit("Alone")) }
        // The event went on another phone, which did not know the changed date.
        parts.database.sql("UPDATE event SET deletedAt = 1")
        val shown = open("2026-11-19")
        assertTrue(!shown.opened.asksWhich)
        sheet.edit()
        closed()
        assertEquals(listOf<FormTarget>(FormTarget.Date(id, day("2026-11-19"))), opensForm)
        open("2026-11-19")
        sheet.delete()
        closed()
        assertEquals("Event deleted", Undo.Action.EVENT_DELETED, shownUndo().action)
        assertEquals(emptyList<Occurrence>(), on(day("2026-11-19")))
    }

    @Test
    fun aRefusedDeleteChangesNothingAndSaysSo() {
        val id = parts.addStandup()
        open("2026-11-16")
        parts.database.refuseWritesTo("event")
        ask(WhichDates.DELETE)
        sheet.allDates()
        assertEquals(CalendarMessage.CouldNotChange, parts.snackbars.current.await { it != null })
        assertEquals("Standup", parts.event(id)?.title)
    }

    @Test
    fun with20000SingleDatesNoMoreIsDeletedAlone() {
        val id = parts.addStandup()
        runBlocking { parts.repository.changeDate(id, day("2026-11-19"), edit("Changed")) }
        parts.database.fill("occurrence", runBlocking { parts.database.occurrences().every() }.single().record.id, CalendarLimits.MOST_SINGLE_DATES - 1)
        open("2099-03-02")
        ask(WhichDates.DELETE)
        sheet.onlyThisDate()
        assertEquals(CalendarMessage.TooManyDates, parts.snackbars.current.await { it != null })
        assertEquals("Standup", parts.opened(id, "2099-03-02")?.item?.title)
    }

    @Test
    fun oneSheetAtATime() {
        parts.addStandup()
        val other = on(day("2026-11-30")).single()
        open("2026-11-16")
        sheet.open(other)
        stays { sheet.state.value?.opened?.originalDay == NOV_16 }
        sheet.close()
        closed()
        assertEquals(day("2026-11-30"), open("2026-11-30").opened.originalDay)
    }
}
