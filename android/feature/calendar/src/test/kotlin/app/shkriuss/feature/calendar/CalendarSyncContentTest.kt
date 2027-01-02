package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.NoSyncFiles
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.time.DayOfWeek
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Calendar's records through sync (docs/apps/calendar/spec.md, "Sync",
 * "What syncs"): what goes out of one phone comes into another as it was,
 * through `core/sync-client`, and no phone loses a change, brings back what
 * is deleted, or shows a date twice. What the reminders do then is in
 * [RemindersAfterSyncTest].
 */
@RunWith(RobolectricTestRunner::class)
class CalendarSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val server by lazy { TestServer(temporary) }
    private val clock = clockAt()
    private val phones = mutableListOf<SyncingPhone>()

    @After
    fun close() = phones.forEach(SyncingPhone::close)

    private fun phone(): SyncingPhone = SyncingPhone(server, phones.size + 1, clock).also { phones += it }

    /** Every phone syncs until nothing moves any more. Then all of them hold the same records. */
    private suspend fun everyPhoneSyncs() {
        repeat(10) {
            if (phones.sumOf { it.sync.sync() } == 0) {
                phones.forEach { assertEquals(phones.first().database.everything(), it.database.everything()) }
                return
            }
        }
        error("The records go back and forth")
    }

    private fun aMinuteLater() = clock.advanceBy(60_000)

    // What goes and what comes.

    @Test
    fun everyRecordComesToAnotherPhoneAsItWasAndShowsThereAtOnce() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val work = checkNotNull(phone.repository.addCalendar("Work", CalendarColour.BLUE))
        val standup = phone.addStandup(work.id)
        phone.add(newEvent("Flight", once(timed(day("2026-11-20"), "23:00", "02:00", BERLIN, endDay = day("2026-11-21"))), note = "Seat 12\nwindow", reminders = listOf(0, 15, 1_440)))
        phone.add(newEvent("Birthday", Timing(allDay(day("2026-11-21")), EventRepeat(RepeatKind.YEARLY)), reminders = listOf(-540)))
        phone.renameDate(standup, "2026-11-19", "Standup in room 5")
        phone.deleteDate(standup, "2026-11-30")
        phone.repository.flipShown(ShownGroup.FEASTS)

        assertEquals(7, phone.sync.sync())
        assertEquals(7, tablet.sync.fetch())

        assertEquals(phone.database.everything(), tablet.database.everything())
        assertEquals(phone.shown(), tablet.shown())
        assertEquals(
            listOf(
                "2026-11-16 Standup", "2026-11-19 Standup in room 5", "2026-11-20 Flight", "2026-11-21 Birthday", "2026-12-03 Standup", "2026-12-14 Standup",
            ),
            tablet.shown(),
        )
        assertEquals("What sync took pokes nothing", 0, tablet.pokes)
        assertEquals("Nothing was deleted, so nothing is checkpointed", 0, tablet.checkpoints)
        assertEquals("What came does not go back", 0, tablet.sync.sync())
    }

    @Test
    fun aDeletedEventWaitsWhileItsUndoIsOpenAndGoesOnlyWiped() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        phone.renameDate(standup, "2026-11-19", "Changed")
        everyPhoneSyncs()

        aMinuteLater()
        phone.deleteWithUndo(standup)
        assertFalse("Not wiped yet", checkNotNull(phone.content.find(standup)).wiped)
        assertEquals("While its Undo is open, the deletion waits on this phone", emptyList<String>(), phone.sync.send())
        phone.endUndo()
        assertTrue(checkNotNull(phone.content.find(standup)).wiped)
        val checkpoints = tablet.checkpoints
        everyPhoneSyncs()

        assertEquals(emptyList<String>(), tablet.shown())
        assertEquals("No word of it stays on the tablet", setOf(""), (tablet.database.events().every().map { it.title } + tablet.database.occurrences().every().map { it.title }).toSet())
        assertEquals("The write-ahead file still held the words: it is checkpointed", checkpoints + 1, tablet.checkpoints)
        assertEquals(0, tablet.pokes)
    }

    @Test
    fun anUndoBringsTheEventBackAndNoOtherPhoneSawItGo() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        phone.deleteWithUndo(standup)
        assertEquals(0, phone.sync.sync())
        phone.undo()
        everyPhoneSyncs()
        assertEquals(listOf("2026-11-16 Standup", "2026-11-19 Standup", "2026-11-30 Standup", "2026-12-03 Standup", "2026-12-14 Standup"), tablet.shown())
    }

    @Test
    fun aDeletedDateGoesAtOnceAndItsUndoBringsItBackEverywhere() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        val undo = phone.deleteDate(standup, "2026-11-19")
        everyPhoneSyncs()
        assertEquals("It is no deleted record, so it does not wait", listOf("2026-11-16 Standup", "2026-11-30 Standup", "2026-12-03 Standup", "2026-12-14 Standup"), tablet.shown())
        aMinuteLater()
        assertTrue(phone.repository.undo(undo))
        everyPhoneSyncs()
        assertEquals(5, tablet.shown().size)
        assertEquals(phone.shown(), tablet.shown())
    }

    @Test
    fun aChangedDateThatIsDeletedElsewhereLosesItsWordsHere() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        phone.renameDate(standup, "2026-11-19", "Secret")
        everyPhoneSyncs()
        // The number in the file for "nothing was cleared since it was written anew" (core/data, Rewrite.kt).
        tablet.database.sql("PRAGMA application_id = 100")
        aMinuteLater()
        val undo = phone.deleteDate(standup, "2026-11-19")
        phone.sync.sync()
        tablet.sync.sync()

        assertEquals("", tablet.database.occurrences().every().single().title)
        assertEquals("The words are still in the write-ahead file, until the checkpoint", 1, tablet.checkpoints)
        val rewriteState = tablet.database.useWriterConnection { connection -> connection.usePrepared("PRAGMA application_id") { if (it.step()) it.getInt(0) else -1 } }
        assertEquals("and that writes the database file anew, which holds them too", 0, rewriteState)

        aMinuteLater()
        assertTrue(phone.repository.undo(undo))
        everyPhoneSyncs()
        assertEquals("The Undo brings the words back on both", "2026-11-19 Secret", tablet.shown().single { "2026-11-19" in it })
    }

    // Two phones change the same thing.

    @Test
    fun twoPhonesChangeTwoDatesAndTheTitleOfOneEventAndNothingIsLost() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "On the phone")
        tablet.renameDate(standup, "2026-11-30", "On the tablet")
        tablet.rename(standup, "New title")
        everyPhoneSyncs()
        assertEquals(
            listOf("2026-11-16 New title", "2026-11-19 On the phone", "2026-11-30 On the tablet", "2026-12-03 New title", "2026-12-14 New title"),
            phone.shown(),
        )
    }

    @Test
    fun ofTwoChangesOfTheSameDateTheLaterCountsAndTheOtherIsWipedOnBoth() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "Earlier")
        aMinuteLater()
        tablet.renameDate(standup, "2026-11-19", "Later")
        val later = clock.nowMillis
        val checkpoints = phone.checkpoints
        phone.sync.sync()
        tablet.sync.sync()
        phone.sync.fetch()

        for (on in phones) {
            assertEquals(setOf("Later", ""), on.database.occurrences().every().map { it.title }.toSet())
            val lost = on.database.occurrences().every().single { it.record.isDeleted }
            assertEquals("It goes with the time of the one that counts, and with no word", CalendarRules.wiped(lost) to later, lost to lost.record.updatedAt)
        }
        assertEquals("Each phone wrote the same record", phone.database.everything(), tablet.database.everything())
        assertEquals(checkpoints + 1, phone.checkpoints)
        everyPhoneSyncs()
        assertEquals("2026-11-19 Later", phone.shown().single { "2026-11-19" in it })
    }

    @Test
    fun aDateThatLostComesBackIfItWasChangedOnceMoreAfterwards() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val other = phone()
        val standup = phone.addStandup()
        phone.renameDate(standup, "2026-11-19", "First")
        phone.sync.sync()
        other.sync.sync()
        aMinuteLater()
        // The tablet has the event, but not the changed date yet.
        tablet.take(checkNotNull(phone.database.events().find(standup)))
        tablet.renameDate(standup, "2026-11-19", "Second")
        phone.sync.fetch()
        aMinuteLater()
        other.renameDate(standup, "2026-11-19", "Third, of the first record")
        everyPhoneSyncs()
        phones.forEach { assertEquals("2026-11-19 Third, of the first record", it.shown().single { shown -> "2026-11-19" in shown }) }
        assertEquals("One record of that date is left", 1, phone.database.occurrences().every().count { !it.record.isDeleted })
    }

    @Test
    fun anUndoOfADateThatAnotherPhoneChangedMeanwhileCounts() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "Here")
        val here = phone.database.occurrences().every().single().record.id
        // Deleted here, and its Undo brings back what it was, with a later time.
        phone.snackbars.offer(phone.snackbars.leaveCount(), deleting = here) { CalendarMessage.Deleted(phone.deleteDate(standup, "2026-11-19")) }
        aMinuteLater()
        tablet.renameDate(standup, "2026-11-19", "There")
        tablet.sync.sync()
        phone.sync.sync()
        assertEquals("2026-11-19 There", phone.shown().single { "2026-11-19" in it })
        aMinuteLater()
        phone.undo()
        everyPhoneSyncs()
        phones.forEach { on ->
            assertEquals("The Undo came last, so it counts", "2026-11-19 Here", on.shown().single { "2026-11-19" in it })
            assertEquals(1, on.database.occurrences().every().count { !it.record.isDeleted })
        }
    }

    @Test
    fun anEventDeletedOnOnePhoneLeavesTheDateThatWasChangedOnAnother() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        tablet.renameDate(standup, "2026-11-19", "Only this one")
        aMinuteLater()
        phone.deleteForGood(standup)
        everyPhoneSyncs()
        phones.forEach { assertEquals(listOf("2026-11-19 Only this one"), it.shown()) }
        val undo = phone.deleteDate(standup, "2026-11-19")
        phone.repository.wipe(undo)
        everyPhoneSyncs()
        phones.forEach { assertEquals("You can delete it", emptyList<String>(), it.shown()) }
    }

    @Test
    fun anEventEditedLaterThanItsDeletionComesBackWithoutTheDatesThatWereDeleted() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        phone.renameDate(standup, "2026-11-19", "Changed")
        phone.deleteDate(standup, "2026-11-30")
        everyPhoneSyncs()
        aMinuteLater()
        phone.deleteForGood(standup)
        aMinuteLater()
        tablet.rename(standup, "New title")
        everyPhoneSyncs()
        assertEquals(listOf("2026-11-16 New title", "2026-11-19 New title", "2026-12-03 New title", "2026-12-14 New title"), phone.shown())
    }

    @Test
    fun aLaterDeletionWinsOverAnEditAndOverAnOpenUndo() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        tablet.rename(standup, "New title")
        tablet.deleteWithUndo(standup)
        aMinuteLater()
        phone.deleteForGood(standup)
        repeat(2) { phones.forEach { it.sync.sync() } }
        tablet.undo()
        assertEquals("The Undo has nothing to bring back", emptyList<String>(), tablet.shown())
        everyPhoneSyncs()
        assertEquals(setOf(""), tablet.database.events().every().map { it.title }.toSet())
    }

    @Test
    fun twoSettingsRecordsMadeApartEndAsOneOnBothPhones() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        phone.repository.flipShown(ShownGroup.FEASTS)
        aMinuteLater()
        tablet.repository.flipShown(ShownGroup.HOLIDAYS)
        everyPhoneSyncs()
        phones.forEach { assertEquals("The newest counts", ShownGroups(mine = true, holidays = false, feasts = true), it.list().groups) }
        aMinuteLater()
        phone.repository.flipShown(ShownGroup.MINE)
        everyPhoneSyncs()
        phones.forEach { assertEquals(ShownGroups(mine = false, holidays = false, feasts = true), it.list().groups) }
    }

    @Test
    fun anythingMayComeBeforeWhatItBelongsTo() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val work = checkNotNull(phone.repository.addCalendar("Work", CalendarColour.BLUE))
        val standup = phone.addStandup(work.id)
        phone.renameDate(standup, "2026-11-19", "Changed")
        phone.deleteDate(standup, "2026-11-30")
        val (cancelled, changed) = phone.database.occurrences().every().sortedByDescending { it.cancelled }

        tablet.take(cancelled)
        assertEquals("A deleted date shows nowhere", emptyList<String>(), tablet.shown())
        tablet.take(changed)
        assertEquals("A changed one shows by itself", listOf("2026-11-19 Changed"), tablet.shown())
        tablet.take(checkNotNull(phone.database.events().find(standup)))
        assertEquals(phone.shown(), tablet.shown())
        assertNull("In My calendar until its calendar comes", tablet.list().calendarOf(checkNotNull(tablet.repository.findEvent(standup))))
        tablet.take(checkNotNull(phone.database.calendars().find(work.id)))
        assertEquals(work, tablet.list().calendarOf(checkNotNull(tablet.repository.findEvent(standup))))
    }

    // What follows a page.

    @Test
    fun theRemindersHearOfWhatIsNewToRemindOfAndOfNothingElse() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        val quiet = phone.add(newEvent("Quiet", STANDUP))
        everyPhoneSyncs()
        fun heard() = tablet.reminders.followed.flatten().map { it.id }.also { tablet.reminders.followed.clear() }
        assertEquals("Only what has a reminder", listOf(standup), heard())

        aMinuteLater()
        phone.rename(standup, "New title")
        phone.rename(quiet, "Quieter")
        everyPhoneSyncs()
        assertEquals("A new title moves no reminder", emptyList<String>(), heard())

        aMinuteLater()
        phone.repository.changeEvent(standup, EventEdit(wasAllDay = false, reminders = listOf(30)))
        phone.repository.changeEvent(quiet, EventEdit(wasAllDay = false, reminders = listOf(15)))
        everyPhoneSyncs()
        assertEquals("New reminders", setOf(standup, quiet), heard().toSet())

        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "Changed on the phone")
        val onThePhone = phone.database.occurrences().every().single().record.id
        everyPhoneSyncs()
        assertEquals("A changed date reminds by itself", listOf(onThePhone), heard())

        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "Changed once more")
        everyPhoneSyncs()
        assertEquals("Its new title moves no reminder", emptyList<String>(), heard())

        aMinuteLater()
        phone.deleteDate(standup, "2026-11-19")
        phone.deleteForGood(quiet)
        everyPhoneSyncs()
        assertEquals("What is gone is not new", emptyList<String>(), heard())
    }

    @Test
    fun aRecordThatCountsAgainInPlaceOfAnotherCountsFromNow() = runBlocking<Unit> {
        val phone = phone()
        val standup = phone.addStandup()
        phone.renameDate(standup, "2026-11-19", "Here")
        val here = phone.database.occurrences().every().single()
        // One with the very same time is left alone, so both stay, and the larger ID counts.
        val there = here.copy(record = here.record.copy(id = "ffffffff-0000-4000-8000-000000000000"), title = "There")
        phone.take(there)
        phone.content.afterPage()
        assertEquals(listOf(there.record.id), phone.reminders.followed.last().map { it.id })
        phone.take(CalendarRules.wiped(there).copy(record = there.record.copy(updatedAt = there.record.updatedAt + 1, deletedAt = there.record.updatedAt + 1)))
        phone.content.afterPage()
        assertEquals(listOf(here.record.id), phone.reminders.followed.last().map { it.id })
        phone.take(there.copy(record = there.record.copy(updatedAt = there.record.updatedAt + 2)))
        phone.content.afterPage()
        assertEquals("Edited elsewhere after its deletion", listOf(there.record.id), phone.reminders.followed.last().map { it.id })
        phone.content.afterPage()
        assertEquals("Each is followed once", 3, phone.reminders.followed.size)
    }

    @Test
    fun whatFailsAfterAPageIsDoneAfterTheNextOne() = runBlocking<Unit> {
        val phone = phone()
        val tablet = phone()
        val standup = phone.addStandup()
        everyPhoneSyncs()
        aMinuteLater()
        tablet.renameDate(standup, "2026-11-19", "Earlier")
        aMinuteLater()
        phone.renameDate(standup, "2026-11-19", "Later")
        val later = phone.database.occurrences().every().single()

        tablet.reminders.followed.clear()
        tablet.take(later)
        tablet.take(CalendarRules.wiped(event(TestIdSource.idNumber(77))).let { it.copy(record = it.record.copy(deletedAt = it.record.updatedAt)) })
        tablet.reminders.fails = SQLException("unreadable")
        tablet.database.refuseWritesTo(OccurrenceEntity.TABLE)
        tablet.checkpointFails = SQLException("busy")
        tablet.content.afterPage()
        assertEquals("The lost one is still there", 2, tablet.database.occurrences().every().count { !it.record.isDeleted })

        tablet.reminders.fails = null
        tablet.content.afterPage()
        assertEquals("The reminders do not wait for the rest", listOf(listOf(later.record.id)), tablet.reminders.followed.map { came -> came.map { it.id } })
        tablet.database.acceptWritesTo(OccurrenceEntity.TABLE)
        tablet.checkpointFails = null
        tablet.checkpointCannotFinish = true
        tablet.content.afterPage()
        assertEquals(1, tablet.database.occurrences().every().count { !it.record.isDeleted })
        val checkpoints = tablet.checkpoints
        tablet.checkpointCannotFinish = false
        tablet.content.afterImport()
        assertEquals("The checkpoint could not finish, so it is made once more", checkpoints + 1, tablet.checkpoints)
        tablet.content.afterImport()
        assertEquals("Then nothing is left to do", checkpoints + 1, tablet.checkpoints)
        assertEquals("but the alarms are set after each last page", listOf(1, 0, 0), tablet.reminders.followed.map { it.size })
    }

    @Test
    fun remindersThatFailAfterTheLastPageMakeSyncAskAgain() = runBlocking<Unit> {
        val phone = phone()
        val standup = phone.addStandup()
        val tablet = phone()
        phone.sync.sync()
        tablet.reminders.fails = SQLException("unreadable")
        assertEquals("unreadable", runCatching { tablet.sync.fetch() }.exceptionOrNull()?.message)
        assertNotNull("The page is written", tablet.repository.findEvent(standup))
        tablet.reminders.fails = null
        assertEquals(0, tablet.sync.fetch())
        assertEquals(listOf(standup), tablet.reminders.followed.flatten().map { it.id })
    }

    // The records as sync sees them.

    private fun fieldsOf(id: String, updatedAt: Long = 1_000) = RecordFields(id, createdAt = 1_000, updatedAt = updatedAt, deletedAt = null)

    private fun event(id: String) = EventEntity(
        fieldsOf(id), 0, MY_CALENDAR, "Standup", "Room 2", note = "",
        allDay = 0, startDay = StoredDays.of(NOV_16), startMinute = 840, endDay = StoredDays.of(NOV_16), endMinute = 900, zone = "Asia/Tbilisi",
        repeat = 2, every = 2, weekdays = 1 + 8, lastDay = null, remind1 = 15, remind2 = null, remind3 = null,
    )

    private fun date(id: String) = OccurrenceEntity(
        fieldsOf(id), 0, TestIdSource.idNumber(1), originalDay = StoredDays.of(NOV_16), cancelled = 0, "Moved", "", note = "",
        allDay = 1, startDay = StoredDays.of(NOV_16), startMinute = null, endDay = StoredDays.of(NOV_16), endMinute = null, zone = "",
        remind1 = null, remind2 = null, remind3 = null,
    )

    @Test
    fun theChangesOfTheFourTablesComeLowestChangeNumberFirst() = runBlocking {
        val phone = phone()
        val work = checkNotNull(phone.repository.addCalendar("Work", CalendarColour.BLUE))
        val standup = phone.addStandup(work.id)
        phone.repository.flipShown(ShownGroup.MINE)
        phone.renameDate(standup, "2026-11-19", "Changed")
        val settings = phone.database.settings().every().single().record.id
        val changed = phone.database.occurrences().every().single().record.id
        val content = phone.content

        val all = content.changesSince(0, 100)
        assertEquals(listOf(1L, 2L, 3L, 4L), all.map { it.changeNumber })
        assertEquals(listOf(work.id, standup, settings, changed), all.map { it.id })
        assertEquals(listOf(2L, 3L), content.changesSince(1, 2).map { it.changeNumber })
        assertEquals(
            listOf(CalendarEntity.TABLE, EventEntity.TABLE, SettingsEntity.TABLE, OccurrenceEntity.TABLE),
            all.map { checkNotNull(content.find(it.id)).entry.type },
        )
        assertNull(content.find(TestIdSource.idNumber(99)))
        assertTrue("Calendar wipes", content.wipes)
        assertSame(NoSyncFiles, content.files)
        assertEquals(1, content.dataVersion)
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() = runBlocking<Unit> {
        val content = phone().content
        val read = { row: Record<*> -> content.read(1, CalendarBackupCodec.encode(row)) }
        val id = TestIdSource.idNumber(5)
        val deleted = fieldsOf(id, updatedAt = 2_000).copy(deletedAt = 2_000)
        val event = event(id)
        val date = date(id)
        val calendar = CalendarEntity(fieldsOf(id), 0, "Work", CalendarColour.BLUE.code, shown = 1)
        val settings = SettingsEntity(fieldsOf(id), 0, 1, 1, 1)

        listOf(event, date, CalendarRules.cancelled(date), calendar, settings).forEach { assertEquals(it.toString(), id to false, read(it)?.let { came -> came.id to came.wiped }) }
        for (wiped in listOf(CalendarRules.wiped(event.copy(record = deleted)), CalendarRules.wiped(date.copy(record = deleted)), CalendarRules.wiped(calendar.copy(record = deleted)))) {
            assertEquals("In its wiped form", true, read(wiped)?.wiped)
        }
        assertEquals("A deleted one with its words is read, not wiped", false, read(event.copy(record = deleted))?.wiped)
        assertEquals("A deleted cancelled one still names its event", false, read(CalendarRules.cancelled(date).copy(record = deleted))?.wiped)
        assertNull("Another data version", content.read(2, CalendarBackupCodec.encode(event)))
        assertNull("Another type", content.read(1, BackupRecord("note", event.record, CalendarBackupCodec.encode(event).content)))
        assertNull("Not deleted, but in the wiped form", read(CalendarRules.wiped(event)))
        assertNull("Partly wiped", read(CalendarRules.wiped(event).copy(record = deleted, title = "Standup")))
        assertNull("A deleted settings record", read(settings.copy(record = deleted)))
        assertNull("A cancelled date with a word", read(CalendarRules.cancelled(date).copy(title = "Moved")))
        assertNull("A start that is not on a chosen day of the week", read(event.copy(weekdays = 1 shl (DayOfWeek.TUESDAY.value - 1))))
        assertNull("A title with a space at its end", read(event.copy(title = "Standup ")))
        assertNull("An ID that is not a version 4 UUID", read(event.copy(record = fieldsOf("0f8fad5b-d9cb-169f-a165-70867728950e"))))
        assertNull("A time that no record holds", read(event.copy(record = event.record.copy(updatedAt = -1))))
    }

    /** `core/sync-client` decides whether what came may win over a newer record, and which of two with the same time wins. */
    @Test
    fun theAnswersOfTheClientDecideAsTheyAreGiven() = runBlocking {
        val id = TestIdSource.idNumber(5)
        val calendar = CalendarEntity(fieldsOf(id), 0, "Work", CalendarColour.BLUE.code, shown = 1)
        val rows = listOf<Triple<Record<*>, Record<*>, Record<*>>>(
            Triple(event(id), event(id).copy(title = "Same time"), event(id).copy(record = fieldsOf(id, 999), title = "Older")),
            Triple(date(id), date(id).copy(title = "Same time"), date(id).copy(record = fieldsOf(id, 999), title = "Older")),
            Triple(calendar, calendar.copy(name = "Same time"), calendar.copy(record = fieldsOf(id, 999), name = "Older")),
            Triple(SettingsEntity(fieldsOf(id), 0, 1, 1, 1), SettingsEntity(fieldsOf(id), 0, 0, 1, 1), SettingsEntity(fieldsOf(id, 999), 0, 1, 0, 1)),
        )
        for ((stored, sameTime, older) in rows) {
            val phone = phone()
            suspend fun take(row: Record<*>, yields: Boolean = false, tie: (SyncRecord, SyncRecord) -> Int = { _, _ -> error("No tie") }) = phone.database.withWriteTransaction {
                val asked = mutableListOf<SyncRecord>()
                val answer = phone.content.take(checkNotNull(phone.content.read(1, CalendarBackupCodec.encode(row))), { asked += it; yields }, tie).answer
                answer to asked.map { CalendarBackupCodec.decode(it.entry) }
            }
            fun now() = phone.database.everything().single()
            take(stored)
            assertEquals("The stored one is newer and does not yield", SyncTake.STORED_WINS to listOf(stored), take(older))
            assertEquals(stored, now())
            var compared: List<Record<*>> = emptyList()
            take(sameTime) { here, came -> compared = listOf(here, came).map { CalendarBackupCodec.decode(it.entry) }; -1 }
            assertEquals("The stored one wins the tie", listOf(stored, sameTime) to stored, compared to now())
            take(sameTime) { _, _ -> 1 }
            assertEquals("What came wins the tie", sameTime, now())
            assertEquals("The stored one is newer, but yields", SyncTake.TAKEN, take(older, yields = true).first)
            assertEquals(older, now())
        }
    }
}
