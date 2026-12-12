package app.shkriuss.budget

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.feature.budget.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.shkriuss.core.design.R as DesignR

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
 *   question of Delete category; and the limit dialog.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedBudgetApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun everyScreenShowsTheLockScreenAndNothingOfItsOwn() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        // The merged manifest was read: the launcher screen is among the screens checked.
        assertTrue(checked.toString(), BudgetActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theFormOfANewEntryGoesWhenTheAppLocks() = openThenLock { tap(R.string.budget_add_entry) }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theFormOfAnEntryGoesWhenTheAppLocks() {
        seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        openThenLock(ready = "Food") {
            tap(R.string.budget_entries)
            compose.tap(rowMatcher("Food, Lunch"))
        }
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
            compose.tap(rowMatcher("Food, "))
            openMenu()
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theDialogOfRenameGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.tap(rowMatcher("Food, "))
            openMenu()
            tap(R.string.budget_rename)
        }
    }

    @Test
    @Config(application = AppLockOnBudgetApp::class)
    fun theQuestionOfDeleteCategoryGoesWhenTheAppLocks() {
        seed { newCategory("Food") }
        openThenLock(ready = "Food") {
            compose.tap(rowMatcher("Food, "))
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

    /** Opens the menu of the top bar in front. */
    private fun openMenu() = compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))

    /**
     * Starts Budget with the app open, waits until Month shows [ready],
     * does [open], checks that something opened in a window of its own,
     * turns the screen off so that the app locks, and checks that only the
     * lock screen shows.
     */
    private fun openThenLock(ready: String = words(R.string.budget_month_empty_body), open: () -> Unit) {
        ActivityScenario.launch(BudgetActivity::class.java).use {
            // Month shows its rows, or the words for none, once the first read of the database is in.
            compose.waitForText(ready)
            val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            open()
            compose.waitForIdle()
            val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows > windowsBefore)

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
