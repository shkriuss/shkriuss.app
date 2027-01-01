package app.shkriuss.shelf

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.data.ShelfDatabase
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

/**
 * With the app lock on and Shelf locked, every activity of its merged
 * manifest shows the lock screen and nothing of its own, but for the
 * screens of core/security (docs/architecture/security-screens.md, "Every
 * screen is behind the gate").
 *
 * The other tests open each sheet, dialog and menu of Shelf and the photo
 * view, let the app lock, and check that only the lock screen shows, in
 * every window. One that is added gets a test here too.
 *
 * One dialog is not here: the one for the moment the recovery key is first
 * needed. The app lock needs the recovery key, so that dialog never shows
 * while the lock is on. core/security checks it, drawn inside a gate
 * (`FirstNeedBehindTheAppLockTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedShelfApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a copy or a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun letTheWorkEnd() {
        held.countDown()
        TestDocuments.onOpen = {}
    }

    @Test
    fun everyScreenShowsOnlyTheLockScreen() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("Shelf's own screen is among those checked: $checked", ShelfActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theFormOfANewItemGoesWhenTheAppLocks() = openThenLock { compose.openNewItem() }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theFormOfAnItemGoesWhenTheAppLocks() = withTheChair { compose.openItem("Folding chair, ") }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theChooserOfTheFormGoesWhenTheAppLocks() = withTheChair {
        compose.openItem("Folding chair, ")
        compose.openTheChooser()
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun aNewPlaceForTheFormGoesWhenTheAppLocks() = withTheChair {
        compose.openItem("Folding chair, ")
        compose.openTheChooser()
        compose.tap(inTheDialog(R.string.shelf_new_place))
        compose.waitFor(PLACE_NAME)
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theQuestionBeforeAChangedFormClosesGoesWhenTheAppLocks() = openThenLock {
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Folding chair")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.shelf_discard_question))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theDialogOfANewPlaceGoesWhenTheAppLocks() = openThenLock {
        compose.destination(R.string.shelf_places)
        compose.tap(R.string.shelf_new_place)
        compose.waitFor(PLACE_NAME)
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theMenuOfAPlaceGoesWhenTheAppLocks() = withTheChair {
        compose.openPlace("Storage room")
        compose.openMenu()
        compose.waitForText(words(R.string.shelf_rename))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun renameGoesWhenTheAppLocks() = withTheChair {
        compose.openPlace("Storage room")
        compose.openMenu()
        compose.tap(R.string.shelf_rename)
        compose.waitFor(PLACE_NAME)
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theQuestionOfDeletePlaceGoesWhenTheAppLocks() = withTheChair {
        compose.openPlace("Storage room")
        compose.openMenu()
        compose.tap(R.string.shelf_delete_place)
        compose.waitForText("Delete the place Storage room?")
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun thePhotoViewGoesWhenTheAppLocks() = withTheChair(inAWindowOfItsOwn = false) { openThePhotoView() }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theMenuOfThePhotoViewGoesWhenTheAppLocks() = withTheChair {
        openThePhotoView()
        compose.openMenu()
        compose.waitForText(words(R.string.shelf_save_copy))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theProgressDialogOfSaveACopyGoesWhenTheAppLocks() = withTheChair {
        // The storage does not answer, so "Saving a copy" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThePhotoView()
        compose.openMenu()
        compose.tap(R.string.shelf_save_copy)
        compose.waitForOpened(checkNotNull(shown)) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        compose.theOpenedScreenCloses(checkNotNull(shown), document("copy.jpg"))
        compose.waitForText(words(R.string.shelf_saving_copy))
    }

    /** The snackbar of the sheet, in the window of the sheet. */
    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun aSnackbarOnTheSheetGoesWhenTheAppLocks() = openThenLock {
        compose.openNewItem()
        compose.tap(R.string.shelf_choose_photos)
        compose.waitForOpened(checkNotNull(shown)) { it.action == MediaStore.ACTION_PICK_IMAGES }
        compose.theOpenedScreenCloses(checkNotNull(shown), pickedAnswer(document("notes.jpg", "Not a photo".toByteArray())))
        compose.waitForText(words(R.string.shelf_cannot_decode))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theProgressDialogOfABackupGoesWhenTheAppLocks() {
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            compose.openSettings()
            compose.makeABackup(checkNotNull(shown))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theDialogBackupWrittenGoesWhenTheAppLocks() = withTheChair {
        compose.openSettings()
        compose.makeABackup(checkNotNull(shown))
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theQuestionBeforeARestoreGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), writeABackup())
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theDialogBackupRestoredGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), writeABackup())
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theAnswerForAFileThatShelfDoesNotTakeGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), document("photo.jpg", "Not a backup".toByteArray()))
        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), ShelfDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.destination(R.string.shelf_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openLicences() }

    @Test
    @Config(application = AppLockOnShelfApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openTheNoticeOfTheWordList() }

    /** Opens the form of the chair, then its photo. */
    private fun openThePhotoView() {
        compose.openItem("Folding chair, ")
        compose.openPhoto(1, count = 1)
    }

    /** The screen of the test that runs now, for the answer of a picker. */
    private var shown: ActivityScenario<ShelfActivity>? = null

    /** [openThenLock] in a Shelf that holds the chair of the specification's examples, with a photo. */
    private fun withTheChair(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        seed { newChair(photos = listOf(newPhoto())) }
        openThenLock(ready = "Folding chair", inAWindowOfItsOwn, open)
    }

    /**
     * Starts Shelf with the app open, waits until Items shows [ready], does
     * [open], checks that something opened in a window of its own, turns
     * the screen off so that the app locks, and checks that only the lock
     * screen shows. [inAWindowOfItsOwn] is false for a screen that Shelf
     * shows in place of another, as the photo view in place of its
     * screens: it opens no window.
     */
    private fun openThenLock(ready: String = words(R.string.shelf_no_items_yet), inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        ActivityScenario.launch(ShelfActivity::class.java).use { scenario ->
            shown = scenario
            compose.waitForText(ready)
            val windowsBefore = windows()
            open()
            compose.waitForIdle()
            if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows() > windowsBefore)

            val app = ApplicationProvider.getApplicationContext<AppLockOnShelfApp>()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()

            AppLockCheck.checkLockedNow(compose, ShelfActivity::class.java.name)
        }
    }

    private fun windows(): Int = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
}
