package app.shkriuss.feature.repairs

import android.content.Context
import android.content.Intent
import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.notify.ButtonPress
import app.shkriuss.core.notify.R as NotifyR
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * When Repairs reminds, on Android's alarms and notifications
 * (docs/apps/repairs/spec.md, "When it reminds", "The notification" and
 * "When things go wrong").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class, qualifiers = "en-rGB")
class RepairsRemindersTest {
    private val phone = RemindersPhone()
    private val device = phone.device
    private val repairs: TestRepairs get() = phone.repairs

    @After
    fun close() = phone.close()

    /** "Oil change" with its next one on Friday 24 December 2027 at 09:00. */
    private fun addOilChange(thing: String = OTHER, next: NextOne = FRIDAY_AT_NINE, with: TestRepairs = repairs) = with.add(content(thing, next = next))

    private fun moveTo(next: NextOne?) = EntryChanges(next = To(next))

    private fun next(day: String, hour: Int, minute: Int = 0) = NextOne(LocalDate.parse(day), hour * 60 + minute)

    private fun delete(id: String, with: TestRepairs = repairs): Undo = runBlocking { checkNotNull(with.repository.deleteEntry(id)) }

    private fun undo(undo: Undo) = runBlocking { repairs.repository.undo(undo) }

    /** The values of the entry [id] on the disk, by the name of their line. */
    private fun values(id: String): Map<String, Any?> = phone.disk.lines.filterKeys { it.endsWith(".$id") }.mapKeys { it.key.substringBefore('.') }

    // The examples of the specification.

    @Test
    fun itRemindsOnceAtItsMoment() {
        val id = addOilChange(repairs.addThing("Car"))
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        assertEquals(0, phone.passTo("2027-12-24T08:59"))
        assertEquals(1, phone.passTo("2027-12-24T09:00"))
        assertEquals("Car · Due today", phone.textOf(id))
        assertEquals("Once", 0, phone.passTo("2027-12-31T12:00"))
        phone.start()
        assertEquals("It stays, and no other comes", "Car · Due today" to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun remindMeTomorrowShowsItAgainOnTheNextDayAtItsTime() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.putOff(id)
        assertNull(phone.textOf(id))
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
        assertEquals(1, phone.passTo("2027-12-25T09:00"))
        assertEquals("It was due on Fri 24 Dec.", phone.textOf(id))
        assertEquals("The entry stays as it is", FRIDAY_AT_NINE, repairs.entry(id)?.content?.next)

        phone.passTo("2027-12-25T23:30")
        phone.putOff(id)
        assertEquals("Again, from the day of the press", listOf("2027-12-26T09:00"), phone.alarms())
        phone.passTo("2027-12-26T09:00")
        assertEquals("It was due on Fri 24 Dec.", phone.textOf(id))
        assertEquals(emptyList<String>(), phone.alarms())
    }

    @Test
    fun afterThePhoneWasOffItShowsLateAndOnce() {
        val id = addOilChange(repairs.addThing("Car"))
        phone.passTo("2027-12-23T18:00")
        phone.offUntil("2027-12-26T11:00")
        assertEquals("Car · Missed: Fri 24 Dec, 09:00", phone.textOf(id))
        device.swipe(id)
        phone.offUntil("2027-12-27T11:00")
        assertNull(phone.textOf(id))
    }

    @Test
    fun logItEndsTheOldReminderAndAnAddedEntryDoesNot() {
        val old = addOilChange()
        repairs.add(content(title = "Oil change"))
        assertEquals("Added", listOf("2027-12-24T09:00"), phone.alarms())
        repairs.add(content(title = "Oil change", next = next("2028-12-20", 9)), logged = LoggedEntry(old, FRIDAY_AT_NINE))
        assertEquals("Logged", listOf("2028-12-20T09:00"), phone.alarms())
        assertEquals(emptyMap<String, Any?>(), values(old))
    }

    // The notification.

    @Test
    fun theNotificationHasTheWordsTheChannelAndTheButtonOfTheSpecification() {
        val id = addOilChange(repairs.addThing("Car"))
        phone.passTo("2027-12-24T09:00")
        val shown = checkNotNull(device.shown(id))
        assertEquals(listOf("Oil change", "Car · Due today"), listOf(shown.title, shown.text))
        assertEquals(listOf("Remind me tomorrow") to true, shown.buttons to shown.buttonsNeedUnlock)
        assertEquals("No end", listOf(phone.millis("2027-12-24T09:00"), 0L), listOf(shown.atMillis, shown.timeoutAfterMillis))
        assertEquals("The tap carries the ID and nothing else", listOf(id, null, null), shown.tap.let { listOf(it?.identifier, it?.extras, it?.data) })
        assertEquals("next", shown.channelId)
        val channel = checkNotNull(device.channel("next"))
        assertEquals(
            listOf("Next repairs and services", "Shows when the next repair or service of a thing is due.", "Normal"),
            listOf(channel.name, channel.description, channel.importance?.name),
        )
    }

    /** The thing of the second one is deleted, and the third one names one that is not here. Both show in Other. */
    @Test
    fun anEntryInOtherSaysNoThing() {
        val car = repairs.addThing("Car")
        val ids = listOf(addOilChange(), addOilChange(car), addOilChange("0b1c2d3e-0000-4000-8000-000000000009"))
        runBlocking { repairs.repository.deleteThing(car, counted = emptySet()) }
        phone.passTo("2027-12-24T09:00")
        assertEquals(List(3) { "Due today" }, ids.map(phone::textOf))
    }

    @Test
    fun itIsMissedAfterMoreThanAMinute() {
        fun shownAt(time: String): String? {
            val id = addOilChange()
            device.forgetTheAlarms()
            phone.clock.nowMillis = phone.millis(time)
            phone.app.notify.start()
            phone.passTo(time)
            return phone.textOf(id).also {
                delete(id)
                phone.clock.nowMillis = phone.millis("2027-12-20T12:00")
            }
        }
        assertEquals("Due today", shownAt("2027-12-24T09:01:00"))
        assertEquals("Missed: 09:00", shownAt("2027-12-24T09:01:00.001"))
        assertEquals("Missed: 09:00", shownAt("2027-12-24T23:59"))
        assertEquals("Missed: Fri 24 Dec, 09:00", shownAt("2027-12-25T00:00"))
        assertEquals("Another year", "Missed: Fri, 24 Dec 2027, 09:00", shownAt("2028-01-02T08:00"))
    }

    @Test
    fun severalShowAtOnce() {
        val ids = listOf("Oil change", "Tyres", "Brakes").map { repairs.add(content(title = it, next = FRIDAY_AT_NINE)) }
        phone.passTo("2027-12-24T09:00")
        assertEquals(listOf("Oil change", "Tyres", "Brakes"), ids.map { device.shown(it)?.title })
        phone.putOff(ids[1])
        assertEquals(listOf(true, false, true), ids.map { device.shown(it) != null })
    }

    // The table of changes.

    @Test
    fun aNewDayOrTimeCountsFromNowAndItsNotificationGoes() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.putOff(id)
        repairs.change(id, moveTo(next("2027-12-24", 18)))
        assertEquals("The snooze ends", listOf("2027-12-24T18:00"), phone.alarms())
        phone.passTo("2027-12-24T18:00")
        assertEquals("Due today", phone.textOf(id))
        repairs.change(id, moveTo(next("2027-12-28", 18)))
        assertNull(phone.textOf(id))
        // The form lets the first one stay as it is, but a second visit can bring back a time that passed.
        repairs.change(id, moveTo(next("2027-12-24", 18)))
        assertEquals("It passed before now", null to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun anotherChangeLeavesTheNotificationAndTheSnooze() {
        val car = repairs.addThing("Car")
        val (shown, putOff) = List(2) { addOilChange(car) }
        phone.passTo("2027-12-24T09:20")
        phone.putOff(putOff)
        listOf(shown, putOff).forEach { repairs.change(it, EntryChanges(title = To("Oil and filter"), note = To("5 litres"))) }
        runBlocking { repairs.repository.renameThing(car, "The car") }
        assertEquals("The old words stay", "Oil change" to "Car · Due today", device.shown(shown)?.let { it.title to it.text })
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
        phone.passTo("2027-12-25T09:00")
        assertEquals("Oil and filter" to "The car · It was due on Fri 24 Dec.", device.shown(putOff)?.let { it.title to it.text })
    }

    @Test
    fun withoutItsNextOneNothingIsLeft() {
        val (shown, putOff, waiting) = List(3) { addOilChange() }
        repairs.change(waiting, moveTo(next("2027-12-30", 9)))
        phone.passTo("2027-12-24T09:20")
        phone.putOff(putOff)
        listOf(shown, putOff, waiting).forEach { repairs.change(it, moveTo(null)) }
        assertEquals(0 to emptyList<String>(), device.shownCount() to phone.alarms())
        assertEquals(emptyMap<String, Any?>(), phone.disk.lines)
    }

    @Test
    fun aDeletedThingTakesTheRemindersOfItsEntriesWithIt() {
        val car = repairs.addThing("Car")
        val (shown, waiting) = listOf(addOilChange(car), addOilChange(car, next("2027-12-30", 9)))
        val other = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val undo = runBlocking { checkNotNull(repairs.repository.deleteThing(car, setOf(shown, waiting))) }
        assertEquals("Only the other one", listOf(null, "Due today", 1), listOf(phone.textOf(shown), phone.textOf(other), device.shownCount()))
        assertEquals(emptyList<String>(), phone.alarms())
        undo(undo)
        assertEquals("The one that passed is dealt with", listOf("2027-12-30T09:00"), phone.alarms())
        assertEquals(1, device.shownCount())
    }

    @Test
    fun undoCountsFromNow() {
        val id = addOilChange()
        val first = delete(id)
        assertEquals(emptyList<String>() to emptyMap<String, Any?>(), phone.alarms() to phone.disk.lines)
        undo(first)
        assertEquals("Still to come", listOf("2027-12-24T09:00"), phone.alarms())
        val second = delete(id)
        phone.passTo("2027-12-24T09:05")
        undo(second)
        assertEquals("It passed while the entry was deleted", null to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun undoBringsNoSnoozeBack() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.putOff(id)
        undo(delete(id))
        assertEquals(emptyList<String>(), phone.alarms())
    }

    // The button.

    @Test
    fun aSecondPressKeepsTheFirstEnd() {
        val id = addOilChange()
        phone.passTo("2027-12-24T23:58")
        val press = device.keepButton(id, 0)
        val stillThere = device.stillShowing(id)
        press()
        stillThere()
        phone.passTo("2027-12-25T00:01")
        press()
        assertEquals("A day later it would be the 26th", null to listOf("2027-12-25T09:00"), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aPressOnAnOlderNotificationNeverRemovesANewerOne() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val old = device.keepButton(id, 0)
        phone.putOff(id)
        phone.passTo("2027-12-25T09:20")
        old()
        assertEquals("It was due on Fri 24 Dec." to emptyList<String>(), phone.textOf(id) to phone.alarms())
        repairs.change(id, moveTo(next("2027-12-26", 9)))
        phone.passTo("2027-12-26T09:00")
        old()
        assertEquals("Due today" to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    /** The notification stays for a moment after the write that ends it. */
    @Test
    fun aPressAfterTheNextOneMovedOnlyRemovesItsNotification() {
        fun pressedAfter(change: (String) -> Unit): Pair<Boolean, List<String>> {
            val id = addOilChange()
            phone.passTo("2027-12-24T09:20")
            val stillThere = device.stillShowing(id)
            val press = device.keepButton(id, 0)
            change(id)
            stillThere()
            press()
            return ((device.shown(id) != null) to phone.alarms()).also {
                delete(id)
                phone.clock.nowMillis = phone.millis("2027-12-20T12:00")
            }
        }
        assertEquals("Moved", false to listOf("2027-12-30T09:00"), pressedAfter { repairs.change(it, moveTo(next("2027-12-30", 9))) })
        assertEquals("Removed", false to emptyList<String>(), pressedAfter { repairs.change(it, moveTo(null)) })
        assertEquals("Logged", false to emptyList<String>(), pressedAfter { repairs.add(logged = LoggedEntry(it, FRIDAY_AT_NINE)) })
        assertEquals("Deleted, and back", false to emptyList<String>(), pressedAfter { undo(delete(it)) })
    }

    @Test
    fun aButtonThatThisVersionDoesNotKnowDoesNothing() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val at = phone.millis("2027-12-24T09:00")
        listOf("done" to 1L, "tomorrow" to 2L).forEach { (action, value) ->
            phone.reminders.onButton(ButtonPress(id, action, at, value), phone.app.notify.notifications)
        }
        assertEquals("Due today" to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aPressStillCountsAfterARestart() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.start()
        phone.putOff(id)
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
        phone.offUntil("2027-12-25T10:00")
        assertEquals("Late, with the same words", "It was due on Fri 24 Dec.", phone.textOf(id))
    }

    /** Android's own snooze takes a notification off the screen and puts it back: the reminder must still know it. */
    @Test
    fun aNotificationThatAndroidPutsBackStillHasItsButton() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val back = device.stillShowing(id)
        device.swipe(id)
        phone.start()
        repairs.change(id, EntryChanges(note = To("5 litres")))
        back()
        phone.start()
        phone.putOff(id)
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
    }

    @Test
    fun aPressThatTheDiskRefusesChangesNothingAndCanComeAgain() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val before = values(id)
        phone.disk.isFull = true
        phone.putOff(id)
        assertEquals("Due today" to emptyList<String>(), phone.textOf(id) to phone.alarms())
        phone.disk.isFull = false
        addOilChange(next = next("2027-12-30", 9))
        assertEquals("The next write does not bring it", before, values(id))
        phone.putOff(id)
        assertEquals(null to listOf("2027-12-25T09:00", "2027-12-30T09:00"), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aPressWhileTheDatabaseCannotBeReadChangesNothingAndCanComeAgain() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        repairs.hide("entry")
        phone.putOff(id)
        assertEquals("Due today", phone.textOf(id))
        repairs.bringBack("entry")
        phone.putOff(id)
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
    }

    // The clock and the time zone.

    @Test
    fun aTimeThatTheClockJumpsOverComesLaterByTheJump() {
        // In London the clock goes from 01:00 to 02:00 on Sunday 26 March 2028.
        val id = addOilChange(next = next("2028-03-26", 1, 30))
        assertEquals(listOf("2028-03-26T02:30"), phone.alarms())
        phone.passTo("2028-03-26T02:30")
        assertEquals("Due today", phone.textOf(id))
        assertEquals("It is dealt with", emptyList<String>(), phone.alarms())
        phone.putOff(id)
        assertEquals("The time of the next one", listOf("2028-03-27T01:30"), phone.alarms())
    }

    @Test
    fun aSnoozeIsAtTheSameTimeAlsoWhenTheClockChanges() {
        val id = addOilChange(next = next("2028-03-25", 9))
        phone.passTo("2028-03-25T09:00")
        phone.putOff(id)
        assertEquals("23 hours later", listOf(phone.millis("2028-03-25T09:00") + 23 * 3_600_000), device.waitingAlarms())
    }

    /** At 01:10, 01:30 is still to come twice in that night. The first one counts. */
    @Test
    fun aTimeThatComesTwiceIsTheFirst() {
        val id = addOilChange(next = next("2028-10-29", 1, 30))
        assertEquals(listOf(phone.millis("2028-10-29T01:30")), device.waitingAlarms())
        assertEquals(1, phone.passTo("2028-10-29T23:00"))
        assertEquals("Due today", phone.textOf(id))
    }

    @Test
    fun aClockSetForwardShowsItAtOnceAndLate() {
        val id = addOilChange()
        phone.clock.nowMillis = phone.millis("2027-12-28T10:00")
        device.send(Intent.ACTION_TIME_CHANGED)
        phone.passTo("2027-12-28T10:00")
        assertEquals("Missed: Fri 24 Dec, 09:00", phone.textOf(id))
    }

    @Test
    fun aClockSetBackCanShowItAgain() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.clock.nowMillis = phone.millis("2027-12-22T10:00")
        device.send(Intent.ACTION_TIME_CHANGED)
        assertEquals("It counts from now", listOf("2027-12-24T09:00"), phone.alarms())
        assertEquals("The one on the screen stays", "Due today", phone.textOf(id))
        device.swipe(id)
        assertEquals(1, phone.passTo("2027-12-24T09:00"))
        assertEquals("Due today", phone.textOf(id))
    }

    @Test
    fun furtherWestItCanShowAgainAndASnoozeKeepsItsMoment() {
        val (shown, putOff) = List(2) { addOilChange() }
        phone.passTo("2027-12-24T09:20")
        phone.putOff(putOff)
        val end = device.waitingAlarms().single()
        phone.zone = ZoneId.of("Asia/Tokyo")
        device.send(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals("Further east only the snooze is left", listOf(end), device.waitingAlarms())
        device.swipe(shown)
        phone.zone = ZoneId.of("America/New_York")
        device.send(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals("09:00 there is still to come", List(2) { "2027-12-24T09:00" }, phone.alarms())
        phone.passTo("2027-12-24T09:00")
        assertEquals(List(2) { "Due today" }, listOf(shown, putOff).map(phone::textOf))
    }

    @Test
    fun aSnoozeEndsBeforeTheYearTenThousand() {
        phone.zone = ZoneOffset.UTC
        val id = addOilChange(next = next("9999-12-31", 9))
        phone.passTo("9999-12-31T09:00")
        phone.putOff(id)
        assertEquals(listOf("9999-12-31T23:59:59.999"), phone.alarms())
        assertEquals(253_402_300_799_999, values(id)["snooze"])
    }

    // A stop between two writes.

    @Test
    fun aStartSetsTheAlarmsAgain() {
        addOilChange()
        device.forgetTheAlarms()
        phone.start()
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        device.forgetTheAlarms()
        device.send(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
    }

    @Test
    fun aStartFollowsTheWritesThatNothingFollowed() {
        val (moved, removed, deleted, kept) = List(4) { addOilChange() }
        phone.passTo("2027-12-24T09:20")
        listOf(moved, deleted).forEach(phone::putOff)
        phone.unfollowed.change(moved, moveTo(next("2027-12-25", 8)))
        phone.unfollowed.change(removed, moveTo(null))
        delete(deleted, phone.unfollowed)
        val added = addOilChange(next = next("2027-12-26", 9), with = phone.unfollowed)
        val passed = addOilChange(next = next("2027-12-24", 9, 21), with = phone.unfollowed)
        phone.passTo("2027-12-24T09:22")
        phone.start()
        assertEquals("No old snooze, and what passed before this start is over", listOf("2027-12-25T08:00", "2027-12-26T09:00"), phone.alarms())
        assertEquals(listOf(null, "Due today", 1), listOf(phone.textOf(removed), phone.textOf(kept), device.shownCount()))
        assertEquals(setOf(moved, kept, added, passed), phone.disk.lines.keys.mapTo(HashSet()) { it.substringAfter('.') })
    }

    /** The delete is written, and Repairs stopped before the notification went. */
    @Test
    fun aStartRemovesTheNotificationsThatNoLongerFit() {
        val (deleted, moved, back) = List(3) { addOilChange() }
        phone.passTo("2027-12-24T09:20")
        delete(deleted, phone.unfollowed)
        phone.unfollowed.change(moved, moveTo(next("2027-12-30", 9)))
        runBlocking { phone.unfollowed.repository.undo(delete(back, phone.unfollowed)) }
        phone.start()
        assertEquals("Nothing says that the last one was deleted", listOf(null, null, "Due today"), listOf(deleted, moved, back).map(phone::textOf))
    }

    @Test
    fun aStopInTheHandlerNeverLosesAReminderAndItsButtonWorks() {
        val id = addOilChange()
        var lines = emptyMap<String, Any?>()
        phone.asItShows = { lines = phone.disk.lines }
        phone.passTo("2027-12-24T09:00")
        val stillThere = device.stillShowing(id)
        val press = device.keepButton(id, 0)
        device.swipe(id)
        assertEquals("What a press needs is written first", phone.millis("2027-12-24T09:00"), lines["showing.$id"])

        phone.disk.restart(lines)
        phone.offUntil("2027-12-24T09:30")
        assertEquals("Once more, late", "Missed: 09:00", phone.textOf(id))
        assertEquals(emptyList<String>(), phone.alarms())

        phone.disk.restart(lines)
        stillThere()
        phone.start()
        press()
        assertEquals("The press deals with it", null to listOf("2027-12-25T09:00"), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun undoWritesFromWhenItCountsBeforeItBringsTheEntryBack() {
        val id = addOilChange()
        val undo = delete(id)
        phone.passTo("2027-12-21T08:00")
        repairs.refuseWrites("entry")
        assertThrows(SQLException::class.java) { undo(undo) }
        assertEquals("As after a stop between the two", phone.millis("2027-12-21T08:00") / 60_000, values(id)["mark"])
        phone.start()
        assertEquals("It counts for nothing, and goes", emptyMap<String, Any?>(), phone.disk.lines)
        repairs.acceptWrites("entry")
        phone.passTo("2027-12-22T08:00")
        undo(undo)
        assertEquals(phone.millis("2027-12-22T08:00") / 60_000, values(id)["mark"])
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
    }

    /** Sync brought the entry back in the meantime, and its reminder shows. */
    @Test
    fun undoLeavesAnEntryAloneThatItDoesNotBringBack() {
        val id = addOilChange()
        val undo = delete(id)
        val row = repairs.entryRow(id)
        repairs.take(repairs.database.entries(), row.copy(record = row.record.after(1)))
        phone.app.notify.sync()
        phone.passTo("2027-12-24T09:20")
        undo(undo)
        assertEquals("Due today", phone.textOf(id))
        phone.putOff(id)
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
    }

    // Moments in which something comes in between.

    /** The user pressed Save in the last second before it. The clock moves on with each look at it. */
    @Test
    fun aReminderThatComesDueDuringItsSaveShows() {
        phone.passTo("2027-12-24T08:59:58")
        phone.clock.stepEachRead = 1_000
        val added = addOilChange()
        val moved = repairs.add(content(next = null))
        phone.clock.stepEachRead = 0
        phone.passTo("2027-12-24T09:00:30")
        assertEquals("Due today", phone.textOf(added))

        phone.clock.nowMillis = phone.millis("2027-12-24T09:59:59")
        phone.clock.stepEachRead = 1_000
        repairs.change(moved, moveTo(next("2027-12-24", 10)))
        phone.clock.stepEachRead = 0
        phone.passTo("2027-12-24T10:00:30")
        assertEquals("Due today", phone.textOf(moved))
    }

    /** The move of the file keys can hold the turn that a changed entry waits for. */
    @Test
    fun aReminderThatComesDueWhileItsSaveWaitsShows() {
        val id = repairs.add()
        phone.passTo("2027-12-24T08:59:59")
        val slowTurns = object : UndoTurns {
            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T {
                phone.clock.advanceBy(20_000)
                return action(emptySet())
            }
        }
        runBlocking { repairs.repository.changeEntry(id, moveTo(FRIDAY_AT_NINE), slowTurns) }
        phone.passTo("2027-12-24T09:00:19")
        assertEquals("Due today", phone.textOf(id))
    }

    @Test
    fun aReminderThatComesDueDuringTheUndoShows() {
        val id = addOilChange()
        val undo = delete(id)
        phone.passTo("2027-12-24T08:59:59")
        phone.clock.stepEachRead = 1_000
        undo(undo)
        phone.clock.stepEachRead = 0
        phone.passTo("2027-12-24T09:00:30")
        assertEquals("Due today", phone.textOf(id))
    }

    /** The thread of `core/notify` asks for the alarms after the transaction of a Save, and before its reminder has followed. */
    @Test
    fun noAlarmsAreNamedBetweenAWriteAndItsReminder() {
        phone.passTo("2027-12-24T08:59:59")
        val isWritten = CompletableDeferred<Unit>()
        val mayFollow = CompletableDeferred<Unit>()
        val named = AtomicReference<Int?>()
        runBlocking {
            val saving = async(Dispatchers.IO) {
                phone.reminders.following(began = phone.clock.nowMillis) { moved ->
                    val id = addOilChange(with = phone.unfollowed)
                    moved[id] = FRIDAY_AT_NINE
                    isWritten.complete(Unit)
                    mayFollow.await()
                    id
                }
            }
            isWritten.await()
            phone.clock.advanceBy(1_000)
            val naming = thread { named.set(phone.reminders.alarms().size) }
            Thread.sleep(100)
            assertNull("It waits", named.get())
            mayFollow.complete(Unit)
            val id = saving.await()
            naming.join(5_000)
            assertEquals("It would pass over one that is due now", 1, named.get())
            phone.passTo("2027-12-24T09:00")
            assertNotNull(phone.textOf(id))
        }
    }

    /** An entry that nothing followed counts from when the alarms are asked for, however long the database takes. */
    @Test
    fun whatComesDueWhileTheAlarmsAreReadShows() {
        val id = addOilChange(with = phone.unfollowed)
        phone.passTo("2027-12-24T08:59:59")
        val isHeld = CompletableDeferred<Unit>()
        val mayAnswer = CompletableDeferred<Unit>()
        runBlocking {
            val database = async(Dispatchers.IO) {
                repairs.database.withWriteTransaction {
                    isHeld.complete(Unit)
                    mayAnswer.await()
                }
            }
            isHeld.await()
            val before = phone.looks.get()
            val naming = thread { phone.reminders.alarms() }
            waitUntil { phone.looks.get() > before }
            phone.clock.advanceBy(1_000)
            mayAnswer.complete(Unit)
            database.await()
            naming.join(5_000)
        }
        phone.app.notify.sync()
        phone.passTo("2027-12-24T09:00")
        assertEquals("Due today", phone.textOf(id))
    }

    @Test
    fun aSaveWhoseCallerIsGoneIsFollowedAllTheSame() {
        val mayGoOn = CompletableDeferred<Unit>()
        runBlocking {
            val saving = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
                phone.reminders.following(began = phone.clock.nowMillis) { moved ->
                    mayGoOn.await()
                    moved[addOilChange(with = phone.unfollowed)] = FRIDAY_AT_NINE
                }
            }
            saving.cancel()
            mayGoOn.complete(Unit)
            saving.join()
        }
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
    }

    @Test
    fun anAlarmOfAnOldTimeShowsNothing() {
        val id = addOilChange()
        phone.unfollowed.change(id, moveTo(next("2027-12-24", 18)))
        phone.passTo("2027-12-24T09:00")
        assertEquals(null to listOf("2027-12-24T18:00"), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun anAlarmThatIsStillToComeShowsNothing() {
        val id = addOilChange()
        val alarm = phone.reminders.alarms().single()
        val before = values(id)
        phone.reminders.onAlarm(alarm, phone.app.notify.notifications)
        assertEquals(null to before, phone.textOf(id) to values(id))
    }

    @Test
    fun aSnoozeDealsOnlyWithWhatCameBeforeIt() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        // The clock is set back over the reminder, and then the user puts it off: the new end comes before the next one.
        phone.clock.nowMillis = phone.millis("2027-12-20T10:00")
        phone.putOff(id)
        assertEquals(listOf("2027-12-21T09:00"), phone.alarms())
        phone.passTo("2027-12-21T09:00")
        assertEquals("It was due on Fri 24 Dec.", phone.textOf(id))
        assertEquals("Friday is still to come", listOf("2027-12-24T09:00"), phone.alarms())
    }

    // Something fails.

    @Test
    fun aSaveThatTheDatabaseRefusesLeavesTheReminderAsItWas() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        val before = phone.disk.lines
        repairs.refuseWrites("entry")
        assertThrows(SQLException::class.java) { repairs.change(id, moveTo(null)) }
        assertThrows(SQLException::class.java) { delete(id) }
        assertThrows(SQLException::class.java) { addOilChange() }
        assertEquals("Due today" to before, phone.textOf(id) to phone.disk.lines)
        phone.putOff(id)
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())
    }

    @Test
    fun aReminderThatCannotBeReadLeavesANoticeAndComesNoSecondTime() {
        val id = addOilChange()
        phone.passTo("2027-12-24T09:00")
        val old = device.keepButton(id, 0)
        phone.putOff(id)
        repairs.hide("entry")
        phone.passTo("2027-12-25T09:00")
        val notice = phone.app.getString(NotifyR.string.notify_reminder_failed)
        assertEquals("Next repairs and services" to notice, device.shown(id)?.let { it.title to it.text })
        old()
        assertEquals("An older press leaves it there", notice, phone.textOf(id))
        repairs.bringBack("entry")
        old()
        phone.start()
        assertEquals("So does a start", notice, phone.textOf(id))
        // core/notify asks for the alarms once more after a quarter of an hour.
        phone.passTo("2027-12-26T12:00")
        assertEquals(notice to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aReminderThatCannotShowLeavesANoticeAndComesNoSecondTime() {
        val id = addOilChange()
        phone.open = Intent()
        phone.start()
        phone.passTo("2027-12-24T09:00")
        assertEquals(phone.app.getString(NotifyR.string.notify_reminder_failed), phone.textOf(id))
        phone.start()
        assertEquals(emptyList<String>(), phone.alarms())
    }

    @Test
    fun onAFullDiskEachReminderShowsOnceAndCanShowAgainOnlyAfterAStop() {
        phone.disk.isFull = true
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        assertEquals("Due today", phone.textOf(id))
        repairs.change(id, moveTo(next("2027-12-25", 9)))
        assertEquals(1, phone.passTo("2027-12-25T12:00"))
        assertEquals("Due today", phone.textOf(id))
        phone.disk.isFull = false
        addOilChange(next = next("2027-12-30", 9))
        phone.start()
        assertEquals("The next write that works brings everything", "Due today" to listOf("2027-12-30T09:00"), phone.textOf(id) to phone.alarms())
    }

    /** Android starts Repairs for the alarm of an entry that the file does not know, up to a minute late. */
    @Test
    fun whatTheDiskRefusedAtTheSaveStillShowsWhenItsOwnAlarmStartsRepairs() {
        listOf("2027-12-24T09:00" to false, "2027-12-25T09:00" to true).forEach { (time, staysFull) ->
            phone.disk.isFull = true
            val id = addOilChange(next = next(time.substringBefore('T'), 9))
            assertEquals(listOf(time), phone.alarms())
            phone.disk.isFull = staysFull
            phone.clock.nowMillis = phone.millis("$time:59.999")
            phone.start()
            assertEquals("It fires once", 1, phone.passTo("$time:59.999"))
            assertEquals("Due today", phone.textOf(id))
        }
    }

    @Test
    fun whatTheDiskRefusedShowsIfTheDatabaseCanBeReadOnlyOnceTheAlarmComes() {
        phone.disk.isFull = true
        val id = addOilChange()
        repairs.hide("entry")
        phone.clock.nowMillis = phone.millis("2027-12-24T09:00")
        phone.start()
        repairs.bringBack("entry")
        phone.passTo("2027-12-24T09:00")
        assertEquals("Due today", phone.textOf(id))
    }

    @Test
    fun whatTheDiskRefusedShowsLateIfTheDatabaseCannotBeReadAtTheStart() {
        phone.disk.isFull = true
        val id = addOilChange()
        // The full disk refused the file of core/notify too.
        assertTrue(phone.app.getSharedPreferences("app.shkriuss.core.notify", Context.MODE_PRIVATE).edit().clear().commit())
        repairs.hide("entry")
        phone.clock.nowMillis = phone.millis("2027-12-24T09:00")
        phone.start()
        phone.passTo("2027-12-24T09:10")
        assertEquals(null, phone.textOf(id))
        repairs.bringBack("entry")
        // core/notify asks for the alarms once more after a quarter of an hour.
        phone.passTo("2027-12-24T09:20")
        assertEquals("Missed: 09:00", phone.textOf(id))
    }

    @Test
    fun whatTheDiskRefusedAndCannotBeReadLeavesANoticeAndComesNoSecondTime() {
        phone.disk.isFull = true
        val id = addOilChange()
        phone.disk.isFull = false
        repairs.hide("entry")
        phone.clock.nowMillis = phone.millis("2027-12-24T09:00")
        phone.start()
        phone.passTo("2027-12-24T09:10")
        repairs.bringBack("entry")
        phone.start()
        phone.passTo("2027-12-24T09:20")
        assertEquals(phone.app.getString(NotifyR.string.notify_reminder_failed) to emptyList<String>(), phone.textOf(id) to phone.alarms())
        assertFalse("Nothing is still to come", phone.reminders.isAnyToCome.value)
    }

    /** The reminder of [time] shows. Right after it the entries cannot be read, so `core/notify` asks for the alarms at the next start again, before the review. */
    private fun showWithNoAlarmsAfterIt(time: String) {
        phone.clock.nowMillis = phone.millis(time)
        phone.asItShows = { repairs.hide("entry") }
        device.fireTheAlarm()
        phone.asItShows = {}
        repairs.bringBack("entry")
        assertEquals(1, device.shownCount())
    }

    /** Repairs stopped, and starts again at [time] with what is on the disk. No alarm fired in between. */
    private fun startAgainAt(time: String) {
        phone.clock.nowMillis = phone.millis(time)
        phone.start()
    }

    /** The disk refuses the mark of the Save and what the alarm writes. Then Android stops Repairs. */
    @Test
    fun aNotificationWhoseWritesWereRefusedStaysAtTheNextStartWithItsButton() {
        phone.disk.isFull = true
        val id = addOilChange()
        phone.passTo("2027-12-24T09:00:20")
        // Also while the disk is still full, and also in the same minute.
        for (time in listOf("2027-12-24T09:00:40", "2027-12-24T10:00", "2027-12-25T10:00")) {
            startAgainAt(time)
            assertEquals("It stays, and does not show again", "Due today" to emptyList<String>(), phone.textOf(id) to phone.alarms())
        }
        phone.disk.isFull = false
        startAgainAt("2027-12-25T10:00")
        phone.putOff(id)
        assertEquals("The press counts", null to listOf("2027-12-26T09:00"), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aNotificationWhoseWritesWereRefusedStaysWhenTheEntriesCouldNotBeReadRightAfterIt() {
        phone.disk.isFull = true
        val id = addOilChange()
        showWithNoAlarmsAfterIt("2027-12-24T09:00")
        phone.disk.isFull = false
        startAgainAt("2027-12-24T10:00")
        assertEquals("Due today" to phone.millis("2027-12-24T09:00"), phone.textOf(id) to values(id)["showing"])
    }

    /** What the disk has is of the next one before the last Save, or its mark cannot be read. */
    @Test
    fun aNotificationStaysIfThisPhoneHasAMarkOnlyForAnotherNextOne() {
        val changed = addOilChange(next = next("2027-12-30", 9))
        val unreadable = addOilChange()
        phone.disk.isFull = true
        repairs.change(changed, moveTo(FRIDAY_AT_NINE))
        phone.passTo("2027-12-24T09:20")
        assertNotNull(values(changed)["mark"])
        phone.disk.restart(phone.disk.lines - "mark.$unreadable")
        startAgainAt("2027-12-24T10:00")
        assertEquals(List(2) { "Due today" } to emptyList<String>(), listOf(changed, unreadable).map(phone::textOf) to phone.alarms())
    }

    @Test
    fun aNoticeWhoseWritesWereRefusedStaysAtTheNextStart() {
        phone.disk.isFull = true
        val id = addOilChange()
        repairs.hide("entry")
        phone.passTo("2027-12-24T09:00")
        repairs.bringBack("entry")
        startAgainAt("2027-12-24T10:00")
        assertEquals(phone.app.getString(NotifyR.string.notify_reminder_failed), phone.textOf(id))
    }

    @Test
    fun aNotificationThatNoLongerCountsGoesAlsoIfRepairsWasAskedForItsAlarmsBeforeTheReview() {
        val id = addOilChange()
        showWithNoAlarmsAfterIt("2027-12-24T09:00")
        // Repairs stopped after the write of a restore, before the notification went.
        phone.disk.restart(phone.disk.lines - "showing.$id" + ("mark.$id" to phone.millis("2027-12-24T09:30") / 60_000))
        startAgainAt("2027-12-24T10:00")
        assertNull("This phone has a mark of it", phone.textOf(id))
    }

    @Test
    fun aNotificationOfAnotherNextOneGoesAtTheNextStartAlsoWithNoMark() {
        phone.disk.isFull = true
        val id = addOilChange()
        phone.passTo("2027-12-24T09:20")
        phone.unfollowed.change(id, moveTo(next("2027-12-24", 18)))
        phone.start()
        assertEquals(null to listOf("2027-12-24T18:00"), phone.textOf(id) to phone.alarms())
    }

    /** The clock in London jumps from 01:00 to 02:00 on Sunday 26 March 2028, so both next ones are at one moment. */
    @Test
    fun aNotificationOfAnotherNextOneOfTheSameMomentGoesAtTheNextStart() {
        val id = addOilChange(next = next("2028-03-26", 1, 30))
        phone.passTo("2028-03-26T02:45")
        assertEquals("Due today", phone.textOf(id))
        phone.unfollowed.change(id, moveTo(next("2028-03-26", 2, 30)))
        phone.start()
        assertEquals(null to emptyList<String>(), phone.textOf(id) to phone.alarms())
    }

    @Test
    fun aReminderThatWasPutOffStaysSoAfterAChangeOfTheClockAlsoIfRepairsStartedWithNoMark() {
        phone.disk.isFull = true
        val id = addOilChange()
        phone.disk.isFull = false
        phone.start()
        phone.passTo("2027-12-24T09:20")
        val stillThere = device.stillShowing(id)
        phone.putOff(id)
        // The clock changes before Android has removed the notification.
        stillThere()
        device.send(Intent.ACTION_TIME_CHANGED)
        assertEquals(null to listOf("2027-12-25T09:00"), phone.textOf(id) to phone.alarms())
    }

    /** Only the first look after a start goes back: later, what nothing followed counts from now. */
    @Test
    fun whatNothingFollowedWhileRepairsRunsCountsFromTheLookThatFindsIt() {
        phone.passTo("2027-12-24T09:00")
        phone.start()
        phone.clock.nowMillis = phone.millis("2027-12-24T09:01")
        addOilChange(next = next("2027-12-24", 9, 1), with = phone.unfollowed)
        phone.app.notify.sync()
        assertEquals(emptyList<String>(), phone.alarms())
    }

    @Test
    fun aNotificationThatTheUserDoesNotAllowIsDealtWithToo() {
        device.allowNotifications(false)
        addOilChange()
        phone.passTo("2027-12-24T09:20")
        device.allowNotifications(true)
        phone.start()
        assertEquals(emptyList<String>(), phone.alarms())
    }

    // For the line on the screens.

    @Test
    fun itKnowsWhetherOneIsStillToCome() {
        assertFalse(phone.reminders.isAnyToCome.value)
        val id = addOilChange()
        assertTrue("Waits", phone.reminders.isAnyToCome.value)
        phone.passTo("2027-12-24T09:00")
        assertFalse("Shown", phone.reminders.isAnyToCome.value)
        phone.putOff(id)
        assertTrue("Put off", phone.reminders.isAnyToCome.value)
        delete(id)
        assertFalse("Deleted", phone.reminders.isAnyToCome.value)
    }
}
