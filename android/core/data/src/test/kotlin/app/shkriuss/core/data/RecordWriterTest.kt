package app.shkriuss.core.data

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.data.sample.SampleTag
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Checks that [RecordWriter] stamps every write, gives every write a new
 * change number, only marks deletes, and writes in transactions on the
 * system SQLite driver.
 */
@RunWith(RobolectricTestRunner::class)
class RecordWriterTest {
    private val clock = TestClock()
    private val ids = TestIdSource()
    private lateinit var database: SampleDatabase
    private lateinit var notes: RecordWriter<SampleNote>
    private lateinit var tags: RecordWriter<SampleTag>

    @Before
    fun openDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
        notes = RecordWriter(database, database.notes(), clock, ids)
        tags = RecordWriter(database, database.tags(), clock, ids)
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun createGivesANewIdBothTimesAndTheFirstChangeNumber() = runBlocking {
        val note = createNote("Milk")

        val expected = RecordFields(
            id = TestIdSource.idNumber(1),
            createdAt = clock.nowMillis,
            updatedAt = clock.nowMillis,
            deletedAt = null,
        )
        assertEquals(expected, note.record)
        assertEquals(1L, note.changeNumber)
        assertEquals(note, database.notes().find(note.record.id))
    }

    @Test
    fun createIgnoresRecordFieldsAndChangeNumberSetByTheCaller() = runBlocking {
        val note = notes.create { fields, _ ->
            SampleNote(fields.copy(id = "chosen", createdAt = 1, deletedAt = 2), changeNumber = 99, title = "Milk", pinned = false)
        }

        assertEquals(TestIdSource.idNumber(1), note.record.id)
        assertEquals(clock.nowMillis, note.record.createdAt)
        assertNull(note.record.deletedAt)
        assertEquals(1L, note.changeNumber)
        assertEquals(listOf(note), database.notes().all())
    }

    @Test
    fun updateMovesUpdatedAtAndTheChangeNumberAndKeepsIdAndCreatedAt() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(5_000)

        val updated = notes.update(note.record.id) { it.copy(title = "Oat milk") }

        assertEquals("Oat milk", updated?.title)
        assertEquals(note.record.copy(updatedAt = clock.nowMillis), updated?.record)
        assertEquals(2L, updated?.changeNumber)
        assertEquals(updated, database.notes().find(note.record.id))
    }

    @Test
    fun updateIgnoresChangesToRecordFieldsAndChangeNumber() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(1_000)

        val updated = notes.update(note.record.id) { current ->
            current.copy(record = current.record.copy(createdAt = 0, deletedAt = 7), changeNumber = 50, pinned = true)
        }

        assertEquals(note.record.copy(updatedAt = clock.nowMillis), updated?.record)
        assertEquals(2L, updated?.changeNumber)
        assertEquals(true, updated?.pinned)
    }

    @Test
    fun updateThatChangesNothingWritesNothing() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(1_000)

        val updated = notes.update(note.record.id) { it.copy(title = "Milk") }

        assertEquals(note, updated)
        assertEquals(note, database.notes().find(note.record.id))
        assertEquals("The unused write took no change number", 2L, createNote("Bread").changeNumber)
    }

    @Test
    fun updatedAtMovesForwardWhenTheClockIsSetBack() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(-60_000)

        val updated = notes.update(note.record.id) { it.copy(title = "Oat milk") }
        val deleted = notes.markDeleted(note.record.id)

        assertEquals(note.record.updatedAt + 1, updated?.record?.updatedAt)
        assertEquals(note.record.updatedAt + 2, deleted?.record?.updatedAt)
    }

    @Test
    fun markDeletedKeepsTheRowAndSetsDeletedAt() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(2_000)

        val deleted = notes.markDeleted(note.record.id)

        val expected = note.copy(
            record = note.record.copy(updatedAt = clock.nowMillis, deletedAt = clock.nowMillis),
            changeNumber = 2,
        )
        assertEquals(expected, deleted)
        assertEquals(listOf(expected), database.notes().all())
        assertEquals(emptyList<SampleNote>(), database.notes().live())
    }

    @Test
    fun aDeletedRecordIsNotChangedOrDeletedAgain() = runBlocking {
        val note = createNote("Milk")
        val deleted = notes.markDeleted(note.record.id)
        clock.advanceBy(1_000)

        assertNull(notes.update(note.record.id) { it.copy(title = "Oat milk") })
        assertNull(notes.markDeleted(note.record.id))
        assertEquals(deleted, database.notes().find(note.record.id))
    }

    @Test
    fun restoreBringsBackADeletedRecordWithANewChangeNumber() = runBlocking {
        val note = createNote("Milk")
        notes.markDeleted(note.record.id)
        clock.advanceBy(3_000)

        val restored = notes.restore(note.record.id)

        assertEquals(note.copy(record = note.record.copy(updatedAt = clock.nowMillis), changeNumber = 3), restored)
        assertEquals(listOf(restored), database.notes().live())
        assertNull("A record that is not deleted is not restored", notes.restore(note.record.id))
    }

    @Test
    fun aWriteGivenATimeItMustNotBeBeforeTakesThatTimeWhenItIsLater() = runBlocking {
        val note = createNote("Milk")
        val tag = tags.create { fields, number -> SampleTag(fields, number, name = "Shop") }
        val later = clock.nowMillis + 5_000
        notes.markDeleted(note.record.id)

        val updated = tags.update(tag.record.id, notBefore = later) { it.copy(name = "Market") }
        val restored = notes.restore(note.record.id, notBefore = later)

        assertEquals(later, updated?.record?.updatedAt)
        assertEquals(later, restored?.record?.updatedAt)
    }

    @Test
    fun aTimeItMustNotBeBeforeThatIsEarlierChangesNothing() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(2_000)

        val updated = notes.update(note.record.id, notBefore = note.record.updatedAt - 1) { it.copy(title = "Oat milk") }
        clock.advanceBy(-60_000)
        val again = notes.update(note.record.id, notBefore = 0) { it.copy(title = "Milk") }

        assertEquals(clock.nowMillis + 60_000, updated?.record?.updatedAt)
        assertEquals("It still moves forward when the clock is set back", clock.nowMillis + 60_001, again?.record?.updatedAt)
    }

    @Test
    fun aCreateOrARestoreGivenTheTimeOfAnotherRecordWritesExactlyThatTime() = runBlocking {
        val note = createNote("Milk")
        notes.markDeleted(note.record.id)
        val other = clock.nowMillis + 7_000
        val earlier = clock.nowMillis - 7_000
        val reserved = notes.reserveId()
        val alsoReserved = notes.reserveId()

        val restored = notes.restore(note.record.id, at = other)
        val created = notes.create(reserved, at = other) { fields, number -> SampleNote(fields, number, title = "File", pinned = false) }
        val older = notes.create(alsoReserved, at = earlier) { fields, number -> SampleNote(fields, number, title = "Old", pinned = false) }

        assertEquals(RecordFields(note.record.id, note.record.createdAt, other, null), restored?.record)
        assertEquals(RecordFields(reserved, other, other, null), created.record)
        assertEquals("not the clock's: earlier is kept too", RecordFields(alsoReserved, earlier, earlier, null), older.record)
    }

    @Test
    fun aRestoreAtATimeThatIsNotLaterThanTheRecordsLastIsRefused() = runBlocking {
        val note = createNote("Milk")
        val deleted = checkNotNull(notes.markDeleted(note.record.id))

        assertThrows(IllegalArgumentException::class.java) { runBlocking { notes.restore(note.record.id, at = deleted.record.updatedAt) } }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.restore(note.record.id, notBefore = deleted.record.updatedAt, at = deleted.record.updatedAt + 1) }
        }
        assertEquals(listOf(deleted), database.notes().all())
    }

    @Test
    fun aDeleteGivenATimeItMustNotBeBeforeOrTheTimeOfAnotherRecordWritesThatTime() = runBlocking {
        val note = createNote("Milk")
        val tag = tags.create { fields, number -> SampleTag(fields, number, name = "Shop") }
        val later = clock.nowMillis + 5_000

        val deletedNote = notes.markDeleted(note.record.id, notBefore = later)
        val deletedTag = tags.markDeleted(tag.record.id, at = later)

        assertEquals(RecordFields(note.record.id, note.record.createdAt, later, later), deletedNote?.record)
        assertEquals("not the clock's", RecordFields(tag.record.id, tag.record.createdAt, later, later), deletedTag?.record)
    }

    @Test
    fun aDeleteAtATimeThatIsNotLaterThanTheRecordsLastIsRefused() = runBlocking {
        val note = createNote("Milk")
        val last = note.record.updatedAt

        assertThrows(IllegalArgumentException::class.java) { runBlocking { notes.markDeleted(note.record.id, at = last) } }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.markDeleted(note.record.id, notBefore = last, at = last + 1) }
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { notes.markDeleted(note.record.id, at = -1) } }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.markDeleted(note.record.id, notBefore = RecordTimes.LAST_MILLIS + 1) }
        }
        assertEquals(listOf(note), database.notes().all())
    }

    @Test
    fun aRecordAtTheLastTimeIsDeletedAtThatTime() = runBlocking {
        clock.nowMillis = RecordTimes.LAST_MILLIS
        val note = createNote("Milk")

        val deleted = notes.markDeleted(note.record.id, at = RecordTimes.LAST_MILLIS)

        assertEquals(RecordTimes.LAST_MILLIS, deleted?.record?.updatedAt)
        assertEquals(RecordTimes.LAST_MILLIS, deleted?.record?.deletedAt)
    }

    @Test
    fun aRecordAtTheLastTimeIsRestoredAtThatTime() = runBlocking {
        val note = createNote("Milk")
        clock.nowMillis = RecordTimes.LAST_MILLIS
        checkNotNull(notes.markDeleted(note.record.id))

        val restored = notes.restore(note.record.id, at = RecordTimes.LAST_MILLIS)

        assertEquals(RecordTimes.LAST_MILLIS, restored?.record?.updatedAt)
        assertNull(restored?.record?.deletedAt)
    }

    @Test
    fun aTimeOutsideTheTimesARecordCanHoldIsRefusedAndWritesNothing() = runBlocking {
        val note = createNote("Milk")
        val reserved = notes.reserveId()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.update(note.record.id, notBefore = -1) { it.copy(title = "Oat milk") } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.restore(note.record.id, notBefore = RecordTimes.LAST_MILLIS + 1) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.create(reserved, at = -1) { fields, number -> SampleNote(fields, number, title = "File", pinned = false) } }
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { notes.restore(note.record.id, at = -1) } }

        assertEquals(listOf(note), database.notes().all())
    }

    @Test
    fun aMissingRecordGivesNull() = runBlocking {
        assertNull(notes.update("missing") { it.copy(title = "Milk") })
        assertNull(notes.markDeleted("missing"))
        assertNull(notes.restore("missing"))
    }

    @Test
    fun changeNumbersGoUpAcrossEveryTableOfTheDatabase() = runBlocking {
        val note = createNote("Milk")
        val tag = tags.create { fields, number -> SampleTag(fields, number, name = "Shopping") }
        val updatedNote = notes.update(note.record.id) { it.copy(title = "Oat milk") }!!
        val deletedTag = tags.markDeleted(tag.record.id)!!

        val numbers = listOf(note.changeNumber, tag.changeNumber, updatedNote.changeNumber, deletedTag.changeNumber)

        assertEquals(listOf(1L, 2L, 3L, 4L), numbers)
    }

    @Test
    fun aChangeNumberIsNeverUsedAgainAfterRecordsArePurged() = runBlocking {
        val kept = createNote("Kept")
        val purged = List(2) { index -> createNote("Purged $index") }
        purged.forEach { notes.markDeleted(it.record.id) }
        // What a future purge would do: remove deleted rows for good.
        database.useWriterConnection { it.executeSQL("DELETE FROM sample_note WHERE deletedAt IS NOT NULL") }

        val next = createNote("Next")

        assertEquals(listOf(kept, next), database.notes().all())
        assertEquals("1 to 3 for the creates, 4 and 5 for the deletes", 6L, next.changeNumber)
    }

    @Test
    fun writesInsideAFailedTransactionAreRolledBackWithTheirChangeNumbers() = runBlocking {
        val kept = createNote("Kept")

        val failure = runCatching {
            database.withWriteTransaction {
                createNote("Rolled back")
                notes.markDeleted(kept.record.id)
                error("Stop the transaction")
            }
        }

        assertTrue(failure.isFailure)
        assertEquals(listOf(kept), database.notes().all())
        assertEquals("Numbers of writes that never happened are free", 2L, createNote("Next").changeNumber)
    }

    @Test
    fun takeFromBackupStoresARecordThatIsNotStoredWithItsOwnFieldsAndANewChangeNumber() = runBlocking {
        createNote("Already here")
        val fields = RecordFields(id = TestIdSource.idNumber(77), createdAt = 1_000, updatedAt = 2_000, deletedAt = null)
        val fromBackup = SampleNote(fields, changeNumber = 999, title = "From the backup", pinned = true)

        val take = notes.takeFromBackup(fromBackup)

        assertEquals(BackupTake.TAKEN, take)
        val stored = database.notes().find(fields.id)
        assertEquals("the fields are the ones of the backup, not now", fields, stored?.record)
        assertEquals("the change number is the next one, not the one that came along", 2L, stored?.changeNumber)
        assertEquals(fromBackup.copy(changeNumber = 2), stored)
    }

    @Test
    fun takeFromBackupReplacesAStoredRecordThatIsOlder() = runBlocking {
        val note = createNote("Milk")
        val newer = note.record.copy(createdAt = note.record.createdAt - 10, updatedAt = note.record.updatedAt + 5_000)
        val fromBackup = SampleNote(newer, changeNumber = 0, title = "Oat milk", pinned = true)

        val take = notes.takeFromBackup(fromBackup)

        assertEquals(BackupTake.TAKEN, take)
        assertEquals(listOf(fromBackup.copy(changeNumber = 2)), database.notes().all())
    }

    @Test
    fun takeFromBackupWritesNothingWhenTheStoredRecordIsAsNewOrNewer() = runBlocking {
        val note = createNote("Milk")
        val same = SampleNote(note.record, changeNumber = 0, title = "Other words, same time", pinned = true)
        val older = SampleNote(note.record.copy(updatedAt = note.record.updatedAt - 1), changeNumber = 0, title = "Older", pinned = true)

        assertEquals(BackupTake.SAME, notes.takeFromBackup(same))
        assertEquals(BackupTake.STORED_IS_NEWER, notes.takeFromBackup(older))

        assertEquals(listOf(note), database.notes().all())
        assertEquals("no change number was taken", 2L, createNote("Bread").changeNumber)
    }

    @Test
    fun takeFromBackupTreatsADeletionAsAnEditLikeAnyOther() = runBlocking {
        val deletedLater = createNote("Deleted after the backup")
        val deletedInBackup = createNote("Deleted in the backup")
        val before = deletedLater.record
        clock.advanceBy(10_000)
        val stillDeleted = notes.markDeleted(deletedLater.record.id)

        // The backup holds the first note as it was before its deletion, and the second one deleted later still.
        val live = SampleNote(before, changeNumber = 0, title = "Deleted after the backup", pinned = false)
        val newerDeletion = deletedInBackup.record.copy(updatedAt = clock.nowMillis + 1, deletedAt = clock.nowMillis + 1)
        val deleted = SampleNote(newerDeletion, changeNumber = 0, title = "Deleted in the backup", pinned = false)

        assertEquals("a restore cannot undo a later deletion", BackupTake.STORED_IS_NEWER, notes.takeFromBackup(live))
        assertEquals(BackupTake.TAKEN, notes.takeFromBackup(deleted))

        assertEquals(stillDeleted, database.notes().find(deletedLater.record.id))
        assertEquals(newerDeletion, database.notes().find(deletedInBackup.record.id)?.record)
        assertEquals(emptyList<SampleNote>(), database.notes().live())
    }

    @Test
    fun takingTheSameRecordsTwiceWritesNothingTheSecondTime() = runBlocking {
        val records = List(3) { index ->
            val fields = RecordFields(TestIdSource.idNumber(50L + index), createdAt = 1_000, updatedAt = 2_000, deletedAt = null)
            SampleNote(fields, changeNumber = 0, title = "Note $index", pinned = false)
        }

        val first = records.map { notes.takeFromBackup(it) }
        val stored = database.notes().all()
        val second = records.map { notes.takeFromBackup(it) }

        assertEquals(List(3) { BackupTake.TAKEN }, first)
        assertEquals(List(3) { BackupTake.SAME }, second)
        assertEquals(stored, database.notes().all())
        assertEquals(listOf(1L, 2L, 3L), stored.map { it.changeNumber })
    }

    @Test
    fun recordsTakenInOneTransactionRollBackTogether() = runBlocking {
        val kept = createNote("Kept")
        val fields = RecordFields(TestIdSource.idNumber(60), createdAt = 1_000, updatedAt = 2_000, deletedAt = null)
        val newer = kept.record.copy(updatedAt = kept.record.updatedAt + 1)

        val failure = runCatching {
            database.withWriteTransaction {
                notes.takeFromBackup(SampleNote(fields, changeNumber = 0, title = "New", pinned = false))
                notes.takeFromBackup(SampleNote(newer, changeNumber = 0, title = "Replaced", pinned = false))
                error("Stop the transaction")
            }
        }

        assertTrue(failure.isFailure)
        assertEquals(listOf(kept), database.notes().all())
        assertEquals("the numbers of writes that never happened are free", 2L, createNote("Next").changeNumber)
    }

    @Test
    fun takeFromBackupRefusesATimeThatNoRecordCanHoldAndWritesNothing() = runBlocking {
        val id = TestIdSource.idNumber(50)
        val wrong = listOf(
            RecordFields(id, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = RecordTimes.LAST_MILLIS + 1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = -1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = Long.MAX_VALUE, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = -1),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = RecordTimes.LAST_MILLIS + 1),
        )

        wrong.forEach { fields ->
            assertFalse(fields.toString(), fields.timesAreWithinLimits)
            assertThrows(fields.toString(), IllegalArgumentException::class.java) {
                runBlocking { notes.takeFromBackup(SampleNote(fields, changeNumber = 0, title = "Milk", pinned = false)) }
            }
        }

        assertEquals(emptyList<SampleNote>(), database.notes().all())
    }

    @Test
    fun takeFromBackupTakesTheFirstAndTheLastTimeARecordCanHold() = runBlocking {
        val first = RecordFields(TestIdSource.idNumber(50), createdAt = 0, updatedAt = 0, deletedAt = 0)
        val last = RecordTimes.LAST_MILLIS
        val latest = RecordFields(TestIdSource.idNumber(51), createdAt = last, updatedAt = last, deletedAt = last)

        assertEquals(BackupTake.TAKEN, notes.takeFromBackup(SampleNote(first, changeNumber = 0, title = "Milk", pinned = false)))
        assertEquals(BackupTake.TAKEN, notes.takeFromBackup(SampleNote(latest, changeNumber = 0, title = "Bread", pinned = false)))

        assertEquals("9999-12-31T23:59:59.999Z", java.time.Instant.ofEpochMilli(last).toString())
    }

    @Test
    fun aClockBefore1970OrPastTheYear9999StampsTheNearestTimeARecordCanHoldSoABackupTakesTheRecords() = runBlocking {
        val last = RecordTimes.LAST_MILLIS
        clock.nowMillis = -1
        val early = createNote("Milk")
        clock.nowMillis = last + 1
        val late = createNote("Bread")
        val copy = checkNotNull(notes.createCopy(early.record.id))
        clock.nowMillis = Long.MAX_VALUE
        val latest = createNote("Tea")

        assertEquals(RecordFields(early.record.id, createdAt = 0, updatedAt = 0, deletedAt = null), early.record)
        assertEquals(RecordFields(late.record.id, createdAt = last, updatedAt = last, deletedAt = null), late.record)
        assertEquals("the copy keeps createdAt", RecordFields(copy.record.id, createdAt = 0, updatedAt = last, deletedAt = null), copy.record)
        assertEquals(RecordFields(latest.record.id, createdAt = last, updatedAt = last, deletedAt = null), latest.record)

        // A restore on another phone takes every one of them.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val other = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
        try {
            val restore = RecordWriter(other, other.notes(), clock, ids)
            listOf(early, late, copy, latest).forEach { assertEquals(it.toString(), BackupTake.TAKEN, restore.takeFromBackup(it)) }
        } finally {
            other.close()
        }
    }

    @Test
    fun updatedAtStopsAtTheLastTimeARecordCanHoldSoADeletionStaysTheNewestEdit() = runBlocking {
        val last = RecordTimes.LAST_MILLIS
        val fromBackup = SampleNote(
            RecordFields(TestIdSource.idNumber(50), createdAt = 1_000, updatedAt = last, deletedAt = null),
            changeNumber = 0,
            title = "Milk",
            pinned = false,
        )
        notes.takeFromBackup(fromBackup)

        val changed = notes.update(fromBackup.record.id) { it.copy(title = "Bread") }
        val deleted = notes.markDeleted(fromBackup.record.id)

        assertEquals(last, changed?.record?.updatedAt)
        assertEquals(RecordFields(fromBackup.record.id, createdAt = 1_000, updatedAt = last, deletedAt = last), deleted?.record)
        assertEquals("the same backup again does not bring it back", BackupTake.SAME, notes.takeFromBackup(fromBackup))
        assertTrue(database.notes().find(fromBackup.record.id)!!.record.isDeleted)
    }

    @Test
    fun aStoredTimeAtTheEndOfA64BitNumberNeverMovesBack() = runBlocking {
        val stored = createNote("Milk")
        // What an older restore could have left. No write of RecordWriter stores such a time.
        database.useWriterConnection {
            it.executeSQL("UPDATE sample_note SET updatedAt = ${Long.MAX_VALUE} WHERE id = '${stored.record.id}'")
        }

        val changed = notes.update(stored.record.id) { it.copy(title = "Bread") }
        val deleted = notes.markDeleted(stored.record.id)

        assertEquals(Long.MAX_VALUE, changed?.record?.updatedAt)
        assertEquals(Long.MAX_VALUE, deleted?.record?.updatedAt)
        assertEquals(Long.MAX_VALUE, deleted?.record?.deletedAt)
    }

    @Test
    fun repairHoldsTimesThatAnOlderVersionStoredOutsideTheLimitsSoABackupTakesTheRecords() = runBlocking {
        val last = RecordTimes.LAST_MILLIS
        val early = createNote("Milk")
        val late = createNote("Bread")
        notes.markDeleted(late.record.id)
        // What an older version could store while the clock was before 1970 or past the year 9999.
        database.useWriterConnection {
            it.executeSQL("UPDATE sample_note SET createdAt = -5, updatedAt = -1 WHERE id = '${early.record.id}'")
            it.executeSQL(
                "UPDATE sample_note SET createdAt = ${last + 1}, updatedAt = ${Long.MAX_VALUE}, deletedAt = ${Long.MAX_VALUE}" +
                    " WHERE id = '${late.record.id}'",
            )
        }

        clock.advanceBy(60_000)
        val now = clock.nowMillis

        val heldEarly = checkNotNull(notes.repair(early.record.id))
        val heldLate = checkNotNull(notes.repair(late.record.id) { it.copy(title = "") })

        assertEquals(RecordFields(early.record.id, createdAt = 0, updatedAt = 0, deletedAt = null), heldEarly.record)
        assertEquals("a time past the year 9999 becomes now", RecordFields(late.record.id, createdAt = now, updatedAt = now, deletedAt = now), heldLate.record)
        assertEquals("Milk", heldEarly.title)
        assertEquals("repaired changes the content", "", heldLate.title)
        assertEquals("a new change number, so sync sends it", listOf(4L, 5L), listOf(heldEarly.changeNumber, heldLate.changeNumber))
        assertEquals(listOf(heldEarly, heldLate), database.notes().all().sortedBy { it.changeNumber })

        // A restore on another phone takes both of them.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val other = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
        try {
            val restore = RecordWriter(other, other.notes(), clock, ids)
            listOf(heldEarly, heldLate).forEach { assertEquals(it.toString(), BackupTake.TAKEN, restore.takeFromBackup(it)) }
        } finally {
            other.close()
        }
    }

    @Test
    fun repairKeepsTheTimesWithinTheLimitsAndTheirOrder() = runBlocking {
        val last = RecordTimes.LAST_MILLIS
        val now = clock.nowMillis
        val noteIds = (1..5).map { createNote("Note $it").record.id }
        suspend fun store(id: String, createdAt: Long, updatedAt: Long, deletedAt: Long?) = database.useWriterConnection {
            it.executeSQL("UPDATE sample_note SET createdAt = $createdAt, updatedAt = $updatedAt, deletedAt = ${deletedAt ?: "NULL"} WHERE id = '$id'")
        }
        // Created while the clock was ahead of now, then changed past the year 9999.
        store(noteIds[0], createdAt = now + 50_000, updatedAt = last + 1, deletedAt = null)
        // Only createdAt, or only deletedAt, past the year 9999: each stays at or before updatedAt.
        store(noteIds[1], createdAt = last + 1, updatedAt = now - 10_000, deletedAt = null)
        store(noteIds[2], createdAt = now - 20_000, updatedAt = now - 10_000, deletedAt = last + 1)
        // Before 1970, and past the year 9999.
        store(noteIds[3], createdAt = -1, updatedAt = last + 1, deletedAt = last + 1)
        store(noteIds[4], createdAt = -1, updatedAt = last + 1, deletedAt = null)

        val repaired = noteIds.take(4).map { checkNotNull(notes.repair(it)).record }
        val given = checkNotNull(notes.repair(noteIds[4], at = now + 7)).record

        assertEquals(RecordFields(noteIds[0], createdAt = now + 50_000, updatedAt = now + 50_000, deletedAt = null), repaired[0])
        assertEquals(RecordFields(noteIds[1], createdAt = now - 10_000, updatedAt = now - 10_000, deletedAt = null), repaired[1])
        assertEquals(RecordFields(noteIds[2], createdAt = now - 20_000, updatedAt = now - 10_000, deletedAt = now - 10_000), repaired[2])
        assertEquals(RecordFields(noteIds[3], createdAt = 0, updatedAt = now, deletedAt = now), repaired[3])
        assertEquals("the time it is given", RecordFields(noteIds[4], createdAt = 0, updatedAt = now + 7, deletedAt = null), given)
    }

    @Test
    fun aRecordRepairedFromPastTheYear9999CanBeChangedAndDeletedLater() = runBlocking {
        val last = RecordTimes.LAST_MILLIS
        val note = createNote("Milk")
        database.useWriterConnection {
            it.executeSQL("UPDATE sample_note SET createdAt = ${last + 1}, updatedAt = ${last + 1} WHERE id = '${note.record.id}'")
        }
        // The repair runs while the clock is past the year 9999 too, or is given such a time: it holds it to the limits.
        clock.nowMillis = Long.MAX_VALUE
        assertEquals(last, notes.repair(note.record.id)?.record?.updatedAt)
        clock.nowMillis = 1_000_000
        suspend fun storedPastTheLimits() = database.useWriterConnection {
            it.executeSQL("UPDATE sample_note SET createdAt = ${last + 1}, updatedAt = ${last + 1} WHERE id = '${note.record.id}'")
        }
        storedPastTheLimits()
        assertEquals(last, notes.repair(note.record.id, at = Long.MAX_VALUE)?.record?.updatedAt)

        storedPastTheLimits()
        val repaired = checkNotNull(notes.repair(note.record.id))
        clock.advanceBy(1_000)
        val changed = checkNotNull(notes.update(note.record.id) { it.copy(title = "Bread") })
        clock.advanceBy(1_000)
        val deleted = checkNotNull(notes.markDeleted(note.record.id))

        assertEquals(1_000_000L, repaired.record.updatedAt)
        assertEquals("a later edit moves it forward", 1_001_000L, changed.record.updatedAt)
        assertEquals("a later delete too", 1_002_000L, deleted.record.deletedAt)
    }

    @Test
    fun repairWritesNothingForARecordWithinTheLimitsUnlessRepairedChangesIt() = runBlocking {
        val note = createNote("Milk")

        assertNull(notes.repair(note.record.id))
        assertNull("repaired gave it back as it was", notes.repair(note.record.id) { it.copy() })
        assertNull("no such record", notes.repair("missing"))
        assertNull("a change only to the times and the change number changes nothing", notes.repair(note.record.id) {
            it.copy(record = it.record.copy(createdAt = 7, updatedAt = 8), changeNumber = 99)
        })
        assertEquals(note, database.notes().find(note.record.id))

        val changed = notes.repair(note.record.id) {
            it.copy(record = it.record.copy(createdAt = 7, updatedAt = 8), changeNumber = 99, title = "Bread")
        }

        assertEquals("the times and the change number are not repaired's", note.record, changed?.record)
        assertEquals("Bread", changed?.title)
        assertEquals(2L, changed?.changeNumber)
    }

    @Test
    fun wipeClearsTheContentOfADeletedRecordAndKeepsAllFourRecordFields() = runBlocking {
        val note = createNote("Diary", pinned = true)
        clock.advanceBy(1_000)
        val deleted = checkNotNull(notes.markDeleted(note.record.id))
        clock.advanceBy(60_000)

        val wiped = notes.wipe(note.record.id) { it.copy(title = "", pinned = false) }

        assertEquals("", wiped?.title)
        assertEquals(false, wiped?.pinned)
        assertEquals("No time moved, updatedAt neither", deleted.record, wiped?.record)
        assertEquals(3L, wiped?.changeNumber)
        assertEquals(wiped, database.notes().find(note.record.id))
    }

    @Test
    fun wipeIgnoresChangesToRecordFieldsAndChangeNumber() = runBlocking {
        val note = createNote("Diary")
        val deleted = checkNotNull(notes.markDeleted(note.record.id))

        val wiped = notes.wipe(note.record.id) { current ->
            current.copy(record = current.record.copy(updatedAt = 1, deletedAt = null), changeNumber = 50, title = "")
        }

        assertEquals(deleted.record, wiped?.record)
        assertEquals(3L, wiped?.changeNumber)
    }

    @Test
    fun wipeWritesNothingForARecordThatIsMissingNotDeletedOrWipedAlready() = runBlocking {
        val shown = createNote("Shown")
        val gone = createNote("Gone")
        checkNotNull(notes.markDeleted(gone.record.id))
        val wiped = checkNotNull(notes.wipe(gone.record.id) { it.copy(title = "") })

        assertNull(notes.wipe("missing") { it.copy(title = "") })
        assertNull("A record that is not deleted keeps its content", notes.wipe(shown.record.id) { it.copy(title = "") })
        assertNull("Wiped already", notes.wipe(gone.record.id) { it.copy(title = "") })

        assertEquals(shown, database.notes().find(shown.record.id))
        assertEquals(wiped, database.notes().find(gone.record.id))
        assertEquals("The writes that did nothing took no change number", 5L, createNote("Next").changeNumber)
    }

    @Test
    fun aWipeDoesNotChangeWhichEditWinsInARestore() = runBlocking {
        val note = createNote("Diary")
        clock.advanceBy(1_000)
        val deleted = checkNotNull(notes.markDeleted(note.record.id))
        checkNotNull(notes.wipe(note.record.id) { it.copy(title = "") })

        assertEquals("The edit before the deletion is older", BackupTake.STORED_IS_NEWER, notes.takeFromBackup(note))
        assertEquals("The deletion itself is the same edit", BackupTake.SAME, notes.takeFromBackup(deleted))
        val later = note.copy(record = note.record.copy(updatedAt = deleted.record.updatedAt + 1), title = "Edited elsewhere")
        assertEquals("A later edit made elsewhere wins", BackupTake.TAKEN, notes.takeFromBackup(later))
        assertEquals("Edited elsewhere", database.notes().find(note.record.id)?.title)
    }

    @Test
    fun deleteAndWipeAtDeletesAndWipesWithTheTimeItIsGivenAndNotTheClock() = runBlocking {
        val note = createNote("Ticket", pinned = true)
        val at = note.record.updatedAt + 5_000
        clock.advanceBy(60_000)

        val written = notes.deleteAndWipeAt(note.record.id, at) { it.copy(title = "", pinned = false) }

        assertEquals(note.record.copy(updatedAt = at, deletedAt = at), written?.record)
        assertEquals("", written?.title)
        assertEquals(false, written?.pinned)
        assertEquals(2L, written?.changeNumber)
        assertEquals(written, database.notes().find(note.record.id))
    }

    @Test
    fun deleteAndWipeAtIgnoresChangesToRecordFieldsAndChangeNumber() = runBlocking {
        val note = createNote("Ticket")
        val at = note.record.updatedAt + 1

        val written = notes.deleteAndWipeAt(note.record.id, at) { current ->
            current.copy(record = current.record.copy(id = "other", createdAt = 7, updatedAt = 9, deletedAt = null), changeNumber = 50, title = "")
        }

        assertEquals(note.record.copy(updatedAt = at, deletedAt = at), written?.record)
        assertEquals(2L, written?.changeNumber)
    }

    @Test
    fun deleteAndWipeAtWritesNothingForAMissingDeletedOrNotOlderRecord() = runBlocking {
        val same = createNote("Same time")
        val gone = createNote("Gone")
        val deleted = checkNotNull(notes.markDeleted(gone.record.id))
        val at = same.record.updatedAt

        assertNull(notes.deleteAndWipeAt("missing", at + 1) { it.copy(title = "") })
        assertNull("Deleted already", notes.deleteAndWipeAt(gone.record.id, deleted.record.updatedAt + 1) { it.copy(title = "") })
        assertNull("The same time would lose the tie to the record that is not deleted", notes.deleteAndWipeAt(same.record.id, at) { it.copy(title = "") })
        assertNull("A later version stays", notes.deleteAndWipeAt(same.record.id, at - 1) { it.copy(title = "") })

        assertEquals(same, database.notes().find(same.record.id))
        assertEquals(deleted, database.notes().find(gone.record.id))
        assertEquals("The writes that did nothing took no change number", 4L, createNote("Next").changeNumber)
    }

    @Test
    fun deleteAndWipeAtRefusesATimeNoRecordCanHold() = runBlocking {
        val note = createNote("Ticket")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { notes.deleteAndWipeAt(note.record.id, RecordTimes.LAST_MILLIS + 1) { it.copy(title = "") } }
        }
        assertEquals(note, database.notes().find(note.record.id))
    }

    @Test
    fun twoDevicesThatDeleteAndWipeAtOneTimeWriteTheSameRecord() = runBlocking {
        // A second device: its own database and a clock far ahead. The write does not depend on either.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val otherDatabase = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
        try {
            val other = RecordWriter(otherDatabase, otherDatabase.notes(), TestClock(clock.nowMillis + 86_400_000), TestIdSource())
            val note = createNote("Ticket", pinned = true)
            other.takeFromSync(note) { _, _ -> 1 }
            val at = note.record.updatedAt + 3_000

            val here = checkNotNull(notes.deleteAndWipeAt(note.record.id, at) { it.copy(title = "", pinned = false) })
            val there = checkNotNull(other.deleteAndWipeAt(note.record.id, at) { it.copy(title = "", pinned = false) })

            assertEquals(here.copy(changeNumber = 0), there.copy(changeNumber = 0))
            assertNull("Written once, it does nothing again", notes.deleteAndWipeAt(note.record.id, at) { it.copy(title = "") })
        } finally {
            otherDatabase.close()
        }
    }

    @Test
    fun sealFileKeyAgainKeepsAllFourRecordFieldsAlsoOfADeletedRecord() = runBlocking {
        // The title stands in for the wrapped file key of a table that holds one.
        val shown = createNote("old key")
        val gone = createNote("old key")
        val deleted = checkNotNull(notes.markDeleted(gone.record.id))
        clock.advanceBy(60_000)

        val sealedShown = notes.sealFileKeyAgain(shown.record.id) { it.copy(title = "new key") }
        val sealedGone = notes.sealFileKeyAgain(gone.record.id) { it.copy(title = "new key") }

        assertEquals("new key", sealedShown?.title)
        assertEquals(shown.record, sealedShown?.record)
        assertEquals(4L, sealedShown?.changeNumber)
        assertEquals("new key", sealedGone?.title)
        assertEquals("Still deleted, and no time moved", deleted.record, sealedGone?.record)
        assertEquals(5L, sealedGone?.changeNumber)
        assertEquals(sealedGone, database.notes().find(gone.record.id))
    }

    @Test
    fun sealFileKeyAgainIgnoresChangesToRecordFieldsAndChangeNumber() = runBlocking {
        val note = createNote("old key")

        val sealed = notes.sealFileKeyAgain(note.record.id) { current ->
            current.copy(record = current.record.copy(updatedAt = 7, deletedAt = 7), changeNumber = 50, title = "new key")
        }

        assertEquals(note.record, sealed?.record)
        assertEquals(2L, sealed?.changeNumber)
    }

    @Test
    fun sealFileKeyAgainWritesNothingWhenThereIsNothingToSeal() = runBlocking {
        val note = createNote("key")

        assertNull(notes.sealFileKeyAgain("missing") { it.copy(title = "new key") })
        assertNull("Nothing to seal", notes.sealFileKeyAgain(note.record.id) { null })
        assertNull("Nothing changed", notes.sealFileKeyAgain(note.record.id) { it.copy(title = "key") })

        assertEquals(note, database.notes().find(note.record.id))
        assertEquals("The writes that did nothing took no change number", 2L, createNote("Next").changeNumber)
    }

    @Test
    fun aReservedIdIsTheNextOfTheIdSourceAndCreateStoresTheRecordUnderIt() = runBlocking {
        val reserved = notes.reserveId()

        assertEquals(TestIdSource.idNumber(1), reserved)
        assertEquals(setOf(reserved), notes.reservedIds())
        assertEquals("Another create takes the next ID", TestIdSource.idNumber(2), createNote("Other").record.id)

        val note = notes.create(reserved) { fields, number -> SampleNote(fields, number, title = "File", pinned = false) }

        val expected = RecordFields(id = reserved, createdAt = clock.nowMillis, updatedAt = clock.nowMillis, deletedAt = null)
        assertEquals(expected, note.record)
        assertEquals(2L, note.changeNumber)
        assertEquals(note, database.notes().find(reserved))
        assertEquals("It stays reserved until it is released", setOf(reserved), notes.reservedIds())
        notes.release(reserved)
        assertEquals(emptySet<String>(), notes.reservedIds())
    }

    @Test
    fun createTakesOnlyAnIdThatThisWriterReservedAndThatIsNotStored() = runBlocking {
        val note = createNote("Stored")
        val released = notes.reserveId().also { notes.release(it) }
        val ofTheOtherWriter = tags.reserveId()
        val reserved = notes.reserveId()
        notes.create(reserved) { fields, number -> SampleNote(fields, number, title = "File", pinned = false) }

        assertThrows(IllegalArgumentException::class.java) { runBlocking { createReserved("never reserved") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { createReserved(note.record.id) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { createReserved(released) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { createReserved(ofTheOtherWriter) } }
        assertThrows("Stored already", IllegalStateException::class.java) { runBlocking { createReserved(reserved) } }

        assertEquals(listOf("Stored", "File"), database.notes().all().map { it.title })
        assertEquals("The refused creates took no change number", 3L, createNote("Next").changeNumber)
    }

    @Test
    fun aCreateWithAReservedIdRollsBackWithItsTransactionAndTheIdStaysReserved() = runBlocking {
        val reserved = notes.reserveId()

        val failure = runCatching {
            database.withWriteTransaction {
                createReserved(reserved)
                error("Stop the transaction")
            }
        }

        assertTrue(failure.isFailure)
        assertNull(database.notes().find(reserved))
        assertEquals(setOf(reserved), notes.reservedIds())
        assertEquals(reserved, createReserved(reserved).record.id)
    }

    @Test
    fun aCopyHasANewIdAndChangeNumberAndKeepsTheContentAndCreatedAtOfTheRecordItCopies() = runBlocking {
        val note = createNote("Milk", pinned = true)
        clock.advanceBy(1_000)
        val edited = checkNotNull(notes.update(note.record.id) { it.copy(title = "Oat milk") })
        clock.advanceBy(5_000)

        val copy = checkNotNull(notes.createCopy(note.record.id))

        val expected = RecordFields(id = TestIdSource.idNumber(2), createdAt = note.record.createdAt, updatedAt = clock.nowMillis, deletedAt = null)
        assertEquals(expected, copy.record)
        assertEquals(3L, copy.changeNumber)
        assertEquals("the content of the stored record", edited.copy(record = expected, changeNumber = 3), copy)
        assertEquals(copy, database.notes().find(copy.record.id))
        assertEquals("the record it copies stays as it is", edited, database.notes().find(note.record.id))
    }

    @Test
    fun aCopyIsNeverUpdatedBeforeItWasCreated() = runBlocking {
        val note = createNote("Milk")
        clock.advanceBy(-60_000)

        val copy = checkNotNull(notes.createCopy(note.record.id))

        assertEquals("the clock is behind its createdAt", note.record.createdAt, copy.record.createdAt)
        assertEquals(note.record.createdAt, copy.record.updatedAt)
    }

    @Test
    fun aCopyOfAMissingOrADeletedRecordWritesNothing() = runBlocking {
        val note = createNote("Milk")
        val deleted = checkNotNull(notes.markDeleted(note.record.id))

        assertNull(notes.createCopy("missing"))
        assertNull(notes.createCopy(note.record.id))

        assertEquals(listOf(deleted), database.notes().all())
        val next = createNote("Bread")
        assertEquals("the copies that wrote nothing took no change number", 3L, next.changeNumber)
        assertEquals("and no ID", TestIdSource.idNumber(2), next.record.id)
    }

    @Test
    fun aCopyRollsBackWithItsTransaction() = runBlocking {
        val note = createNote("Milk")

        val failure = runCatching {
            database.withWriteTransaction {
                notes.createCopy(note.record.id)
                error("Stop the transaction")
            }
        }

        assertTrue(failure.isFailure)
        assertEquals(listOf(note), database.notes().all())
        assertEquals("its change number is free again", 2L, createNote("Bread").changeNumber)
    }

    @Test
    fun takeFromSyncStoresARecordThatIsNotStoredWithItsOwnFieldsAndANewChangeNumber() = runBlocking {
        createNote("Already here")
        val fields = RecordFields(id = TestIdSource.idNumber(77), createdAt = 1_000, updatedAt = 2_000, deletedAt = null)
        val came = SampleNote(fields, changeNumber = 999, title = "From another device", pinned = true)

        val taken = notes.takeFromSync(came) { _, _ -> error("no tie without a stored record") }

        assertEquals(SyncTake.TAKEN, taken.answer)
        assertEquals("the change number is the next one, not the one that came along", 2L, taken.changeNumber)
        assertEquals(came.copy(changeNumber = 2), database.notes().find(fields.id))
    }

    @Test
    fun takeFromSyncTakesALaterUpdatedAtAndKeepsAStoredOneThatIsLater() = runBlocking {
        val note = createNote("Milk")
        val later = SampleNote(note.record.copy(updatedAt = note.record.updatedAt + 1), changeNumber = 0, title = "Oat milk", pinned = false)
        val earlier = SampleNote(note.record.copy(updatedAt = note.record.updatedAt - 1), changeNumber = 0, title = "Old milk", pinned = false)

        val kept = notes.takeFromSync(earlier) { _, _ -> error("no tie between two times") }
        assertEquals(SyncTake.STORED_WINS, kept.answer)
        assertEquals(note.changeNumber, kept.changeNumber)
        assertEquals(listOf(note), database.notes().all())

        val taken = notes.takeFromSync(later) { _, _ -> error("no tie between two times") }
        assertEquals(SyncTake.TAKEN, taken.answer)
        assertEquals(listOf(later.copy(changeNumber = 2)), database.notes().all())
    }

    @Test
    fun takeFromSyncLetsTheTieDecideTheSameUpdatedAt() = runBlocking {
        val note = createNote("Milk")
        val other = SampleNote(note.record, changeNumber = 0, title = "Bread", pinned = false)
        val asked = mutableListOf<Pair<String, String>>()

        val stored = notes.takeFromSync(other) { s, c -> asked += s.title to c.title; -1 }
        val same = notes.takeFromSync(other) { _, _ -> 0 }
        assertEquals(SyncTake.STORED_WINS, stored.answer)
        assertEquals(SyncTake.SAME, same.answer)
        assertEquals(listOf("Milk" to "Bread"), asked)
        assertEquals(listOf(note), database.notes().all())
        assertEquals("no change number was taken", 2L, createNote("Tea").changeNumber)

        val taken = notes.takeFromSync(other) { _, _ -> 1 }
        assertEquals(SyncTake.TAKEN, taken.answer)
        assertEquals(3L, taken.changeNumber)
        assertEquals(other.copy(changeNumber = 3), database.notes().find(note.record.id))
    }

    @Test
    fun takeFromSyncWritesOverAStoredRecordThatWouldWinOnlyWhenItYields() = runBlocking {
        val note = createNote("Milk")
        val time = note.record.updatedAt
        val deletion = SampleNote(note.record.copy(updatedAt = time - 1, deletedAt = time - 1), changeNumber = 0, title = "", pinned = false)
        val later = SampleNote(note.record.copy(updatedAt = time + 1), changeNumber = 0, title = "Oat milk", pinned = false)
        val asked = mutableListOf<SampleNote>()

        val kept = notes.takeFromSync(deletion, { asked += it; false }) { _, _ -> error("no tie between two times") }
        assertEquals(SyncTake.STORED_WINS, kept.answer)
        assertEquals("yields gets the stored record", listOf(note), asked)
        assertEquals(listOf(note), database.notes().all())

        val taken = notes.takeFromSync(deletion, { true }) { _, _ -> error("no tie between two times") }
        assertEquals(SyncTake.TAKEN, taken.answer)
        assertEquals("its updatedAt moves back to the one that came", listOf(deletion.copy(changeNumber = 2)), database.notes().all())

        val byBytes: (SampleNote, SampleNote) -> Int = { s, c -> if (s.copy(changeNumber = 0) == c.copy(changeNumber = 0)) 0 else -1 }
        assertEquals("taking it again writes nothing", SyncTake.SAME, notes.takeFromSync(deletion, { true }, byBytes).answer)
        val tie = deletion.copy(title = "Tea")
        assertEquals("a stored record that wins the tie yields too", SyncTake.TAKEN, notes.takeFromSync(tie, { true }, byBytes).answer)
        assertEquals(tie.copy(changeNumber = 3), database.notes().find(note.record.id))

        val other = notes.takeFromSync(later, { error("not asked when the one that came wins") }) { _, _ -> error("no tie between two times") }
        assertEquals(SyncTake.TAKEN, other.answer)
        val new = later.copy(record = later.record.copy(id = TestIdSource.idNumber(90)))
        assertEquals(SyncTake.TAKEN, notes.takeFromSync(new, { error("not asked without a stored record") }) { _, _ -> 1 }.answer)
    }

    @Test
    fun takeFromSyncTwiceWritesNothingTheSecondTime() = runBlocking {
        val fields = RecordFields(TestIdSource.idNumber(50), createdAt = 1_000, updatedAt = 2_000, deletedAt = 2_000)
        val came = SampleNote(fields, changeNumber = 0, title = "Deleted elsewhere", pinned = false)
        val byBytes: (SampleNote, SampleNote) -> Int = { s, c -> if (s.copy(changeNumber = 0) == c.copy(changeNumber = 0)) 0 else 1 }

        assertEquals(SyncTake.TAKEN, notes.takeFromSync(came, tie = byBytes).answer)
        val stored = database.notes().all()
        assertEquals(SyncTake.SAME, notes.takeFromSync(came, tie = byBytes).answer)
        assertEquals(stored, database.notes().all())
    }

    @Test
    fun takeFromSyncRefusesATimeThatNoRecordCanHoldAndWritesNothing() = runBlocking {
        val id = TestIdSource.idNumber(50)
        val wrong = listOf(
            RecordFields(id, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = -1),
        )

        wrong.forEach { fields ->
            assertThrows(fields.toString(), IllegalArgumentException::class.java) {
                runBlocking { notes.takeFromSync(SampleNote(fields, changeNumber = 0, title = "Milk", pinned = false)) { _, _ -> 1 } }
            }
        }

        assertEquals(emptyList<SampleNote>(), database.notes().all())
    }

    private suspend fun createNote(title: String, pinned: Boolean = false): SampleNote =
        notes.create { fields, number -> SampleNote(fields, number, title = title, pinned = pinned) }

    private suspend fun createReserved(id: String): SampleNote =
        notes.create(id) { fields, number -> SampleNote(fields, number, title = "File", pinned = false) }
}
