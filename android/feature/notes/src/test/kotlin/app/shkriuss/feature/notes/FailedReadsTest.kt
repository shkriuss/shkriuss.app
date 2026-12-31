package app.shkriuss.feature.notes

import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the screens do when the database cannot be read for a moment: each
 * says that it could not open the notes, and shows its data again once it
 * can be read, with a write or without one. On a real database
 * in memory, whose column has another name while its reads must fail.
 */
@RunWith(RobolectricTestRunner::class)
class FailedReadsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val phone by lazy { Phone(folder) }
    private val repository get() = phone.repository
    private val database get() = phone.database
    private val crypto by lazy { cryptoIn(File(folder, "shk-keys")).crypto }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val snackbars: NotesSnackbars by lazy {
        NotesSnackbars(repository, {}, scope, Dispatchers.IO, isAdding = { adds.isAddingTo(it) })
    }
    private val adds: FileAdds by lazy {
        FileAdds(repository, crypto.files, MutableStateFlow(true), Mutex(), {}, { "File" }, scope, Dispatchers.IO, afterLastAdd = { snackbars.lookAgain(it) })
    }
    private val reader by lazy { FileReader(repository, crypto.files, { false }, flowOf(true), Dispatchers.IO) }

    /** Ends the pause before a save. */
    private val endPause = Channel<Unit>(Channel.UNLIMITED)

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        phone.close()
    }

    /** A list that searches with no pause. [beforeATry] is the wait before a list that could not be read is read again. */
    private fun list(beforeATry: suspend () -> Unit = { delay(TRY_AGAIN_MILLIS) }) =
        models.started(NotesListViewModel(repository, snackbars, Dispatchers.IO, wait = { if (it == TRY_AGAIN_MILLIS) beforeATry() }))

    private fun open(id: String) = models.started(NoteViewModel(repository, adds, reader, snackbars, id, scope, Dispatchers.IO, { endPause.receive() }) { 0 })

    /** A note with the title [title] and one file, `ticket.jpg`. */
    private fun noteWithFile(title: String): String {
        val id = phone.note(title, "Passport")
        adds.add(id, listOf(TestPick()))
        adds.adding.await { it.isEmpty() }
        return id
    }

    /** A write of the text of the note [id] alone: its files stay as they are. */
    private fun save(id: String, title: String, body: String) = runBlocking {
        assertEquals(Saved.WRITTEN, repository.save(id, title, body))
    }

    private fun NotesListViewModel.shown(condition: (NotesListState.Shown) -> Boolean): NotesListState.Shown =
        state.await { screen -> (screen.list as? NotesListState.Shown)?.let(condition) == true }.list as NotesListState.Shown

    @Test
    fun theListShowsItsNotesAgainAfterTheyCouldNotBeRead() {
        val id = phone.note("Trip")
        val list = list()
        list.shown { it.others.size == 1 }
        database.refuseReadsOfShown(NoteEntity.TABLE)
        database.writeTo(NoteEntity.TABLE)
        list.state.await { it.list == NotesListState.Failed }

        database.acceptReadsOfShown(NoteEntity.TABLE)
        save(id, "Trip to Batumi", "")

        assertEquals("Trip to Batumi", list.shown { true }.others.single().title)
    }

    @Test
    fun theListShowsItsNotesAgainAfterItsFilesCouldNotBeCountedAtAWriteOfANoteAlone() {
        val id = noteWithFile("Trip")
        val list = list()
        list.shown { it.others.singleOrNull()?.fileCount == 1 }
        database.refuseReadsOfShown(AttachmentEntity.TABLE)
        database.writeTo(AttachmentEntity.TABLE)
        list.state.await { it.list == NotesListState.Failed }

        database.acceptReadsOfShown(AttachmentEntity.TABLE)
        save(id, "Trip to Batumi", "")

        assertEquals(1, list.shown { it.others.singleOrNull()?.title == "Trip to Batumi" }.others.single().fileCount)
    }

    @Test
    fun aSearchShowsWhatItFindsAfterTheNamesOfTheFilesCouldNotBeRead() {
        val id = noteWithFile("Trip")
        val list = list()
        list.shown { it.others.singleOrNull()?.fileCount == 1 }
        // Only the search reads the names: the notes and the numbers of their files can be read.
        database.rename("attachment RENAME COLUMN name TO gone")
        list.search("ticket")
        list.state.await { it.list == NotesListState.Failed }

        database.rename("attachment RENAME COLUMN gone TO name")
        save(id, "Trip to Batumi", "")

        assertEquals("ticket.jpg", list.shown { it.query == "ticket" }.others.single().match?.fileName)
    }

    @Test
    fun aNoteThatCouldNotBeReadWhenItOpenedShowsItselfAfterTheNextWrite() {
        val id = phone.note("Trip", "Passport")
        val other = phone.note("Home")
        database.refuseReadsOfShown(NoteEntity.TABLE)
        val note = open(id)
        val failed = note.state.await { it.failed }
        assertFalse(failed.loading)
        assertFalse("A note that cannot be read is not a deleted one", failed.closed)

        database.acceptReadsOfShown(NoteEntity.TABLE)
        save(other, "Home", "Keys")

        val shown = note.state.await { !it.failed }
        assertEquals("Trip", shown.title)
        assertEquals("Passport", shown.body.text)
        assertTrue(shown.stored)
    }

    @Test
    fun anOpenNoteThatCouldNotBeReadKeepsWhatIsTypedAndShowsItselfAfterItsSave() {
        val id = phone.note("Trip", "Passport")
        val note = open(id)
        note.state.await { !it.loading && it.filesLoaded }
        note.onBodyChange(TextEdit("Passport and tickets", 12))
        database.refuseReadsOfShown(NoteEntity.TABLE)
        database.writeTo(NoteEntity.TABLE)
        assertEquals("Passport and tickets", note.state.await { it.failed }.body.text)

        database.acceptReadsOfShown(NoteEntity.TABLE)
        endPause.trySend(Unit)

        val shown = note.state.await { !it.failed }
        assertEquals(TextEdit("Passport and tickets", 12), shown.body)
        assertEquals("Passport and tickets", runBlocking { repository.findNote(id) }?.body)
    }

    @Test
    fun anOpenNoteWhoseFilesCouldNotBeReadShowsThemAfterTheNextWriteThatCanReadThem() {
        val id = noteWithFile("Trip")
        val note = open(id)
        note.state.await { it.files.size == 1 }
        database.refuseReadsOfShown(AttachmentEntity.TABLE)
        database.writeTo(AttachmentEntity.TABLE)
        note.state.await { it.failed }

        save(id, "Trip to Batumi", "Passport")

        note.state.await { it.title == "Trip to Batumi" }
        stays { note.state.value.failed }

        database.acceptReadsOfShown(AttachmentEntity.TABLE)
        save(id, "Trip to Tbilisi", "Passport")

        assertEquals("ticket.jpg", note.state.await { !it.failed }.files.single().file.name)
    }

    @Test
    fun anOpenNoteShowsItsFilesAfterTheStateOfOneCouldNotBeRead() {
        val id = noteWithFile("Trip")
        val other = phone.note("Home")
        val note = open(id)
        note.state.await { it.files.singleOrNull()?.state == FileState.READY }
        // Only the read of the file's key fails: the list of the files is not read again.
        database.rename("attachment RENAME TO attachment_away")
        note.checkFilesAgain()
        note.state.await { it.failed }

        database.rename("attachment_away RENAME TO attachment")
        save(other, "Home", "Keys")

        assertEquals(FileState.READY, note.state.await { !it.failed }.files.single().state)
    }

    @Test
    fun settingsCountsTheFilesAgainAfterTheyCouldNotBeCounted() {
        val id = noteWithFile("Trip")
        val settings = models.started(SettingsViewModel(repository))
        settings.files.await { it is FilesLine.Counted }
        database.refuseReadsOfShown(AttachmentEntity.TABLE)
        database.writeTo(AttachmentEntity.TABLE)
        settings.files.await { it == FilesLine.Failed }

        database.acceptReadsOfShown(AttachmentEntity.TABLE)
        save(id, "Trip to Batumi", "")

        assertEquals(1, (settings.files.await { it is FilesLine.Counted } as FilesLine.Counted).totals.count)
    }

    /** While a screen shows the error, it offers hardly a way to write, so none of them may need a write. */
    @Test
    fun whatCouldNotBeReadShowsItselfAgainWithoutAWrite() {
        val id = noteWithFile("Trip")
        val list = list()
        val note = open(id)
        val settings = models.started(SettingsViewModel(repository))
        list.shown { it.others.singleOrNull()?.fileCount == 1 }
        note.state.await { it.files.singleOrNull()?.state == FileState.READY }
        settings.files.await { it is FilesLine.Counted }
        database.refuseReadsOfShown(NoteEntity.TABLE)
        database.refuseReadsOfShown(AttachmentEntity.TABLE)
        database.writeTo(NoteEntity.TABLE)
        database.writeTo(AttachmentEntity.TABLE)
        list.state.await { it.list == NotesListState.Failed }
        note.state.await { it.noteFailed && it.filesFailed }
        settings.files.await { it == FilesLine.Failed }

        database.acceptReadsOfShown(NoteEntity.TABLE)
        database.acceptReadsOfShown(AttachmentEntity.TABLE)

        assertEquals(1, list.shown { true }.others.single().fileCount)
        assertEquals(FileState.READY, note.state.await { !it.failed }.files.single().state)
        settings.files.await { it is FilesLine.Counted }
    }

    @Test
    fun aSearchShowsWhatItFindsWithoutAWriteOnceTheNamesOfTheFilesCanBeRead() {
        noteWithFile("Trip")
        val list = list()
        list.shown { it.others.singleOrNull()?.fileCount == 1 }
        database.rename("attachment RENAME COLUMN name TO gone")
        list.search("ticket")
        list.state.await { it.list == NotesListState.Failed }

        database.rename("attachment RENAME COLUMN gone TO name")

        assertEquals("ticket.jpg", list.shown { it.query == "ticket" }.others.single().match?.fileName)
    }

    @Test
    fun anotherSearchDoesNotWaitUntilTheOneThatCouldNotBeReadIsReadAgain() {
        noteWithFile("Trip")
        val list = list(beforeATry = { awaitCancellation() })
        list.shown { it.others.singleOrNull()?.fileCount == 1 }
        database.rename("attachment RENAME COLUMN name TO gone")
        list.search("ticket")
        list.state.await { it.list == NotesListState.Failed }

        list.search("")

        assertEquals("Trip", list.shown { it.query.isEmpty() }.others.single().title)
    }

    /**
     * Room cannot watch a table that it cannot find, so no read starts.
     * Nothing is written when the database can be read again, so the
     * screens find it by themselves, and then follow each write.
     */
    @Test
    fun screensThatStartWhileTheDatabaseCannotBeReadShowTheirDataOnceItCanAndFollowItsWrites() {
        val id = noteWithFile("Trip")
        database.rename("note RENAME TO note_away")
        val list = list()
        val note = open(id)
        val settings = models.started(SettingsViewModel(repository))
        list.state.await { it.list == NotesListState.Failed }
        note.state.await { it.noteFailed && it.filesFailed }
        settings.files.await { it == FilesLine.Failed }

        database.rename("note_away RENAME TO note")

        assertEquals("Trip", list.shown { true }.others.single().title)
        assertEquals("ticket.jpg", note.state.await { !it.failed }.files.single().file.name)
        settings.files.await { (it as? FilesLine.Counted)?.totals?.count == 1 }

        save(id, "Trip to Batumi", "Passport")
        adds.add(id, listOf(TestPick("map.jpg")))

        list.shown { it.others.single().title == "Trip to Batumi" && it.others.single().fileCount == 2 }
        note.state.await { it.title == "Trip to Batumi" && it.files.size == 2 }
        settings.files.await { (it as? FilesLine.Counted)?.totals?.count == 2 }
    }

    /**
     * Room never begins again to watch a table that it once could not. A
     * note shown then would not follow a version from sync, and typing in
     * it would save over that version.
     */
    @Test
    fun aNoteThatRoomCannotWatchKeepsItsErrorAndNeverShowsAnOldText() {
        val id = phone.note("Trip", "Passport")
        val note = database.whileRoomCannotStartToWatch { open(id).also { note -> note.state.await { it.failed } } }

        save(id, "Trip", "Passport and tickets")

        stays(LONGER_THAN_A_NEW_START) { note.state.value.failed }
    }

    /**
     * Only the first read runs into the failure of Room. The others would
     * show notes once and follow no write: one that starts with it, and
     * one of a later screen.
     */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAlsoOneThatOpensLater() {
        val id = noteWithFile("Trip")
        val (list, settings) = database.whileRoomCannotStartToWatch {
            Pair(list(), models.started(SettingsViewModel(repository))).also { (list, settings) ->
                list.state.await { it.list == NotesListState.Failed }
                settings.files.await { it == FilesLine.Failed }
            }
        }
        val note = open(id)

        save(id, "Trip", "Passport and tickets")

        note.state.await { it.noteFailed && it.filesFailed }
        stays(LONGER_THAN_A_NEW_START) {
            list.state.value.list == NotesListState.Failed && settings.files.value == FilesLine.Failed &&
                note.state.value.noteFailed && note.state.value.filesFailed
        }
    }

    private companion object {
        /** While the tables cannot be read, the reads start again after two seconds. */
        const val LONGER_THAN_A_NEW_START = 3_000L
    }
}
