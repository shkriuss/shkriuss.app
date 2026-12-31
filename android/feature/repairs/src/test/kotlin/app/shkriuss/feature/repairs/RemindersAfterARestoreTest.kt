package app.shkriuss.feature.repairs

import app.shkriuss.core.data.RecordFields
import app.shkriuss.feature.repairs.data.EntryEntity
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What a restore does to the reminders, on Android's alarms and
 * notifications (docs/apps/repairs/spec.md, "When it reminds" and "When
 * things go wrong"). It is Monday 20 December 2027, 12:00, in London.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class, qualifiers = "en-rGB")
class RemindersAfterARestoreTest {
    private val phone = RemindersPhone()
    private val device = phone.device
    private val repairs get() = phone.repairs

    @After
    fun close() = phone.close()

    /** "Oil change" as a backup holds it, last changed at [changed]. */
    private fun oilChange(changed: String = "2027-12-20T11:00", next: NextOne? = FRIDAY_AT_NINE, deleted: Boolean = false): EntryEntity {
        val time = phone.millis(changed)
        val fields = RecordFields(ID, createdAt = 1_000, updatedAt = time, deletedAt = time.takeIf { deleted })
        val row = EntryEntity(fields, 0, OTHER, 1, "Oil change", 20_811, null, "", "", 0, next?.day?.toEpochDay()?.toInt(), next?.minute)
        return if (deleted) RepairsRules.wiped(row) else row
    }

    /** Restores a backup with [entry]. With [stops], Repairs stops right after the transaction, and starts again. */
    private fun restore(entry: EntryEntity, stops: Boolean = false) {
        val backup = ListedBackup(listOf(RepairsBackupCodec.encode(entry)))
        runBlocking { if (stops) phone.unfollowed.backupContent().restore(backup) else repairs.backupContent(phone.reminders).restore(backup) }
        if (stops) phone.start()
    }

    private fun next(day: String, hour: Int, minute: Int = 0) = NextOne(LocalDate.parse(day), hour * 60 + minute)

    @Test
    fun anEntryThatIsNewHereRemindsAtItsMoment() {
        restore(oilChange())
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        phone.passTo("2027-12-24T09:00")
        assertEquals("Due today", phone.textOf(ID))
    }

    /** An old backup can hold many next ones that are over. None of them may show at once. */
    @Test
    fun aMomentThatPassedBeforeTheRestoreDoesNotShow() {
        restore(oilChange(changed = "2027-11-01T10:00", next = next("2027-12-20", 11, 59)))
        phone.start()
        phone.passTo("2027-12-31T12:00")
        assertNull(phone.textOf(ID))
        assertEquals("It is overdue all the same", next("2027-12-20", 11, 59), repairs.entry(ID)?.content?.next)
    }

    /** The user put it off here. The same backup again, or a newer edit of the note, must not take that back. */
    @Test
    fun theSameNextOneKeepsItsSnoozeItsNotificationAndWhatWasDealtWith() {
        restore(oilChange())
        phone.passTo("2027-12-24T09:20")
        restore(oilChange())
        restore(oilChange(changed = "2027-12-24T09:10").copy(note = "5W-30"))
        assertEquals("on the screen as before", "Due today", phone.textOf(ID))

        phone.putOff(ID)
        restore(oilChange(changed = "2027-12-24T09:15").copy(note = "0W-20"))
        assertNull(phone.textOf(ID))
        assertEquals(listOf("2027-12-25T09:00"), phone.alarms())

        phone.passTo("2027-12-25T09:00")
        device.swipe(ID)
        restore(oilChange(changed = "2027-12-24T09:16"))
        phone.start()
        assertEquals("it showed, and does not show again", null to emptyList<String>(), phone.textOf(ID) to phone.alarms())
    }

    @Test
    fun anotherNextOneTakesTheOldNotificationAndCountsFromNow() {
        restore(oilChange())
        phone.passTo("2027-12-24T09:20")
        restore(oilChange(changed = "2027-12-24T09:10", next = next("2027-12-28", 18, 30)))
        assertNull(phone.textOf(ID))
        assertEquals(listOf("2027-12-28T18:30"), phone.alarms())
        phone.passTo("2027-12-28T18:30")
        assertEquals("Due today", phone.textOf(ID))
    }

    @Test
    fun aNextOneThatIsGoneTakesItsReminderAlong() = assertTakesItsReminderAlong { oilChange(changed = it, next = null) }

    @Test
    fun anEntryThatIsDeletedTakesItsReminderAlong() = assertTakesItsReminderAlong { oilChange(changed = it, deleted = true) }

    /** Restores the entry [without] its reminder, once while that is still to come, and once while it shows. No new start mends it. */
    private fun assertTakesItsReminderAlong(without: (changed: String) -> EntryEntity) {
        restore(oilChange())
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        restore(without("2027-12-20T11:10"))
        assertNoReminderIsLeft()

        restore(oilChange(changed = "2027-12-20T11:20"))
        phone.passTo("2027-12-24T09:05")
        assertEquals("Due today", phone.textOf(ID))
        restore(without("2027-12-24T09:10"))
        assertNoReminderIsLeft()
    }

    private fun assertNoReminderIsLeft() {
        assertNull(phone.textOf(ID))
        assertEquals(emptyList<String>(), phone.alarms())
        assertEquals(emptyMap<String, Any?>(), phone.disk.lines.filterKeys { it.endsWith(ID) })
    }

    @Test
    fun anEntryThatComesBackAfterItsDeletionRemindsAgain() {
        restore(oilChange(deleted = true))
        assertEquals(emptyList<String>(), phone.alarms())
        restore(oilChange(changed = "2027-12-20T11:30"))
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
    }

    @Test
    fun anOlderVersionInTheBackupChangesNoReminder() {
        restore(oilChange())
        restore(oilChange(changed = "2027-12-20T10:59", next = next("2027-12-22", 8)))
        restore(oilChange(changed = "2027-12-20T10:59", deleted = true))
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
    }

    /** What fell due while the restore wrote is not over: it counts from the start of the write. */
    @Test
    fun aReminderThatFallsDueWhileTheRestoreRunsShows() {
        val backup = ListedBackup(listOf(RepairsBackupCodec.encode(oilChange(next = next("2027-12-20", 12, 1))))) {
            if (it == 0) phone.clock.advanceBy(120_000)
        }
        runBlocking { repairs.backupContent(phone.reminders).restore(backup) }
        phone.passTo("2027-12-20T12:02")
        assertEquals("Due today", phone.textOf(ID))
    }

    @Test
    fun afterAStopRightAfterTheRecordsTheNextStartDoesTheRest() {
        restore(oilChange(), stops = true)
        assertEquals("new", listOf("2027-12-24T09:00"), phone.alarms())
        phone.passTo("2027-12-24T09:20")
        phone.putOff(ID)
        restore(oilChange(changed = "2027-12-24T09:10").copy(note = "5W-30"), stops = true)
        assertEquals("the same next one keeps its snooze", listOf("2027-12-25T09:00"), phone.alarms())
        phone.passTo("2027-12-25T09:05")
        assertEquals("It was due on Fri 24 Dec.", phone.textOf(ID))
        restore(oilChange(changed = "2027-12-24T09:11", next = next("2027-12-28", 18, 30)), stops = true)
        assertEquals("another one ends all of the old", null to listOf("2027-12-28T18:30"), phone.textOf(ID) to phone.alarms())
        restore(oilChange(changed = "2027-12-24T09:12", next = next("2027-12-25", 9, 4)), stops = true)
        assertEquals("one that is over does not show", null to emptyList<String>(), phone.textOf(ID) to phone.alarms())
        restore(oilChange(changed = "2027-12-24T09:13", next = next("2027-12-29", 9)), stops = true)
        restore(oilChange(changed = "2027-12-24T09:14", deleted = true), stops = true)
        assertEquals("deleted", emptyList<String>(), phone.alarms())
    }

    @Test
    fun aRestoreThatIsRolledBackChangesNoReminder() {
        restore(oilChange())
        phone.passTo("2027-12-24T09:20")
        repairs.sql("CREATE TRIGGER no_update BEFORE UPDATE ON entry BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertThrows(Exception::class.java) { restore(oilChange(changed = "2027-12-24T09:10", next = next("2027-12-28", 18, 30))) }
        assertEquals("Due today", phone.textOf(ID))
        repairs.sql("DROP TRIGGER no_update")
        phone.putOff(ID)
        assertEquals("its button still works", listOf("2027-12-25T09:00"), phone.alarms())
    }

    /** The restore stays, and the next start has the alarm. */
    @Test
    fun aFullDiskOfTheRemindersLosesNoReminder() {
        phone.disk.isFull = true
        restore(oilChange())
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        phone.disk.isFull = false
        phone.start()
        assertEquals(listOf("2027-12-24T09:00"), phone.alarms())
        phone.passTo("2027-12-24T09:00")
        assertEquals("Due today", phone.textOf(ID))
    }

    private companion object {
        const val ID = "6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b"
    }
}
