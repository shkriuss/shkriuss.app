package app.shkriuss.feature.calendar

import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Record
import app.shkriuss.core.testing.rename
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What shows on this phone, and when, after another phone changed something
 * (docs/apps/calendar/spec.md, "Every phone reminds"). Time passes on this
 * phone as in [EventRemindersTest]. The other phone has no alarms here, and
 * both have the same clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class, qualifiers = "en-rGB")
class RemindersAfterSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phone = ReminderPhone()
    private val device = phone.device
    private val server by lazy { TestServer(temporary) }
    private val other by lazy { SyncingPhone(server, 1, phone.clock) }
    private var content = contentOfThePhone()
    private lateinit var sync: PhoneSync

    private fun contentOfThePhone() =
        CalendarSyncContent(phone.database, phone.clock, { error("Sync makes no record") }, phone.reminders, { phone.repository.deleteLost() }, { true })

    @Before
    fun turnOnSync() {
        sync = PhoneSync(server, phone.database, content, phone.clock)
    }

    @After
    fun close() {
        phone.close()
        other.close()
    }

    /** Both phones sync, so that each has what the other wrote. */
    private fun bothSync() = runBlocking {
        repeat(2) {
            sync.sync()
            other.sync.sync()
        }
    }

    /** The other phone does [change], and it comes here. */
    private fun fromTheOther(change: suspend SyncingPhone.() -> Unit) {
        bothSync()
        runBlocking { other.change() }
        bothSync()
    }

    /** Takes [rows] in the transaction of a page. What follows a page is not done yet. */
    private fun take(vararg rows: Record<*>) = runBlocking {
        phone.clock.advanceBy(1)
        phone.database.withWriteTransaction {
            rows.forEach { content.take(checkNotNull(content.read(1, CalendarBackupCodec.encode(it)))) { _, _ -> 0 } }
        }
    }

    private fun afterThePage() = runBlocking { content.afterPage() }

    private fun whileTheEventsCannotBeRead(block: () -> Unit) {
        phone.database.rename("event RENAME TO away")
        block()
        phone.database.rename("away RENAME TO event")
    }

    private fun event(id: String) = runBlocking { checkNotNull(phone.database.events().find(id)) }

    private fun <T : Record<T>> T.aMomentLater(): T = withRecord(record.copy(updatedAt = record.updatedAt + 1), 0)

    private fun reminding(vararg reminders: Int) = EventEdit(wasAllDay = false, reminders = reminders.toList())

    private fun textOf(id: String): String? = device.shown(id)?.text

    private fun snooze(id: String) = device.press(id, 0)

    // The table.

    @Test
    fun aNewEventFromAnotherPhoneRemindsFromNowOn() {
        phone.setClock("2026-11-16T09:30")
        runBlocking { other.add(newEvent("Dentist", once(timed(NOV_16, "14:00", "15:00")), reminders = listOf(15, 60))) }
        phone.setClock("2026-11-16T13:20")
        bothSync()
        assertEquals("The hour before passed before it came", listOf("Mon 16 Nov 13:45 Dentist: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun everyPhoneRemindsAtTheSameMomentInItsOwnZoneAndOfAnAllDayEventByItsOwnClock() {
        phone.zone = BERLIN
        runBlocking {
            other.add(newEvent("Call", once(timed(day("2026-11-17"), "14:00", "15:00")), reminders = listOf(15)))
            other.add(newEvent("Birthday", once(allDay(day("2026-11-18"))), reminders = listOf(-540)))
        }
        bothSync()
        assertEquals(listOf("Tue 17 Nov 10:45 Call: 11:00", "Wed 18 Nov 09:00 Birthday: Today"), phone.passTo("2026-11-19T00:00"))
    }

    @Test
    fun aNewTitlePlaceOrNoteLeavesTheSnoozeAndTheNotification() {
        val snoozed = phone.addDentist()
        val shown = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        snooze(snoozed)
        fromTheOther {
            rename(snoozed, "New title")
            rename(shown, "New title")
        }
        assertEquals("It keeps the old words", "Dentist", device.shown(shown)?.title)
        assertEquals(listOf("Mon 16 Nov 13:56 New title: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun aNewTimingOrNewRemindersCountFromNowAndEndTheSnoozeAndTheNotification() {
        val snoozed = phone.addDentist()
        val shown = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        snooze(snoozed)
        fromTheOther {
            repository.changeEvent(snoozed, reminding(5, 30))
            repository.changeEvent(shown, EventEdit(wasAllDay = false, timing = once(timed(NOV_16, "15:00", "16:00"))))
        }
        assertNull(device.shown(shown))
        assertEquals(listOf("Mon 16 Nov 13:55 Dentist: 14:00", "Mon 16 Nov 14:45 Dentist: 15:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun aDeletedEventIsSilent() {
        val snoozed = phone.addDentist()
        val shown = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        snooze(snoozed)
        fromTheOther {
            deleteForGood(snoozed)
            deleteForGood(shown)
        }
        assertEquals(0, device.shownCount())
        assertEquals(emptyList<String>(), phone.alarms())
        assertEquals(emptyMap<String, Remembered>(), phone.remembered())
    }

    @Test
    fun anEventThatComesBackCountsFromNowAlsoIfNothingFollowedItsDeleteYet() {
        val id = phone.addDentist(reminders = listOf(15, 60))
        phone.passTo("2026-11-16T13:01")
        snooze(id)
        bothSync()
        phone.whileTheWorkerIsBusy {
            phone.delete(id)
            phone.clock.advanceBy(60_000)
            runBlocking {
                other.rename(id, "Back")
                other.sync.sync()
                sync.sync()
            }
            assertEquals("The snooze is over", null, phone.remembered()[id]?.snoozedUntil)
        }
        assertEquals(listOf("Mon 16 Nov 13:45 Back: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun aDateThatAnotherPhoneChangedRemindsByItselfAndTheNotificationAboutItGoes() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:05")
        assertEquals("Tomorrow, 14:00 · Room 2", textOf(id))
        fromTheOther { check(repository.changeDate(id, day("2026-11-19"), EventEdit(wasAllDay = false, timing = once(timed(day("2026-11-20"), "10:00", "11:00")))) == Saved.Stored) }
        assertNull("Wednesday's notification goes", device.shown(id))
        assertEquals(
            listOf("Thu 19 Nov 10:00 Standup: Tomorrow, 10:00 · Room 2", "Fri 20 Nov 09:45 Standup: 10:00 · Room 2", "Sun 29 Nov 14:00 Standup: Tomorrow, 14:00 · Room 2"),
            phone.passTo("2026-11-30T00:00"),
        )
    }

    @Test
    fun aDateThatAnotherPhoneDeletedEndsOnlyTheSnoozeAboutIt() {
        val about = phone.addStandup()
        val anotherDate = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        snooze(about)
        snooze(anotherDate)
        fromTheOther {
            deleteDate(about, "2026-11-19")
            deleteDate(anotherDate, "2026-11-30")
        }
        assertEquals(listOf("Wed 18 Nov 14:10", "Sun 29 Nov 14:00"), phone.alarms())
    }

    @Test
    fun ofTwoChangesOfOneDateOnlyTheLaterRemindsOnBothPhones() {
        val id = phone.addStandup()
        bothSync()
        val here = phone.changeDate(id, "2026-11-19", EventEdit(wasAllDay = false, title = "Here"))
        phone.passTo("2026-11-18T14:00")
        assertEquals("Here", device.shown(here)?.title)
        phone.clock.advanceBy(60_000)
        runBlocking { other.renameDate(id, "2026-11-19", "There") }
        bothSync()
        assertNull(device.shown(here))
        assertFalse(here in phone.remembered())
        assertEquals(listOf("Thu 19 Nov 13:45 There: 14:00 · Room 2"), phone.passTo("2026-11-20T00:00"))
    }

    // When the step runs.

    @Test
    fun theAlarmsAreSetAfterEachLastPageAlsoIfNothingCame() {
        phone.addDentist(with = phone.unfollowed)
        runBlocking { content.afterPage() }
        assertEquals("Nothing came", emptyList<String>(), phone.alarms())
        runBlocking { content.afterImport() }
        assertEquals(listOf("Mon 16 Nov 13:45"), phone.alarms())
    }

    @Test
    fun ofSeveralVersionsInOneFetchTheLastOneCounts() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        snooze(id)
        val before = event(id)
        take(before.copy(remind1 = 5).aMomentLater(), before.copy(title = "As before").aMomentLater().aMomentLater())
        afterThePage()
        assertEquals("The timing went and came back, so it counts from now", emptyList<String>(), phone.alarms())
        assertEquals(emptyList<String>(), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun whatWasSavedHereMeanwhileIsLeftAlone() {
        val moved = phone.addDentist()
        val undone = phone.addDentist()
        val renamed = phone.addDentist()
        phone.setClock("2026-11-16T13:00")
        take(event(moved).copy(remind1 = 30).aMomentLater(), event(undone).copy(remind1 = 30).aMomentLater(), event(renamed).copy(remind1 = 30).aMomentLater())
        // Another timing, a delete and its Undo, and a title, before the step after the page comes to them.
        phone.change(moved, reminding(10))
        phone.undo(phone.delete(undone))
        phone.change(renamed, EventEdit(wasAllDay = false, title = "Renamed"))
        val marks = listOf(moved, undone).associateWith { checkNotNull(phone.remembered()[it]) }
        phone.clock.advanceBy(1_000)
        afterThePage()
        assertEquals(marks, listOf(moved, undone).associateWith { phone.remembered()[it] })
        assertEquals(
            setOf("Mon 16 Nov 13:30 Dentist: 14:00", "Mon 16 Nov 13:30 Renamed: 14:00", "Mon 16 Nov 13:50 Dentist: 14:00"),
            phone.passTo("2026-11-17T00:00").toSet(),
        )
    }

    @Test
    fun aReminderThatShowedOrWasSnoozedAfterThePageStays() {
        val shown = phone.addDentist()
        val snoozed = phone.addDentist()
        phone.setClock("2026-11-16T13:44")
        // Both go and come back in one page, so they count anew once the step runs, which cannot read the database yet.
        for (id in listOf(shown, snoozed)) take(event(id).copy(remind1 = null).aMomentLater(), event(id).aMomentLater().aMomentLater())
        whileTheEventsCannotBeRead { afterThePage() }
        phone.passTo("2026-11-16T13:45")
        snooze(snoozed)
        phone.clock.advanceBy(1_000)
        afterThePage()
        assertNotNull("It showed at the right time, so it stays", device.shown(shown))
        assertEquals("and a press of Snooze counts", listOf("Mon 16 Nov 13:55"), phone.alarms())
    }

    @Test
    fun aSnoozePressedAfterThePageStaysAlsoOfAReminderThatShowedBefore() {
        val id = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        take(event(id).copy(remind1 = null).aMomentLater(), event(id).aMomentLater().aMomentLater())
        phone.clock.advanceBy(1_000)
        snooze(id)
        afterThePage()
        assertEquals(listOf("Mon 16 Nov 13:56 Dentist: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun whatCameCountsFromWhenTheStepAfterThePageRuns() {
        val id = phone.addDentist(reminders = listOf(60))
        phone.setClock("2026-11-16T13:44")
        take(event(id).copy(remind1 = 10, remind2 = 15).aMomentLater())
        phone.clock.advanceBy(120_000)
        afterThePage()
        assertEquals("The one at 13:45 passed before it ran", listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun aPageThatTheDatabaseTookBackMovesNothing() {
        val id = phone.addDentist(reminders = listOf(15, 60))
        phone.passTo("2026-11-16T13:01")
        snooze(id)
        // So the press of Snooze is older than the page, and does not keep the reminder by itself.
        phone.clock.advanceBy(1_000)
        val before = event(id)
        val failed = runCatching {
            runBlocking {
                phone.database.withWriteTransaction {
                    for (row in listOf(before.copy(remind1 = 5).aMomentLater(), before.aMomentLater().aMomentLater())) {
                        content.take(checkNotNull(content.read(1, CalendarBackupCodec.encode(row)))) { _, _ -> 0 }
                    }
                    error("The disk is full")
                }
            }
        }
        assertTrue(failed.isFailure)
        runBlocking { content.afterImport() }
        assertEquals(listOf("Mon 16 Nov 13:11"), phone.alarms())
    }

    @Test
    fun aStepThatCannotReadTheDatabaseIsDoneAfterTheNextPage() {
        val id = phone.addDentist(reminders = listOf(15, 60))
        phone.passTo("2026-11-16T13:01")
        snooze(id)
        take(event(id).copy(remind1 = 30, remind2 = 60).aMomentLater())
        whileTheEventsCannotBeRead { afterThePage() }
        assertEquals("The snooze is still the one of the old timing", "Mon 16 Nov 13:11", phone.alarms().single())
        afterThePage()
        assertEquals(listOf("Mon 16 Nov 13:30"), phone.alarms())
        assertEquals(listOf("Mon 16 Nov 13:30 Dentist: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun aStartDoesWhatAStopAfterThePageLeftUndone() {
        val changed = phone.addDentist()
        val deleted = phone.addDentist()
        phone.passTo("2026-11-16T13:46")
        snooze(changed)
        assertNotNull(device.shown(deleted))
        val row = event(deleted)
        take(event(changed).copy(remind1 = 10).aMomentLater(), CalendarRules.wiped(row).copy(record = row.record.copy(updatedAt = row.record.updatedAt + 1, deletedAt = row.record.updatedAt + 1)))
        phone.start()
        content = contentOfThePhone()
        assertNull(device.shown(deleted))
        assertEquals("The new timing counts, without the old snooze", listOf("Mon 16 Nov 13:50 Dentist: 14:00"), phone.passTo("2026-11-17T00:00"))
    }

    @Test
    fun theOpenDayOfATapFollowsWhatCame() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:05")
        assertEquals(LocalDate.of(2026, 11, 19), phone.tapOpens(id))
        fromTheOther { deleteDate(id, "2026-11-19") }
        assertEquals("Nothing is remembered any more, so it is the latest that passed", LocalDate.of(2026, 11, 16), phone.tapOpens(id))
    }
}
