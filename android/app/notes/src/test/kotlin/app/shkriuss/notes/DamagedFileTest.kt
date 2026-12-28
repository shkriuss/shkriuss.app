package app.shkriuss.notes

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.R
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Notes on a phone whose `notes.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. The work of
 * a start runs first, as in `NotesApp`: the sweep must leave everything as
 * the fault left it ([FaultyNotesApp]). What the two answers do is in the
 * tests of `core/data` and `core/security`: here the start of the app that
 * follows them would end the test.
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
    fun theAppStartsOnADamagedFileAndAsks() {
        check.aDamagedFileStays(R.string.notes_damaged_title, R.string.notes_damaged_body, R.string.notes_damaged_start_empty)
        assertTheStreamStays()
    }

    /**
     * `notes.db` is gone, and the stream of an attached file is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostNotesApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        check.theFilesOfALostDatabaseStay(R.string.notes_lost_title, R.string.notes_lost_body, R.string.notes_lost_start_empty)
        assertTheStreamStays()
    }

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

    /**
     * The very first start, on a phone whose storage takes no file: Notes
     * says so and stays open (docs/architecture/data.md, "Storage that
     * opens no file").
     */
    @Test
    @Config(application = NotesAppOnStorageThatTakesNoFile::class)
    fun theFirstStartOnStorageThatTakesNoFileSaysSo() {
        ActivityScenario.launch(NotesActivity::class.java).use {
            compose.waitForText(ApplicationProvider.getApplicationContext<Context>().getString(R.string.notes_could_not_open))
        }
    }

    @Test
    @Config(application = UnlockedNotesApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()

    /** The stream of the attached file has the bytes that it had before the app started. */
    private fun assertTheStreamStays() {
        val app = ApplicationProvider.getApplicationContext<FaultyNotesApp>()
        val stream = checkNotNull(app.stream) { "The app class of this test leaves no stream" }
        assertArrayEquals("the stream changed", app.streamBytes, stream.readBytes())
    }
}

/**
 * Notes' app class after a fault of the phone's storage, which [makeFault]
 * makes. Then it opens `notes.db` as `NotesApp` does, and runs the work of
 * a start to its end, as `NotesApp` begins it: the sweep, which deletes
 * every stream that no note needs.
 */
abstract class FaultyNotesApp : UnlockedAppForTests(NotesServices.APP_NAME), NotesTestApp {
    /** The stream of an attached file that the fault left, or null if it left none. */
    var stream: File? = null
        private set

    /** What [stream] held before the start. */
    var streamBytes: ByteArray? = null
        private set

    override val test: TestNotes by lazy {
        stream = makeFault()
        streamBytes = stream?.readBytes()
        val file = NotesDatabase.file(this)
        TestNotes(this, database = NotesDatabase.open(file), databaseFile = file)
    }

    /** Leaves the storage as the fault does. Returns the stream of an attached file, if one is left. */
    protected abstract fun makeFault(): File?

    override fun onCreate() {
        super.onCreate()
        val jobs = test.services.scope.coroutineContext.job
        val before = jobs.children.toSet()
        // Held until the jobs of the start are known: a job that they start, such as a later try of a checkpoint, is not waited for.
        test.work.hold()
        val withoutEnd = test.services.start()
        val ofTheStart = jobs.children.toSet() - before - withoutEnd
        check(ofTheStart.isNotEmpty()) { "The start has no work" }
        test.work.letGo()
        runBlocking { withTimeout(START_MILLIS) { ofTheStart.joinAll() } }
    }

    private companion object {
        const val START_MILLIS = 20_000L
    }
}

/** Notes' app class on a phone whose `notes.db` is damaged, beside the stream of an attached file. */
class DamagedNotesApp : FaultyNotesApp() {
    override fun makeFault(): File {
        writeDamaged(NotesDatabase.file(this))
        val stream = File(noBackupFilesDir, "${NotesServices.ATTACHMENTS_FOLDER}/${UUID.randomUUID()}")
        checkNotNull(stream.parentFile).mkdirs()
        return stream.apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }
}

/** Notes' app class on a phone that lost `notes.db`, but not the stream of an attached file. */
class LostNotesApp : FaultyNotesApp() {
    override fun makeFault(): File = loseDatabase(this, NotesServices.ATTACHMENTS_FOLDER)
}

/** Notes' app class on a phone that lost `notes.db`, but not its write-ahead file. */
class NotesAppWithOnlyChanges : FaultyNotesApp() {
    override fun makeFault(): File? {
        loseAllButChanges(this, NotesDatabase.FILE_NAME)
        return null
    }
}

/** Notes' app class at its first start, on a phone where nothing can be made in the folder of the databases: a file is in its place. */
class NotesAppOnStorageThatTakesNoFile : FaultyNotesApp() {
    override fun makeFault(): File? {
        val folder = checkNotNull(getDatabasePath(NotesDatabase.FILE_NAME).parentFile)
        folder.deleteRecursively()
        check(folder.createNewFile()) { "The folder of the databases is still there" }
        return null
    }
}

/** Notes' app class on a phone that lost `notes.db` and all else of it, after an earlier start. */
class NotesAppWithNothingLeft : FaultyNotesApp() {
    override fun makeFault(): File? {
        loseEverything(this, NotesDatabase.FILE_NAME)
        return null
    }
}
