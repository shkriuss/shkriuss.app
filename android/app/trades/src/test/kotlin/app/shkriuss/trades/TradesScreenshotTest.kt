package app.shkriuss.trades

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.data.TradesDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet, dialog and menu of Trades
 * (docs/apps/trades/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0, tablet
 * light at 2.0 and tablet dark at 1.0. Each starts the real activity with
 * the app lock off, on a database written as the user would have, on
 * Thursday 31 December 2026 at 23:59.
 *
 * A screen that scrolls is captured to its end, in parts, and so is a
 * form, a bottom sheet at every width. On the phone an open trade is in
 * place of the list; on the tablet it is beside it. A dialog or a menu is
 * captured once, over the screen.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedTradesApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradesScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<TradesActivity>? = null

    @After
    fun closeTheScreen() {
        testApp.test.databaseWork.open()
        scenario?.close()
    }

    // The list.

    @Test
    fun listEmpty() {
        start()
        compose.captureWholeScreen("ListEmpty", config)
    }

    /** Open: one with no buy or sell, one that is short, one that holds some. Closed: a gain, a loss and an even one, in two months. */
    @Test
    fun list() {
        seedJournal()
        start(ready = "AAPL")
        compose.captureWholeScreen("List", config, LIST)
    }

    /** What the list says when the database cannot be read. As on a phone, it draws before its first read fails. */
    @Test
    fun listWhenTheDatabaseCannotBeRead() {
        startWithoutTheTable()
        compose.waitForText(words(R.string.trades_could_not_open))
        compose.captureWholeScreen("ListCouldNotOpen", config)
    }

    // A trade.

    @Test
    fun aClosedTrade() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.waitForText(words(R.string.trades_fills))
        compose.captureWholeScreen("TradeClosed", config)
    }

    /** Short, with no reason, no lesson and no fee. */
    @Test
    fun anOpenTrade() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("TSLA")
        compose.waitForText(words(R.string.trades_fills))
        compose.captureWholeScreen("TradeOpen", config)
    }

    @Test
    fun aTradeWithNoBuyOrSell() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("VWCE")
        compose.waitForText(words(R.string.trades_no_reason))
        compose.captureWholeScreen("TradeWithNoFills", config)
    }

    @Test
    fun aTradeWhenTheDatabaseCannotBeRead() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.waitForText(words(R.string.trades_fills))
        sql("ALTER TABLE fill RENAME COLUMN deletedAt TO gone", "UPDATE trade SET id = id")
        // On a tablet the list says it too, and not in the same moment.
        compose.waitForGone(rowMatcher("AAPL, "))
        compose.waitForGone(hasText(words(R.string.trades_reason)))
        compose.waitForText(words(R.string.trades_could_not_open))
        compose.captureWholeScreen("TradeCouldNotOpen", config)
    }

    @Test
    fun theMenuOfATrade() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openMenu()
        compose.waitForText(words(R.string.trades_delete_trade))
        captureWindows("TradeMenu")
    }

    @Test
    fun theQuestionOfDeleteTrade() {
        seedJournal()
        start(ready = "AAPL")
        askToDelete("AAPL")
        captureWindows("DeleteTrade")
    }

    /** The snackbar "Trade deleted" with **Undo**, over the list. */
    @Test
    fun theSnackbarOfDeleteTrade() {
        seedJournal()
        start(ready = "AAPL")
        askToDelete("AAPL")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_trade_deleted))
        // The page of the trade goes, and its row too.
        compose.waitFor(rowMatcher("TSLA, "))
        compose.waitForGone(rowMatcher("AAPL, "))
        captureWindows("TradeDeleted")
    }

    // The forms.

    @Test
    fun theFormOfANewTrade() {
        start()
        compose.openNewTrade()
        compose.captureWholeWindows("NewTrade", config, FORM)
    }

    /** With every field of a buy or sell filled, so that the line "Value" shows. */
    @Test
    fun theFormOfANewTradeFilled() {
        start()
        compose.openNewTrade()
        type(R.string.trades_asset, "AAPL")
        type(R.string.trades_quantity, "10")
        type(R.string.trades_price, "112.25")
        type(R.string.trades_fee, "1.50")
        type(R.string.trades_reason, "Good quarter, and the price fell with the market.")
        compose.waitForText("Value 1,122.50 USD")
        compose.captureWholeWindows("NewTradeFilled", config, FORM)
    }

    @Test
    fun theFormOfANewTradeWithItsErrors() {
        start()
        compose.openNewTrade()
        type(R.string.trades_price, "12x")
        type(R.string.trades_fee, "1.505")
        type(R.string.trades_reason, "a".repeat(2_001))
        compose.tap(R.string.trades_save)
        compose.waitFor(hasError(words(R.string.trades_asset_empty)))
        // The long reason would fill eight images, and its words stand under it.
        type(R.string.trades_reason, "")
        compose.waitForGone(hasError("A reason has at most 2,000 characters."))
        compose.captureWholeWindows("NewTradeErrors", config, FORM)
    }

    @Test
    fun theFormOfATrade() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        compose.captureWholeWindows("EditTrade", config, FORM)
    }

    @Test
    fun theFormOfATradeWhenTheDatabaseRefuses() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        type(R.string.trades_lesson, "Sell in two parts.")
        refuseWritesTo("trade")
        compose.tap(R.string.trades_save)
        compose.waitForText(words(R.string.trades_trade_not_saved))
        compose.captureWholeWindows("EditTradeNotSaved", config, FORM)
    }

    /** The question over the screen, with the sheet gone. */
    @Test
    fun theQuestionToDiscardChanges() {
        start()
        compose.openNewTrade()
        type(R.string.trades_asset, "AAPL")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.trades_discard_question))
        captureWindows("DiscardChanges")
    }

    /** In a trade that holds 5, so under the quantity it says so. */
    @Test
    fun theFormOfANewBuyOrSell() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("BTC")
        compose.openNewFill()
        compose.captureWholeWindows("NewFill", config, FORM)
    }

    @Test
    fun theFormOfABuy() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openFill("Bought 10 at 100.00 ")
        compose.captureWholeWindows("EditBuy", config, FORM)
    }

    @Test
    fun theFormOfASellWithItsErrors() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openFill("Sold 10 at 112.25 ")
        type(R.string.trades_quantity, "9999999999")
        type(R.string.trades_price, "9999999999")
        type(R.string.trades_fee, "99999999999")
        compose.tap(R.string.trades_save)
        compose.waitFor(hasError("Quantity times price is at most 999,999,999,999 USD."))
        compose.captureWholeWindows("EditSellErrors", config, FORM)
    }

    /** A form opened right after a delete: the snackbar, with **Undo**, shows on its sheet and not under it. */
    @Test
    fun theSnackbarOnTheSheetOfAForm() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openFill("Sold ")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_sell_deleted))
        compose.openNewFill()
        val sheet = hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))
        compose.waitFor(hasText(words(R.string.trades_sell_deleted)) and hasAnyAncestor(sheet))
        captureWindows("FormSnackbar")
    }

    /** November 2026 is over: Material's picker marks the real today in the month it shows. */
    @Test
    fun theDatePicker() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openFill("Bought 10 at 100.00 ")
        compose.tap(rowMatcher("${words(R.string.trades_date)}, "))
        compose.waitFor(hasText(words(DesignR.string.shk_ok)) and hasClickAction())
        captureWindows("DatePicker")
    }

    @Test
    fun theTimePickerRefusesATimeThatHasNotCome() {
        testApp.test.clock.nowMillis -= NINE_HOURS
        start()
        compose.openNewTrade()
        compose.tap(rowMatcher("${words(R.string.trades_time)}, "))
        compose.onNode(field("Hour")).performTextReplacement("23")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText(words(R.string.trades_time_later))
        captureWindows("TimePickerRefuses")
    }

    // The currency dialog.

    /** From the form of a trade: only the currencies that it can take, and the line that says why. */
    @Test
    fun theCurrencyDialogOfATrade() {
        seedJournal()
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        openTheCurrencyDialog()
        captureWindows("CurrencyOfATrade")
    }

    // Results.

    /** Two currencies, two months, and the trades that are still open. */
    @Test
    fun results() {
        seedJournal()
        start(ready = "AAPL")
        compose.destination(R.string.trades_results)
        compose.waitForText(words(R.string.trades_months))
        compose.captureWholeScreen("Results", config, LIST)
    }

    /** Another year, with **This year** under the top bar and no closed trade. */
    @Test
    fun resultsOfAnotherYear() {
        seedJournal()
        start(ready = "AAPL")
        compose.destination(R.string.trades_results)
        compose.waitForText(words(R.string.trades_months))
        compose.tap(R.string.trades_previous_year)
        compose.waitForText(words(R.string.trades_none_closed, "2025"))
        compose.captureWholeScreen("ResultsNoneClosed", config)
    }

    @Test
    fun resultsWhenTheDatabaseCannotBeRead() {
        startWithoutTheTable()
        compose.destination(R.string.trades_results)
        compose.waitForText(words(R.string.trades_could_not_open))
        compose.captureWholeScreen("ResultsCouldNotOpen", config)
    }

    // Settings.

    @Test
    fun settings() {
        openSettings()
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    /** Before the recovery key is set up. */
    @Test
    @Config(application = NewTradesApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupTradesApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Trades has its keys. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        openSettings()
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, SETTINGS)
    }

    /**
     * While nobody can tell whether the app lock is on. The first bytes of
     * the file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Trades would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        openSettings()
        val fileKey = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, SETTINGS)
    }

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewTradesApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForTheAppLock() {
        openSettings()
        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        captureWindows("FirstNeedAppLock")
    }

    // Sync.

    /** With a trade that waits for the next sync. */
    @Test
    fun settingsWithSyncOn() {
        seed { newAapl() }
        syncOn(SyncAppAnswer.Answered(SyncAppState(true, TWO_HOURS_AGO, SyncStop.NONE, 0, filesWaitForUnmetered = false)))
        openSettings(ready = "AAPL")
        compose.waitForText(words(SyncR.string.appsync_has_changes))
        compose.captureWholeScreen("SettingsSyncOn", config, SETTINGS)
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        syncOn(SyncAppAnswer.NotInstalled, passes = false)
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_install, words(R.string.trades_app_name)))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, SETTINGS)
    }

    @Test
    @Config(application = NewTradesApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    /** Sync is on in Trades, and the Sync app [passes] the check and answers [answer]. */
    private fun syncOn(answer: SyncAppAnswer, passes: Boolean = true) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = passes
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    // Licences.

    @Test
    fun licences() {
        openLicences()
        compose.captureWholeScreen("Licences", config, LIST)
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
    }

    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        start()
        sql("ALTER TABLE settings RENAME COLUMN deletedAt TO gone", "ALTER TABLE trade RENAME COLUMN deletedAt TO gone")
        // The next write of any table reads again. This one leaves the row as it is.
        sql("INSERT INTO settings (changeNumber, currency, id, createdAt, updatedAt, gone) VALUES (1, 'USD', 'x', 1, 1, NULL)")
        compose.destination(R.string.trades_settings)
        compose.waitForText(words(R.string.trades_could_not_open))
        compose.waitForTheKeys()
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    // The damaged file.

    /** The question in place of every screen, while `trades.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.trades_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.trades_damaged_start_empty))
        captureWindows("DamagedFileStartEmpty")
    }

    /** Settings from its top, with the section "Damaged file". */
    @Test
    fun settingsWithADamagedFile() {
        openSettingsWithADamagedFile()
        captureWindows("SettingsDamagedFile")
    }

    @Test
    fun damagedFileDelete() {
        openSettingsWithADamagedFile()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("DamagedFileDelete")
    }

    /** The question while `trades.db` is gone and its write-ahead file is still there. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.trades_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), TradesDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question while `trades.db` and all else of it is gone. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.trades_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** Captures every window: a sheet, dialog or menu over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Trades, and waits until the list shows [ready]. The clock of the phone is the 24-hour one of the spec's examples. */
    private fun start(ready: String = words(R.string.trades_empty_title)) {
        use24HourClock()
        scenario = ActivityScenario.launch(TradesActivity::class.java)
        compose.waitForText(ready)
    }

    /** Starts Trades with a table gone, so that every read fails, and lets the first frame come before the first read. */
    private fun startWithoutTheTable() {
        sql("DROP TABLE fill")
        testApp.test.databaseWork.close()
        // The title of the list.
        start(ready = words(R.string.trades_trades))
        testApp.test.databaseWork.open()
    }

    private fun startWithALostFile() {
        // Its write-ahead file is there before Trades makes its objects, as at a start of the app.
        loseAllButChanges(ApplicationProvider.getApplicationContext(), TradesDatabase.FILE_NAME)
        start(words(R.string.trades_lost_title))
    }

    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), TradesDatabase.FILE_NAME)
        start(words(R.string.trades_lost_title))
    }

    private fun openSettings(ready: String = words(R.string.trades_empty_title)) {
        start(ready)
        compose.openSettings()
    }

    private fun openLicences() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, words(R.string.trades_app_name)))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), TradesDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    private fun openTheCurrencyDialog() {
        compose.tap(rowMatcher("${words(R.string.trades_currency)}, "))
        compose.waitFor(hasText(words(MoneyR.string.money_in_use)) and isHeading())
    }

    private fun askToDelete(asset: String) {
        compose.openTrade(asset)
        compose.openMenu()
        compose.tap(R.string.trades_delete_trade)
        compose.waitForText(words(R.string.trades_delete_question, asset))
    }

    /** Puts [text] in the field with the words of string [label]. */
    private fun type(label: Int, text: String) = compose.onNode(field(words(label))).performTextReplacement(text)

    /**
     * Open: VWCE, whose only buy was deleted; TSLA, short 10; BTC, which
     * holds 0.25. Closed in December: AAPL, the example of the
     * specification, with a reason and a lesson, and SAP, a loss in euros;
     * in November MSFT, even. No trade closed in 2025.
     */
    private fun seedJournal() = seed {
        newTrade("MSFT", buy("4", "410.5", "2026-11-03T15:30"), sell("4", "410.5", "2026-11-20T16:45"))
        newAapl(
            reason = "Good quarter, and the price fell with the market.\nSell at 112, or below 95.",
            lesson = "The plan held. Next time sell in two parts.",
        )
        newTrade("SAP", buy("12", "231.4", "2026-12-01T09:05", 250), sell("12", "229.0166", "2026-12-21T17:29", 250), currency = "EUR")
        newTrade("BTC", buy("0.5", "61250.75", "2025-10-06T08:12", 1_250), sell("0.25", "98000", "2026-01-15T21:40", 990))
        newTrade("TSLA", sell("10", "402.35", "2026-12-28T15:31"))
        val vwce = newTrade("VWCE", buy("1", "130", "2026-12-30T10:00"), currency = "EUR")
        deleteFill(vwce.fills.single().id)
    }

    companion object {
        private const val THREE_DAYS = 3 * 86_400_000L

        /** Two hours before the time of the tests. */
        private val TWO_HOURS_AGO = NEW_YEARS_EVE.minusHours(2).toInstant(ZoneOffset.UTC).toEpochMilli()
        private const val NINE_HOURS = 9 * 3_600_000L

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.trades_version)))

        /** A form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.trades_save)))

        /** A list of rows, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val LIST = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
