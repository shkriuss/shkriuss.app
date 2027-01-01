package app.shkriuss.budget

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.BudgetDatabase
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
 * Every screen of Budget is behind the app lock
 * (docs/architecture/security-screens.md, "Every screen is behind the
 * gate"), and so is every sheet, dialog and menu. A copy of Water's test.
 *
 * - With the app lock on and the app locked, it starts every activity of
 *   Budget's merged manifest, except the screens of core/security, and
 *   fails unless each shows the lock screen and nothing of its own.
 * - With the app lock on and the app open, it opens each sheet, dialog
 *   and menu of Budget, turns the screen off so that the app locks, and
 *   fails unless only the lock screen shows, in every window. These are
 *   the form, new and to edit, a bottom sheet at every width, with its
 *   category dialog and its date picker; the currency dialog; the dialog
 *   of New category and Rename; the menus of Month and of a category; the
 *   question of Delete category; the limit dialog; the dialogs of a
 *   backup and a restore; and Licences with an open notice, which
 *   Settings shows in its own place.
 *
 * One dialog is not here: the one for the moment the recovery key is first
 * needed. It can never show while the app lock is on, because the app lock
 * needs the recovery key. core/security checks it, drawn inside a gate
 * (`FirstNeedBehindTheAppLockTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedBudgetApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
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
        assertTrue(checked.toString(), BudgetActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theFormOfANewEntryGoesWhenTheAppLocks() = openThenLock { compose.openNewEntry() }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theFormOfAnEntryGoesWhenTheAppLocks() {
        seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        openThenLock(ready = "Food") {
            tap(R.string.budget_entries)
            compose.tap(rowMatcher("Food, Lunch"))
            compose.waitFor(field(words(R.string.budget_amount)))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionToDiscardChangesGoesWhenTheAppLocks() = openThenLock {
        compose.openNewEntry()
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("7")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.budget_discard_question))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theCategoryDialogOfTheFormGoesWhenTheAppLocks() = openThenLock {
        tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_category)}, "))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDatePickerOfTheFormGoesWhenTheAppLocks() = openThenLock {
        tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_date)}, "))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theCurrencyDialogGoesWhenTheAppLocks() = openThenLock {
        tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogOfNewCategoryFromTheFormGoesWhenTheAppLocks() = openThenLock {
        tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_category)}, "))
        tap(R.string.budget_new_category)
        compose.waitFor(field(words(R.string.budget_name)))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theMenuOfMonthGoesWhenTheAppLocks() = openThenLock { openMenu() }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogOfNewCategoryGoesWhenTheAppLocks() = openThenLock {
        openMenu()
        tap(R.string.budget_new_category)
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theMenuOfACategoryGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.openCategory("Food")
            openMenu()
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogOfRenameGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.openCategory("Food")
            openMenu()
            tap(R.string.budget_rename)
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionOfDeleteCategoryGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.openCategory("Food")
            openMenu()
            tap(R.string.budget_delete_category)
            compose.waitForText(words(R.string.budget_delete_category_question, "Food"))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theLimitDialogGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.tap(rowMatcher("Food, "))
            compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theCurrencyDialogOfTheLimitDialogGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.tap(rowMatcher("Food, "))
            compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
            compose.tap(rowMatcher("${words(R.string.budget_currency)}, ") and hasAnyAncestor(hasAnyDescendant(hasText(words(R.string.budget_limit_for, "Food")))))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theCurrencyDialogOfSettingsGoesWhenTheAppLocks() = openThenLock {
        tap(R.string.budget_settings)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theProgressDialogOfABackupGoesWhenTheAppLocks() {
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogBackupWrittenGoesWhenTheAppLocks() = openThenLock {
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionBeforeARestoreGoesWhenTheAppLocks() {
        val backup = writeABackup()
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
            compose.waitForText(words(BackupR.string.backup_restore_question_title))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogBackupRestoredGoesWhenTheAppLocks() {
        val backup = writeABackup()
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
            tap(BackupR.string.backup_restore)
            compose.waitForText(words(BackupR.string.backup_restored_title))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theAnswerForAFileBudgetDoesNotTakeGoesWhenTheAppLocks() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openThenLock {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))
            compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), BudgetDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.tap(R.string.budget_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        tap(R.string.budget_settings)
        tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Budget"))
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        tap(R.string.budget_settings)
        tap(DesignR.string.shk_licences)
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
    }

    /**
     * Opens Settings, taps the row named [row], and picks [document] in the
     * file picker that Budget opens with [action]. The app has its recovery
     * key, so the picker comes without the first-need dialog.
     */
    private fun pick(@StringRes row: Int, action: String, document: Uri) {
        tap(R.string.budget_settings)
        tap(row)
        val scenario = checkNotNull(shown) { "The screen is not started" }
        compose.waitForOpened(scenario) { it.action == action }
        compose.theOpenedScreenCloses(scenario, picked = document)
    }

    /** The screen of the test that runs now, for the result of a file picker. */
    private var shown: ActivityScenario<BudgetActivity>? = null

    /** Opens the menu of the top bar in front. */
    private fun openMenu() = compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))

    /**
     * Starts Budget with the app open, waits until Month shows [ready],
     * does [open], checks that something opened in a window of its own,
     * turns the screen off so that the app locks, and checks that only the
     * lock screen shows. [inAWindowOfItsOwn] is false for a screen that
     * Budget shows in place of another, as Licences in place of Settings:
     * it opens no window.
     */
    private fun openThenLock(
        ready: String = words(R.string.budget_month_empty_body),
        inAWindowOfItsOwn: Boolean = true,
        open: () -> Unit,
    ) {
        use24HourClock()
        ActivityScenario.launch(BudgetActivity::class.java).use { scenario ->
            shown = scenario
            // Month shows its rows, or the words for none, once the first read of the database is in.
            compose.waitForText(ready)
            val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            open()
            compose.waitForIdle()
            val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows > windowsBefore)

            val app = ApplicationProvider.getApplicationContext<AppLockOnBudgetApp>()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()

            AppLockCheck.checkLockedNow(compose, BudgetActivity::class.java.name)
        }
    }

    /** Taps the one thing that can be tapped with the words of string [id], once it shows. */
    private fun tap(@StringRes id: Int) = compose.tap(id)
}
