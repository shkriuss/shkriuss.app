package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The event form: opening, saving, its questions and what happens elsewhere meanwhile (docs/apps/calendar/spec.md, "The event form"). */
@RunWith(RobolectricTestRunner::class)
class EventFormViewModelTest {
    private val parts = CalendarParts()
    private val form = parts.form()

    @After
    fun close() = parts.close()

    /** The open form, once it is as [condition] says: the state can follow a press a moment later. */
    private fun formOnce(condition: (EventForm) -> Boolean = { true }): EventForm =
        checkNotNull(form.state.await { it.form != null && !it.form.saving && condition(it.form) }.form)

    private fun openOn(target: FormTarget): EventForm {
        form.open(target)
        return formOnce { it.target == target }
    }

    private fun closed() = form.state.await { it.form == null }

    private fun edit(id: String) = openOn(FormTarget.Event(id))

    private fun editDate(id: String, day: String) = openOn(FormTarget.Date(id, day(day)))

    private fun shows(): CalendarMessage? = parts.snackbars.current.value

    private fun elsewhere(write: suspend CalendarRepository.() -> Unit) = runBlocking { parts.repository.write() }

    @Test
    fun aNewEventIsSavedAsTheFormShowsIt() {
        val work = parts.addCalendar("Work")
        openOn(FormTarget.New(day("2026-11-20")))
        form.onTitleChange(" Lunch\n")
        form.onPlaceChange("Café ")
        form.onNoteChange("One\r\nTwo")
        form.onCalendarChange(work.id)
        form.onStartTimeChange(time("12:30"))
        form.addReminder(60)
        form.save()
        closed()
        val stored = parts.repository.let { runBlocking { it.findEvent(parts.database.events().every().single().record.id) } }
        assertEquals(newEvent("Lunch", once(timed(day("2026-11-20"), "12:30", "13:30"))).timing, stored?.timing)
        assertEquals(listOf("Lunch", "Café", "One\nTwo", work.id, listOf(15, 60)), listOf(stored?.title, stored?.place, stored?.note, stored?.calendarId, stored?.reminders))
        assertEquals(CalendarMessage.EventAdded(null), shows())
    }

    @Test
    fun aNewEventInACalendarThatIsNotShownSaysSo() {
        val work = parts.addCalendar("Work")
        elsewhere { flipShown(work.id) }
        openOn(FormTarget.New(NOV_16))
        form.onTitleChange("Lunch")
        form.onCalendarChange(work.id)
        form.save()
        closed()
        assertEquals(CalendarMessage.EventAdded(HiddenCalendar.Own(work.copy(shown = false))), shows())
    }

    @Test
    fun aWrongFieldShowsItsWordsAndNothingIsWritten() {
        openOn(FormTarget.New(NOV_16))
        form.save()
        assertEquals(FormProblems(title = TextProblem.EMPTY), formOnce { it.refusals == 1 }.problems)
        form.onPlaceChange("p".repeat(201))
        assertNull("Words come only at Save", formOnce { it.fields.place != "" }.problems.place)
        form.onTitleChange("t".repeat(201))
        assertEquals("Shown words follow the field", TextProblem.TOO_LONG, formOnce { it.fields.title != "" }.problems.title)
        form.onTitleChange("Lunch")
        assertFalse(formOnce { it.fields.title == "Lunch" }.problems.any)
        form.save()
        assertEquals(FormProblems(place = TextProblem.TOO_LONG), formOnce { it.refusals == 2 }.problems)
        assertEquals(0, runBlocking { parts.database.events().liveCount() })
    }

    @Test
    fun theClockOfThePressCounts() {
        parts.clock.nowMillis = millisOf(LocalDateTime.parse("2026-11-16T15:10"))
        parts.zone = BERLIN
        val new = openOn(FormTarget.New(NOV_16)).fields
        assertEquals("15:10 in Tbilisi is 12:10 in Berlin", time("13:00"), new.startTime)
        assertEquals("Europe/Berlin", new.zone)
    }

    @Test
    fun onlyWhatChangedIsWritten() {
        val id = parts.addStandup()
        edit(id)
        form.onTitleChange("Daily")
        // Meanwhile another phone changed the place, the reminders and the timing.
        val new = STANDUP.copy(span = STANDUP.span.copy(times = Times(900, 960, "Asia/Tbilisi")))
        elsewhere { changeEvent(id, EventEdit(wasAllDay = false, place = "Room 9", timing = new, reminders = listOf(0))) }
        form.save()
        closed()
        val stored = checkNotNull(parts.event(id))
        assertEquals(listOf("Daily", "Room 9", new, listOf(0)), listOf(stored.title, stored.place, stored.timing, stored.reminders))
    }

    @Test
    fun theWholeTimingCountsAsOne() {
        val id = parts.addStandup()
        edit(id)
        form.onEndTimeChange(time("16:00"))
        elsewhere { changeEvent(id, EventEdit(wasAllDay = false, timing = STANDUP.copy(repeat = EventRepeat(RepeatKind.DAILY)))) }
        form.save()
        closed()
        assertEquals("As the form showed it, not joined with the other", STANDUP.copy(span = STANDUP.span.copy(times = Times(840, 960, "Asia/Tbilisi"))), parts.event(id)?.timing)
    }

    @Test
    fun aSaveWithNoChangeWritesNothingAndCloses() {
        val id = parts.addStandup()
        val before = runBlocking { parts.database.events().every() }
        edit(id)
        form.onTitleChange("Standup ")
        form.save()
        closed()
        assertEquals(before, runBlocking { parts.database.events().every() })
        assertNull(shows())
    }

    @Test
    fun allDayTurnedOnIsWrittenWithItsReminders() {
        val id = parts.addStandup()
        edit(id)
        form.onAllDayChange(true)
        form.save()
        closed()
        val stored = checkNotNull(parts.event(id))
        assertEquals(Timing(allDay(NOV_16), STANDUP.repeat), stored.timing)
        assertEquals(listOf(-540), stored.reminders)
    }

    @Test
    fun allDayTurnedOnIsWrittenAlsoForAnEventThatStaysWithoutAReminder() {
        val id = parts.add(newEvent("Standup", STANDUP))
        edit(id)
        form.onAllDayChange(true)
        formOnce { it.fields.allDay }.fields.reminders.forEach(form::removeReminder)
        form.save()
        closed()
        val stored = checkNotNull(parts.event(id))
        assertEquals(Timing(allDay(NOV_16), STANDUP.repeat), stored.timing)
        assertEquals(emptyList<Int>(), stored.reminders)
    }

    @Test
    fun ifAllDayChangedElsewhereTheFormShowsTheTimesAsTheyAreNowAndKeepsTheRest() {
        val id = parts.addStandup()
        edit(id)
        form.onTitleChange("Typed")
        form.addReminder(60)
        val nowAllDay = Timing(allDay(NOV_16), STANDUP.repeat)
        elsewhere { changeEvent(id, EventEdit(wasAllDay = false, timing = nowAllDay, reminders = listOf(900))) }
        form.save()
        val after = formOnce { it.notice != null }
        assertEquals(FormNotice.CHANGED_ELSEWHERE, after.notice)
        assertEquals("Nothing was written, also not the title", "Standup", parts.event(id)?.title)
        assertEquals(listOf("Typed", true, listOf(900)), listOf(after.fields.title, after.fields.allDay, after.fields.reminders))
        form.save()
        closed()
        val stored = checkNotNull(parts.event(id))
        assertEquals("The next Save writes what the form shows", listOf("Typed", nowAllDay, listOf(900)), listOf(stored.title, stored.timing, stored.reminders))
    }

    @Test
    fun aRepeatThatLeavesOutChangedDatesAsksFirst() {
        val id = parts.addStandup()
        elsewhere { changeDate(id, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed")) }
        edit(id)
        form.onWeekdayChange(DayOfWeek.THURSDAY, chosen = false)
        form.save()
        assertEquals(listOf(day("2026-11-19")), formOnce { it.leavesOut != null }.leavesOut?.map { it.item.changedDay })
        form.onTitleChange("While it asks")
        form.save()
        stays { form.state.value.form?.let { it.leavesOut != null && it.fields.title == "Standup" } == true }
        form.keepTheDates()
        formOnce { it.leavesOut == null }
        assertEquals(STANDUP, parts.event(id)?.timing)

        form.save()
        formOnce { it.leavesOut != null }
        form.deleteAndSave()
        closed()
        assertEquals(setOf(DayOfWeek.MONDAY), parts.event(id)?.timing?.repeat?.weekdays)
        assertNull(parts.opened(id, "2026-11-19"))
    }

    @Test
    fun oneDateIsSavedOnItsOwn() {
        val id = parts.addStandup()
        val opened = editDate(id, "2026-11-19")
        assertTrue(opened.isOneDate)
        assertFalse(opened.startsWithTheFirstDate)
        assertEquals(listOf(day("2026-11-19"), null), listOf(opened.fields.startDay, opened.fields.repeat))
        form.onStartDayChange(day("2026-11-20"))
        form.save()
        closed()
        assertEquals(once(timed(day("2026-11-20"), "14:00", "15:00")), parts.opened(id, "2026-11-19")?.item?.timing)
        assertEquals(STANDUP, parts.event(id)?.timing)
        editDate(id, "2026-11-19")
        form.onTitleChange("Again")
        form.save()
        closed()
        assertEquals("Again", parts.opened(id, "2026-11-19")?.item?.title)
    }

    @Test
    fun aDateThatTheRepeatDoesNotHaveOpensNothing() {
        val id = parts.addStandup()
        form.open(FormTarget.Date(id, day("2026-11-17")))
        form.open(FormTarget.Event("none"))
        stays { form.state.value.form == null }
        assertTrue("The next press counts", edit(id).startsWithTheFirstDate)
    }

    @Test
    fun theFormClosesWhenItsEventIsDeletedOrItsDateIsCancelledElsewhere() {
        val id = parts.addStandup()
        editDate(id, "2026-11-19")
        form.onTitleChange("Typed")
        elsewhere { deleteDate(id, day("2026-11-30")) }
        stays { form.state.value.form != null }
        elsewhere { deleteDate(id, day("2026-11-19")) }
        closed()
        edit(id)
        elsewhere { deleteEvent(id) }
        closed()
    }

    @Test
    fun aChangedFormAsksBeforeItCloses() {
        val id = parts.addStandup()
        edit(id)
        form.cancel()
        closed()
        edit(id)
        form.onPlaceChange("Room 3")
        form.cancel()
        formOnce { it.asksDiscard }
        form.save()
        stays { parts.event(id)?.place == "Room 2" }
        form.keepEditing()
        assertEquals("Room 3", formOnce { !it.asksDiscard }.fields.place)
        form.discard()
        stays { form.state.value.form != null }
        form.cancel()
        form.discard()
        closed()
        assertEquals("Room 2", parts.event(id)?.place)
        edit(id)
        form.onPlaceChange("Room 3")
        form.close()
        closed()
    }

    @Test
    fun aRefusedWriteKeepsTheFormWithWhatWasTyped() {
        val id = parts.addStandup()
        edit(id)
        form.onTitleChange("Typed")
        parts.database.refuseWritesTo("event")
        form.save()
        val refused = formOnce { it.notice != null }
        assertEquals(FormNotice.COULD_NOT_SAVE, refused.notice)
        assertEquals("Typed", refused.fields.title)
        parts.database.acceptWritesTo("event")
        form.save()
        closed()
        assertEquals("Typed", parts.event(id)?.title)
    }

    @Test
    fun aSecondPressOpensAndSavesNothingMore() {
        openOn(FormTarget.New(NOV_16))
        form.onTitleChange("Lunch")
        form.open(FormTarget.New(day("2026-11-20")))
        stays { form.state.value.form?.target == FormTarget.New(NOV_16) }
        form.save()
        form.save()
        closed()
        assertEquals(1, runBlocking { parts.database.events().liveCount() })
    }

    @Test
    fun theLineUnderTheTimeZoneSaysTheTimesOnThisPhone() {
        openOn(FormTarget.New(NOV_16))
        assertNull(form.state.value.onThisPhone)
        form.onZoneChange("Europe/Berlin")
        val inBerlin = form.state.await { it.onThisPhone != null }
        assertEquals("The times stay as typed", time("10:00"), inBerlin.form?.fields?.startTime)
        assertEquals(LocalDateTime.parse("2026-11-16T13:00"), inBerlin.onThisPhone?.start)
        form.onAllDayChange(true)
        form.state.await { it.onThisPhone == null }
        form.onAllDayChange(false)
        form.state.await { it.onThisPhone != null }
        form.onEndTimeChange(time("01:00"))
        form.state.await { it.onThisPhone == null }
        form.onZoneChange("no zone at all!")
        stays { form.state.value.form?.fields?.zone == "Europe/Berlin" }
    }

    @Test
    fun theCalendarsAreByNameAndADeletedOneShowsAsMyCalendar() {
        val work = parts.addCalendar("work")
        val art = parts.addCalendar("Art")
        openOn(FormTarget.New(NOV_16))
        assertEquals(listOf(art, work), form.state.await { it.calendars.size == 2 }.calendars)
        form.onCalendarChange(work.id)
        assertEquals(work, form.state.await { it.calendar != null }.calendar)
        form.onTitleChange("Lunch")
        elsewhere { deleteCalendar(work.id, emptySet()) }
        form.state.await { it.calendar == null }
        form.save()
        closed()
        assertEquals("Save still names it", work.id, runBlocking { parts.database.events().every() }.single().calendarId)
    }

    @Test
    fun theRepeatOfTheFormHasItsFields() {
        openOn(FormTarget.New(NOV_16))
        form.onTitleChange("Standup")
        form.onRepeatChange(RepeatKind.WEEKLY)
        form.onEveryChange("2")
        form.onWeekdayChange(DayOfWeek.THURSDAY, chosen = true)
        // The dates themselves: every week on Monday, two presses before, has three too.
        form.state.await { it.dates.days == listOf(NOV_16, day("2026-11-19"), day("2026-11-30")) }
        form.addLastDay()
        assertEquals(day("2027-11-16"), formOnce { it.fields.lastDay != null }.fields.lastDay)
        form.onLastDayChange(day("2026-11-19"))
        assertEquals(FirstDates(listOf(NOV_16, day("2026-11-19"))), form.state.await { it.dates.days.size == 2 }.dates)
        form.removeLastDay()
        form.removeReminder(15)
        form.onEndDayChange(day("2026-11-17"))
        form.save()
        closed()
        val stored = checkNotNull(parts.event(runBlocking { parts.database.events().every() }.single().record.id))
        assertEquals(STANDUP.repeat, stored.timing.repeat)
        assertEquals(emptyList<Int>(), stored.reminders)
    }

    @Test
    fun aRepeatWithNoDateLeftKeepsTheFormAndSaysSo() {
        val id = parts.addStandup()
        elsewhere { deleteDate(id, NOV_16) }
        edit(id)
        form.onLastDayChange(NOV_16)
        form.save()
        val open = formOnce { it.notice != null }
        assertEquals(FormNotice.NO_DATE_LEFT, open.notice)
        assertEquals("What was typed stays", NOV_16, open.fields.lastDay)
        assertNull("Nothing was written", parts.event(id)?.timing?.repeat?.lastDay)
    }

    @Test
    fun with20000EventsAddAnEventOpensNoForm() {
        val id = parts.addStandup()
        parts.database.fill("event", id, CalendarLimits.MOST_EVENTS - 1)
        form.open(FormTarget.New(NOV_16))
        assertEquals(CalendarMessage.TooManyEvents, parts.snackbars.current.await { it != null })
        stays { form.state.value.form == null }
        assertEquals("One that is stored opens", "Standup", edit(id).fields.title)
    }

    @Test
    fun aSaveThatFindsNoRoomKeepsTheFormAndSaysWhy() {
        val id = parts.addStandup()
        openOn(FormTarget.New(NOV_16))
        form.onTitleChange("Lunch")
        parts.database.fill("event", id, CalendarLimits.MOST_EVENTS - 1)
        form.save()
        assertEquals(FormNotice.TOO_MANY_EVENTS, formOnce { it.notice != null }.notice)
        form.cancel()
        form.discard()
        closed()
        elsewhere { changeDate(id, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed")) }
        val record = runBlocking { parts.database.occurrences().every() }.single().record.id
        parts.database.fill("occurrence", record, CalendarLimits.MOST_SINGLE_DATES - 1)
        editDate(id, "2099-03-02")
        form.onTitleChange("One more")
        form.save()
        assertEquals(FormNotice.TOO_MANY_DATES, formOnce { it.notice != null }.notice)
    }
}
