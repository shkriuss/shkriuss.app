package app.shkriuss.notes

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.R
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Notes on a phone whose `notes.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. What the
 * two answers do is in the tests of `core/data` and `core/security`: here
 * the start of the app that follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(compose, NotesActivity::class.java, NotesDatabase.FILE_NAME, fileFolder = NotesServices.ATTACHMENTS_FOLDER, settings = R.string.notes_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of an attached file, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedNotesApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.notes_damaged_title, R.string.notes_damaged_body, R.string.notes_damaged_start_empty)

    /**
     * `notes.db` is gone, and the stream of an attached file is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostNotesApp::class)
    fun theAppStartsWithoutItsFileAndAsks() =
        check.theFilesOfALostDatabaseStay(R.string.notes_lost_title, R.string.notes_lost_body, R.string.notes_lost_start_empty)

    /**
     * `notes.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = NotesAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.notes_lost_title, R.string.notes_lost_changes_body, R.string.notes_lost_changes_start_empty)

    /** `notes.db` is gone, and so is all else of it. Without a word, Notes would start as on a new phone. */
    @Test
    @Config(application = NotesAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.notes_lost_title, R.string.notes_lost_nothing_body, R.string.notes_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedNotesApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/** Notes' app class on a phone whose `notes.db` is damaged: it opens the file as `NotesApp` does. */
class DamagedNotesApp : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    override val test: TestNotes by lazy {
        val file = NotesDatabase.file(this)
        writeDamaged(file)
        File(noBackupFilesDir, NotesServices.ATTACHMENTS_FOLDER).mkdirs()
        File(noBackupFilesDir, "${NotesServices.ATTACHMENTS_FOLDER}/${UUID.randomUUID()}").writeBytes(byteArrayOf(1))
        TestNotes(this, database = NotesDatabase.open(file), databaseFile = file)
    }
}

/** Notes' app class on a phone that lost `notes.db`, but not the stream of an attached file: it opens the file as `NotesApp` does. */
class LostNotesApp : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    override val test: TestNotes by lazy {
        loseDatabase(this, NotesServices.ATTACHMENTS_FOLDER)
        val file = NotesDatabase.file(this)
        TestNotes(this, database = NotesDatabase.open(file), databaseFile = file)
    }
}

/** Notes' app class on a phone that lost `notes.db`, but not its write-ahead file: it opens the file as `NotesApp` does. */
class NotesAppWithOnlyChanges : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    override val test: TestNotes by lazy {
        loseAllButChanges(this, NotesDatabase.FILE_NAME)
        val file = NotesDatabase.file(this)
        TestNotes(this, database = NotesDatabase.open(file), databaseFile = file)
    }
}

/** Notes' app class on a phone that lost `notes.db` and all else of it, after an earlier start: it opens the file as `NotesApp` does. */
class NotesAppWithNothingLeft : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    override val test: TestNotes by lazy {
        loseEverything(this, NotesDatabase.FILE_NAME)
        val file = NotesDatabase.file(this)
        TestNotes(this, database = NotesDatabase.open(file), databaseFile = file)
    }
}
