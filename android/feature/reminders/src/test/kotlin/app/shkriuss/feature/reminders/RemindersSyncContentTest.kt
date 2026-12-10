package app.shkriuss.feature.reminders

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Reminders' records through sync (docs/apps/reminders/spec.md, "Sync"):
 * what goes out of one phone comes into another as it was, through
 * `core/sync-client`, and the entries of this phone follow what came as
 * "Every phone reminds" says. The Sync app and the server are left out: a
 * batch of one phone becomes the page of the other, byte for byte as the
 * server would hand it over.
 */
@RunWith(RobolectricTestRunner::class)
class RemindersSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt(monday(8, 0, 15))
    private val random = Random(7)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val databases = mutableListOf<RemindersDatabase>()

    @After
    fun closeDatabases() = databases.forEach { it.close() }

    /** One phone with Reminders: its database, its entries, its sync, and what its writes told the notifications. */
    private inner class Phone(crypto: ShkCrypto, name: String) {
        val database = memoryDatabase().also { databases += it }
        val book = emptyBook("reminders-$name")
        val changes = mutableListOf<ReminderChange>()
        val repository = RemindersRepository(
            database,
            clock,
            TestIdSource(),
            RemindersTime(clock) { UTC },
            book,
            work = Dispatchers.Unconfined,
            // As RemindersServices does: a write of the app's own that moved the entries forgets what sync kept.
            entriesMoved = { content.forget(it) },
            onChange = { changes += it },
        )

        /** What the step after a fetch gives on; a test may make it fail. */
        var afterFetch: suspend (List<SyncedReminder>, (SyncedReminder) -> Boolean, () -> Unit) -> Unit = { taken, stillKept, written ->
            repository.afterSync(taken, stillKept = stillKept, written = written)
        }
        val content = RemindersSyncContent(database, clock, TestIdSource()) { taken, stillKept, written -> afterFetch(taken, stillKept, written) }
        val client = SyncClient(database, content, SyncKeys.ofSealer(crypto.records), clock, temporary.newFolder())
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), crypto.records.keyIds().current)

        /** How far this phone has fetched: the number of the last record of the last page. */
        var cursor = 0L

        suspend fun records(): List<String> = database.reminders().all().map {
            "${it.record} ${it.title} ${it.day} ${it.minuteOfDay} ${it.repeat} ${it.weekdays}"
        }.sorted()

        /** Takes [batch] of another phone as the next page from the server, with [more] pages after it or not. */
        suspend fun take(batch: ByteArray, more: Boolean = false): ImportResult {
            val (page, through) = pageOf(batch, cursor, more)
            return client.import(call, page).also { if (it is ImportResult.Taken) cursor = through }
        }

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: ReminderEntity) {
            database.withWriteTransaction { content.take(checkNotNull(content.read(1, RemindersBackupCodec.encode(row)))) { _, _ -> 0 } }
        }
    }

    private val recoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME).crypto.setup.createRecoveryKey() }

    private fun phone(name: String): Phone {
        val crypto = SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME).crypto
        crypto.setup.storeDerivedKeys(recoveryKey)
        return Phone(crypto, name)
    }

    /** A phone with sync on, whose first comparison of everything is over, so what it writes now is ordinary. */
    private suspend fun syncingPhone(name: String): Phone = phone(name).also {
        it.client.setOn(true)
        it.client.status(it.call)
    }

    /** What [phone] sends now. */
    private suspend fun batchOf(phone: Phone): ByteArray {
        val batch = phone.client.export(phone.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(batch is ExportResult.Batch)
        return (batch as ExportResult.Batch).bytes
    }

    /**
     * The page the server gives for [batch] after [since]: the batch's
     * records numbered on from it, and its Through. [more] says that more
     * pages wait.
     */
    private fun pageOf(batch: ByteArray, since: Long, more: Boolean = false): Pair<ByteArray, Long> {
        val records = ByteBuffer.wrap(batch, 50, 4).int
        val through = since + records
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4)
        head.put(0).put(epoch.toBytes()).putLong(since).putLong(through).put(if (more) 1 else 0).putInt(records)
        out.write(head.array())
        var at = 54
        for (number in 1..records) {
            val length = ByteBuffer.wrap(batch, at + 16, 4).int
            out.write(batch, at, 16)
            out.write(ByteBuffer.allocate(8).putLong(since + number).array())
            out.write(batch, at + 16, 4 + length)
            at += 20 + length
        }
        return out.toByteArray() to through
    }

    @Test
    fun remindersComeToAnotherPhoneAsTheyWereAndCountFromWhenItTookThem() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val pills = checkNotNull(phone.repository.add("Pills", pills()))
        val bank = checkNotNull(phone.repository.add("Call the bank", CALL_THE_BANK))
        val gym = checkNotNull(phone.repository.add("Gym", gym()))
        phone.repository.delete(listOf(gym.id))
        val batch = batchOf(phone)

        val tablet = phone("tablet")
        tablet.client.setOn(true)
        clock.setTo(monday(8, 10, 30))
        val taken = tablet.take(batch)

        assertEquals(3, (taken as ImportResult.Taken).records)
        assertEquals(phone.records(), tablet.records())
        assertEquals("each counts from 08:10 there, with no snooze", ReminderEntry(mark = monday(8, 10)), tablet.book.entryOf(pills.id))
        assertEquals(ReminderEntry(mark = monday(8, 10)), tablet.book.entryOf(bank.id))
        assertEquals("a reminder that came deleted gets no entry", ReminderEntry(), tablet.book.entryOf(gym.id))
        assertEquals(
            "sync's own change, not one that pokes: after the page, and once more after the last page with nothing left",
            listOf(ReminderChange(ReminderChange.Kind.SYNCED, listOf(pills.id, bank.id)), ReminderChange(ReminderChange.Kind.SYNCED, emptyList())),
            tablet.changes,
        )
        assertFalse(tablet.changes.any { it.pokesSync })
    }

    @Test
    fun aNewTimeCountsFromNowATitleAloneChangesNothingAndADeleteTakesTheEntries() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val pills = checkNotNull(phone.repository.add("Pills", pills()))
        val bank = checkNotNull(phone.repository.add("Call the bank", CALL_THE_BANK))
        val gym = checkNotNull(phone.repository.add("Gym", gym()))
        val tablet = phone("tablet")
        tablet.client.setOn(true)
        tablet.take(batchOf(phone))
        // On the tablet each one has an entry of its own: a mark, a snooze, a notification on screen.
        val own = ReminderEntry(mark = monday(8), snoozeMillis = 11L, showingMillis = 12L)
        tablet.book.update(listOf(pills.id, bank.id, gym.id)) { _, _ -> own }
        tablet.changes.clear()

        clock.setTo(monday(8, 30))
        phone.repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY, 10))
        phone.repository.changeTitle(gym.id, "Gym with Ana")
        phone.repository.delete(listOf(bank.id))
        clock.setTo(monday(8, 40, 5))
        tablet.take(batchOf(phone))

        assertEquals(phone.records(), tablet.records())
        assertEquals("a new time counts from 08:40, as an edit there", ReminderEntry(mark = monday(8, 40)), tablet.book.entryOf(pills.id))
        assertEquals("a new title alone leaves the entry as it was", own, tablet.book.entryOf(gym.id))
        assertEquals("a delete takes the entry", ReminderEntry(), tablet.book.entryOf(bank.id))
        assertEquals(
            listOf(ReminderChange(ReminderChange.Kind.SYNCED, listOf(pills.id, bank.id)), ReminderChange(ReminderChange.Kind.SYNCED, emptyList())),
            tablet.changes,
        )
    }

    @Test
    fun theEntriesFollowEachPageNotOnlyTheLast() = runBlocking<Unit> {
        val phone = syncingPhone("phone")
        val pills = checkNotNull(phone.repository.add("Pills", pills()))
        val tablet = phone("tablet")
        tablet.client.setOn(true)
        tablet.take(batchOf(phone))
        tablet.book.update(pills.id) { ReminderEntry(mark = monday(8), snoozeMillis = 11L) }

        clock.setTo(monday(8, 30))
        phone.repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY, 10))
        clock.setTo(monday(8, 40))
        // The page with the new time, and more pages after it: the entry follows now, not after the last page.
        tablet.take(batchOf(phone), more = true)

        assertEquals(ReminderEntry(mark = monday(8, 40)), tablet.book.entryOf(pills.id))
    }

    @Test
    fun aNewTitleMadeHereDuringTheFetchStillLetsTheEntriesFollowTheNewTime() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val gym = checkNotNull(tablet.repository.add("Gym", gym()))
        val stored = checkNotNull(tablet.database.reminders().find(gym.id)).copy(changeNumber = 0)
        tablet.book.update(gym.id) { ReminderEntry(mark = monday(8), snoozeMillis = 11L, showingMillis = 12L) }

        // A new time came from another phone; before the entries follow, a form that was open here saves a new title.
        tablet.takeOne(stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), weekdays = stored.weekdays or 2))
        clock.setTo(monday(9, 0, 20))
        tablet.repository.changeTitle(gym.id, "Gym with Ana")
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the new time counts from now, title or not", ReminderEntry(mark = monday(9, 5)), tablet.book.entryOf(gym.id))
    }

    @Test
    fun aReminderThatComesBackAfterADeleteCountsFromNow() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        tablet.repository.delete(listOf(pills.id))
        val deleted = checkNotNull(tablet.database.reminders().find(pills.id))

        clock.setTo(monday(9, 5))
        // Another phone brought it back after the delete: its version is newer and not deleted.
        tablet.takeOne(deleted.copy(record = deleted.record.copy(updatedAt = clock.nowMillis, deletedAt = null), changeNumber = 0))
        tablet.content.afterImport()

        assertEquals(ReminderEntry(mark = monday(9, 5)), tablet.book.entryOf(pills.id))
    }

    @Test
    fun ofSeveralVersionsInOneFetchTheLastIsFollowedAndItCountsIfAnyDid() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        val own = ReminderEntry(mark = monday(8), snoozeMillis = 11L)
        tablet.book.update(pills.id) { own }

        // First a new time, then, in a later page of the same fetch, a new title alone.
        val newTime = stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60)
        tablet.takeOne(newTime)
        tablet.takeOne(newTime.copy(record = newTime.record.copy(updatedAt = newTime.record.updatedAt + 1), title = "Vitamins"))
        clock.setTo(monday(9, 30))
        tablet.content.afterImport()

        assertEquals(ReminderEntry(mark = monday(9, 30)), tablet.book.entryOf(pills.id))
    }

    @Test
    fun aPageThatRolledBackAndAChangeMadeHereSinceAreNotFollowed() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val gym = checkNotNull(tablet.repository.add("Gym", gym()))
        val own = ReminderEntry(mark = monday(8), snoozeMillis = 11L)
        tablet.book.update(listOf(pills.id, gym.id)) { _, _ -> own }
        val storedPills = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        val storedGym = checkNotNull(tablet.database.reminders().find(gym.id)).copy(changeNumber = 0)

        // A page that fails after it took a new time for Pills: the whole page rolls back.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                tablet.database.withWriteTransaction {
                    tablet.content.take(checkNotNull(tablet.content.read(1, RemindersBackupCodec.encode(storedPills.copy(
                        record = storedPills.record.copy(updatedAt = storedPills.record.updatedAt + 1),
                        minuteOfDay = 10 * 60,
                    ))))) { _, _ -> 0 }
                    error("the disk is full")
                }
            }
        }
        // A new time for Gym is taken; then the user gives Gym another time here, before the step after the fetch.
        tablet.takeOne(storedGym.copy(record = storedGym.record.copy(updatedAt = storedGym.record.updatedAt + 1), minuteOfDay = 20 * 60))
        clock.setTo(monday(9, 0, 20))
        tablet.repository.change(gym.id, "Gym", gym().copy(minuteOfDay = 19 * 60))
        val afterTheEdit = tablet.book.entryOf(gym.id)
        tablet.changes.clear()

        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the page rolled back: Pills keeps its entry", own, tablet.book.entryOf(pills.id))
        assertEquals("the edit here already moved Gym's entry", afterTheEdit, tablet.book.entryOf(gym.id))
        assertEquals("the notifications still follow", listOf(ReminderChange(ReminderChange.Kind.SYNCED, emptyList())), tablet.changes)
    }

    @Test
    fun aPageThatRolledBackAfterTwoVersionsThatEndAtTheStoredTimeIsNotFollowed() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val own = ReminderEntry(mark = monday(8), snoozeMillis = 11L)
        tablet.book.update(pills.id) { own }
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        val newTime = stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60)
        val backAgain = newTime.copy(record = newTime.record.copy(updatedAt = newTime.record.updatedAt + 1), minuteOfDay = stored.minuteOfDay)

        // One page brings a new time, then the old time again, and then fails: it rolls back, and the phone keeps the first version.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                tablet.database.withWriteTransaction {
                    listOf(newTime, backAgain).forEach { row ->
                        tablet.content.take(checkNotNull(tablet.content.read(1, RemindersBackupCodec.encode(row)))) { _, _ -> 0 }
                    }
                    error("the disk is full")
                }
            }
        }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("nothing of the page was written, so the entry stays", own, tablet.book.entryOf(pills.id))
    }

    @Test
    fun aStepAfterAPageThatCannotReadTheDatabaseKeepsWhatCameForTheStepAfterTheLastPage() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        tablet.book.update(pills.id) { ReminderEntry(mark = monday(8), snoozeMillis = 11L) }
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        tablet.takeOne(stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60))

        // The database refuses the read of the step after the page: the step does nothing, and fails nothing.
        tablet.afterFetch = { _, _, _ -> throw SQLException("cannot read") }
        tablet.content.afterPage()
        assertEquals(ReminderEntry(mark = monday(8), snoozeMillis = 11L), tablet.book.entryOf(pills.id))

        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()
        assertEquals("the step after the last page follows what came", ReminderEntry(mark = monday(9, 5)), tablet.book.entryOf(pills.id))
    }

    @Test
    fun anEditHereThatEndsAtTheTimeThatCameStillStopsTheStep() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        val came = stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60)
        tablet.takeOne(came)

        // Before the step, the user moves Pills to 11:00 here, then back to 10:00, and snoozes it: the entry is the user's now.
        clock.setTo(monday(9, 0, 20))
        tablet.repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY.minusDays(1), 11))
        tablet.repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY.minusDays(1), 10))
        tablet.book.update(pills.id) { it.copy(snoozeMillis = 11L) }
        val ownEntry = tablet.book.entryOf(pills.id)
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()

        assertEquals("the step leaves the entry that the edits made", ownEntry, tablet.book.entryOf(pills.id))
    }

    @Test
    fun aWriteOfThePhonesOwnAfterAPageIsHandedOnKeepsItsEntries() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        tablet.takeOne(stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60))
        // Sync has handed on what it kept, and waits for the lock of the entries. Meanwhile the user deletes Pills, taps
        // Undo, and snoozes it. Pills is stored as it came again.
        tablet.afterFetch = { taken, stillKept, written ->
            clock.setTo(monday(9, 5))
            tablet.repository.bringBack(tablet.repository.delete(listOf(pills.id)).map { it.id })
            tablet.book.update(pills.id) { it.copy(snoozeMillis = 11L) }
            clock.setTo(monday(9, 30))
            tablet.repository.afterSync(taken, stillKept = stillKept, written = written)
        }

        tablet.content.afterImport()

        assertEquals("the entries of Undo, and the snooze", ReminderEntry(mark = monday(9, 5), snoozeMillis = 11L), tablet.book.entryOf(pills.id))
    }

    @Test
    fun aStepAfterAPageNeverThrowsForTheCommittedPage() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        tablet.takeOne(stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60))

        // A failure that is not the database's, as when a notification cannot be taken away.
        tablet.afterFetch = { _, _, _ -> error("the notification shade failed") }
        tablet.content.afterPage()

        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        clock.setTo(monday(9, 5))
        tablet.content.afterImport()
        assertEquals("what came before the failure is still followed", ReminderEntry(mark = monday(9, 5)), tablet.book.entryOf(pills.id))
    }

    @Test
    fun aStepWhoseNotificationsFailIsNotDoneAgainOverALaterSnooze() = runBlocking<Unit> {
        val tablet = phone("tablet")
        val pills = checkNotNull(tablet.repository.add("Pills", pills()))
        val stored = checkNotNull(tablet.database.reminders().find(pills.id)).copy(changeNumber = 0)
        tablet.takeOne(stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), minuteOfDay = 10 * 60))
        // The entries are written, then what lets the notifications follow fails.
        tablet.afterFetch = { taken, stillKept, written ->
            tablet.repository.afterSync(taken, stillKept = stillKept, written = written)
            error("stopped")
        }
        clock.setTo(monday(9, 5))
        assertThrows(IllegalStateException::class.java) { runBlocking { tablet.content.afterImport() } }
        assertEquals(ReminderEntry(mark = monday(9, 5)), tablet.book.entryOf(pills.id))

        // A snooze is set in between. The next step after a fetch does not count the reminder from now again.
        tablet.afterFetch = { taken, stillKept, written -> tablet.repository.afterSync(taken, stillKept = stillKept, written = written) }
        tablet.book.update(pills.id) { it.copy(snoozeMillis = 11L) }
        clock.setTo(monday(9, 30))
        tablet.content.afterImport()
        assertEquals(ReminderEntry(mark = monday(9, 5), snoozeMillis = 11L), tablet.book.entryOf(pills.id))
    }

    @Test
    fun theChangesComeLowestChangeNumberFirst() = runBlocking {
        val phone = phone("phone")
        val first = checkNotNull(phone.repository.add("Pills", pills()))
        val last = checkNotNull(phone.repository.add("Gym", gym()))

        val all = phone.content.changesSince(0, 100)
        assertEquals(listOf(1L, 2L), all.map { it.changeNumber })
        assertEquals(listOf(first.id, last.id), all.map { it.id })
        assertEquals(listOf(2L), phone.content.changesSince(1, 2).map { it.changeNumber })
        assertEquals(first.id, phone.content.find(first.id)?.id)
        assertEquals(1L, phone.content.find(first.id)?.changeNumber)
        assertNull(phone.content.find("33333333-3333-4333-8333-000000000001"))
        assertFalse("Reminders wipes nothing", phone.content.wipes)
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() {
        val phone = phone("phone")
        val fields = RecordFields("33333333-3333-4333-8333-000000000002", 100, 100, null)
        val title = "Pills".toByteArray()
        val reminder = { repeat: Int, minute: Int ->
            BackupRecord(
                "reminder",
                fields,
                ByteBuffer.allocate(12 + title.size).put(repeat.toByte()).put(0).putInt(20_400).putInt(minute).putShort(title.size.toShort()).put(title).array(),
            )
        }
        assertEquals(fields.id, phone.content.read(1, reminder(1, 540))?.id)
        assertNull("a time outside the day", phone.content.read(1, reminder(1, 1_440)))
        assertNull("a repeat this version does not know", phone.content.read(1, reminder(5, 540)))
        assertNull("another data version", phone.content.read(2, reminder(1, 540)))
        assertNull("another type", phone.content.read(1, BackupRecord("task", fields, reminder(1, 540).content)))
        assertNull("another length", phone.content.read(1, BackupRecord("reminder", fields, ByteArray(11))))
        assertNull("a time no record holds", phone.content.read(1, BackupRecord("reminder", fields.copy(updatedAt = -1), reminder(1, 540).content)))
        val version1 = fields.copy(id = "0f8fad5b-d9cb-169f-a165-70867728950e")
        assertNull("an ID that is not a version 4 UUID", phone.content.read(1, BackupRecord("reminder", version1, reminder(1, 540).content)))
    }
}
