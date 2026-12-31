package app.shkriuss.core.security

import android.content.ComponentName
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.Remains
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.putLostAside
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The question about a damaged database file ([DamagedFileGate]) and its
 * section of Settings ([DamagedFileSection]). The start of the app that
 * follows both answers ends the process, so here it is only counted; what
 * the next start does is a new [DatabaseFile].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestHostApp::class)
class DamagedFileGateTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private val context get() = RuntimeEnvironment.getApplication()
    private val path: File get() = context.getDatabasePath(NAME)
    private val file by lazy { DatabaseFile(context, NAME, listOf(FOLDER)) }

    /** How often the app was started again. */
    private var starts = 0

    @Test
    fun theScreensOfTheAppShowWhileTheFileIsFine() {
        showGate()

        compose.onNodeWithText(CONTENT).assertExists()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
    }

    /** As when a screen reads the damaged part of the file. */
    @Test
    fun theQuestionTakesThePlaceOfTheScreensAsSoonAsTheDamageIsFound() {
        showGate()

        findDamaged(file)
        waitFor(TITLE)

        compose.onNodeWithText(BODY).assertExists()
        compose.onNodeWithText(CONTENT).assertDoesNotExist()
        assertEquals(0, starts)
    }

    @Test
    fun tryAgainAsksAgainWhileTheFileIsDamaged() {
        findDamaged(file)
        val damaged = path.readBytes()
        showGate()

        compose.onNodeWithText("Try again").performClick()
        waitFor("Checking the file")
        waitFor(TITLE)

        assertEquals(0, starts)
        assertTrue(damaged.contentEquals(path.readBytes()))
    }

    @Test
    fun tryAgainStartsTheAppAgainIfTheFileIsFineNow() {
        findDamaged(file)
        assertTrue(path.delete())
        SQLiteDatabase.openOrCreateDatabase(path, null).use { it.execSQL("CREATE TABLE fine (id INTEGER)") }
        showGate()

        compose.onNodeWithText("Try again").performClick()
        waitForTheStart()

        assertFalse(DatabaseFile(context, NAME, folders = emptyList()).isDamaged.value)
    }

    /** A lost file has its own words in the question, in "Start empty?" and in Settings. */
    @Test
    fun aLostFileHasItsOwnWords() {
        loseDatabase(context, FOLDER)
        val lost = DatabaseFile(context, NAME, listOf(FOLDER))
        show { DamagedFileGate(lost, WORDS_WITH_LOST) { ShkText(CONTENT) } }

        compose.onNodeWithText(LOST_TITLE).assertExists()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.onNodeWithText("Start empty").performClick()
        compose.onNodeWithText(LOST_START).assertExists()
    }

    /** The write-ahead file alone, in an app without files of its records too. */
    @Test
    fun aLostFileOfWhichOnlyTheChangesAreLeftHasItsOwnWords() {
        loseAllButChanges(context, NAME)
        val lost = DatabaseFile(context, NAME, folders = emptyList())
        show { DamagedFileGate(lost, WORDS_WITH_LOST) { ShkText(CONTENT) } }

        compose.onNodeWithText(LOST_TITLE).assertExists()
        compose.onNodeWithText("Start empty").performClick()
        compose.onNodeWithText(CHANGES_START).assertExists()
        compose.onNodeWithText(LOST_START).assertDoesNotExist()
    }

    /** Nothing goes aside then, so Settings has nothing to delete after the start that follows. */
    @Test
    fun aLostFileOfWhichNothingIsLeftHasItsOwnWordsAndLeavesNothingInSettings() {
        loseEverything(context, NAME)
        val lost = DatabaseFile(context, NAME, folders = emptyList())
        show { DamagedFileGate(lost, WORDS_WITH_LOST) { ShkText(CONTENT) } }

        compose.onNodeWithText(LOST_TITLE).assertExists()
        compose.onNodeWithText("Start empty").performClick()
        compose.onNodeWithText(NOTHING_START).assertExists()
        compose.onNode(hasText("Start empty") and hasAnyAncestor(isDialog())).performClick()
        waitForTheStart()

        val next = DatabaseFile(context, NAME, folders = emptyList())
        assertFalse(next.isDamaged.value)
        assertTrue(runBlocking { next.setAside() }.isEmpty())
    }

    @Test
    fun settingsSaysThatOnlyTheChangesOfALostFileAreLeft() {
        putChangesAside(context, NAME, MAY)
        showSection(WORDS_WITH_LOST)
        waitFor("Damaged file")

        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").performClick()
        compose.onNodeWithText(CHANGES_DELETE).assertExists()
    }

    @Test
    fun settingsSaysWhatIsLeftOfALostFile() {
        putDamagedAside(context, NAME, MAY)
        putLostAside(context, NAME, FOLDER, MAY + DAY)
        showSection(WORDS_WITH_LOST)
        waitFor("Damaged file")

        compose.onNodeWithText("Put aside on May 5, 2026, 8.2 kB").performClick()
        compose.onNodeWithText(LOST_DELETE).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").performClick()
        compose.onNodeWithText(DELETE).assertExists()
        compose.onNodeWithText(LOST_DELETE).assertDoesNotExist()
    }

    @Test
    fun startEmptyAsksFirst() {
        findDamaged(file)
        showGate()

        compose.onNodeWithText("Start empty").performClick()
        compose.onNodeWithText("Start empty?").assertExists()
        compose.onNodeWithText(START).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Start empty?").assertDoesNotExist()
        assertEquals(0, starts)
        assertTrue(DatabaseFile(context, NAME, folders = emptyList()).isDamaged.value)
    }

    @Test
    fun startEmptyPutsTheFileAsideAtTheNextStart() {
        findDamaged(file)
        val damaged = path.readBytes()
        showGate()

        compose.onNodeWithText("Start empty").performClick()
        compose.onNode(hasText("Start empty") and hasAnyAncestor(isDialog())).performClick()
        waitForTheStart()

        assertTrue("Nothing moves before the next start", damaged.contentEquals(path.readBytes()))
        val next = DatabaseFile(context, NAME, folders = emptyList())
        assertFalse(next.isDamaged.value)
        assertFalse(path.exists())
        assertEquals(damaged.size.toLong(), runBlocking { next.setAside() }.single().bytes)
    }

    @Test
    fun settingsShowsNothingWithoutADamagedFile() {
        showSection()

        compose.onNodeWithText(CONTENT).assertExists()
        compose.onNodeWithText("Damaged file").assertDoesNotExist()
    }

    @Test
    fun settingsDeletesTheFileOnlyAfterAYes() {
        putDamagedAside(context, NAME, MAY)
        showSection()
        waitFor("Damaged file")

        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").performClick()
        compose.onNodeWithText("Delete the damaged file?").assertExists()
        compose.onNode(hasText("May 4, 2026", substring = true) and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(1, runBlocking { file.setAside() }.size)

        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("Damaged file")).fetchSemanticsNodes().isEmpty() }

        assertTrue(runBlocking { file.setAside() }.isEmpty())
    }

    @Test
    fun settingsShowsEachFileThatWasPutAside() {
        putDamagedAside(context, NAME, MAY)
        putDamagedAside(context, NAME, MAY + DAY)
        showSection()
        waitFor("Damaged file")

        compose.onNodeWithText("Put aside on May 5, 2026, 8.2 kB").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("May 5", substring = true)).fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").assertExists()
    }

    /** A file with a random key, then a recovery key, and the move of the file keys while a damaged file is put aside. */
    @Test
    fun theOldFileKeysGoWithTheLastFileThatWasPutAside() {
        putDamagedAside(context, NAME, MAY)
        putDamagedAside(context, NAME, MAY + DAY)
        val crypto = (context as TestHostApp).crypto
        crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", crypto.files.newFileKey())
        crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())
        crypto.setup.finishFileKeyMove(keepOld = true)
        val kept = File(context.filesDir, "shk-keys/file-key-kept")
        assertTrue(kept.exists())
        showSection()
        waitFor("Damaged file")

        compose.onNodeWithText("Put aside on May 5, 2026, 8.2 kB").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("May 5", substring = true)).fetchSemanticsNodes().isEmpty() }
        assertTrue("one damaged file still needs them", kept.exists())

        compose.onNodeWithText("Put aside on May 4, 2026, 8.2 kB").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("Damaged file")).fetchSemanticsNodes().isEmpty() }
        assertFalse(kept.exists())
    }

    /** Android's settings offer no calendar in the language, and `java.time` refuses the patterns for the Chinese one. */
    @Test
    fun aCalendarInTheLanguageChangesNoDateOfTheSection() {
        putDamagedAside(context, NAME, MAY)
        show {
            val withCalendar = Configuration(LocalConfiguration.current).apply { setLocale(Locale.forLanguageTag("en-US-u-ca-chinese")) }
            CompositionLocalProvider(LocalConfiguration provides withCalendar) { Column { DamagedFileSection(file, WORDS) } }
        }

        waitFor("Put aside on May 4, 2026, 8.2 kB")
    }

    private fun showGate() = show { DamagedFileGate(file, WORDS) { ShkText(CONTENT) } }

    private fun showSection(words: DamagedFileWords = WORDS) = show {
        Column {
            DamagedFileSection(file, words)
            ShkText(CONTENT)
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            ShkTheme { CompositionLocalProvider(LocalStartAgain provides { starts++ }, content = content) }
        }
        compose.waitForIdle()
    }

    private fun waitFor(text: String) = compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    /** Each look lets the main thread run what waits for it. */
    private fun waitForTheStart() = compose.waitUntil(WAIT_MILLIS) {
        compose.waitForIdle()
        starts == 1
    }

    private companion object {
        const val NAME = "gate-test.db"
        const val FOLDER = "gate-test-files"
        const val CONTENT = "The screens of the app"
        const val WAIT_MILLIS = 5_000L

        /** 4 May 2026, 12:00 UTC, and one day. */
        const val MAY = 1_777_896_000_000L
        const val DAY = 86_400_000L

        /** Words of this module in place of an app's own. */
        val WORDS = DamagedFileWords(R.string.sec_failed, R.string.sec_unfinished, R.string.sec_no_key, R.string.sec_set_up)
        val TITLE: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_failed)
        val BODY: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_unfinished)
        val START: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_no_key)

        /** With the date the file was put aside in it. */
        val DELETE: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_set_up, "May 4, 2026")

        /** The same with words of this module for a file that is lost. */
        val WORDS_WITH_LOST = DamagedFileWords(
            R.string.sec_failed,
            R.string.sec_unfinished,
            R.string.sec_no_key,
            R.string.sec_set_up,
            lost = mapOf(
                Remains.FILES to DamagedFileWords(R.string.sec_show_damaged, R.string.sec_show_enter, R.string.sec_lock_damaged, R.string.sec_get_keys_damaged),
                Remains.CHANGES to DamagedFileWords(R.string.sec_show_damaged, R.string.sec_show_enter, R.string.sec_get_keys_done_title, R.string.sec_lock_not_now),
                Remains.NOTHING to DamagedFileWords(R.string.sec_show_damaged, R.string.sec_show_enter, R.string.sec_repair, delete = null),
            ),
        )
        val LOST_TITLE: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_show_damaged)
        val LOST_START: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_lock_damaged)
        val LOST_DELETE: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_get_keys_damaged)
        val CHANGES_START: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_get_keys_done_title)
        val NOTHING_START: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_repair)
        val CHANGES_DELETE: String get() = RuntimeEnvironment.getApplication().getString(R.string.sec_lock_not_now)
    }
}
