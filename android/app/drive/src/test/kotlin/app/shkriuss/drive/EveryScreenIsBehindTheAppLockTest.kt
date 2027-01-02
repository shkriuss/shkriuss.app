package app.shkriuss.drive

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.security.LOCK_SCREEN_TEST_TAG
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.data.DriveDatabase
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBiometricPrompt

/**
 * With the app lock on and Drive locked, every activity of its merged
 * manifest shows the lock screen and nothing of its own, but for the
 * screens of core/security (docs/architecture/security-screens.md, "Every
 * screen is behind the gate").
 *
 * The other tests open each sheet, dialog and menu of Drive, let the app
 * lock, and check that only the lock screen shows, in every window. One
 * that is added gets a test here too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedDriveApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a file that is being read or written, so that what shows meanwhile stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aStorageApp() = StorageApp.start()

    @After
    fun letTheWorkEnd() {
        held.countDown()
        StorageApp.onOpen = {}
    }

    @Test
    fun everyScreenShowsOnlyTheLockScreen() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("Drive's own screen is among those checked: $checked", DriveActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun anOpenFolderGoesWhenTheAppLocks() = withAFewThings(inAWindowOfItsOwn = false) { compose.openFolder("Trips") }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun anOpenFileGoesWhenTheAppLocks() = withAFewThings(inAWindowOfItsOwn = false) { compose.openFile("Garden.jpg") }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun anOpenTextGoesWhenTheAppLocksAndItsFileCloses() {
        fileOf("House rules.txt", houseRules())
        ActivityScenario.launch(DriveActivity::class.java).use {
            compose.waitForText("House rules.txt")
            compose.openFile("House rules.txt")
            compose.waitForText("Please leave your shoes", substring = true)
            lockTheApp()
            AppLockCheck.checkLockedNow(compose, DriveActivity::class.java.name)
            unlock()
            compose.waitFor(title(words(R.string.drive_files)))
            compose.waitFor(rowMatcher("House rules.txt, "))
        }
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfAnItemGoesWhenTheAppLocks() = withAFewThings {
        compose.openMenuOfRow("Garden.jpg, ")
        compose.waitForText(words(R.string.drive_rename))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfAnOpenFolderGoesWhenTheAppLocks() = withAFewThings {
        compose.openFolder("Trips")
        compose.openMenu()
        compose.waitForText(words(R.string.drive_rename))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfAnOpenFileGoesWhenTheAppLocks() = withAFewThings {
        compose.openFile("Garden.jpg")
        compose.openMenu()
        compose.waitForText(words(R.string.drive_rename))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfAddGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.drive_add)
        compose.waitForText(words(R.string.drive_new_folder))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun sortByGoesWhenTheAppLocks() = openThenLock {
        compose.openMenu()
        compose.tap(R.string.drive_sort_by)
        compose.waitForText(words(R.string.drive_newest_first))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun newFolderGoesWhenTheAppLocks() = openThenLock {
        compose.add(R.string.drive_new_folder)
        compose.waitFor(NAME)
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun renameGoesWhenTheAppLocks() = withAFewThings {
        compose.actionOfRow("Garden.jpg, ", R.string.drive_rename)
        compose.waitFor(NAME)
    }

    /** What the dialog's own window knows is gone then, such as where the cursor was. */
    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun aNameThatWasTypedGoesOnAfterTheUnlock() {
        aFewThings()
        ActivityScenario.launch(DriveActivity::class.java).use {
            compose.waitForText("Trips", substring = true)
            compose.actionOfRow("Garden.jpg, ", R.string.drive_rename)
            compose.waitFor(NAME)
            lockAndUnlockOver(hasText("Garden.jpg"))
            compose.onNode(NAME).performTextInput("Harvest")
            compose.waitFor(NAME and hasText("Harvest.jpg"))
            lockAndUnlockOver(hasText("Harvest.jpg"))
            compose.onNode(NAME).performTextInput("X")
            compose.waitFor(NAME and hasText("Harvest.jpgX"))
        }
    }

    /** Locks the app over the field **Name**, and waits until it shows [text] again. */
    private fun lockAndUnlockOver(text: SemanticsMatcher) {
        lockTheApp()
        AppLockCheck.checkLockedNow(compose, DriveActivity::class.java.name)
        unlock()
        compose.waitFor(NAME and text)
        compose.waitForIdle()
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun detailsGoesWhenTheAppLocks() = withAFewThings {
        compose.actionOfRow("Garden.jpg, ", R.string.drive_details)
        compose.waitFor(DIALOG)
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theSheetOfMoveGoesWhenTheAppLocks() = withAFewThings {
        compose.actionOfRow("Garden.jpg, ", R.string.drive_move)
        compose.waitFor(inTheSheet(hasText("Trips")))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theDialogAboutTheOriginalsGoesWhenTheAppLocks() = openThenLock {
        compose.add(R.string.drive_add_files)
        compose.waitForText(words(R.string.drive_originals_title))
    }

    /** The name of a file shows in it. */
    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theLineOfAddingGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        compose.waitForText("Film.mp4")
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theFilesThatWereNotAddedGoWhenTheAppLocks() = openThenLock {
        val noSuchFile = StorageApp.document("Disk image.iso", type = "application/octet-stream", size = 7_000_000_000)
        compose.addFiles(checkNotNull(shown), noSuchFile)
        compose.tap(R.string.drive_show)
        compose.waitFor(DIALOG)
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theProgressDialogOfSaveACopyGoesWhenTheAppLocks() {
        // The storage app does not answer, so "Saving a copy" stays on screen.
        StorageApp.onOpen = { held.await() }
        fileOf("House rules.txt", ByteArray(10))
        openThenLock(ready = "House rules.txt") {
            compose.saveACopyOf("House rules.txt", checkNotNull(shown), StorageApp.document("copy.txt", type = "text/plain"))
            compose.waitForText(words(R.string.drive_saving_copy))
        }
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theTrashGoesWhenTheAppLocks() = withATrash(inAWindowOfItsOwn = false) {}

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfAnItemInTheTrashGoesWhenTheAppLocks() = withATrash {
        compose.tap(rowMatcher("Trips, "))
        compose.waitForText(words(R.string.drive_restore))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuOfTheTrashGoesWhenTheAppLocks() = withATrash {
        compose.openMenu()
        compose.waitForText(words(R.string.drive_empty_trash))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theMenuWhileItemsAreChosenGoesWhenTheAppLocks() = withATrash {
        compose.longPress("Trips, ")
        compose.waitFor(hasContentDescription(words(R.string.drive_restore)))
        compose.openMenu()
        compose.waitForText(words(R.string.drive_choose_all))
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theQuestionOfEraseGoesWhenTheAppLocks() = withATrash {
        compose.actionOfRow("Trips, ", R.string.drive_erase_now)
        compose.waitForText("Erase 1 item?")
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openLicences() }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openTheNoticeOfTheWordList() }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnDriveApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), DriveDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.destination(R.string.drive_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    private val app get() = ApplicationProvider.getApplicationContext<AppLockOnDriveApp>()

    /** The screen of the test that runs now, for the answer of a picker. */
    private var shown: ActivityScenario<DriveActivity>? = null

    /** [openThenLock] in a Drive that holds the folders and files of the specification's examples. */
    private fun withAFewThings(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        aFewThings()
        openThenLock(ready = "Trips", inAWindowOfItsOwn, open)
    }

    /** [openThenLock] with the folder Trips in the trash, which shows. */
    private fun withATrash(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        trash(aFewThings().trips)
        openThenLock(ready = "Receipts", inAWindowOfItsOwn) {
            compose.destination(R.string.drive_trash)
            compose.waitFor(rowMatcher("Trips, "))
            open()
        }
    }

    /**
     * Starts Drive with the app open, waits until Files shows [ready], does
     * [open], checks that something opened in a window of its own, turns
     * the screen off so that the app locks, and checks that only the lock
     * screen shows. [inAWindowOfItsOwn] is false for what Drive shows in
     * place of something else, such as an open folder: it opens no window.
     */
    private fun openThenLock(ready: String = words(R.string.drive_no_files_yet), inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        ActivityScenario.launch(DriveActivity::class.java).use { scenario ->
            shown = scenario
            compose.waitForText(ready, substring = true)
            val windowsBefore = windows()
            open()
            compose.waitForIdle()
            if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows() > windowsBefore)

            lockTheApp()
            AppLockCheck.checkLockedNow(compose, DriveActivity::class.java.name)
        }
    }

    /** The screen turns off, so the app locks. */
    private fun lockTheApp() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The user turns the screen on, and answers the system prompt of the lock screen. */
    private fun unlock() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        compose.waitUntil(WAIT_MILLIS) { ShadowBiometricPrompt.getCurrentPrompt() != null }
        compose.runOnIdle { ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully() }
        compose.waitForGone(hasTestTag(LOCK_SCREEN_TEST_TAG))
    }

    private fun windows(): Int = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
}
