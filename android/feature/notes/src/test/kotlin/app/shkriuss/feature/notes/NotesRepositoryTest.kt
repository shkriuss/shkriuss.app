package app.shkriuss.feature.notes

import android.database.SQLException
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The writes of [NotesRepository] on a real database in memory and a real
 * folder of streams: saving, **Pin**, **Delete note**, **Remove**,
 * **Undo**, the wipe when an Undo ends, an empty note that closes, and the
 * sweep at start (docs/apps/notes/spec.md, "Saving", "Data", "Removing a
 * file, and the wipe", "When things go wrong"). The records of files are
 * written here with a stand-in key; the adds with real keys are in
 * `FileAddsTest`.
 */
@RunWith(RobolectricTestRunner::class)
class NotesRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phone by lazy { Phone(temporary.newFolder()) }
    private val repository get() = phone.repository
    private val key = NoteLimits.WRAPPED_KEY_START + ByteArray(168) { 1 }

    @After
    fun close() = phone.close()

    private fun stored(id: String): NoteEntity? = runBlocking { phone.database.notes().find(id) }

    private fun storedFile(id: String): AttachmentEntity? = runBlocking { phone.database.attachments().find(id) }

    /** Adds the record of a file to [noteId], with a stream on the phone, as an add does once its copy is written. */
    private fun file(noteId: String, name: String = "ticket.jpg", size: Long = 10): String = runBlocking {
        val id = repository.reserveFileId()
        phone.store.folder.mkdirs()
        phone.store.stream(id).writeBytes(ByteArray(StreamLength.of(size).toInt()))
        check(repository.addFile(noteId, id, name, "image/jpeg", size, key) == FileAdded.ADDED)
        repository.releaseFileId(id)
        id
    }

    /** Saves the note [id] with the title [title], as typing does: its files stay as they are. */
    private fun retitle(id: String, title: String) = runBlocking { assertEquals(Saved.WRITTEN, repository.save(id, title, "")) }

    @Test
    fun aNewNoteWritesNothingUntilItHasATitleOrAText() = runBlocking {
        val id = repository.reserveNoteId()

        assertEquals(Saved.NOTHING, repository.save(id, "", ""))
        assertNull(stored(id))
        assertTrue(repository.isNewNote(id))

        assertEquals(Saved.WRITTEN, repository.save(id, "", "Passport"))
        assertEquals("Passport", stored(id)?.body)
        assertFalse("Made: no longer reserved", repository.isNewNote(id))
        assertEquals(false, stored(id)?.pinned)
    }

    @Test
    fun aSaveWithNoChangeWritesNothing() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val before = stored(id)
        phone.clock.advanceBy(1_000)

        assertEquals(Saved.NOTHING, repository.save(id, "Trip", "Passport"))
        assertEquals(before, stored(id))

        assertEquals(Saved.WRITTEN, repository.save(id, "Trip", "Passport and tickets"))
        assertEquals(phone.clock.nowMillis, stored(id)?.record?.updatedAt)
    }

    @Test
    fun aSaveOfADeletedOrGivenUpNoteWritesNothing() = runBlocking {
        val id = phone.note()
        checkNotNull(repository.deleteNote(id))
        val givenUp = repository.reserveNoteId().also(repository::giveUpNewNote)

        assertEquals(Saved.GONE, repository.save(id, "Trip", "More"))
        assertEquals(Saved.GONE, repository.save(givenUp, "Trip", "More"))
        assertEquals("Trip", stored(id)?.title)
        assertNull(stored(givenUp))
    }

    @Test
    fun aPressCarriesTheStateItShowed() = runBlocking {
        val id = phone.note()

        assertTrue(repository.setPinned(id, shownPinned = false))
        assertEquals(true, stored(id)?.pinned)
        assertFalse("Pin on a pinned note does nothing", repository.setPinned(id, shownPinned = false))
        assertTrue(repository.setPinned(id, shownPinned = true))
        assertEquals(false, stored(id)?.pinned)
    }

    @Test
    fun deletingANoteMarksItAndItsFilesDeletedAndUndoBringsBothBack() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        val passport = file(id, "passport.pdf")
        val removedBefore = file(id, "old.jpg").also { checkNotNull(repository.removeFile(it)) }

        val undo = checkNotNull(repository.deleteNote(id))

        assertNotNull(stored(id)?.record?.deletedAt)
        assertNotNull(storedFile(ticket)?.record?.deletedAt)
        assertNotNull(storedFile(passport)?.record?.deletedAt)
        assertEquals("The content stays until the Undo ends", "Passport", stored(id)?.body)
        assertEquals(setOf(id, ticket, passport), undo.ids)
        assertNull("Deleted twice: one delete", repository.deleteNote(id))

        assertTrue(repository.undo(undo))

        assertNull(stored(id)?.record?.deletedAt)
        assertNull(storedFile(ticket)?.record?.deletedAt)
        assertNull(storedFile(passport)?.record?.deletedAt)
        assertNotNull("A file removed before stays removed", storedFile(removedBefore)?.record?.deletedAt)
        assertFalse("Undo twice: once", repository.undo(undo))
    }

    @Test
    fun aFileThatIsAddedOrComesBackTakesItsNotesTimeThoughTheClockMovesBetweenTheTwoWrites() = runBlocking {
        // Forward between two reads, as a real clock goes; then back, as when the phone's time is set back.
        for (step in listOf(2L, -60_000L)) {
            val id = phone.note("Trip", "Passport")
            phone.clock.stepEachRead = step
            val ticket = file(id)
            assertNoteNotOlder(id, ticket, "an added file, step $step")
            assertTrue(repository.undo(checkNotNull(repository.deleteNote(id))))
            assertNoteNotOlder(id, ticket, "the Undo of Delete note, step $step")
            assertTrue(repository.undo(checkNotNull(repository.removeFile(ticket))))
            assertNoteNotOlder(id, ticket, "the Undo of Remove, step $step")
            phone.clock.stepEachRead = 0
        }
    }

    @Test
    fun deletingANoteDeletesItAndItsFilesAtOneTimeThoughTheClockMovesBetweenTheWrites() = runBlocking {
        // Forward between two reads, as a real clock goes; then back, as when the phone's time is set back.
        for (step in listOf(2L, -60_000L)) {
            val id = phone.note("Trip", "Passport")
            val ticket = file(id)
            // A restore or sync can bring a file whose time is later than its note's.
            val later = phone.clock.nowMillis + 10_000
            val passport = AttachmentEntity(RecordFields(repository.reserveFileId(), later, later, null), 0, id, "passport.pdf", "application/pdf", 10, key)
            RecordWriter(phone.database, phone.database.attachments(), phone.clock, phone.ids).takeFromBackup(passport)
            phone.clock.stepEachRead = step

            checkNotNull(repository.deleteNote(id))

            phone.clock.stepEachRead = 0
            val note = checkNotNull(stored(id))
            assertEquals("step $step: later than each file's last time", later + 1, note.record.deletedAt)
            for (fileId in listOf(ticket, passport.record.id)) {
                val file = checkNotNull(storedFile(fileId))
                assertEquals("step $step: one time for the note and its files", note.record.deletedAt, file.record.deletedAt)
                assertEquals(note.record.updatedAt, file.record.updatedAt)
                assertTrue("step $step: the note is written first", note.changeNumber < file.changeNumber)
            }
        }
    }

    @Test
    fun deletingANoteWhoseFileHoldsTheLastTimeARecordCanDeletesBothAtThatTime() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val last = RecordTimes.LAST_MILLIS
        val ticket = AttachmentEntity(RecordFields(repository.reserveFileId(), last, last, null), 0, id, "ticket.jpg", "image/jpeg", 10, key)
        RecordWriter(phone.database, phone.database.attachments(), phone.clock, phone.ids).takeFromBackup(ticket)

        checkNotNull(repository.deleteNote(id))

        assertEquals(last, stored(id)?.record?.deletedAt)
        assertEquals(last, storedFile(ticket.record.id)?.record?.deletedAt)
    }

    @Test
    fun undoBringsBackANoteWhoseFileHoldsTheLastTimeARecordCan() = runBlocking {
        val id = phone.note("Trip", "Passport")
        // A restore or sync can bring a file with the last time a record can hold.
        val last = RecordTimes.LAST_MILLIS
        val ticket = AttachmentEntity(RecordFields(repository.reserveFileId(), last, last, null), 0, id, "ticket.jpg", "image/jpeg", 10, key)
        RecordWriter(phone.database, phone.database.attachments(), phone.clock, phone.ids).takeFromBackup(ticket)

        assertTrue(repository.undo(checkNotNull(repository.deleteNote(id))))

        assertNull(stored(id)?.record?.deletedAt)
        assertEquals(last, storedFile(ticket.record.id)?.record?.updatedAt)
        assertNull(storedFile(ticket.record.id)?.record?.deletedAt)
        assertEquals(last, stored(id)?.record?.updatedAt)
    }

    private fun assertNoteNotOlder(noteId: String, fileId: String, what: String) {
        val note = checkNotNull(stored(noteId))
        val file = checkNotNull(storedFile(fileId))
        assertNull(note.record.deletedAt)
        assertNull(file.record.deletedAt)
        assertEquals("$what: the file takes its note's time", note.record.updatedAt, file.record.updatedAt)
        assertTrue("$what: the note is written first, so it goes first", note.changeNumber < file.changeNumber)
    }

    @Test
    fun undoActsOnlyOnRecordsThatDidNotChangeSince() = runBlocking {
        val id = phone.note()
        val ticket = file(id)
        val undo = checkNotNull(repository.deleteNote(id))
        // A restore brings the note back meanwhile, with a later edit: its change number moves.
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).restore(id)
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(id)

        assertFalse(repository.undo(undo))

        assertNotNull("The note stays as it is", stored(id)?.record?.deletedAt)
        assertNotNull("A file comes back only while its note is shown", storedFile(ticket)?.record?.deletedAt)
    }

    @Test
    fun removingAFileAndItsUndoEachRaiseTheNotesFileChanges() = runBlocking {
        val id = phone.note()
        val ticket = file(id)
        assertEquals(1, stored(id)?.fileChanges)
        phone.clock.advanceBy(1_000)

        val undo = checkNotNull(repository.removeFile(ticket))
        assertEquals(2, stored(id)?.fileChanges)
        assertEquals("The note's last change moves with its file", phone.clock.nowMillis, stored(id)?.record?.updatedAt)
        assertNotNull(storedFile(ticket)?.record?.deletedAt)
        assertTrue("The stream stays until the Undo ends", phone.store.has(ticket))

        // The note is edited meanwhile: the Undo of a removed file checks only the file's change number.
        repository.save(id, "Trip", "Edited")
        phone.clock.advanceBy(1_000)
        assertTrue(repository.undo(undo))

        assertNull(storedFile(ticket)?.record?.deletedAt)
        assertEquals(3, stored(id)?.fileChanges)
        assertEquals(phone.clock.nowMillis, stored(id)?.record?.updatedAt)
    }

    @Test
    fun whenAnUndoEndsTheRecordsThatAreStillDeletedAreWipedAndTheirStreamsRemoved() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        repository.setPinned(id, shownPinned = false)
        val undo = checkNotNull(repository.deleteNote(id))
        val deleted = checkNotNull(stored(id))

        repository.wipe(undo)

        val note = checkNotNull(stored(id))
        assertEquals(NoteRules.wiped(deleted).copy(changeNumber = note.changeNumber), note)
        assertEquals("The four record fields stay as they were", deleted.record, note.record)
        assertTrue(NoteRules.isWiped(checkNotNull(storedFile(ticket))))
        assertEquals(id, storedFile(ticket)?.noteId)
        assertFalse(phone.store.has(ticket))
        assertFalse("A wiped note is never brought back", repository.undo(undo))
    }

    @Test
    fun theWipeOfAnUndoLeavesAFileThatWasRemovedAgainToItsNewUndo() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        val first = checkNotNull(repository.removeFile(ticket))
        assertTrue(repository.undo(first))
        val second = checkNotNull(repository.removeFile(ticket))

        repository.wipe(first)

        assertEquals("ticket.jpg", storedFile(ticket)?.name)
        assertTrue(phone.store.has(ticket))
        assertTrue("The new Undo still brings it back", repository.undo(second))
    }

    @Test
    fun aRecordThatAnUndoBroughtBackIsNotWiped() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        val undo = checkNotNull(repository.removeFile(ticket))
        repository.undo(undo)

        repository.wipe(undo)

        assertEquals("ticket.jpg", storedFile(ticket)?.name)
        assertTrue(phone.store.has(ticket))
    }

    @Test
    fun anEmptyNoteIsDeletedAndWipedWhenItCloses() = runBlocking {
        val empty = phone.note("Trip").also { repository.save(it, "", "") }
        repository.setPinned(empty, shownPinned = false)
        val withText = phone.note("", "Passport")
        val withFile = phone.note("Trip").also { file(it) }.also { repository.save(it, "", "") }

        assertTrue(repository.deleteIfEmpty(empty))
        assertFalse(repository.deleteIfEmpty(withText))
        assertFalse("A note with a file is not empty", repository.deleteIfEmpty(withFile))

        assertNotNull(stored(empty)?.record?.deletedAt)
        assertTrue(NoteRules.isWiped(checkNotNull(stored(empty))))
        assertNull(stored(withText)?.record?.deletedAt)
        assertNull(stored(withFile)?.record?.deletedAt)
    }

    @Test
    fun aNoteThatEverHadAFileIsNotEmpty() = runBlocking {
        val id = phone.note("Trip").also { repository.save(it, "", "") }
        val ticket = file(id)
        val undo = checkNotNull(repository.removeFile(ticket))

        assertFalse("The Undo of the file is still open", repository.deleteIfEmpty(id))
        assertTrue(repository.undo(undo))
        assertNull(storedFile(ticket)?.record?.deletedAt)

        repository.wipe(checkNotNull(repository.removeFile(ticket)))
        assertFalse("A file was added to it: its files may still be on their way through sync", repository.deleteIfEmpty(id))
        assertNull(stored(id)?.record?.deletedAt)
    }

    @Test
    fun anEmptyNoteFromAnotherPhoneWhoseFileHasNotComeIsNotDeletedOnClose() = runBlocking {
        // As sync takes it: a note made on another phone with only a photo, whose photo's record waits there.
        val id = "44444444-4444-4444-8444-000000000001"
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).takeFromSync(
            NoteEntity(RecordFields(id, THE_TIME, THE_TIME, null), 0, title = "", body = "", pinned = false, fileChanges = 1),
        ) { _, _ -> 1 }

        assertFalse(repository.deleteIfEmpty(id))
        assertNull(stored(id)?.record?.deletedAt)
        assertTrue("one that never had a file is", repository.deleteIfEmpty(phone.note("Trip").also { repository.save(it, "", "") }))
    }

    @Test
    fun aFileOfANoteThatWasDeletedWhileItWasCopiedIsNotWritten() = runBlocking {
        val id = phone.note()
        checkNotNull(repository.deleteNote(id))
        val givenUp = repository.reserveNoteId().also(repository::giveUpNewNote)

        val fileId = repository.reserveFileId()
        assertEquals(FileAdded.NOTE_DELETED, repository.addFile(id, fileId, "ticket.jpg", "image/jpeg", 10, key))
        assertEquals(FileAdded.NOTE_DELETED, repository.addFile(givenUp, fileId, "ticket.jpg", "image/jpeg", 10, key))
        assertNull(storedFile(fileId))
        assertEquals(0, stored(id)?.fileChanges)
    }

    @Test
    fun theFirstFileOfANewNoteMakesTheNote() = runBlocking {
        val id = repository.reserveNoteId()

        val ticket = file(id)

        assertEquals(1, stored(id)?.fileChanges)
        assertEquals("", stored(id)?.title)
        assertEquals(id, storedFile(ticket)?.noteId)
        assertArrayEquals(key, storedFile(ticket)?.wrappedKey)
        assertFalse(repository.isNewNote(id))
    }

    @Test
    fun theSweepWipesDeletesTheFilesOfWipedNotesWithTheirTimeAndRemovesTheStreamsNoFileNeeds() = runBlocking {
        val shown = phone.note("Kept", "Kept")
        val kept = file(shown)
        val gone = phone.note("Gone", "Secret")
        val ofGone = file(gone)
        // Notes stopped between the delete of the note and the wipe: the files of a note that a restore
        // deleted stay shown, and the note keeps its content.
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(gone)
        val stray = phone.store.stream("00000000-0000-4000-8000-0000000000ff").apply { writeBytes(ByteArray(3)) }
        val part = phone.store.part("00000000-0000-4000-8000-0000000000fe").apply { writeBytes(ByteArray(3)) }

        assertTrue(repository.sweep(NoUndo))

        val note = checkNotNull(stored(gone))
        assertTrue(NoteRules.isWiped(note))
        assertEquals("the note's time, not now", note.record.updatedAt, storedFile(ofGone)?.record?.deletedAt)
        assertEquals(note.record.updatedAt, storedFile(ofGone)?.record?.updatedAt)
        assertTrue(NoteRules.isWiped(checkNotNull(storedFile(ofGone))))
        assertFalse(phone.store.has(ofGone))
        assertFalse(stray.exists())
        assertFalse(part.exists())
        assertTrue(phone.store.has(kept))
        assertEquals("Kept", stored(shown)?.body)
        assertTrue("A second sweep finds nothing to do", repository.sweep(NoUndo))
    }

    @Test
    fun theSweepLeavesAFileWithItsDeletedNotesTimeOrALaterOneAsItIs() = runBlocking {
        val gone = phone.note("Gone", "Secret")
        val ticket = file(gone)
        phone.clock.advanceBy(1_000)
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(gone)
        val deletedAt = checkNotNull(stored(gone)).record.updatedAt
        // As sync can bring it: a file of the note with the very time of the deletion.
        phone.database.useWriterConnection { it.executeSQL("UPDATE attachment SET updatedAt = $deletedAt WHERE id = '$ticket'") }
        phone.clock.advanceBy(60_000)

        assertTrue(repository.sweep(NoUndo))

        assertTrue(NoteRules.isWiped(checkNotNull(stored(gone))))
        assertNull("deleted with that time, it would lose the tie in sync", storedFile(ticket)?.record?.deletedAt)
        assertTrue(phone.store.has(ticket))
    }

    @Test
    fun everyWriteButASavePokesOnceItIsWritten() = runBlocking {
        var pokes = 0
        val poking = NotesRepository(phone.database, phone.clock, phone.ids, phone.store, changed = { pokes++ })
        val id = poking.reserveNoteId()
        assertEquals(Saved.WRITTEN, poking.save(id, "Trip", "Passport"))
        assertEquals("a save pokes nothing: the open note pokes when it closes", 0, pokes)

        assertTrue(poking.setPinned(id, shownPinned = false))
        assertFalse(poking.setPinned(id, shownPinned = false))
        assertEquals("only a write that wrote", 1, pokes)
        assertEquals(FileAdded.ADDED, poking.addFile(id, poking.reserveFileId(), "ticket.jpg", "image/jpeg", 2_400, key))
        assertEquals(2, pokes)
        poking.undo(checkNotNull(poking.deleteNote(id)))
        assertEquals("the delete and its Undo", 4, pokes)
        poking.wipe(checkNotNull(poking.deleteNote(id)))
        assertEquals("the delete, then the wipe, which lets the deletion go", 6, pokes)
        assertTrue(poking.sweep(NoUndo))
        assertEquals("a sweep that wrote nothing", 6, pokes)

        val trip = poking.reserveNoteId().also { poking.save(it, "Trip", "") }
        val ticket = poking.reserveFileId()
        assertEquals(FileAdded.ADDED, poking.addFile(trip, ticket, "ticket.jpg", "image/jpeg", 2_400, key))
        poking.wipe(checkNotNull(poking.removeFile(ticket)))
        assertEquals("the add, Remove and its wipe", 9, pokes)
        val empty = poking.reserveNoteId().also { poking.save(it, "Gone", "") }
        poking.save(empty, "", "")
        assertTrue(poking.deleteIfEmpty(empty))
        assertEquals("an empty note deleted when it closes", 10, pokes)

        // A file of a note deleted and wiped, older than the deletion, as sync can bring it: the sweep deletes it with
        // the note's time, and pokes.
        val photo = poking.reserveFileId()
        assertEquals(FileAdded.ADDED, poking.addFile(trip, photo, "photo.jpg", "image/jpeg", 2_400, key))
        phone.clock.advanceBy(1_000)
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(trip)
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).wipe(trip, NoteRules::wiped)
        val before = pokes
        assertTrue(poking.sweep(NoUndo))
        assertNotNull(storedFile(photo)?.record?.deletedAt)
        assertEquals("a sweep that wrote", before + 1, pokes)
    }

    @Test
    fun theSweepLeavesAloneTheRecordsOfTheUndoThatIsOpen() = runBlocking {
        val id = phone.note("Trip", "Secret")
        val ticket = file(id)
        val undo = checkNotNull(repository.deleteNote(id))
        val open = object : UndoTurns {
            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(undo.ids)
        }

        repository.sweep(open)

        assertEquals("Secret", stored(id)?.body)
        assertTrue(phone.store.has(ticket))
        assertTrue("Its Undo still counts", repository.undo(undo))
    }

    @Test
    fun theSweepRepairsTimesThatNotes100StoredOutsideTheLimitsBeforeAFileTakesItsNotesTime() = runBlocking {
        var pokes = 0
        val poking = NotesRepository(phone.database, phone.clock, phone.ids, phone.store, changed = { pokes++ })
        val early = phone.note("Early", "Text")
        val ofEarly = file(early)
        val gone = phone.note("Gone", "Secret")
        val ofGone = file(gone)
        val addedLater = file(gone, name = "later.jpg")
        val kept = phone.note("Kept", "Kept")
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(gone)
        // What Notes 1.0.0 could store while the clock was before 1970 or past the year 9999: here a file added to the
        // note past the year 9999, after the note was deleted, also past it.
        phone.database.useWriterConnection {
            it.executeSQL("UPDATE note SET createdAt = -1, updatedAt = -1 WHERE id = '$early'")
            it.executeSQL("UPDATE attachment SET createdAt = -1, updatedAt = -1 WHERE id = '$ofEarly'")
            it.executeSQL("UPDATE note SET updatedAt = ${Long.MAX_VALUE - 1}, deletedAt = ${Long.MAX_VALUE - 1} WHERE id = '$gone'")
            it.executeSQL("UPDATE attachment SET updatedAt = ${Long.MAX_VALUE} WHERE id = '$addedLater'")
        }
        val keptBefore = stored(kept)
        phone.clock.advanceBy(60_000)
        val now = phone.clock.nowMillis
        // The clock moves back at each read: every record of the sweep still gets the same time.
        phone.clock.stepEachRead = -1

        assertTrue(poking.sweep(NoUndo))
        phone.clock.stepEachRead = 0

        assertEquals(RecordFields(early, 0, 0, null), stored(early)?.record)
        assertEquals("Text", stored(early)?.body)
        assertEquals(RecordFields(ofEarly, 0, 0, null), storedFile(ofEarly)?.record)
        assertTrue(phone.store.has(ofEarly))
        val note = checkNotNull(stored(gone))
        assertEquals("a time past the year 9999 becomes now", now, note.record.updatedAt)
        assertEquals(now, note.record.deletedAt)
        assertTrue(NoteRules.isWiped(note))
        assertEquals("the file goes with the repaired time of its note", now, storedFile(ofGone)?.record?.deletedAt)
        assertFalse(phone.store.has(ofGone))
        val later = checkNotNull(storedFile(addedLater))
        assertEquals("the file added later has the note's time, so it stays", now, later.record.updatedAt)
        assertNull(later.record.deletedAt)
        assertEquals("a note within the limits is left alone", keptBefore, stored(kept))
        assertEquals("a sweep that wrote pokes once", 1, pokes)
        assertTrue("A second sweep finds nothing to do", poking.sweep(NoUndo))
        assertEquals(1, pokes)
    }

    @Test
    fun theSweepLeavesTheRepairOfARecordOfTheUndoThatIsOpenForTheNextSweep() = runBlocking {
        val id = phone.note("Trip", "Secret")
        val ticket = file(id)
        val undo = checkNotNull(repository.deleteNote(id))
        phone.database.useWriterConnection {
            it.executeSQL("UPDATE note SET createdAt = -1 WHERE id = '$id'")
            it.executeSQL("UPDATE attachment SET createdAt = -1 WHERE id = '$ticket'")
        }
        val open = object : UndoTurns {
            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(undo.ids)
        }

        repository.sweep(open)

        assertEquals(-1L, stored(id)?.record?.createdAt)
        assertEquals(-1L, storedFile(ticket)?.record?.createdAt)
        assertTrue("Its Undo still counts", repository.undo(undo))
        repository.sweep(NoUndo)
        assertEquals(0L, stored(id)?.record?.createdAt)
        assertEquals(0L, storedFile(ticket)?.record?.createdAt)
        assertEquals("Secret", stored(id)?.body)
    }

    @Test
    fun aCheckpointThatCannotFinishIsTriedAgainShortlyWithoutKeepingTheCallerWaiting() = runBlocking {
        val results = ArrayDeque(listOf(false, false, true))
        val pauses = mutableListOf<Long>()
        val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val retrying = NotesRepository(
            phone.database,
            phone.clock,
            phone.ids,
            phone.store,
            background,
            checkpoint = { results.removeFirst() },
            wait = { pauses += it },
        )
        val id = phone.note()

        assertFalse("The first try did not finish", retrying.sweep(NoUndo))

        assertEquals(listOf(1_000L, 5_000L), pauses)
        assertTrue("It finished at the third try", results.isEmpty())
        assertNotNull(stored(id))
    }

    @Test
    fun aSweepTheDatabaseRefusesStillCheckpoints() = runBlocking {
        var checkpoints = 0
        var pokes = 0
        val sweeping = NotesRepository(
            phone.database,
            phone.clock,
            phone.ids,
            phone.store,
            checkpoint = { checkpoints++; true },
            changed = { pokes++ },
        )
        val gone = phone.note("Gone", "Secret")
        // Notes stopped between the delete and the wipe; an earlier wipe may still be in the write-ahead file.
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).markDeleted(gone)
        phone.database.refuseWritesTo("note")

        assertThrows(SQLException::class.java) { runBlocking { sweeping.sweep(NoUndo) } }

        phone.database.acceptWritesTo("note")
        assertEquals("It checkpoints at every start", 1, checkpoints)
        assertEquals("Nothing was written", 0, pokes)
        assertEquals("Secret", stored(gone)?.body)
    }

    /**
     * Runs [cleanUp], which wipes a removed file. Then the read that looks
     * which streams may go fails, as when the database cannot be read for
     * a moment. The wiped text may still be in the write-ahead file, so it
     * must be checkpointed all the same.
     */
    private fun assertItCheckpointsThoughTheReadAfterTheWipeFails(cleanUp: suspend (NotesRepository, Undo) -> Unit) = runBlocking {
        val undo = checkNotNull(repository.removeFile(file(phone.note("Trip"))))
        var checkpoints = 0
        val wiping = NotesRepository(
            phone.database,
            phone.clock,
            phone.ids,
            phone.store,
            checkpoint = { checkpoints++; true },
            // Called once the wipe is stored.
            changed = { phone.database.refuseReadsOf(AttachmentEntity.TABLE) },
        )

        assertThrows(SQLException::class.java) { runBlocking { cleanUp(wiping, undo) } }

        assertEquals(1, checkpoints)
    }

    @Test
    fun theEndOfAnUndoStillCheckpointsWhenTheReadAfterTheWipeFails() =
        assertItCheckpointsThoughTheReadAfterTheWipeFails { wiping, undo -> wiping.wipe(undo) }

    @Test
    fun aSweepStillCheckpointsWhenTheReadAfterTheWipeFails() =
        assertItCheckpointsThoughTheReadAfterTheWipeFails { wiping, _ -> wiping.sweep(NoUndo) }

    @Test
    fun aPageOfSyncThatWipedStillCheckpointsWhenTheReadAfterItFails() =
        assertItCheckpointsThoughTheReadAfterTheWipeFails { wiping, _ ->
            phone.database.refuseReadsOf(AttachmentEntity.TABLE)
            wiping.tidyAfterSync()
        }

    @Test
    fun newNoteCountsTheNewNotesThatAreNotMadeYet() = runBlocking {
        val writer = RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids)
        phone.database.withWriteTransaction {
            repeat(NoteLimits.MOST_NOTES - 2) { writer.create { fields, number -> NoteEntity(fields, number, "n$it", "", false, 0) } }
        }

        val first = checkNotNull(repository.reserveNewNote())
        assertNotNull(repository.reserveNewNote())
        assertNull("Two reserved and 4,998 shown make 5,000", repository.reserveNewNote())

        repository.giveUpNewNote(first)
        assertNotNull(repository.reserveNewNote())
    }

    @Test
    fun theSweepLeavesAloneThePartAndTheStreamOfAnAddThatRuns() = runBlocking {
        val running = repository.reserveFileId()
        phone.store.folder.mkdirs()
        val part = phone.store.part(running).apply { writeBytes(ByteArray(3)) }
        val stream = phone.store.stream(running).apply { writeBytes(ByteArray(3)) }

        repository.sweep(NoUndo)

        assertTrue(part.exists())
        assertTrue(stream.exists())
        repository.releaseFileId(running)
        repository.sweep(NoUndo)
        assertFalse(stream.exists())
    }

    @Test
    fun aWriteTheDatabaseRefusesChangesNothing() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        phone.database.refuseWritesTo("note")

        assertThrows(SQLException::class.java) { runBlocking { repository.save(id, "Trip", "Changed") } }
        assertThrows(SQLException::class.java) { runBlocking { repository.deleteNote(id) } }
        assertThrows(SQLException::class.java) { runBlocking { repository.removeFile(ticket) } }

        phone.database.acceptWritesTo("note")
        assertEquals("Passport", stored(id)?.body)
        assertNull(stored(id)?.record?.deletedAt)
        assertNull("The remove rolled back with its note", storedFile(ticket)?.record?.deletedAt)
    }

    @Test
    fun theReadsLeaveDeletedRecordsOut() = runBlocking {
        val shown = phone.note("Shown")
        val gone = phone.note("Gone").also { checkNotNull(repository.deleteNote(it)) }
        val ticket = file(shown)
        file(shown, "old.jpg").also { checkNotNull(repository.removeFile(it)) }

        assertEquals(listOf(shown), repository.noteMarks().first().getOrThrow().map { it.id })
        assertEquals(listOf(ticket), repository.filesOf(shown).first().getOrThrow().map { it.id })
        assertEquals(Result.success(null), repository.note(gone).first())
        assertEquals(1, repository.totals().first().getOrThrow().count)
        assertEquals(10L, repository.totals().first().getOrThrow().bytes)
        assertEquals(10L, repository.shownBytes())
    }

    @Test
    fun aSaveNeverReadsTheFilesAgainAlsoAfterAReadOfThemFailed() {
        val id = phone.note("Trip")
        val ticket = file(id)
        val reads = CopyOnWriteArrayList<Result<List<NoteFile>>>()
        val watching = CoroutineScope(Dispatchers.IO).launch { repository.filesOf(id).collect { reads += it } }
        try {
            eventually { reads.size == 1 }
            retitle(id, "Trip to Batumi")
            stays { reads.size == 1 }
            phone.database.refuseReadsOfShown(AttachmentEntity.TABLE)
            phone.database.writeTo(AttachmentEntity.TABLE)
            eventually { reads.last().isFailure }

            phone.database.acceptReadsOfShown(AttachmentEntity.TABLE)

            // How often the read failed meanwhile depends on how fast the test runs.
            eventually { reads.last().isSuccess }
            assertEquals(listOf(ticket), reads.last().getOrThrow().map { it.id })
            val once = reads.size
            retitle(id, "Trip to Kutaisi")
            stays { reads.size == once }
        } finally {
            watching.cancel()
        }
    }

    @Test
    fun undoBringsBackWhatItsActionDeletedAlsoWhenACountThenPassesItsLimit() = runBlocking {
        val id = phone.note("Trip")
        val files = List(NoteLimits.MOST_FILES_PER_NOTE) { file(id, "f$it.jpg") }
        val undo = checkNotNull(repository.removeFile(files.first()))
        // A file added meanwhile fills the note again.
        file(id, "later.jpg")
        assertEquals(NoteLimits.MOST_FILES_PER_NOTE, repository.shownFileCount(id))

        assertTrue(repository.undo(undo))

        assertEquals("A count stops only Add a file", NoteLimits.MOST_FILES_PER_NOTE + 1, repository.shownFileCount(id))
        assertNull(storedFile(files.first())?.record?.deletedAt)
    }

    @Test
    fun undoAndPinAreOneTransactionEachSoARefusedWriteLeavesNothingHalfDone() = runBlocking {
        val id = phone.note("Trip", "Passport")
        val ticket = file(id)
        val undo = checkNotNull(repository.deleteNote(id))
        val deleted = stored(id) to storedFile(ticket)
        // The note comes back first, then its file: the database refuses the file.
        phone.database.refuseWritesTo("attachment")

        assertThrows(SQLException::class.java) { runBlocking { repository.undo(undo) } }

        assertEquals("The note did not come back alone", deleted, stored(id) to storedFile(ticket))
        phone.database.acceptWritesTo("attachment")
        assertTrue("The Undo still counts", repository.undo(undo))
        assertNull(stored(id)?.record?.deletedAt)
        assertNull(storedFile(ticket)?.record?.deletedAt)

        phone.database.refuseWritesTo("note")
        assertThrows(SQLException::class.java) { runBlocking { repository.setPinned(id, shownPinned = false) } }
        phone.database.acceptWritesTo("note")
        assertEquals(false, stored(id)?.pinned)
    }
}
