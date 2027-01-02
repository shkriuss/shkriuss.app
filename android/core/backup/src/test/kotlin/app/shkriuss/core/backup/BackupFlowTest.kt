package app.shkriuss.core.backup

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.children
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.security.AppLockActivity
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The section "Backup" ([BackupSectionContent]) and [BackupFlow] on one
 * screen of an app, as Settings and the app's screens have them: a tap on
 * a row, the file picker, and the dialogs of a backup and a restore that
 * work, also when the recovery key is not there yet; and the ways on to the
 * app lock and to sync. The app is a [FakeApp] with real keys and the
 * documents of a test file picker. [BackupWordsTest] has the words of every dialog.
 *
 * Robolectric shows no file picker and no screen of `core/security`: the
 * test reads which one was opened, and closes it as the user would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithKeys::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupFlowTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val temporary = TemporaryFolder()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(temporary).around(PlainActivity()).around(compose)

    private val scenario get() = compose.activityRule.scenario
    private val document = TestDocuments.uri("lists.shkbackup")
    private lateinit var app: FakeApp
    private lateinit var model: BackupViewModel
    private lateinit var firstNeed: RecoveryKeyFirstNeedState
    private var recoveryKey by mutableStateOf(RecoveryKeyLine.SET_UP)

    /** What the app does at a tap on a row, or null for what every app does. */
    private var startOfRows: ((RecoveryKeyNeed) -> Unit)? = null

    /** How often the app read its keys for [model], and how often it was told to go on with sync. */
    private var keyReads = 0
    private var syncs = 0

    @Before
    fun aFilePickerAndAnAppWithTwoLists() {
        pickerDocuments()
        app = FakeApp(temporary.newFolder()).apply { add(record(1), record(2), record(3, deletedAt = TestClock.START_MILLIS)) }
    }

    @After
    fun theDocumentsOpenAgain() {
        TestDocuments.onOpen = {}
    }

    /** The app opens its Settings. It says [ofBackups] about its backups, and [words] in their dialogs. */
    private fun show(ofBackups: AppBackup = CountsNotes, words: BackupWords = LISTS) {
        val context = RuntimeEnvironment.getApplication()
        val crypto = (context as SecurityHost).crypto
        val file = if (ofBackups.files is BackupFiles.Stored) databaseFile("scans") else databaseFile()
        val runner = BackupRunner(context, crypto, WATER, ofBackups, file, app, TestClock(), { ZoneOffset.UTC }, Dispatchers.Unconfined)
        model = BackupViewModel(runner, { keyReads++ })
        compose.setContent {
            WithLists {
                firstNeed = rememberRecoveryKeyFirstNeedState()
                Column { BackupSectionContent(recoveryKey, firstNeed, startOfRows ?: firstNeed::start) }
                BackupFlow(model, firstNeed, words, goOnWithSync = { syncs++ })
            }
        }
    }

    /** What the app opened without asking for a result, or null. */
    private fun started(): Intent? = shadowOf(RuntimeEnvironment.getApplication() as Application).peekNextStartedActivity()

    /** Waits until the keys were read on the thread for it, and what followed on the main thread has ended. */
    private fun waitUntilTheNeedIsDone(done: () -> Boolean) = compose.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun assertNoDialog() = compose.onAllNodes(isDialog()).assertCountEquals(0)

    // The section "Backup" of Settings.

    @Test
    fun theSectionHasAHeaderAndTwoRowsThatCanBeTapped() {
        show()

        compose.onNode(hasText("Backup")).assert(isHeading())
        listOf("Make a backup", "Restore a backup").forEach {
            compose.onNode(hasText(it) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }
        listOf(NO_KEY, UNFINISHED).forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
    }

    @Test
    fun theNoteIsTextAndTheRowsStayEnabledUnderIt() {
        show()
        listOf(RecoveryKeyLine.NOT_SET_UP to NO_KEY, RecoveryKeyLine.UNFINISHED to UNFINISHED).forEach { (now, words) ->
            recoveryKey = now
            compose.waitForIdle()

            compose.onNode(hasText(words)).assert(!hasClickAction())
            compose.onAllNodes(hasText(NO_KEY) or hasText(UNFINISHED)).assertCountEquals(1)
            compose.onAllNodes(hasClickAction() and isEnabled()).assertCountEquals(2)
        }
    }

    /** An app that has its recovery key is never told that it has none, also while nobody can tell. */
    @Test
    fun noNoteShowsWithARecoveryKeyOrWhileItCannotBeRead() {
        show()
        listOf(RecoveryKeyLine.SET_UP, RecoveryKeyLine.NOT_READ).forEach { now ->
            recoveryKey = RecoveryKeyLine.NOT_SET_UP
            compose.waitForIdle()
            compose.onNode(hasText(NO_KEY)).assertExists()

            recoveryKey = now
            compose.waitForIdle()

            compose.onAllNodes(hasText(NO_KEY) or hasText(UNFINISHED)).assertCountEquals(0)
            compose.onAllNodes(hasClickAction() and isEnabled()).assertCountEquals(2)
        }
    }

    /** An app that is busy with its files says so, and neither dialog nor picker opens. */
    @Test
    fun anAppCanAnswerATapOnARowItself() {
        val tapped = mutableListOf<RecoveryKeyNeed>()
        startOfRows = { tapped += it }
        show()

        compose.tap("Make a backup")
        compose.tap("Restore a backup")
        compose.waitForIdle()

        assertEquals(listOf(RecoveryKeyNeed.BACKUP, RecoveryKeyNeed.RESTORE), tapped)
        assertNull(scenario.openedForResult())
        assertNoDialog()
    }

    // A backup and a restore.

    @Test
    fun aBackupAsksForItsPlaceIsWrittenAndSaysHowManyItHolds() {
        show()

        compose.tap("Make a backup")
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("water-2026-01-01.shkbackup", picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("the keys are read first", 1, keyReads)
        assertNoDialog()
        compose.theOpenedScreenCloses(scenario, picked = document)

        compose.waitForText("The backup is written and checked. It holds 2 lists.")
        assertTrue(TestDocuments.file("lists.shkbackup").length() > 0)
        compose.tap("OK")
        compose.waitForGone(isDialog())
        assertNull("nothing opens after it", scenario.openedForResult())
        assertEquals(0, syncs)
    }

    @Test
    fun aRestoreAsksForTheFileThenAsksTheUserAndThenRestores() {
        show()
        model.write(document)
        compose.waitForText("Backup written")
        compose.tap("OK")
        app.records.clear()

        compose.tap("Restore a backup")
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario, picked = document)
        compose.waitForText("Restore this backup?")
        compose.onNode(hasText("It holds 2 lists.", substring = true)).assertExists()
        assertEquals("nothing is restored before the answer", 0, app.restores)
        compose.tap("Restore")

        compose.waitForText("Backup restored")
        assertEquals(3, app.records.size)
        compose.tap("OK")
        compose.waitForGone(isDialog())
        assertEquals(0, syncs)
    }

    @Test
    fun cancelAtTheQuestionRestoresNothing() {
        show()
        model.write(document)
        compose.waitForText("Backup written")
        compose.tap("OK")

        compose.tap("Restore a backup")
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario, picked = document)
        compose.waitForText("Restore this backup?")
        compose.tap("Cancel")

        compose.waitForGone(isDialog())
        assertEquals(0, app.restores)
    }

    /** True if Android keeps the screen on for anything in the app's window. */
    private fun keepsTheScreenOn(): Boolean {
        fun View.keeps(): Boolean = keepScreenOn || (this is ViewGroup && children.any { it.keeps() })
        var on = false
        scenario.onActivity { on = it.window.decorView.keeps() }
        return on
    }

    /** Reading, writing and checking many files takes a while: a phone that goes to sleep meanwhile would hold it up. */
    @Test
    fun inAnAppThatStoresFilesTheScreenStaysOnUntilTheBackupHasEnded() {
        val looked = CompletableDeferred<Unit>()
        val wiped = CompletableDeferred<Unit>()
        show(
            StoresFiles(
                wipe = {
                    wiped.await()
                    true
                },
                look = { show ->
                    show(1, 4)
                    looked.await()
                },
            ),
            LISTS_WITH_SCANS,
        )
        assertFalse(keepsTheScreenOn())

        model.write(document)
        compose.waitForText("Checking your scans")
        assertTrue("from the first dialog on", keepsTheScreenOn())
        wiped.complete(Unit)
        compose.waitFor(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "25%"))
        assertTrue(keepsTheScreenOn())
        looked.complete(Unit)

        compose.waitForText("The backup is written and checked. It holds 2 lists and 0 scans.")
        assertFalse(keepsTheScreenOn())
        model.look(document)
        compose.tap("OK")
        compose.waitForGone(isDialog())
        assertFalse(keepsTheScreenOn())
    }

    @Test
    fun aBackupOfLargeFilesIsStoppedWithItsButton() {
        val goesOn = CompletableDeferred<Unit>()
        show(StoresFiles(large = LargeFiles({ Long.MAX_VALUE }, keepFree = 0)), LISTS_WITH_SCANS)
        val notes = app.records.values.toTypedArray()
        var lists = 0
        // The first list only reads the records. The document is opened for the second.
        app.beforeTheEnd = { if (++lists == 2) goesOn.await() }

        model.write(document)
        compose.waitForText("Writing the backup")
        compose.tap("Stop")

        compose.waitForText("Backup stopped")
        goesOn.complete(Unit)
        compose.waitForIdle()
        compose.tap("OK")
        compose.waitForGone(isDialog())
        assertEquals(emptyList<String>(), notesOfTheBackup())

        compose.waitForText("Damaged or changed")
        compose.tap("OK")
        app.add(*notes)
        model.write(document)
        compose.waitForText("Backup written")
        compose.tap("OK")
        assertEquals("one that is not stopped holds them", notes.map { it.fields.id }, notesOfTheBackup())
    }

    /** The records in the document, or none if it is no backup. */
    private fun notesOfTheBackup(): List<String> {
        app.records.clear()
        model.look(document)
        model.restore()
        return app.records.keys.toList()
    }

    /** A backup of records alone takes a moment. */
    @Test
    fun inAnAppWithoutFilesTheScreenMayGoOffAsAlways() {
        val wiped = CompletableDeferred<Unit>()
        show(
            WipesFirst {
                wiped.await()
                true
            },
        )

        model.write(document)

        compose.waitForText("Writing the backup")
        assertFalse(keepsTheScreenOn())
        wiped.complete(Unit)
        compose.waitForText("Backup written")
    }

    @Test
    fun leavingEitherPickerShowsNothing() {
        show()
        listOf("Make a backup" to Intent.ACTION_CREATE_DOCUMENT, "Restore a backup" to Intent.ACTION_OPEN_DOCUMENT).forEach { (row, action) ->
            compose.tap(row)
            compose.waitForOpened(scenario) { it.action == action }

            compose.theOpenedScreenCloses(scenario, picked = null)

            assertNoDialog()
            assertEquals(BackupScreen(), model.state.value)
        }
    }

    /**
     * The picker's answer comes from another app. A file of the app's own
     * would be opened as the app itself: a backup would be written over it.
     * [BackupDocuments.uriOf] refuses it, for both pickers.
     */
    @Test
    fun aPickerThatAnswersWithAFileOfTheAppIsTakenAsLeft() {
        show()
        val own = File(RuntimeEnvironment.getApplication().filesDir, "own.db").apply { writeText(OWN) }
        listOf("Make a backup" to Intent.ACTION_CREATE_DOCUMENT, "Restore a backup" to Intent.ACTION_OPEN_DOCUMENT).forEach { (row, action) ->
            compose.tap(row)
            compose.waitForOpened(scenario) { it.action == action }

            compose.theOpenedScreenCloses(scenario, picked = Uri.fromFile(own))

            assertNoDialog()
            assertEquals(row, BackupScreen(), model.state.value)
            assertEquals(row, OWN, own.readText())
        }
    }

    // The ways on that are no backup.

    @Test
    fun theAppLockOpensItsScreen() {
        show()

        compose.runOnUiThread { firstNeed.start(RecoveryKeyNeed.APP_LOCK) }

        waitUntilTheNeedIsDone { started() != null }
        assertEquals(AppLockActivity::class.java.name, started()?.component?.className)
        assertNull("a screen that was opened is not opened again", model.state.value.open)
        assertEquals(0, syncs)
        assertNoDialog()
    }

    /** The app may have to read its keys for sync itself, so [model] neither reads them nor opens anything. */
    @Test
    fun syncGoesOnThroughTheFunctionOfTheApp() {
        show()

        compose.runOnUiThread { firstNeed.start(RecoveryKeyNeed.SYNC) }

        waitUntilTheNeedIsDone { syncs > 0 }
        assertEquals(1, syncs)
        assertEquals(0, keyReads)
        assertNull(started())
        assertNoDialog()
        assertEquals(BackupScreen(), model.state.value)
    }

    /** As when a backup is still written once the user is back, and turns on the app lock meanwhile. */
    @Test
    fun aDialogThatShowsDoesNotKeepAScreenFromOpening() {
        show()
        model.write(document)
        compose.waitForText("Backup written")

        model.goOn(RecoveryKeyNeed.APP_LOCK)

        waitUntilTheNeedIsDone { started() != null }
        compose.onNode(hasText("Backup written")).assertExists()
    }

    // The recovery key when first needed.

    @Test
    @Config(application = AppWithoutKeys::class)
    fun withNoRecoveryKeyTheBackupWaitsForItAndThenGoesOnWithoutAnotherTap() {
        show()

        compose.tap("Make a backup")
        compose.waitForText("Set up your recovery key first")
        assertNull("nothing opens before the user chooses", scenario.openedForResult())
        compose.tap("Create a recovery key")
        assertEquals(CreateRecoveryKeyActivity::class.java.name, scenario.openedForResult()?.component?.className)
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertNoDialog()
    }

    private companion object {
        const val NO_KEY = "Backups are locked with a recovery key. You set it up when you make your first backup."
        const val UNFINISHED = "Finish setting up your recovery key to make backups."

        /** What the app's own file holds. */
        const val OWN = "a file of the app"
    }
}
