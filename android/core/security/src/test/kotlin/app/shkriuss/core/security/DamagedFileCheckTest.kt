package app.shkriuss.core.security

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.Remains
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The check that a damaged or lost database file leads to the question
 * (`DamagedFileCheck` of `core/testing`), on a sample app: it passes an app
 * that puts its screens in [DamagedFileGate], and fails for each fault that
 * a test here gives it. It is here because `core/testing` itself has no
 * Compose.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = DamagedSampleApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileCheckTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as DamagedSampleApp
    private val database: File get() = app.getDatabasePath(DATABASE)
    private val changes: File get() = File("${database.path}-wal")
    private val files: File get() = File(app.noBackupFilesDir, FOLDER)

    /** The sample screen is in no manifest, so it is added to Robolectric's package manager first. */
    @Before
    fun addTheScreen() {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, DamagedSampleScreen::class.java))
    }

    private fun checkOf(fileFolder: String?) =
        DamagedFileCheck(compose, DamagedSampleScreen::class.java, DATABASE, fileFolder, settings = SETTINGS)

    private val check by lazy { checkOf(FOLDER) }

    // The four states of the file, as the app classes of an app's tests make them, each with the call that an app's test makes.

    private fun aDamagedFile() {
        app.openFile = {
            sampleFile().also {
                findDamaged(it)
                loseDatabase(app, FOLDER)
            }
        }
        check.aDamagedFileStays(DAMAGED.title, DAMAGED.body, DAMAGED.startEmpty)
    }

    private fun onlyFilesAreLeft() {
        app.openFile = {
            loseDatabase(app, FOLDER)
            sampleFile()
        }
        check.theFilesOfALostDatabaseStay(FILES.title, FILES.body, FILES.startEmpty)
    }

    private fun onlyChangesAreLeft() {
        app.openFile = {
            loseAllButChanges(app, DATABASE)
            sampleFile()
        }
        check.theChangesOfALostDatabaseStay(CHANGES.title, CHANGES.body, CHANGES.startEmpty)
    }

    private fun nothingIsLeft() {
        app.openFile = {
            loseEverything(app, DATABASE)
            sampleFile()
        }
        check.aDatabaseOfWhichNothingIsLeftIsMissed(NOTHING.title, NOTHING.body, NOTHING.startEmpty)
    }

    private fun sampleFile() = DatabaseFile(app, DATABASE, listOf(FOLDER))

    private fun assertFails(message: String, call: () -> Unit) {
        val failure = assertThrows(AssertionError::class.java) { call() }.message.orEmpty()
        assertTrue(failure, failure.contains(message))
    }

    private fun assertNeverShows(call: () -> Unit) {
        assertThrows(ComposeTimeoutException::class.java) { call() }
    }

    // What passes.

    @Test
    fun anAppThatAsksAboutADamagedFilePasses() = aDamagedFile()

    @Test
    fun anAppThatAsksWhenOnlyItsFilesAreLeftPasses() = onlyFilesAreLeft()

    @Test
    fun anAppThatAsksWhenOnlyItsChangesAreLeftPasses() = onlyChangesAreLeft()

    @Test
    fun anAppThatAsksWhenNothingIsLeftPasses() = nothingIsLeft()

    @Test
    fun anAppWhoseSettingsDeleteWhatWasPutAsidePasses() = check.settingsDeletesTheFileThatWasPutAside()

    // What the screen shows wrongly.

    @Test
    fun anAppThatDoesNotAskFails() {
        app.screen = { SampleScreens(it) }
        assertNeverShows { onlyChangesAreLeft() }
    }

    @Test
    fun anAppThatShowsItsOwnScreensBesideTheQuestionFails() {
        app.screen = { file ->
            Column {
                ShkListItem(headline = stringResource(SETTINGS), onClick = {})
                DamagedFileGate(file, WORDS) { SampleScreens(file) }
            }
        }
        assertFails("Failed: assertDoesNotExist") { aDamagedFile() }
    }

    @Test
    fun theBodyOfAnotherLossFails() {
        showWords(DamagedFileWords(CHANGES.title, NOTHING.body, CHANGES.startEmpty, delete = null))
        assertFails("Failed: assertExists") { onlyChangesAreLeft() }
    }

    @Test
    fun theWordsOfAnotherLossBeforeStartEmptyFail() {
        showWords(DamagedFileWords(CHANGES.title, CHANGES.body, NOTHING.startEmpty, delete = null))
        assertNeverShows { onlyChangesAreLeft() }
    }

    private fun showWords(words: DamagedFileWords) {
        app.screen = { file -> DamagedFileGate(file, DamagedFileWords(DAMAGED.title, DAMAGED.body, DAMAGED.startEmpty, delete = null, lost = mapOf(Remains.CHANGES to words))) {} }
    }

    /** The way to Settings works, but only TalkBack is told its name. */
    @Test
    fun aWayToSettingsThatShowsNoNameFails() {
        app.screen = { file ->
            var open by remember { mutableStateOf(false) }
            if (open) {
                Column { DamagedFileSection(file, WORDS) }
            } else {
                Box(Modifier.size(48.dp).clickable { open = true }.semantics { contentDescription = app.getString(SETTINGS) })
            }
        }
        assertNeverShows { check.settingsDeletesTheFileThatWasPutAside() }
    }

    // What the start does to the files.

    @Test
    fun aStartThatChangesTheDamagedFileFails() {
        app.atStart = { database.writeBytes(database.readBytes().also { it[it.size - 1] = 0 }) }
        assertFails("$DATABASE changed") { aDamagedFile() }
    }

    @Test
    fun aStartThatSweepsTheFilesFails() {
        app.atStart = { files.listFiles().orEmpty().forEach { it.delete() } }
        assertFails("files in $FOLDER") { aDamagedFile() }
    }

    @Test
    fun aStartThatSweepsTheFilesOfALostDatabaseFails() {
        app.atStart = { files.listFiles().orEmpty().forEach { it.delete() } }
        assertFails("files in $FOLDER") { onlyFilesAreLeft() }
    }

    @Test
    fun aStartThatMakesANewDatabaseBesideTheFilesFails() {
        app.atStart = { database.writeText("new") }
        assertFails("$DATABASE was made again") { onlyFilesAreLeft() }
    }

    @Test
    fun aStartThatMakesANewDatabaseBesideTheChangesFails() {
        app.atStart = { database.writeText("new") }
        assertFails("$DATABASE was made again") { onlyChangesAreLeft() }
    }

    @Test
    fun aStartThatEmptiesTheChangesFails() {
        app.atStart = { changes.writeText("") }
        assertFails("$DATABASE-wal changed") { onlyChangesAreLeft() }
    }

    @Test
    fun aStartThatMakesANewDatabaseWhereNothingIsLeftFails() {
        app.atStart = { database.writeText("new") }
        assertFails("$DATABASE was made again") { nothingIsLeft() }
    }

    // Settings, and an app that stores no files.

    @Test
    fun aSectionThatGoesWithoutDeletingTheFileFails() {
        app.screen = { SampleScreens(it) { SectionThatDeletesNothing(goes = true) } }
        assertFails("files that are still put aside") { check.settingsDeletesTheFileThatWasPutAside() }
    }

    @Test
    fun aSectionThatStaysFails() {
        app.screen = { SampleScreens(it) { SectionThatDeletesNothing(goes = false) } }
        assertNeverShows { check.settingsDeletesTheFileThatWasPutAside() }
    }

    @Test
    fun anAppThatStoresNoFilesHasNoneToKeep() {
        assertThrows(IllegalStateException::class.java) {
            checkOf(fileFolder = null).theFilesOfALostDatabaseStay(FILES.title, FILES.body, FILES.startEmpty)
        }
    }
}

/** The app class of [DamagedFileCheckTest]. A test says how its file is, what it shows and what its start does beside that. */
class DamagedSampleApp : UnlockedAppForTests(AppName.of("water")) {
    /** Makes the damage and opens the file. Without a word, as an app on a new phone. */
    var openFile: () -> DatabaseFile = { DatabaseFile(this, DATABASE, listOf(FOLDER)) }

    /** What the start of the app does beside showing its screen. */
    var atStart: () -> Unit = {}

    /** What the app shows. Without a word, its screens behind the question, as every app does. */
    var screen: @Composable (DatabaseFile) -> Unit = { file -> DamagedFileGate(file, WORDS) { SampleScreens(file) } }

    val file: DatabaseFile by lazy { openFile() }
}

/** The one screen of [DamagedSampleApp]. */
class DamagedSampleScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DamagedSampleApp
        val file = app.file
        app.atStart()
        setContent { ShkTheme { app.screen(file) } }
    }
}

/** The app's own screens: the way to Settings, and Settings with [section]. */
@Composable
private fun SampleScreens(file: DatabaseFile, section: @Composable ColumnScope.() -> Unit = { DamagedFileSection(file, WORDS) }) {
    var open by remember { mutableStateOf(false) }
    Column {
        if (open) section() else ShkListItem(headline = stringResource(SETTINGS), onClick = { open = true })
    }
}

/** A section "Damaged file" that asks, and deletes nothing. After the yes it [goes], or stays. */
@Composable
private fun SectionThatDeletesNothing(goes: Boolean) {
    var asking by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    if (gone) return
    ShkText(stringResource(R.string.sec_damaged_section))
    ShkListItem(headline = stringResource(R.string.sec_damaged_delete), onClick = { asking = true })
    if (asking) {
        ShkText(stringResource(R.string.sec_damaged_delete_question))
        ShkListItem(headline = stringResource(R.string.sec_damaged_delete_confirm), onClick = { gone = goes })
    }
}

/** The three texts of a question. */
private class Question(@param:StringRes val title: Int, @param:StringRes val body: Int, @param:StringRes val startEmpty: Int) {
    fun words(lost: Map<Remains, DamagedFileWords> = emptyMap()) = DamagedFileWords(title, body, startEmpty, R.string.sec_set_up, lost)
}

private const val DATABASE = "check-test.db"
private const val FOLDER = "check-test-files"

// Words of this module in place of an app's own: each loss has its own body and its own words before "Start empty".
private val SETTINGS = R.string.sec_done
private val DAMAGED = Question(R.string.sec_failed, R.string.sec_unfinished, R.string.sec_no_key)
private val FILES = Question(R.string.sec_show_damaged, R.string.sec_show_enter, R.string.sec_lock_damaged)
private val CHANGES = Question(R.string.sec_show_damaged, R.string.sec_lock_not_now, R.string.sec_get_keys_done_title)
private val NOTHING = Question(R.string.sec_show_damaged, R.string.sec_get_keys_damaged, R.string.sec_repair)
private val WORDS = DAMAGED.words(
    lost = mapOf(Remains.FILES to FILES.words(), Remains.CHANGES to CHANGES.words(), Remains.NOTHING to NOTHING.words()),
)
