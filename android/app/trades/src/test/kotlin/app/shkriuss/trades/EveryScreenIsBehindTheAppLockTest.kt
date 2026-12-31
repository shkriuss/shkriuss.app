package app.shkriuss.trades

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.data.TradesDatabase
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * With the app lock on and Trades locked, every activity of its merged
 * manifest shows the lock screen and nothing of its own, but for the
 * screens of core/security (docs/architecture/security-screens.md, "Every
 * screen is behind the gate").
 *
 * A sheet, a dialog and a menu each open a window of their own over the
 * screen. The other tests open each of Trades', let the app lock, and only
 * the lock screen may show, in every window. A sheet, dialog or menu that
 * Trades gets needs one more test here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedTradesApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun everyScreenShowsOnlyTheLockScreen() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("Trades' own screen is among those checked: $checked", TradesActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theFormOfANewTradeGoesWhenTheAppLocks() = openThenLock { compose.openNewTrade() }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theQuestionToDiscardChangesGoesWhenTheAppLocks() = openThenLock {
        compose.openNewTrade()
        compose.onNode(field(words(R.string.trades_asset))).performTextInput("AAPL")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.trades_discard_question))
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theDatePickerOfAFormGoesWhenTheAppLocks() = openThenLock {
        compose.openNewTrade()
        compose.tap(rowMatcher("${words(R.string.trades_date)}, "))
        compose.waitFor(hasText(words(DesignR.string.shk_ok)) and hasClickAction())
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theTimePickerOfAFormGoesWhenTheAppLocks() = openThenLock {
        compose.openNewTrade()
        compose.tap(rowMatcher("${words(R.string.trades_time)}, "))
        compose.waitFor(field(words(DesignR.string.shk_hour)))
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theCurrencyDialogOfTheNewTradeGoesWhenTheAppLocks() = openThenLock {
        compose.openNewTrade()
        openTheCurrencyDialog()
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theMenuOfATradeGoesWhenTheAppLocks() = openThenLock(ofATrade = true) { compose.openMenu() }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theQuestionOfDeleteTradeGoesWhenTheAppLocks() = openThenLock(ofATrade = true) {
        compose.openMenu()
        tap(R.string.trades_delete_trade)
        compose.waitForText(words(R.string.trades_delete_question, "AAPL"))
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theFormOfATradeGoesWhenTheAppLocks() = openThenLock(ofATrade = true) { compose.openTradeForm() }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theCurrencyDialogOfATradeGoesWhenTheAppLocks() = openThenLock(ofATrade = true) {
        compose.openTradeForm()
        openTheCurrencyDialog()
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theFormOfANewBuyOrSellGoesWhenTheAppLocks() = openThenLock(ofATrade = true) { compose.openNewFill() }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theFormOfABuyGoesWhenTheAppLocks() = openThenLock(ofATrade = true) { compose.openFill("Bought 10 ") }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theCurrencyDialogOfSettingsGoesWhenTheAppLocks() = openThenLock {
        compose.destination(R.string.trades_settings)
        openTheCurrencyDialog()
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.trades_damaged_start_empty))
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), TradesDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.destination(R.string.trades_settings)
            tap(SecurityR.string.sec_damaged_delete)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        }
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openLicences() }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        compose.openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
    }

    private fun openTheCurrencyDialog() {
        compose.tap(rowMatcher("${words(R.string.trades_currency)}, "))
        compose.waitFor(field(words(MoneyR.string.money_search_currencies)))
    }

    /**
     * Starts Trades with the app open, waits until its list shows, opens
     * the trade AAPL if the test is one [ofATrade], does [open], checks
     * that something opened in a window of its own, turns the screen off
     * so that the app locks, and checks that only the lock screen shows.
     * [inAWindowOfItsOwn] is false for a screen that Trades shows in place
     * of another, as Licences in place of Settings: it opens no window.
     */
    private fun openThenLock(ofATrade: Boolean = false, inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        if (ofATrade) seed { newAapl(reason = "Good quarter") }
        use24HourClock()
        ActivityScenario.launch(TradesActivity::class.java).use {
            // The list shows its rows, or the words for none, once the first read of the database is in.
            if (ofATrade) compose.openTrade("AAPL") else compose.waitForText(words(R.string.trades_empty_title))
            val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            open()
            compose.waitForIdle()
            val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows > windowsBefore)

            val app = ApplicationProvider.getApplicationContext<AppLockOnTradesApp>()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()

            AppLockCheck.checkLockedNow(compose, TradesActivity::class.java.name)
        }
    }

    /** Taps the one thing that can be tapped with the words of string [id], once it shows. */
    private fun tap(@StringRes id: Int) = compose.tap(id)
}
