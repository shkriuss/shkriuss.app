package app.shkriuss.feature.calendar

import android.content.Intent
import app.shkriuss.core.notify.Alarm
import app.shkriuss.core.notify.AlarmId
import app.shkriuss.core.notify.ButtonPress
import app.shkriuss.core.notify.ChannelImportance
import app.shkriuss.core.notify.fixtures.SeenChannel
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import java.time.ZoneId
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What shows and when, on a phone where time passes
 * (docs/apps/calendar/spec.md, "When it reminds", "The notification",
 * "Stopped between two writes", "A write fails", "A press twice or late"
 * and "The clock or the time zone changes"). Android fires the alarms, and
 * sends the presses, through the receivers of `core/notify`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class, qualifiers = "en-rGB")
class EventRemindersTest {
    private val phone = ReminderPhone()
    private val device = phone.device

    @After
    fun close() = phone.close()

    private fun titled(title: String) = EventEdit(wasAllDay = false, title = title)

    private fun reminding(vararg reminders: Int) = EventEdit(wasAllDay = false, reminders = reminders.toList())

    private fun movedTo(span: Span, repeat: EventRepeat? = null) = EventEdit(wasAllDay = false, timing = Timing(span, repeat))

    private fun textOf(id: String): String? = device.shown(id)?.text

    private fun snooze(id: String) = device.press(id, 0)

    // The table of examples.

    @Test
    fun nothingSpecial() {
        phone.setClock("2026-11-14T09:00")
        phone.addStandup()
        phone.add(newEvent("Birthday", once(allDay(day("2026-11-20"))), reminders = listOf(-540)))
        assertEquals(
            listOf(
                "Sun 15 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2",
                "Mon 16 Nov 13:45 Standup: 14:00 · Room 2",
                "Wed 18 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2",
                "Thu 19 Nov 13:45 Standup: 14:00 · Room 2",
                "Fri 20 Nov 09:00 Birthday: Today",
                "Sun 29 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2",
            ),
            phone.passTo("2026-11-30T00:00"),
        )
    }

    @Test
    fun aReminderThatPassedBeforeTheSaveDoesNotShow() {
        phone.setClock("2026-11-16T13:50")
        phone.addStandup()
        assertEquals(listOf("Wed 18 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2"), phone.passTo("2026-11-19T00:00"))
    }

    @Test
    fun afterThePhoneWasOffTheLatestShowsLateAndOnce() {
        phone.setClock("2026-11-14T09:00")
        val id = phone.addStandup()
        device.forgetTheAlarms()
        phone.setClock("2026-11-16T16:00")
        phone.start()
        assertEquals(listOf("Mon 16 Nov 16:00 Standup: Missed: 14:00 · Room 2"), phone.passTo("2026-11-16T16:00"))
        assertEquals(phone.millis("2026-11-16T13:45"), device.shown(id)?.atMillis)
        phone.start()
        assertEquals(emptyList<String>(), phone.passTo("2026-11-18T13:59"))
    }

    @Test
    fun oneDateMovedAloneRemindsByItself() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T15:00")
        assertEquals("Tomorrow, 14:00 · Room 2", textOf(id))
        val moved = phone.changeDate(id, "2026-11-19", movedTo(timed(day("2026-11-20"), "10:00", "11:00")))
        assertNull("Wednesday's notification goes", device.shown(id))
        assertEquals(
            listOf("Thu 19 Nov 10:00 Standup: Tomorrow, 10:00 · Room 2", "Fri 20 Nov 09:45 Standup: 10:00 · Room 2", "Sun 29 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2"),
            phone.passTo("2026-11-30T00:00"),
        )
        assertEquals("10:00 · Room 2", textOf(moved)?.removePrefix("Fri 20 Nov, "))
        assertEquals("A tap opens the date by its original day", day("2026-11-19"), phone.tapOpens(moved))
    }

    @Test
    fun oneDateDeletedAloneDoesNotRemind() {
        val id = phone.addStandup()
        phone.passTo("2026-11-16T14:00")
        phone.deleteDate(id, "2026-11-19")
        assertEquals("The notification of another date stays", "14:00 · Room 2", textOf(id))
        assertEquals(listOf("Sun 29 Nov 14:00"), phone.alarms())
    }

    @Test
    fun inBerlinAnEventKeepsItsMomentAndAnAllDayOneItsClockTime() {
        phone.addStandup()
        phone.add(newEvent("Birthday", once(allDay(day("2026-11-20"))), reminders = listOf(-540)))
        phone.zone = BERLIN
        device.send(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals(
            listOf(
                "Mon 16 Nov 10:45 Standup: 11:00 · Room 2",
                "Wed 18 Nov 11:00 Standup: Tomorrow, 11:00 · Room 2",
                "Thu 19 Nov 10:45 Standup: 11:00 · Room 2",
                "Fri 20 Nov 09:00 Birthday: Today",
            ),
            phone.passTo("2026-11-21T00:00"),
        )
    }

    // The notification.

    @Test
    fun theNotificationSaysWhatAndWhenAndHasOneButton() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        val shown = checkNotNull(device.shown(id))
        assertEquals(listOf("events", "Dentist", "14:00", listOf("Snooze 10 min")), listOf(shown.channelId, shown.title, shown.text, shown.buttons))
        assertTrue(shown.buttonsNeedUnlock)
        assertEquals("It has no end", 0L, shown.timeoutAfterMillis)
        assertEquals("It carries the item's ID alone", listOf(id, null, null), listOf(shown.tap?.identifier, shown.tap?.extras, shown.tap?.data))
        assertEquals(SeenChannel("Event reminders", "Shows a reminder before an event.", ChannelImportance.Urgent), device.channel("events"))
    }

    @Test
    fun whileTheTextIsHiddenNothingOfTheEventShows() {
        val id = phone.addStandup()
        phone.hidesText = true
        phone.passTo("2026-11-16T13:45")
        val shown = checkNotNull(device.shown(id))
        assertEquals("Event reminders", shown.title)
        assertFalse("Standup" in shown.text.orEmpty() || "14:00" in shown.text.orEmpty() || "Room" in shown.text.orEmpty())
        assertEquals(emptyList<String>(), shown.buttons)
    }

    @Test
    fun textOnScreenGoesWhenTheAppLockStartsToHideIt() {
        val id = phone.addStandup()
        phone.passTo("2026-11-16T13:45")
        val kept = device.keepButton(id, 0)
        phone.hidesText = true
        phone.app.notify.hideShownText()
        assertEquals("Event reminders", device.shown(id)?.title)
        kept()
        assertNull("A kept button does nothing", phone.remembered().getValue(id).snoozedUntil)
        phone.start()
        assertNotNull("The review keeps it", device.shown(id))
    }

    @Test
    fun aNewTitlePlaceOrNoteLeavesItAsItIs() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        phone.change(id, titled("Doctor"))
        assertEquals("Dentist", device.shown(id)?.title)
        phone.start()
        assertEquals("Dentist", device.shown(id)?.title)
        snooze(id)
        assertEquals(listOf("Mon 16 Nov 13:55 Doctor: 14:00"), phone.passTo("2026-11-16T14:00"))
    }

    // Changes of an event.

    @Test
    fun aNewTimingOrNewRemindersCountFromNowAndTheNotificationGoes() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        snooze(id)
        phone.setClock("2026-11-16T13:50")
        phone.change(id, reminding(5, 30))
        assertNull(device.shown(id))
        assertEquals("The snooze ended, and half an hour before has passed", listOf("Mon 16 Nov 13:55"), phone.alarms())
        phone.passTo("2026-11-16T13:55")
        phone.change(id, movedTo(timed(NOV_16, "16:00", "17:00")))
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 15:30 Dentist: 16:00", "Mon 16 Nov 15:55 Dentist: 16:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun anEventWithNoReminderAnyMoreHasNothing() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        phone.change(id, reminding())
        assertNull(device.shown(id))
        assertEquals(emptyMap<String, Remembered>(), phone.remembered())
        assertEquals(emptyList<String>(), phone.alarms())
    }

    @Test
    fun aDeletedEventIsSilentAndItsUndoCountsFromNow() {
        val id = phone.addStandup()
        phone.changeDate(id, "2026-11-19", titled("Changed"))
        phone.passTo("2026-11-16T13:45")
        val undo = phone.delete(id)
        assertNull(device.shown(id))
        assertEquals(emptyMap<String, Remembered>(), phone.remembered())
        assertEquals(emptyList<String>(), phone.alarms())
        phone.setClock("2026-11-18T14:00")
        phone.undo(undo)
        assertEquals("Wednesday's at 14:00 has passed", listOf("Thu 19 Nov 13:45", "Sun 29 Nov 14:00"), phone.alarms())
        assertEquals(listOf("Thu 19 Nov 13:45 Changed: 14:00 · Room 2"), phone.passTo("2026-11-20T00:00"))
    }

    @Test
    fun aDeletedCalendarTakesTheRemindersOfItsEventsWithIt() {
        val work = runBlocking { checkNotNull(phone.repository.addCalendar("Work", CalendarColour.BLUE)) }
        val id = phone.add(newEvent("Standup", STANDUP, work.id, reminders = listOf(15)))
        phone.addDentist(reminders = listOf(0))
        phone.passTo("2026-11-16T13:45")
        val undo = runBlocking { checkNotNull(phone.repository.deleteCalendar(work.id, setOf(id))) }
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 14:00"), phone.alarms())
        phone.undo(undo)
        assertEquals(listOf("Mon 16 Nov 14:00", "Thu 19 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aSnoozeAndANotificationGoOnlyWithTheDateTheyAreAbout() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        snooze(id)
        phone.deleteDate(id, "2026-11-30")
        assertEquals("About another date", listOf("Wed 18 Nov 14:10"), phone.alarms())
        val undo = phone.deleteDate(id, "2026-11-19")
        assertEquals("The next date left is Thu 3 Dec", listOf("Wed 2 Dec 14:00"), phone.alarms())
        phone.undo(undo)
        assertEquals("The snooze is over. The event itself did not start anew.", listOf("Thu 19 Nov 13:45"), phone.alarms())
    }

    @Test
    fun undoOfTheOnlyDateLeftKeepsTheMarkOfTheEvent() {
        val id = phone.add(newEvent("Standup", STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = day("2026-11-19"))), reminders = listOf(15)))
        phone.passTo("2026-11-16T14:00")
        phone.start()
        val moved = phone.changeDate(id, "2026-11-16", movedTo(timed(day("2026-12-24"), "10:00", "11:00")))
        val undo = phone.deleteDate(id, "2026-11-19")
        assertEquals(setOf(id, moved), phone.remembered().keys)
        // Its reminder comes due before the Undo is pressed.
        phone.setClock("2026-11-19T13:46")
        phone.undo(undo)
        assertEquals(listOf("Thu 19 Nov 13:46 Standup: 14:00"), phone.passTo("2026-11-19T13:46"))
    }

    @Test
    fun aChangedDateThatComesBackCountsFromNow() {
        val id = phone.addStandup(reminders = listOf(15))
        val changed = phone.changeDate(id, "2026-11-19", titled("Changed"))
        val undo = phone.deleteDate(id, "2026-11-19")
        assertFalse(changed in phone.remembered())
        phone.setClock("2026-11-19T13:50")
        phone.undo(undo)
        assertEquals("Its reminder passed while it was gone", emptyList<String>(), phone.passTo("2026-11-19T15:00").filter { "Changed" in it })
    }

    @Test
    fun anUndoTakesTheNotificationAwayAlsoIfNothingFollowedTheDeleteYet() {
        val standup = phone.addStandup(reminders = listOf(15))
        val changed = phone.changeDate(standup, "2026-11-30", EventEdit(wasAllDay = false, timing = Timing(timed(NOV_16, "14:00", "15:00"), null)))
        val dentist = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        assertEquals(3, device.shownCount())
        phone.whileTheWorkerIsBusy {
            phone.undo(phone.deleteDate(standup, "2026-11-30"))
            phone.undo(phone.delete(dentist))
            phone.undo(phone.delete(standup))
        }
        assertEquals(0, device.shownCount())
        phone.setClock("2026-11-16T13:46")
        phone.app.notify.sync()
        assertEquals("Nothing is to come for the two that are over", setOf(standup), phone.remembered().keys)
        assertFalse(changed in phone.remembered())
        assertEquals(listOf("Thu 19 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aRepeatWithoutItsLastDateIsForgottenOnceThatHasPassed() {
        val id = phone.add(newEvent("Standup", STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = day("2026-11-19"))), reminders = listOf(15)))
        phone.passTo("2026-11-16T14:00")
        phone.setClock("2026-11-19T13:44:50")
        phone.start()
        val undo = phone.deleteDate(id, "2026-11-19")
        phone.setClock("2026-11-19T13:45:05")
        phone.app.notify.sync()
        assertEquals("The Undo is still open", setOf(id), phone.remembered().keys)
        phone.undo(undo)
        assertEquals(listOf("Thu 19 Nov 13:45 Standup: 14:00"), phone.passTo("2026-11-19T13:46"))

        phone.setClock("2026-11-16T14:00")
        phone.start()
        phone.deleteDate(id, "2026-11-19")
        assertEquals(setOf(id), phone.remembered().keys)
        phone.setClock("2026-11-19T13:47")
        phone.app.notify.sync()
        assertEquals("It never showed, and never will", emptyMap<String, Remembered>(), phone.remembered())
    }

    @Test
    fun aDateThatAnotherPhoneChangedLaterTakesTheOldOneAway() {
        val id = phone.addStandup()
        val here = phone.changeDate(id, "2026-11-19", titled("Here"))
        phone.passTo("2026-11-18T14:00")
        assertNotNull(device.shown(here))
        val row = checkNotNull(runBlocking { phone.database.occurrences().find(here) })
        phone.database.put(row.copy(record = row.record.copy(id = "ffffffff-0000-4000-8000-000000000000", updatedAt = row.record.updatedAt + 1), title = "There"))
        phone.app.notify.sync()
        assertNull(device.shown(here))
        assertFalse(here in phone.remembered())
        assertEquals(listOf("Thu 19 Nov 13:45 There: 14:00 · Room 2"), phone.passTo("2026-11-20T00:00"))
    }

    // Snooze.

    @Test
    fun aSnoozeShowsTheSameDateAgainAfterTenMinutes() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        phone.setClock("2026-11-18T14:03")
        snooze(id)
        assertNull(device.shown(id))
        assertEquals(listOf("Wed 18 Nov 14:13 Standup: Tomorrow, 14:00 · Room 2"), phone.passTo("2026-11-18T14:13"))
        snooze(id)
        assertEquals("As often as the user wants", listOf("Wed 18 Nov 14:23 Standup: Tomorrow, 14:00 · Room 2"), phone.passTo("2026-11-18T15:00"))
        assertEquals(day("2026-11-19"), phone.tapOpens(id))
        assertEquals(listOf("Thu 19 Nov 13:45 Standup: 14:00 · Room 2"), phone.passTo("2026-11-19T14:00"))
    }

    @Test
    fun aSnoozeLastsAcrossARestartAndShowsLate() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        snooze(id)
        device.forgetTheAlarms()
        phone.setClock("2026-11-16T14:05")
        phone.start(onDisk())
        assertEquals(listOf("Mon 16 Nov 14:05 Dentist: Started at 14:00"), phone.passTo("2026-11-16T14:05"))
    }

    @Test
    fun aReminderThatComesDueDuringASnoozeShowsAndEndsIt() {
        val id = phone.addDentist(reminders = listOf(10, 15))
        phone.passTo("2026-11-16T13:45")
        snooze(id)
        assertEquals(listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-16T18:00"))
    }

    @Test
    fun aSnoozeDealsOnlyWithItsOwnReminder() {
        val id = phone.addDentist(reminders = listOf(10, 15))
        phone.passTo("2026-11-16T13:45")
        // The alarm of the second one is due, but the press comes first.
        phone.setClock("2026-11-16T13:50")
        snooze(id)
        assertEquals(listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-16T13:50"))
    }

    @Test
    fun aSecondPressKeepsTheFirstEnd() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        val stillThere = device.stillShowing(id)
        val press = device.keepButton(id, 0)
        press()
        phone.setClock("2026-11-16T13:46")
        stillThere()
        press()
        assertNull("It only removes its notification", device.shown(id))
        assertEquals(listOf("Mon 16 Nov 13:55"), phone.alarms())
    }

    @Test
    fun aPressOnAnOlderNotificationNeverRemovesANewerOne() {
        val id = phone.addDentist(reminders = listOf(10, 15))
        phone.passTo("2026-11-16T13:45")
        val old = device.keepButton(id, 0)
        phone.passTo("2026-11-16T13:50")
        old()
        assertEquals(phone.millis("2026-11-16T13:50"), device.shown(id)?.atMillis)
        assertNull(phone.remembered().getValue(id).snoozedUntil)
    }

    @Test
    fun aPressAfterTheEventWasChangedOrDeletedOnlyRemovesItsNotification() {
        for (write in listOf<(String) -> Unit>({ phone.change(it, reminding(5)) }, { phone.delete(it) })) {
            phone.setClock("2026-11-16T09:30")
            val id = phone.addDentist()
            phone.passTo("2026-11-16T13:45")
            val stillThere = device.stillShowing(id)
            val press = device.keepButton(id, 0)
            write(id)
            stillThere()
            press()
            assertNull(device.shown(id))
            assertNull(phone.remembered()[id]?.snoozedUntil)
            if (id in phone.remembered()) phone.delete(id)
        }
    }

    @Test
    fun aButtonThatThisVersionDoesNotKnowDoesNothing() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        val before = phone.remembered()
        listOf("done" to 10L, "snooze" to 60L).forEach { (action, value) ->
            phone.reminders.onButton(ButtonPress(id, action, phone.millis("2026-11-16T13:45"), value), phone.app.notify.notifications)
        }
        assertNotNull(device.shown(id))
        assertEquals(before, phone.remembered())
    }

    // The clock.

    @Test
    fun aClockSetForwardShowsAtOnceAndLate() {
        phone.addDentist()
        phone.setClock("2026-11-16T14:20")
        device.send(Intent.ACTION_TIME_CHANGED)
        assertEquals(listOf("Mon 16 Nov 14:20 Dentist: Started at 14:00"), phone.passTo("2026-11-16T14:20"))
    }

    @Test
    fun aClockSetBackCanShowAReminderAgain() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        phone.setClock("2026-11-16T10:00")
        device.send(Intent.ACTION_TIME_CHANGED)
        assertEquals(listOf("Mon 16 Nov 13:45"), phone.alarms())
        assertEquals("The mark is never later than now", phone.millis("2026-11-16T10:00"), phone.remembered().getValue(id).mark)
        device.swipe(id)
        phone.passTo("2026-11-16T13:45")
        assertNotNull(device.shown(id))
    }

    @Test
    fun furtherWestAnAllDayReminderCanShowAgain() {
        val id = phone.add(newEvent("Birthday", once(allDay(NOV_16)), reminders = listOf(-600)))
        assertEquals(listOf("Mon 16 Nov 10:00 Birthday: Today"), phone.passTo("2026-11-16T10:00"))
        device.swipe(id)
        phone.zone = ZoneId.of("Europe/Berlin")
        device.send(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals(listOf("Mon 16 Nov 10:00 Birthday: Today"), phone.passTo("2026-11-16T12:00"))
    }

    @Test
    fun aRestartOrAnUpdateSetsTheAlarmsAgain() {
        phone.addStandup()
        for (broadcast in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            device.forgetTheAlarms()
            assertEquals(emptyList<String>(), phone.alarms())
            device.send(broadcast)
            assertEquals(broadcast, listOf("Mon 16 Nov 13:45"), phone.alarms())
        }
    }

    // Stopped between two writes.

    @Test
    fun aStartFollowsAWriteThatNothingFollowed() {
        val standup = phone.addStandup()
        val dentist = phone.addDentist()
        val changed = phone.add(newEvent("Changed", once(timed(NOV_16, "14:00", "15:00")), reminders = listOf(15)))
        val silenced = phone.add(newEvent("Silenced", once(timed(NOV_16, "14:00", "15:00")), reminders = listOf(15)))
        phone.passTo("2026-11-16T13:46")
        val new = phone.addDentist(phone.unfollowed, reminders = listOf(5))
        phone.deleteDate(standup, "2026-11-16", phone.unfollowed)
        phone.delete(dentist, phone.unfollowed)
        phone.change(changed, reminding(15, 60), phone.unfollowed)
        phone.change(silenced, reminding(), phone.unfollowed)
        assertEquals(4, device.shownCount())

        phone.start()
        assertEquals("None of them fits any more", 0, device.shownCount())
        assertEquals(setOf(standup, new), phone.remembered().keys)
        assertEquals(listOf("Mon 16 Nov 13:55", "Wed 18 Nov 14:00"), phone.alarms())
    }

    @Test
    fun aStartRemovesANotificationWithAnotherTimeAndKeepsTheRightOne() {
        val dentist = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        phone.start()
        assertNotNull(device.shown(dentist))
        // Stopped between the write of a snooze and the end of its notification.
        val memory = ReminderMemory.of(phone.app)
        memory.keep(mapOf(dentist to checkNotNull(memory.of(dentist)).copy(snoozedUntil = phone.millis("2026-11-16T13:55"), showing = null)))
        phone.start()
        assertNull(device.shown(dentist))
        assertEquals(listOf("Mon 16 Nov 13:55"), phone.alarms())
    }

    @Test
    fun whatIsNotOnScreenAnyMoreIsForgottenAtAStartOnceItIsADayOld() {
        val dentist = phone.addDentist()
        val standup = phone.addStandup()
        phone.passTo("2026-11-16T13:45")
        listOf(dentist, standup).forEach(device::swipe)
        val shown = phone.millis("2026-11-16T13:45")
        phone.setClock("2026-11-17T13:45")
        phone.start()
        assertEquals("Android's own snooze can still bring them back", mapOf(dentist to shown, standup to shown), phone.remembered().mapValues { it.value.showing })
        phone.setClock("2026-11-17T13:46")
        phone.start()
        assertEquals("Nothing is to come for the one that is over", mapOf(standup to null), phone.remembered().mapValues { it.value.showing })
        assertEquals("A tap that started Calendar still finds both", listOf(NOV_16, NOV_16), listOf(dentist, standup).map(phone::tapOpens))
    }

    /** Android's own snooze, which the user can turn on in Settings: it takes the notification away and brings the same one back. */
    @Test
    fun aNotificationThatAndroidSnoozedKeepsItsButtonAndStaysAlsoIfCalendarStartsMeanwhile() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        val comesBack = device.stillShowing(id)
        device.swipe(id)
        phone.setClock("2026-11-16T13:50")
        phone.start()
        phone.setClock("2026-11-16T14:00")
        comesBack()
        phone.start()
        assertNotNull("Another start keeps it", device.shown(id))
        snooze(id)
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 14:10 Dentist: Started at 14:00"), phone.passTo("2026-11-16T18:00"))
    }

    @Test
    fun aStartWithinAMinuteShowsNothingThatIsDealtWith() {
        val swiped = phone.addDentist()
        val changed = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        device.swipe(swiped)
        phone.setClock("2026-11-16T13:45:20")
        phone.change(changed, EventEdit(wasAllDay = false, timing = once(timed(NOV_16, "14:00", "16:00"))))
        phone.addDentist()
        assertEquals("One was swiped away, one has a new end, and one was saved too late", 0, device.shownCount())
        for (time in listOf("2026-11-16T13:45:30", "2026-11-16T13:45:50")) {
            phone.setClock(time)
            phone.start(onDisk())
            assertEquals(emptyList<String>(), phone.passTo(time))
        }
    }

    @Test
    fun aStopInTheHandlerNeverLosesAReminder() {
        val id = phone.addDentist()
        val memory = ReminderMemory.of(phone.app)
        phone.setClock("2026-11-16T13:45")
        // Stopped before it showed, or before it was written that it did.
        memory.keep(mapOf(id to checkNotNull(memory.of(id)).copy(showing = phone.millis("2026-11-16T13:45"), about = NOV_16)))
        device.forgetTheAlarms()
        phone.start()
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
        phone.start()
        assertEquals("And then no more", emptyList<String>(), phone.passTo("2026-11-16T18:00"))
    }

    @Test
    fun aPressRightAfterAStopInTheHandlerCounts() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        // Stopped after it showed, before it was written that it is dealt with.
        val memory = ReminderMemory.of(phone.app)
        memory.keep(mapOf(id to checkNotNull(memory.of(id)).copy(mark = phone.millis("2026-11-16T09:30"))))
        snooze(id)
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 13:55"), phone.alarms())
    }

    @Test
    fun itIsWrittenThatAReminderShowsBeforeItDoes() {
        val id = phone.addDentist()
        var showing: Long? = null
        phone.beforeTheNextOneShows = { showing = onDisk().of(id)?.showing }
        phone.passTo("2026-11-16T13:45")
        assertEquals(phone.millis("2026-11-16T13:45"), showing)
    }

    @Test
    fun whatComesDueWhileAnotherOneShowsIsShownToo() {
        val id = phone.addDentist(reminders = listOf(10, 15))
        phone.beforeTheNextOneShows = { phone.setClock("2026-11-16T13:50") }
        phone.passTo("2026-11-16T13:50")
        assertEquals(phone.millis("2026-11-16T13:50"), device.shown(id)?.atMillis)
    }

    @Test
    fun anAlarmOfAnOldTimingShowsNothing() {
        val id = phone.addDentist()
        // Calendar stopped before the alarms followed the change.
        phone.change(id, reminding(5), phone.unfollowed)
        assertEquals(listOf("Mon 16 Nov 13:55 Dentist: 14:00"), phone.passTo("2026-11-16T14:30"))
    }

    @Test
    fun anAlarmThatIsStillToComeShowsNothing() {
        val id = phone.addDentist()
        // The clock was set back after core/notify looked at it.
        phone.reminders.onAlarm(Alarm(AlarmId(id), phone.millis("2026-11-16T13:45")), phone.app.notify.notifications)
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T14:30"))
    }

    @Test
    fun anUndoWritesFromWhenItsItemsCountBeforeItBringsThemBack() {
        val id = phone.addDentist()
        val undo = phone.delete(id)
        phone.setClock("2026-11-16T13:40")
        // Calendar stops right after the transaction, and starts again only later.
        phone.whichStopsCalendar { phone.undo(undo) }
        assertEquals(phone.millis("2026-11-16T13:40"), onDisk().of(id)?.mark)
        phone.setClock("2026-11-16T13:50")
        phone.start(onDisk())
        assertEquals(listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-16T13:50"))
    }

    // A write or a read fails.

    @Test
    fun aReminderThatComesDueDuringTheSaveOfItsEventShows() {
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.setClock("2026-11-16T13:45:01")
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    @Test
    fun aReminderThatComesDueBeforeTheNextSaveIsWrittenShows() {
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.setClock("2026-11-16T13:45:01")
            phone.addStandup(reminders = listOf(5))
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    @Test
    fun eachOfTwoSavesCountsFromItsOwnMoment() {
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            phone.addStandup(reminders = listOf(5))
            phone.setClock("2026-11-16T13:45:01")
            phone.addDentist()
        }
        assertEquals("Dentist's reminder passed before its save", emptyList<String>(), phone.passTo("2026-11-16T13:54"))
    }

    @Test
    fun aSaveWorksAndLosesNoReminderIfTheOneBeforeCouldNotBeFollowed() {
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.setClock("2026-11-16T13:45:01")
            phone.database.refuseReadsOfShown("occurrence")
            phone.addStandup(reminders = listOf(5))
            phone.database.acceptReadsOfShown("occurrence")
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    @Test
    fun aSaveOfNothingDoesNotCountForTheNextOne() {
        val id = phone.addStandup(reminders = emptyList())
        phone.setClock("2026-11-16T13:40")
        assertEquals(Saved.NoChange, runBlocking { phone.repository.changeEvent(id, titled("Standup")) })
        phone.setClock("2026-11-16T13:46")
        phone.addDentist()
        assertEquals("Its reminder passed before the save", emptyList<String>(), phone.passTo("2026-11-16T13:59"))
    }

    @Test
    fun aSaveOfNothingKeepsWhatTheOneBeforeItCountsFrom() {
        val id = phone.addStandup(reminders = emptyList())
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.setClock("2026-11-16T13:45:01")
            phone.database.refuseReadsOfShown("occurrence")
            assertEquals(Saved.NoChange, runBlocking { phone.repository.changeEvent(id, titled("Standup")) })
            phone.database.acceptReadsOfShown("occurrence")
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    @Test
    fun aClockSetBackBeforeASaveIsFollowedCountsFromTheNewTime() {
        phone.setClock("2026-11-16T13:50")
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.setClock("2026-11-16T10:00")
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    @Test
    fun anUndoThatTheDatabaseRefusesLeavesNothingBehind() {
        val undo = phone.delete(phone.addDentist())
        phone.database.refuseWritesTo("event")
        assertTrue(runCatching { phone.undo(undo) }.isFailure)
        assertEquals(emptyMap<String, Remembered>(), phone.remembered())
        phone.database.acceptWritesTo("event")
        phone.setClock("2026-11-16T10:00")
        phone.undo(undo)
        assertEquals(listOf("Mon 16 Nov 13:45"), phone.alarms())
    }

    @Test
    fun anAlarmThatFiresWhileANewTimingIsSavedShowsUnderIt() {
        val id = phone.addStandup(reminders = listOf(15))
        phone.setClock("2026-11-16T13:44:59")
        phone.whileTheWorkerIsBusy {
            // In the middle of the save, so the alarm waits for its end.
            phone.afterTheNextLookAtTheClock = {
                phone.setClock("2026-11-16T13:45:00")
                device.fireTheAlarm()
            }
            phone.change(id, reminding(15, 1_440))
        }
        assertEquals("14:00 · Room 2", textOf(id))
        assertEquals(listOf("Wed 18 Nov 14:00"), phone.alarms())
    }

    @Test
    fun aReminderThatShowsWhileTheSaveWaitsForItsTurnStopsNoLaterOne() {
        val id = phone.addStandup(reminders = listOf(15))
        phone.setClock("2026-11-16T13:44:59")
        phone.afterTheNextLookAtTheClock = {
            phone.setClock("2026-11-16T13:45:00")
            device.fireTheAlarm()
            assertEquals("Under the old timing", "14:00 · Room 2", textOf(id))
        }
        phone.change(id, reminding(15, 1_440))
        assertNull("It goes with the old timing", device.shown(id))
        assertEquals(listOf("Wed 18 Nov 14:00"), phone.alarms())
    }

    @Test
    fun aReminderThatComesDueDuringTheUndoOfItsEventShows() {
        val undo = phone.delete(phone.addDentist())
        phone.setClock("2026-11-16T13:44:59")
        phone.afterTheNextLookAtTheClock = { phone.setClock("2026-11-16T13:45:01") }
        phone.undo(undo)
        assertEquals(listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-16T13:46"))
    }

    // A restore. What follows one through the services is in CalendarBackupTest.

    /** Those that were here, and those that are new, count from the end of the restore. One that it did not take still shows. */
    @Test
    fun aReminderThatPassesWhileARestoreIsWrittenDoesNotShow() {
        val known = phone.addDentist(reminders = listOf(5, 15))
        phone.addDentist()
        phone.setClock("2026-11-16T13:44:59")
        phone.restore {
            phone.change(known, titled("Newer"), with = phone.unfollowed)
            listOf(known, phone.addStandup(reminders = listOf(5, 15), with = phone.unfollowed)).also { phone.setClock("2026-11-16T13:45:01") }
        }
        assertEquals(
            listOf("Mon 16 Nov 13:45 Dentist: 14:00", "Mon 16 Nov 13:55 Newer: 14:00", "Mon 16 Nov 13:55 Standup: 14:00 · Room 2"),
            phone.passTo("2026-11-16T13:56"),
        )
    }

    /** After the transaction and before anything else (spec, "Stopped between two writes"). */
    @Test
    fun aStopRightAfterTheRecordsOfARestoreLosesNoReminder() {
        val known = phone.addDentist()
        phone.setClock("2026-11-16T13:44:59")
        phone.change(known, titled("Newer"), with = phone.unfollowed)
        phone.addStandup(reminders = listOf(5), with = phone.unfollowed)
        phone.setClock("2026-11-16T13:50")
        phone.start()
        assertEquals(
            "It keeps the mark that it had here",
            listOf("Mon 16 Nov 13:50 Newer: 14:00", "Mon 16 Nov 13:55 Standup: 14:00 · Room 2"),
            phone.passTo("2026-11-16T13:56"),
        )
    }

    @Test
    fun aReminderThatShowsWhileTheRestoreWaitsForItsTurnDoesNotShowTwice() {
        val id = phone.addStandup(reminders = listOf(15))
        phone.setClock("2026-11-16T13:44:59")
        phone.afterTheNextLookAtTheClock = {
            phone.setClock("2026-11-16T13:45:00")
            device.fireTheAlarm()
            assertEquals("14:00 · Room 2", textOf(id))
        }
        phone.restore {
            phone.change(id, titled("Newer"), with = phone.unfollowed)
            listOf(id)
        }
        assertNull("It goes with what was here before", device.shown(id))
        assertEquals(listOf("Thu 19 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aClockSetBackDuringARestoreCountsFromTheNewTime() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:50")
        phone.restore { listOf(id).also { phone.setClock("2026-11-16T10:00") } }
        assertEquals(listOf("Mon 16 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aSaveAndTheThreadOfTheAlarmsTakeTurns() {
        phone.addDentist()
        lateinit var named: Thread
        runBlocking {
            phone.reminders.following({ true }) {
                named = thread { phone.reminders.alarms() }
                named.join(300)
                assertTrue("No alarm is named in the middle of a write", named.isAlive)
            }
        }
        named.join(10_000)
        assertFalse(named.isAlive)
    }

    @Test
    fun aNewEventCountsFromItsSaveAlsoIfTheDatabaseCannotBeReadRightAfter() {
        phone.whileTheWorkerIsBusy {
            phone.addDentist()
            phone.database.refuseReadsOfShown("event")
        }
        assertEquals("Only the alarm that asks again", listOf("Mon 16 Nov 09:45"), phone.alarms())
        phone.setClock("2026-11-16T13:50")
        device.fireTheAlarm()
        assertEquals(listOf("Mon 16 Nov 14:05"), phone.alarms())
        phone.database.acceptReadsOfShown("event")
        phone.setClock("2026-11-16T14:05")
        assertEquals(listOf("Mon 16 Nov 14:05 Dentist: Started at 14:00"), phone.passTo("2026-11-16T14:05"))
    }

    @Test
    fun aSaveThatTheDatabaseRefusesLeavesEverythingAsItWas() {
        val id = phone.addStandup()
        val before = phone.remembered()
        phone.database.refuseWritesTo("event")
        assertTrue(runCatching { phone.change(id, reminding(5)) }.isFailure)
        assertTrue(runCatching { phone.delete(id) }.isFailure)
        assertEquals(before, phone.remembered())
        assertEquals(listOf("Mon 16 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aReminderThatCannotBeReadLeavesANoticeAndTheNextOneShows() {
        val id = phone.addDentist(reminders = listOf(5, 10, 15))
        phone.passTo("2026-11-16T13:45")
        val old = device.keepButton(id, 0)
        phone.database.refuseReadsOfShown("event")
        phone.setClock("2026-11-16T13:50")
        device.fireTheAlarm()
        assertEquals(NOTICE, textOf(id))
        phone.database.acceptReadsOfShown("event")
        old()
        assertEquals("The button of an older one does not remove it", NOTICE, textOf(id))
        phone.start()
        assertEquals("Nor does a start", NOTICE, textOf(id))
        assertEquals("A tap on it opens the event all the same", NOV_16, phone.tapOpens(id))
        assertEquals("What failed does not come again", listOf("Mon 16 Nov 13:55 Dentist: 14:00"), phone.passTo("2026-11-16T18:00"))
    }

    @Test
    fun afterAReminderThatCannotBeReadTheNextOneShowsAlsoIfNothingWasRememberedOfItsEvent() {
        val disk = FullDisk()
        disk.isFull = true
        val id = phone.addStandup(reminders = listOf(15))
        disk.isFull = false
        // Calendar stops, the alarm starts it again, and the database cannot be read then.
        val stored = onDisk()
        assertEquals(emptyMap<String, Remembered>(), stored.all())
        phone.setClock("2026-11-16T13:45")
        phone.database.refuseReadsOfShown("event")
        phone.start(stored)
        device.fireTheAlarm()
        assertEquals(NOTICE, textOf(id))
        phone.database.acceptReadsOfShown("event")
        phone.setClock("2026-11-16T14:00")
        phone.app.notify.sync()
        assertEquals("The notice stays", NOTICE, textOf(id))
        assertEquals(listOf("Thu 19 Nov 13:45 Standup: 14:00 · Room 2"), phone.passTo("2026-11-19T14:00"))
    }

    @Test
    fun aReminderThatCannotShowLeavesANoticeAndDoesNotFailAgain() {
        val id = phone.addDentist(reminders = listOf(10, 15))
        phone.start(open = Intent())
        phone.passTo("2026-11-16T13:45")
        assertEquals(NOTICE, textOf(id))
        assertEquals(phone.millis("2026-11-16T13:45"), phone.remembered().getValue(id).mark)
        phone.start()
        assertEquals(NOTICE, textOf(id))
        assertEquals(listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-16T18:00"))
    }

    @Test
    fun aSnoozeThatTheDiskRefusesLeavesTheNotificationWithItsButton() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:45")
        val disk = FullDisk()
        disk.isFull = true
        snooze(id)
        assertEquals(listOf("Snooze 10 min"), device.shown(id)?.buttons)
        assertEquals(emptyList<String>(), phone.alarms())
        disk.isFull = false
        phone.setClock("2026-11-16T13:47")
        snooze(id)
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 13:57"), phone.alarms())
    }

    @Test
    fun onAFullDiskEveryReminderStillShowsOnce() {
        phone.addStandup()
        val disk = FullDisk()
        disk.isFull = true
        assertEquals(
            listOf("Mon 16 Nov 13:45 Standup: 14:00 · Room 2", "Wed 18 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2"),
            phone.passTo("2026-11-18T15:00"),
        )
        phone.add(newEvent("Dentist", once(timed(day("2026-11-19"), "09:00", "10:00")), reminders = listOf(15)))
        assertEquals("A new event reminds too", listOf("Thu 19 Nov 08:45 Dentist: 09:00"), phone.passTo("2026-11-19T08:50"))
        disk.isFull = false
    }

    @Test
    fun aReminderOfAnEventWhoseValuesTheDiskRefusedShowsInTheNextRunToo() {
        val standup = phone.addStandup(reminders = listOf(1_440))
        val disk = FullDisk()
        disk.isFull = true
        phone.addDentist()
        phone.change(standup, reminding(15))
        assertEquals(setOf(standup), onDisk().all().keys)
        // Calendar stops, and an alarm starts it again.
        val stored = onDisk()
        disk.isFull = false
        phone.setClock("2026-11-16T13:45:02")
        phone.start(stored)
        assertEquals(
            setOf("Mon 16 Nov 13:45 Dentist: 14:00", "Mon 16 Nov 13:45 Standup: 14:00 · Room 2"),
            phone.passTo("2026-11-16T13:46").toSet(),
        )
        phone.start(onDisk())
        assertEquals("And once", listOf("Thu 19 Nov 13:45"), phone.alarms())
    }

    @Test
    fun aRunWhoseFilesWereNotWrittenIsFollowedByOneThatLosesNoReminder() {
        val id = phone.addStandup()
        // The files as they are now. Nothing of what follows reaches the disk, and Calendar stops.
        val stored = onDisk()
        val storedAlarms = phone.app.getSharedPreferences("app.shkriuss.core.notify", 0).let { file -> file.all.also { file.edit().clear().commit() } }
        assertTrue(storedAlarms.isNotEmpty())
        phone.setClock("2026-11-18T14:30")
        device.forgetTheAlarms()
        phone.start(stored)
        assertEquals(listOf("Wed 18 Nov 14:30 Standup: Tomorrow, 14:00 · Room 2"), phone.passTo("2026-11-18T15:00"))
        assertEquals(phone.millis("2026-11-18T14:00"), device.shown(id)?.atMillis)
        assertEquals(listOf("Thu 19 Nov 13:45"), phone.alarms())
    }

    // The disk refuses the values of a save and what the alarm writes, and Android stops Calendar.

    /** Runs [block] while the disk takes no write. */
    private fun <T> onAFullDisk(block: () -> T): T {
        val disk = FullDisk().apply { isFull = true }
        return block().also { disk.isFull = false }
    }

    /**
     * The [count] reminders of [time] show. Right after the last one the
     * database cannot be read, so `core/notify` learns of no next one. At
     * the next start it asks for the alarms before the review then.
     */
    private fun showWithNoAlarmsAfterIt(time: String, count: Int = 1) {
        phone.setClock(time)
        repeat(count - 1) { device.fireTheAlarm() }
        phone.beforeTheNextOneShows = { phone.database.refuseReadsOfShown("event") }
        device.fireTheAlarm()
        phone.database.acceptReadsOfShown("event")
    }

    /** Calendar stopped, and starts again at [time] with what is on the disk. Gives what shows then. */
    private fun startAgainAt(time: String): List<String> {
        phone.setClock(time)
        phone.start(onDisk())
        return phone.passTo(time)
    }

    @Test
    fun aNotificationWhoseWritesWereRefusedStaysAtTheNextStartWithItsButton() {
        val id = onAFullDisk { phone.addDentist().also { phone.passTo("2026-11-16T13:46") } }

        assertEquals("It does not show again", emptyList<String>(), startAgainAt("2026-11-16T14:30"))
        assertEquals("14:00", textOf(id))
        assertEquals(NOV_16, phone.tapOpens(id))
        snooze(id)
        assertNull("The press counts", device.shown(id))
        assertEquals(listOf("Mon 16 Nov 14:40 Dentist: Started at 14:00"), phone.passTo("2026-11-16T15:00"))
    }

    @Test
    fun aNotificationWhoseWritesAreRefusedStaysAtEveryStart() = onAFullDisk {
        val id = phone.addStandup()
        phone.passTo("2026-11-16T13:45:20")

        for (time in listOf("2026-11-16T13:45:40", "2026-11-16T14:30", "2026-11-17T09:00")) {
            assertEquals(emptyList<String>(), startAgainAt(time))
            assertEquals("14:00 · Room 2", textOf(id))
            assertEquals(NOV_16, phone.tapOpens(id))
            assertEquals(listOf("Wed 18 Nov 14:00"), phone.alarms())
        }
    }

    @Test
    fun aNotificationWhoseWritesWereRefusedGivesWayToALaterOneThatPassed() {
        val id = onAFullDisk { phone.addStandup().also { phone.passTo("2026-11-16T13:46") } }
        device.forgetTheAlarms()

        assertEquals(listOf("Wed 18 Nov 16:00 Standup: Tomorrow, 14:00 · Room 2"), startAgainAt("2026-11-18T16:00"))
        assertEquals(phone.millis("2026-11-18T14:00"), device.shown(id)?.atMillis)
    }

    @Test
    fun aNotificationWhoseWritesWereRefusedStaysWhenTheDatabaseCouldNotBeReadRightAfterIt() {
        // The dentist's is over days before the start, the standup goes on, and one of its dates was changed alone.
        val shown = onAFullDisk {
            val standup = phone.addStandup(reminders = listOf(15))
            val changed = phone.changeDate(standup, "2026-11-30", movedTo(timed(NOV_16, "14:00", "15:00")))
            listOf(phone.addDentist(), standup, changed).also { showWithNoAlarmsAfterIt("2026-11-16T13:45", count = 3) }
        }

        startAgainAt("2026-11-18T10:00")

        assertEquals(List(3) { phone.millis("2026-11-16T13:45") }, shown.map { device.shown(it)?.atMillis })
        assertEquals(listOf(NOV_16, NOV_16, day("2026-11-30")), shown.map(phone::tapOpens))
    }

    /** At the start Calendar names the later one again. It gets that alarm in silence, and is asked for its alarms once more. */
    @Test
    fun anOlderNotificationStaysTooIfCalendarIsAskedForItsAlarmsTwiceBeforeTheReview() {
        val shown = onAFullDisk {
            listOf(phone.addStandup(reminders = listOf(25)), phone.addDentist()).also {
                phone.passTo("2026-11-16T13:36")
                showWithNoAlarmsAfterIt("2026-11-16T13:45")
            }
        }

        startAgainAt("2026-11-16T13:45:30")

        assertEquals(listOf("2026-11-16T13:35", "2026-11-16T13:45").map(phone::millis), shown.map { device.shown(it)?.atMillis })
    }

    /** What the disk has is of the timing before the last save, or its mark cannot be read. */
    @Test
    fun aNotificationStaysIfThisPhoneHasAMarkOnlyForTheOldTiming() {
        val changed = phone.add(newEvent("Changed", once(timed(day("2026-11-17"), "10:00", "11:00")), reminders = listOf(15)))
        val unreadable = phone.addDentist()
        val stored = onAFullDisk {
            phone.change(changed, movedTo(timed(NOV_16, "14:00", "15:00")))
            phone.passTo("2026-11-16T13:46")
            onDisk()
        }
        stored.keep(mapOf(unreadable to checkNotNull(stored.of(unreadable)).copy(mark = null)))
        assertEquals(phone.millis("2026-11-16T09:30"), stored.of(changed)?.mark)

        phone.setClock("2026-11-16T14:30")
        phone.start(stored)

        assertEquals(List(2) { "14:00" }, listOf(changed, unreadable).map(::textOf))
        assertEquals(emptyList<String>(), phone.alarms())
    }

    /** What the disk has as `showing` is the reminder of the old timing. The one on screen is of the new. */
    @Test
    fun aNotificationAfterOneOfTheOldTimingStaysAlsoIfCalendarIsAskedForItsAlarmsBeforeTheReview() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        onAFullDisk {
            phone.change(id, movedTo(timed(NOV_16, "15:00", "16:00")))
            showWithNoAlarmsAfterIt("2026-11-16T14:45")
        }
        assertEquals(phone.millis("2026-11-16T13:45"), onDisk().of(id)?.showing)

        startAgainAt("2026-11-16T15:30")

        assertEquals("15:00", textOf(id))
        assertEquals(NOV_16, phone.tapOpens(id))
        snooze(id)
        assertEquals("The press counts", listOf("Mon 16 Nov 15:40"), phone.alarms())
    }

    @Test
    fun aNoticeWhoseWritesWereRefusedStaysAtTheNextStart() {
        val id = onAFullDisk {
            phone.addDentist().also {
                phone.setClock("2026-11-16T13:45")
                phone.database.refuseReadsOfShown("event")
                device.fireTheAlarm()
                phone.database.acceptReadsOfShown("event")
            }
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Event reminders: $NOTICE"), phone.newOnScreen())

        assertEquals(emptyList<String>(), startAgainAt("2026-11-16T14:30"))
        assertEquals(NOTICE, textOf(id))
    }

    @Test
    fun aNotificationThatNoLongerCountsGoesAlsoIfCalendarWasAskedForItsAlarmsBeforeTheReview() {
        val id = phone.addStandup(reminders = listOf(15))
        showWithNoAlarmsAfterIt("2026-11-16T13:45")
        // Calendar stopped after the write of a restore, before the notification went.
        val memory = ReminderMemory.of(phone.app)
        memory.keep(mapOf(id to checkNotNull(memory.of(id)).copy(mark = phone.millis("2026-11-16T13:50"), showing = null, about = null)))

        startAgainAt("2026-11-16T14:30")

        assertNull("This phone has a mark of it", device.shown(id))
    }

    @Test
    fun aNotificationOfAnotherTimeOrOfADateThatIsGoneGoesAtTheNextStartAlsoWithNoMark() {
        val (moved, silenced, cancelled) = onAFullDisk {
            listOf(phone.addDentist(), phone.addDentist(), phone.addStandup(reminders = listOf(15))).also { phone.passTo("2026-11-16T13:46") }
        }
        phone.change(silenced, reminding(), phone.unfollowed)
        phone.deleteDate(cancelled, "2026-11-16", phone.unfollowed)
        // Calendar stopped each time before the notifications went. The new reminder is before the old one, after it, or still to come.
        for (start in listOf("13:30", "14:15", "18:00")) {
            val stillThere = device.stillShowing(moved)
            phone.change(moved, movedTo(timed(NOV_16, start, "19:00")), phone.unfollowed)
            assertEquals(emptyList<String>(), startAgainAt("2026-11-16T14:30"))
            assertEquals(start, 0, device.shownCount())
            stillThere()
        }
        assertEquals(listOf("Mon 16 Nov 17:45", "Thu 19 Nov 13:45"), phone.alarms())
    }

    /** The new reminders still have the time of the one on screen. This phone wrote it for the old ones. */
    @Test
    fun aNotificationOfAnOldTimingGoesAlsoIfCalendarWasAskedForItsAlarmsBeforeTheReview() {
        val ids = listOf(phone.addDentist(), phone.addStandup(reminders = listOf(15)))
        showWithNoAlarmsAfterIt("2026-11-16T13:45", count = 2)
        ids.forEach { phone.change(it, reminding(15, 60), phone.unfollowed) }

        startAgainAt("2026-11-16T15:00")

        assertEquals(0, device.shownCount())
    }

    @Test
    fun aSnoozeStaysAfterAChangeOfTheClockAlsoIfCalendarStartedWithNoMark() {
        val id = onAFullDisk { phone.addDentist() }
        startAgainAt("2026-11-16T13:00")
        phone.passTo("2026-11-16T13:46")
        val stillThere = device.stillShowing(id)
        snooze(id)
        // The clock changes before Android has removed the notification.
        stillThere()
        device.send(Intent.ACTION_TIME_CHANGED)
        assertNull(device.shown(id))
        assertEquals(listOf("Mon 16 Nov 13:56"), phone.alarms())
    }

    // For the screens.

    @Test
    fun itKnowsWhetherAReminderIsToCome() {
        assertFalse(phone.reminders.anyToCome.value)
        val id = phone.addDentist()
        assertTrue(phone.reminders.anyToCome.value)
        phone.passTo("2026-11-16T13:45")
        assertFalse("It showed", phone.reminders.anyToCome.value)
        snooze(id)
        assertTrue(phone.reminders.anyToCome.value)
        phone.delete(id)
        assertFalse(phone.reminders.anyToCome.value)
    }

    @Test
    fun aTapOpensTheDateOfTheNotificationOrNothingOnceThatIsGone() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        assertEquals(day("2026-11-19"), phone.tapOpens(id))
        phone.setClock("2026-12-20T10:00")
        assertEquals("Also much later", day("2026-11-19"), phone.tapOpens(id))
        // Cancelled by another phone after the notification showed: nothing has followed it here yet.
        phone.deleteDate(id, "2026-11-19", phone.unfollowed)
        assertNull(phone.tapOpens(id))
        phone.delete(id)
        assertNull(phone.tapOpens(id))
        assertNull(phone.tapOpens("no-item-has-this-id"))
    }

    /** Such a tap ends the old screen, and never the restore. Right after it, this phone has forgotten the date. */
    @Test
    fun aTapWhileARestoreIsWrittenOpensTheDateOfTheNotification() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        phone.restore {
            phone.change(id, reminding(15), with = phone.unfollowed)
            assertEquals(day("2026-11-19"), phone.tapOpens(id))
            listOf(id)
        }
        assertEquals("The last that passed", NOV_16, phone.tapOpens(id))
    }

    private companion object {
        /** The words of `core/notify` in place of a reminder that could not show. */
        const val NOTICE = "A reminder could not be shown. Open the app to see it."
    }
}
