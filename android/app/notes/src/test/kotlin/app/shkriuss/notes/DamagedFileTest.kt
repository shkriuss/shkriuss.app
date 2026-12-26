package app.shkriuss.notes

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.R
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of an attached file, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedNotesApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.waitForText(words(R.string.notes_damaged_title))
            compose.onNodeWithText(words(R.string.notes_damaged_body)).assertExists()
            compose.onNodeWithText(words(R.string.notes_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.notes_damaged_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertArrayEquals((context as DamagedNotesApp).damaged, context.getDatabasePath(NotesDatabase.FILE_NAME).readBytes())
        assertEquals(1, File(context.noBackupFilesDir, NotesServices.ATTACHMENTS_FOLDER).list()?.size)
    }

    /**
     * `notes.db` is gone, and the stream of an attached file is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostNotesApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.waitForText(words(R.string.notes_lost_title))
            compose.onNodeWithText(words(R.string.notes_lost_body)).assertExists()
            compose.onNodeWithText(words(R.string.notes_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.notes_lost_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(NotesDatabase.FILE_NAME).exists())
        assertEquals(1, File(context.noBackupFilesDir, NotesServices.ATTACHMENTS_FOLDER).list()?.size)
    }

    /**
     * `notes.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = NotesAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() {
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.waitForText(words(R.string.notes_lost_title))
            compose.onNodeWithText(words(R.string.notes_lost_changes_body)).assertExists()
            compose.onNodeWithText(words(R.string.notes_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.notes_lost_changes_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        val file = context.getDatabasePath(NotesDatabase.FILE_NAME)
        assertFalse(file.exists())
        assertArrayEquals((context as NotesAppWithOnlyChanges).left, File("${file.path}-wal").readBytes())
    }

    /** `notes.db` is gone, and so is all else of it. Without a word, Notes would start as on a new phone. */
    @Test
    @Config(application = NotesAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() {
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.waitForText(words(R.string.notes_lost_title))
            compose.onNodeWithText(words(R.string.notes_lost_nothing_body)).assertExists()
            compose.onNodeWithText(words(R.string.notes_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.notes_lost_nothing_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(NotesDatabase.FILE_NAME).exists())
    }

    @Test
    @Config(application = UnlockedNotesApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() {
        putDamagedAside(context, NotesDatabase.FILE_NAME, THE_DAY_BEFORE)
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.tap(R.string.notes_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
            compose.tap(SecurityR.string.sec_damaged_delete_confirm)
            compose.waitForGone(hasText(words(SecurityR.string.sec_damaged_section)))
        }

        assertEquals(0, File(context.noBackupFilesDir, "shk-damaged").listFiles().orEmpty().size)
    }

    private companion object {
        /** 15 November 2026, 12:00 UTC. */
        const val THE_DAY_BEFORE = 1_794_744_000_000L
    }
}

/** Notes' app class on a phone whose `notes.db` is damaged: it opens the file as `NotesApp` does. */
class DamagedNotesApp : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    /** The bytes of the damaged file. */
    lateinit var damaged: ByteArray
        private set

    override val test: TestNotes by lazy {
        val file = NotesDatabase.file(this)
        damaged = writeDamaged(file)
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
    /** The bytes of the write-ahead file. */
    lateinit var left: ByteArray
        private set

    override val test: TestNotes by lazy {
        left = loseAllButChanges(this, NotesDatabase.FILE_NAME).readBytes()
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
