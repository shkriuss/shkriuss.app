package app.shkriuss.meals

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealsDatabase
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
 * Every screen of Meals is behind the app lock
 * (docs/architecture/security-screens.md, "Every screen is behind the
 * gate"), and so is every sheet, dialog and menu. A copy of Budget's test.
 *
 * - With the app lock on and the app locked, it starts every activity of
 *   Meals' merged manifest, except the screens of core/security, and
 *   fails unless each shows the lock screen and nothing of its own.
 * - With the app lock on and the app open, it opens each sheet, dialog
 *   and menu of Meals, turns the screen off so that the app locks, and
 *   fails unless only the lock screen shows, in every window. These are
 *   the form, new and to edit, with its date picker and its time picker;
 *   the question before a changed form closes; the photo view, which
 *   Meals shows in place of its screens, and its menu; and the progress
 *   dialog of Save a copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedMealsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a copy that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun letTheWorkEnd() {
        held.countDown()
        TestDocuments.onOpen = {}
    }

    @Test
    fun everyScreenShowsTheLockScreenAndNothingOfItsOwn() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        // The merged manifest was read: the launcher screen is among the screens checked.
        assertTrue(checked.toString(), MealsActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theFormOfANewMealGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theFormOfAMealGoesWhenTheAppLocks() {
        seed { newMeal("Khachapuri") }
        openThenLock(ready = "Khachapuri") {
            compose.tap(rowMatcher("Khachapuri, "))
            compose.waitForText(words(R.string.meals_edit_meal))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theDatePickerOfTheFormGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_date)}, "))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theTimePickerOfTheFormGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_time)}, "))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theQuestionBeforeAChangedFormClosesGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.meals_add_meal)
        val name = field(words(R.string.meals_what_you_ate))
        compose.waitFor(name)
        compose.onNode(name).performTextInput("Khachapuri")
        // A swipe down, as the drag handle's "Dismiss" does for TalkBack: Cancel would close it at once.
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForText(words(R.string.meals_discard_question))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun thePhotoViewGoesWhenTheAppLocks() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        openThenLock(ready = "Khachapuri", inAWindowOfItsOwn = false) { openThePhotoView() }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theMenuOfThePhotoViewGoesWhenTheAppLocks() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        openThenLock(ready = "Khachapuri") {
            openThePhotoView()
            compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))
            compose.waitForText(words(R.string.meals_save_copy))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theProgressDialogOfSaveACopyGoesWhenTheAppLocks() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        // The storage does not answer, so "Saving a copy" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock(ready = "Khachapuri") {
            openThePhotoView()
            compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))
            compose.tap(R.string.meals_save_copy)
            val scenario = checkNotNull(shown) { "The screen is not started" }
            compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
            compose.theOpenedScreenCloses(scenario, document("copy.jpg"))
            compose.waitForText(words(R.string.meals_saving_copy))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theProgressDialogOfABackupGoesWhenTheAppLocks() {
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theDialogBackupWrittenGoesWhenTheAppLocks() = openThenLock {
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theQuestionBeforeARestoreGoesWhenTheAppLocks() {
        val backup = writeABackup()
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
            compose.waitForText(words(BackupR.string.backup_restore_question_title))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theDialogBackupRestoredGoesWhenTheAppLocks() {
        val backup = writeABackup()
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
            compose.tap(BackupR.string.backup_restore)
            compose.waitForText(words(BackupR.string.backup_restored_title))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theAnswerForAFileMealsDoesNotTakeGoesWhenTheAppLocks() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))
            compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.tap(R.string.meals_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        compose.tap(R.string.meals_settings)
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Meals"))
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        compose.tap(R.string.meals_settings)
        compose.tap(DesignR.string.shk_licences)
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
    }

    /**
     * Opens Settings, taps the row named [row], and picks [document] in the
     * file picker that Meals opens with [action]. The app has its recovery
     * key, so the picker comes without the first-need dialog.
     */
    private fun pick(@StringRes row: Int, action: String, document: Uri) {
        compose.tap(R.string.meals_settings)
        compose.tap(row)
        val scenario = checkNotNull(shown) { "The screen is not started" }
        compose.waitForOpened(scenario) { it.action == action }
        compose.theOpenedScreenCloses(scenario, document)
    }

    /** Opens the form of the meal Khachapuri, then its first photo. */
    private fun openThePhotoView() {
        compose.tap(rowMatcher("Khachapuri, "))
        compose.tap(readsAs(words(R.string.meals_photo_of, "1", "1")))
        compose.waitFor(hasText(words(R.string.meals_photo_of, "1", "1")) and isHeading())
    }

    /** The screen of the test that runs now, for the result of a file picker. */
    private var shown: ActivityScenario<MealsActivity>? = null

    /**
     * Starts Meals with the app open, waits until Today shows [ready],
     * does [open], checks that something opened in a window of its own,
     * turns the screen off so that the app locks, and checks that only the
     * lock screen shows. [inAWindowOfItsOwn] is false for a screen that
     * Meals shows in place of another, as the photo view in place of its
     * screens or Licences in place of Settings: it opens no window.
     */
    private fun openThenLock(
        ready: String = words(R.string.meals_no_meals_today),
        inAWindowOfItsOwn: Boolean = true,
        open: () -> Unit,
    ) {
        use24HourClock()
        ActivityScenario.launch(MealsActivity::class.java).use { scenario ->
            shown = scenario
            // Today shows its meals, or the words for none, once the first read of the database is in.
            compose.waitForText(ready)
            val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            open()
            compose.waitForIdle()
            val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows > windowsBefore)

            val app = ApplicationProvider.getApplicationContext<AppLockOnMealsApp>()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()

            AppLockCheck.checkLockedNow(compose, MealsActivity::class.java.name)
        }
    }
}
