package app.shkriuss.trades

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.ui.TradesFormat
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Trades' screens do and what TalkBack hears
 * (docs/apps/trades/spec.md, "Screens" and "TalkBack"), with the real
 * activity and the app lock off, on Thursday 31 December 2026 at 23:59.
 * The phone's language is US English and its clock the 24-hour one, so a
 * time reads "Thu, Nov 12, 2026, 14:05". The rules behind the screens have
 * their own tests in feature/trades; these check what the user sees and
 * does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedTradesApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradesScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<TradesActivity>

    /** What the screens write, in the test's language. */
    private val format = TradesFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.getDefault(), is24Hour = true)

    @After
    fun closeTheScreen() {
        testApp.test.work.open()
        testApp.test.databaseWork.open()
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Trades on its list, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.trades_empty_title)) {
        use24HourClock()
        scenario = ActivityScenario.launch(TradesActivity::class.java)
        compose.waitForText(ready)
    }

    // The list and an open trade.

    @Test
    fun aRowIsOneItemWithItsResultInWords() {
        seed {
            newAapl()
            newTrade("BTC", buy("0.25", "61250.75", "2026-12-30T08:12"))
        }
        start(ready = "AAPL")

        listOf(R.string.trades_open, R.string.trades_closed).forEach { compose.onNode(hasText(words(it)) and isHeading()).assertExists() }
        compose.onNode(hasText("December 2026") and isHeading()).assertExists()
        compose.onNode(readsAs("BTC, holds 0.25 since Wednesday, December 30, 2026")).assert(hasAction(R.string.trades_open_action))
        compose.onNode(readsAs("AAPL, closed Wednesday, December 16, 2026, gain of 120.50 US dollars"))
            .assert(hasAction(R.string.trades_open_action))
            .assert(hasText("+120.50 USD"))
    }

    @Test
    fun aTradeOpensInPlaceAndBackGoesToTheList() {
        seed { newAapl(reason = "Good quarter") }
        start(ready = "AAPL")
        compose.openTrade("AAPL")

        compose.waitFor(
            readsAs(
                "Result, gain of 120.50 US dollars, closed Wednesday, December 16, 2026, bought 10 for 1,000.00 US dollars, " +
                    "sold 10 for 1,122.50 US dollars, fees 2.00 US dollars",
            ),
        )
        compose.onNode(readsAs("Bought 10 at 100.00 US dollars, Thursday, November 12, 2026, 14:05, fee 1.00 US dollars, value 1,000.00 US dollars"))
            .assert(hasAction(R.string.trades_edit))
        listOf(R.string.trades_reason, R.string.trades_lesson, R.string.trades_fills).forEach {
            compose.onNode(hasText(words(it)) and isHeading()).assertExists()
        }
        compose.onNode(hasContentDescription(words(R.string.trades_new_trade))).assertDoesNotExist()

        pressBack()
        compose.waitFor(hasContentDescription(words(R.string.trades_new_trade)))
        compose.onNode(hasText(words(R.string.trades_reason))).assertDoesNotExist()
    }

    @Test
    fun aTapOnTheReasonOrTheLessonOpensTheFormOfTheTrade() {
        seed { newAapl(reason = "Good quarter") }
        start(ready = "AAPL")
        compose.openTrade("AAPL")

        listOf("Good quarter", words(R.string.trades_no_lesson)).forEach { text ->
            compose.waitForText(text)
            compose.onNode(hasText(text) and hasClickAction()).assert(hasAction(R.string.trades_edit))
            compose.tap(hasText(text))
            compose.waitForText(words(R.string.trades_edit_trade))
            compose.tap(R.string.trades_cancel)
            compose.waitForGone(hasText(words(R.string.trades_edit_trade)))
        }
    }

    @Test
    @Config(qualifiers = TABLET)
    fun fromEightHundredFortyDpTheTradeOpensBesideTheList() {
        seed {
            newAapl()
            newTrade("TSLA", sell("10", "402.35", "2026-12-28T15:31"))
        }
        start(ready = "AAPL")
        compose.waitForText(words(R.string.trades_choose))

        compose.tap(rowMatcher("TSLA, "))
        compose.waitFor(rowMatcher("Sold 10 at 402.35 "))
        compose.onNode(rowMatcher("TSLA, ")).assertIsSelected()
        compose.tap(rowMatcher("AAPL, "))
        compose.waitFor(rowMatcher("Bought 10 at 100.00 "))
        compose.onNode(rowMatcher("AAPL, ")).assertIsSelected()
        compose.onNode(hasText(words(R.string.trades_choose))).assertDoesNotExist()
    }

    @Test
    fun aNewSellMovesTheOpenTradeToClosedAndItStaysOpen() {
        seed { newTrade("AAPL", buy("10", "100", feeMinor = 100)) }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.waitFor(cardReads("Holds 10, the result shows once the trade is closed, "))
        compose.openNewFill()

        // It holds some, so the form starts on Sell.
        chip(R.string.trades_sell).assertIsSelected()
        compose.onNode(hasText("Holds 10 now.")).assertExists()
        type(R.string.trades_quantity, "10")
        type(R.string.trades_price, "112.25")
        compose.waitFor(readsAs("Value 1,122.50 US dollars"))
        type(R.string.trades_fee, "1")
        compose.tap(R.string.trades_save)

        compose.waitFor(rowMatcher("Sold 10 at 112.25 "))
        compose.waitFor(cardReads("Result, gain of 120.50 US dollars, closed Thursday, December 31, 2026, "))
        compose.waitForGone(field(words(R.string.trades_quantity)))
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 59), storedTrades().single().fills.last().time)
    }

    @Test
    fun whenItsTradeIsDeletedElsewhereItClosesWithItsQuestion() {
        val aapl = seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")

        seed { deleteTrade(aapl.id) }
        compose.waitForText(words(R.string.trades_empty_title))
        assertNoText(words(R.string.trades_delete_question, "AAPL"))
    }

    // Deleting.

    @Test
    fun deleteTradeAsksFirstAndUndoBringsItBack() {
        val aapl = seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")
        compose.onNode(hasText("Its 2 buys and sells are deleted too.")).assertExists()
        compose.tap(R.string.trades_cancel)
        compose.waitForGone(isDialog())
        assertEquals(listOf(aapl), storedTrades())

        askToDelete("AAPL")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_trade_deleted))
        compose.waitForText(words(R.string.trades_empty_title))
        assertTrue(storedTrades().isEmpty())
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(rowMatcher("AAPL, "))
        assertEquals(aapl.fills, storedTrades().single().fills)
    }

    /** Once the snackbar has gone by itself, nothing can bring the trade back, so its words go too. */
    @Test
    fun aDeletedTradeIsWipedWhenItsSnackbarGoesByItself() {
        val aapl = seed { newAapl(reason = "Good quarter") }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_trade_deleted))

        // The snackbar counts on the screen's clock.
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForGone(hasText(words(R.string.trades_trade_deleted)))
        compose.waitUntil(5_000) { storedAsset(aapl.id) == "" }
    }

    @Test
    fun deleteInTheFormOfABuyClosesItAndUndoBringsItBack() {
        val btc = seed { newTrade("BTC", buy("0.25", "61250.75")) }
        start(ready = "BTC")
        compose.openTrade("BTC")
        compose.openFill("Bought 0.25 ")
        compose.waitForText(words(R.string.trades_edit_buy))
        // Without this buy.
        compose.onNode(hasText(words(R.string.trades_nothing_open_now))).assertExists()
        compose.tap(R.string.trades_delete)

        compose.waitForText(words(R.string.trades_buy_deleted))
        compose.waitForGone(rowMatcher("Bought "))
        compose.waitFor(readsAs(words(R.string.trades_no_fills)))
        compose.tap(DesignR.string.shk_undo)
        compose.waitFor(rowMatcher("Bought 0.25 "))
        assertEquals(btc.fills, storedTrades().single().fills)
    }

    /** A sheet covers the bottom of the screen under it, where the snackbar was. */
    @Test
    fun aFormThatOpensWhileUndoShowsHasItInReach() {
        val btc = seed { newTrade("BTC", buy("0.25", "61250.75")) }
        start(ready = "BTC")
        compose.openTrade("BTC")
        compose.openFill("Bought 0.25 ")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_buy_deleted))
        compose.openNewFill()
        type(R.string.trades_quantity, "0.5")

        // In the window of the sheet, and there alone.
        val sheet = hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))
        compose.waitFor(hasText(words(R.string.trades_buy_deleted)) and hasAnyAncestor(sheet))
        compose.onAllNodes(hasText(words(R.string.trades_buy_deleted))).assertCountEquals(1)
        // Under the form's buttons, not over them.
        scrollToSave()
        assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)
        compose.tap(hasText(words(DesignR.string.shk_undo)) and hasAnyAncestor(sheet))

        compose.waitUntil(5_000) { storedTrades().single().fills == btc.fills }
        // What was typed stays.
        compose.onNode(field(words(R.string.trades_quantity)) and hasText("0.5", substring = true)).assertExists()
        compose.tap(R.string.trades_cancel)
        compose.waitFor(rowMatcher("Bought 0.25 "))
    }

    @Test
    fun aDeleteTheDatabaseRefusesSaysSoInTheSnackbar() {
        seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")
        refuseWritesTo("trade")
        compose.tap(R.string.trades_delete)

        compose.waitForText(words(R.string.trades_not_changed))
        compose.waitFor(rowMatcher("AAPL, ") or rowMatcher("Bought 10 "))
        assertEquals(1, storedTrades().size)
    }

    // The form of a new trade.

    @Test
    fun aNewTradeIsWrittenAsItIsTyped() {
        start()
        compose.openNewTrade()
        compose.onNode(field(words(R.string.trades_asset))).assertIsFocused()
        compose.onNode(readsAs("${words(R.string.trades_currency)}, US Dollar (USD)")).assertExists()
        chip(R.string.trades_buy).assertIsSelected()

        type(R.string.trades_asset, "AAPL")
        type(R.string.trades_quantity, "0.5")
        type(R.string.trades_price, "112.255")
        compose.waitForText("Value 56.13 USD")
        type(R.string.trades_reason, "Good quarter")
        chooseTheDay("Tuesday, December 1, 2026")
        chooseTheTime("9", "05")
        compose.waitFor(readsAs("${words(R.string.trades_time)}, 09:05"))
        compose.tap(R.string.trades_save)

        compose.waitForText(words(R.string.trades_trade_added))
        compose.waitFor(readsAs("AAPL, holds 0.5 since Tuesday, December 1, 2026"))
        val stored = storedTrades().single()
        assertEquals(listOf("AAPL", "USD", "Good quarter", ""), listOf(stored.asset, stored.currency, stored.reason, stored.lesson))
        assertEquals(buy("0.5", "112.255", "2026-12-01T09:05"), stored.fills.single().content)
    }

    @Test
    fun theNewTradeTakesTheChosenCurrency() {
        start()
        compose.openNewTrade()
        openTheCurrencyDialog()
        // All of them, with no line about only some.
        compose.onNode(hasText("Only currencies", substring = true)).assertDoesNotExist()
        compose.onNode(field(words(MoneyR.string.money_search_currencies))).performTextInput("jpy")
        compose.tap(hasText(format.currencyRow("JPY")))
        compose.waitFor(readsAs("${words(R.string.trades_currency)}, ${format.currencyRow("JPY")}"))

        type(R.string.trades_asset, "7203")
        type(R.string.trades_quantity, "100")
        type(R.string.trades_price, "2950.5")
        type(R.string.trades_fee, "1.5")
        compose.tap(R.string.trades_save)
        compose.waitFor(hasError("JPY has no decimal places."))
        type(R.string.trades_fee, "150")
        compose.tap(R.string.trades_save)

        compose.waitForText(words(R.string.trades_trade_added))
        assertEquals("JPY" to 150L, storedTrades().single().let { it.currency to it.fills.single().feeMinor })
        // The settings currency stays.
        assertEquals("USD", storedCurrency())
    }

    @Test
    fun wrongFieldsSayWhyUnderThemAndNothingIsWritten() {
        start()
        compose.openNewTrade()
        type(R.string.trades_price, "12x")
        compose.tap(R.string.trades_save)

        compose.waitFor(hasError("Enter the asset, such as AAPL."))
        compose.onNode(hasError("Enter a quantity.")).assertExists()
        compose.onNode(hasError("Enter the price in digits, such as 12.50.")).assertExists()
        assertTrue(storedTrades().isEmpty())
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysARefusedSaveScrollsToTheFirstWrongField() {
        start()
        compose.openNewTrade()
        type(R.string.trades_asset, "AAPL")
        type(R.string.trades_price, "100")
        repeat(2) {
            scrollToSave()
            compose.tap(R.string.trades_save)
            compose.waitFor(hasError("Enter a quantity."))
            compose.onNode(hasError("Enter a quantity.")).assertIsDisplayed()
        }
    }

    @Test
    fun aTradeTheDatabaseRefusesSaysSoAboveTheButtonsAndTheFormStays() {
        start()
        compose.openNewTrade()
        fillInABuy()
        refuseWritesTo("trade")
        compose.tap(R.string.trades_save)

        compose.waitForText(words(R.string.trades_trade_not_saved))
        compose.onNode(hasText(words(R.string.trades_trade_not_saved)))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        acceptWritesTo("trade")
        compose.tap(R.string.trades_save)
        compose.waitForText(words(R.string.trades_trade_added))
        assertEquals(1, storedTrades().size)
    }

    // Closing a form.

    @Test
    fun closingAChangedFormAsksFirstAndKeepEditingBringsItBack() {
        start()
        compose.openNewTrade()
        type(R.string.trades_asset, "AAPL")
        compose.swipeTheSheetDown()

        compose.waitForText(words(R.string.trades_discard_question))
        compose.tap(R.string.trades_keep_editing)
        compose.waitFor(field(words(R.string.trades_asset)) and hasText("AAPL", substring = true))
        compose.swipeTheSheetDown()
        compose.tap(R.string.trades_discard)

        compose.waitForGone(field(words(R.string.trades_asset)))
        compose.waitForText(words(R.string.trades_empty_title))
        compose.openNewTrade()
        compose.onNode(hasText("AAPL") and IS_EDITABLE).assertDoesNotExist()
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnceAndItOpensAgain() {
        start()
        repeat(2) {
            compose.openNewTrade()
            compose.swipeTheSheetDown()
            compose.waitForGone(field(words(R.string.trades_asset)))
            assertNoText(words(R.string.trades_discard_question))
        }
    }

    /** The sheet of a form that closed still slides down. A choice of a currency would have no form left to go to. */
    @Test
    fun theCurrencyDialogDoesNotOpenFromAFormThatIsClosing() {
        seed { newAapl() }
        start(ready = "AAPL")
        listOf({ compose.openNewTrade() }, { compose.openTrade("AAPL").also { compose.openTradeForm() } }).forEach { open ->
            open()
            // Frame by frame, while the sheet still shows.
            compose.mainClock.autoAdvance = false
            compose.onNode(hasText(words(R.string.trades_cancel)) and hasClickAction()).tapAsTalkBack()
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            compose.onNode(rowMatcher("${words(R.string.trades_currency)}, ")).tapAsTalkBack()
            compose.mainClock.autoAdvance = true
            compose.waitForGone(hasText(words(R.string.trades_save)))
            compose.onNode(field(words(MoneyR.string.money_search_currencies))).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = TABLET)
    fun afterTwoQuickPressesOnlyTheFormOfTheFirstOpens() {
        seed { newAapl() }
        start(ready = "AAPL")
        compose.tap(rowMatcher("AAPL, "))
        compose.waitFor(rowMatcher("Bought 10 "))
        // The first form waits for the database, so that the second press comes before it shows.
        testApp.test.databaseWork.close()
        compose.tap(hasContentDescription(words(R.string.trades_new_trade)))
        compose.tap(hasContentDescription(words(R.string.trades_add_fill)))
        testApp.test.databaseWork.open()

        compose.waitFor(field(words(R.string.trades_asset)))
        compose.tap(R.string.trades_cancel)
        compose.waitForGone(field(words(R.string.trades_asset)))
        compose.waitForIdle()
        compose.onNode(field(words(R.string.trades_quantity))).assertDoesNotExist()
    }

    /** The user swiped it away, so it does not come back while Save writes, nor after. */
    @Test
    fun aFormSwipedAwayWhileItsSaveWritesStaysAwayOnceItIsWritten() {
        start()
        compose.openNewTrade()
        fillInABuy()
        testApp.test.databaseWork.close()
        compose.tap(R.string.trades_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.trades_asset)))
        assertNoText(words(R.string.trades_discard_question))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.trades_trade_added))
        compose.onNode(field(words(R.string.trades_asset))).assertDoesNotExist()
        // What was under the sheet can be used: no window without a sheet is left over it.
        compose.openTrade("AAPL")
    }

    @Test
    fun aFormSwipedAwayWhileItsSaveWritesComesBackIfTheDatabaseRefusesIt() {
        start()
        compose.openNewTrade()
        fillInABuy()
        refuseWritesTo("trade")
        testApp.test.databaseWork.close()
        compose.tap(R.string.trades_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.trades_asset)))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.trades_trade_not_saved))
        compose.onNode(field(words(R.string.trades_asset)) and hasText("AAPL", substring = true)).assertExists()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatComesBackShowsThatItsSaveWasRefused() {
        start()
        compose.openNewTrade()
        fillInABuy()
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    @Test
    fun underALongLessonAFormThatComesBackShowsThatItsSaveWasRefused() {
        seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        type(R.string.trades_lesson, "Wait.\n".repeat(40) + "Sell.")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    /**
     * Swipes the form away while its Save waits for the database, which then
     * refuses it: the form comes back, and its words are in sight with Save
     * under them. Words at the edge of the window would be under a phone's
     * navigation bar, which Robolectric does not have.
     */
    private fun aSaveRefusedAfterTheSwipeSaysSoInSight() {
        refuseWritesTo("trade")
        testApp.test.databaseWork.close()
        scrollToSave()
        compose.tap(R.string.trades_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.trades_asset)))
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.trades_trade_not_saved))
        assertShowsWhole(hasText(words(R.string.trades_trade_not_saved)))
        assertShowsWhole(save)
    }

    /** After the refusal, and after **Keep editing**, the sheet makes room for the snackbar again. That room hides neither the words nor Save. */
    @Test
    fun whileUndoShowsAFormSaysInSightThatItsSaveWasRefused() {
        seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_trade_deleted))
        compose.openNewTrade()
        fillInABuy()
        refuseWritesTo("trade")
        scrollToSave()
        compose.tap(R.string.trades_save)

        compose.waitForText(words(R.string.trades_trade_not_saved))
        assertTheWordsAndSaveAreAboveUndo()
        // The same after Keep editing, at once too, when the sheet has not quite gone.
        for (atOnce in listOf(false, true)) {
            askAndKeepEditing(atOnce)
            assertTheWordsAndSaveAreAboveUndo()
        }
    }

    /** The form has the snackbar. Its words of a refused save, **Save** and **Undo** all show, in this order. */
    private fun assertTheWordsAndSaveAreAboveUndo() {
        val undo = hasText(words(DesignR.string.shk_undo)) and hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))
        compose.waitFor(undo)
        assertIsUnder(save, hasText(words(R.string.trades_trade_not_saved)))
        assertIsUnder(undo, save)
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.trades_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        compose.swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.trades_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    @Test
    fun aFormKeepsWhatIsTypedWhenThePhoneIsTurned() {
        seed { newTrade("BTC", buy("0.5", "61250.75")) }
        start(ready = "BTC")
        compose.openTrade("BTC")
        compose.openNewFill()
        type(R.string.trades_quantity, "0.25")
        scenario.recreate()

        compose.waitFor(field(words(R.string.trades_quantity)) and hasText("0.25", substring = true))
        chip(R.string.trades_sell).assertIsSelected()
        compose.tap(R.string.trades_cancel)
        compose.waitForGone(field(words(R.string.trades_quantity)))
        // And the trade is still open.
        compose.waitFor(rowMatcher("Bought 0.5 "))
    }

    /** Android stops Trades in the background, and brings it back later with its saved state alone. */
    @Test
    fun aFormAndTheOpenTradeComeBackAfterAStop() {
        seed { newTrade("BTC", buy("0.5", "61250.75")) }
        use24HourClock()
        val state = Bundle()
        Robolectric.buildActivity(TradesActivity::class.java).setup().use { first ->
            compose.openTrade("BTC")
            compose.openNewFill()
            type(R.string.trades_quantity, "0.25")
            compose.waitForIdle()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(TradesActivity::class.java).setup(state).use {
            compose.waitFor(field(words(R.string.trades_quantity)) and hasText("0.25", substring = true))
            compose.tap(R.string.trades_cancel)
            compose.waitForGone(field(words(R.string.trades_quantity)))
            compose.waitFor(rowMatcher("Bought 0.5 "))
        }
    }

    /**
     * The turn makes the screen again with a copy of the open form, and
     * AndroidX must not keep that copy once the form is closed: a second
     * **Save** would add the trade twice.
     */
    @Test
    fun aNewTradeSavedAfterATurnDoesNotComeBackAfterAStop() {
        val state = turnThenStop(
            open = {
                compose.waitForText(words(R.string.trades_empty_title))
                compose.openNewTrade()
                type(R.string.trades_asset, "TSLA")
                type(R.string.trades_quantity, "1")
                type(R.string.trades_price, "200")
                type(R.string.trades_reason, "Good quarter")
            },
            close = {
                compose.tap(R.string.trades_save)
                compose.waitForText(words(R.string.trades_trade_added))
                compose.waitForGone(field(words(R.string.trades_asset)))
            },
        )

        assertTrue(textsIn(state).none { "Good quarter" in it })
        Robolectric.buildActivity(TradesActivity::class.java).setup(state).use {
            compose.waitFor(rowMatcher("TSLA, "))
            compose.waitForIdle()
            compose.onNode(field(words(R.string.trades_asset))).assertDoesNotExist()
        }
        assertEquals(1, storedTrades().size)
    }

    /** As [aNewTradeSavedAfterATurnDoesNotComeBackAfterAStop], where the old copy would write over the newer lesson. */
    @Test
    fun aTradeEditedAfterATurnKeepsNoOldLesson() {
        seed { newAapl() }
        val state = turnThenStop(
            open = {
                compose.openTrade("AAPL")
                compose.openTradeForm()
                type(R.string.trades_lesson, "Sell sooner.")
            },
            close = {
                type(R.string.trades_lesson, "Sell in two parts.")
                compose.tap(R.string.trades_save)
                compose.waitForGone(field(words(R.string.trades_lesson)))
            },
        )

        assertTrue(textsIn(state).none { "Sell sooner." in it })
        Robolectric.buildActivity(TradesActivity::class.java).setup(state).use {
            compose.waitForText("Sell in two parts.")
            compose.waitForIdle()
            compose.onNode(field(words(R.string.trades_lesson))).assertDoesNotExist()
        }
        assertEquals("Sell in two parts.", storedTrades().single().lesson)
    }

    // The form of a trade.

    @Test
    fun theFormOfATradeWritesItsLessonAndOffersOnlyCurrenciesWithAsManyPlaces() {
        seed { newAapl(reason = "Good quarter") }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        type(R.string.trades_lesson, "Sell in two parts.")
        openTheCurrencyDialog()
        compose.waitForText("Only currencies with 2 decimal places, as USD has, so that the fees stay right.")
        val search = compose.onNode(field(words(MoneyR.string.money_search_currencies)))
        search.performTextInput("jpy")
        compose.waitForText(words(MoneyR.string.money_no_currency_matches))
        search.performTextReplacement("eur")
        compose.tap(hasText(format.currencyRow("EUR")))
        compose.waitFor(readsAs("${words(R.string.trades_currency)}, ${format.currencyRow("EUR")}"))
        compose.tap(R.string.trades_save)

        compose.waitForText("Sell in two parts.")
        compose.waitFor(cardReads("Result, gain of 120.50 euros, "))
        val stored = storedTrades().single()
        assertEquals(listOf("EUR", "Good quarter", "Sell in two parts."), listOf(stored.currency, stored.reason, stored.lesson))
    }

    @Test
    fun whenItsTradeIsDeletedElsewhereTheCurrencyDialogGoesWithTheForm() {
        val aapl = seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openTradeForm()
        openTheCurrencyDialog()

        seed { deleteTrade(aapl.id) }
        compose.waitForGone(field(words(MoneyR.string.money_search_currencies)))
        compose.waitForGone(hasText(words(R.string.trades_edit_trade)))
        compose.waitForText(words(R.string.trades_empty_title))
    }

    @Test
    fun whenItsBuyIsDeletedElsewhereTheDatePickerGoesWithTheForm() {
        val aapl = seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        compose.openFill("Bought 10 ")
        compose.tap(rowMatcher("${words(R.string.trades_date)}, "))
        val picker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()
        compose.waitFor(picker)

        // Frame by frame: the picker goes at once, while the sheet still slides down.
        compose.mainClock.autoAdvance = false
        seed { deleteFill(aapl.fills.first().id) }
        compose.waitUntil(5_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(picker).fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(hasText(words(R.string.trades_edit_buy))).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForGone(hasText(words(R.string.trades_edit_buy)))
    }

    // The form of a buy or sell.

    @Test
    fun aSellOpensWithItsNumbersAsTheyAreTyped() {
        seed { newTrade("BTC", buy("1.5", "61250.75"), sell("1.25", "98000", feeMinor = 990)) }
        start(ready = "BTC")
        compose.openTrade("BTC")
        compose.openFill("Sold 1.25 at 98,000.00 US dollars, ")
        compose.waitForText(words(R.string.trades_edit_sell))

        listOf("1.25", "98000.00", "9.90").forEach { compose.onNode(hasText(it) and IS_EDITABLE).assertExists() }
        compose.onNode(hasText("Holds 1.5 now.")).assertExists()
        // The box shows "USD"; TalkBack reads the name, with the label.
        listOf(R.string.trades_price, R.string.trades_fee).forEach {
            compose.onNode(field(words(it))).assert(hasText("US Dollar")).assert(!hasText("USD"))
        }
        type(R.string.trades_quantity, "1.5")
        compose.tap(R.string.trades_save)

        compose.waitFor(cardReads("Result, gain of 55,113.97 US dollars, "))
        assertEquals(units("1.5"), storedTrades().single().fills.last().dealing.quantity)
    }

    @Test
    fun theTimePickerRefusesATimeThatHasNotCome() {
        testApp.test.clock.nowMillis = LocalDateTime.of(2026, 12, 31, 14, 59).toInstant(ZoneOffset.UTC).toEpochMilli()
        start()
        compose.openNewTrade()
        compose.tap(rowMatcher("${words(R.string.trades_time)}, "))
        compose.onNode(field(words(DesignR.string.shk_hour))).performTextReplacement("23")
        compose.tap(DesignR.string.shk_ok)

        compose.waitForText(words(R.string.trades_time_later))
        // The time picker's own Cancel, not the form's.
        compose.tap(hasText(words(DesignR.string.shk_cancel)) and hasAnyAncestor(hasAnyDescendant(field(words(DesignR.string.shk_hour)))))
        compose.waitFor(readsAs("${words(R.string.trades_time)}, 14:59"))
    }

    // Results and Settings.

    @Test
    fun resultsCountsTheClosedTradesOfTheShownYear() {
        seed {
            newAapl()
            newTrade("TSLA", buy("1", "400", "2026-11-02T10:00"), sell("1", "365", "2026-11-09T10:00"))
            newTrade("BTC", buy("0.25", "61250.75"))
        }
        start(ready = "AAPL")
        compose.destination(R.string.trades_results)

        compose.waitFor(readsAs("US Dollar, gain of 85.50 US dollars, 2 closed trades, 1 won, 1 lost, 0 even, fees 2.00 US dollars"))
        compose.onNode(hasText(words(R.string.trades_months)) and isHeading()).assertExists()
        compose.onNode(readsAs("December 2026, 1 closed trade, gain of 120.50 US dollars")).assertExists()
        compose.onNode(readsAs("November 2026, 1 closed trade, loss of 35.00 US dollars")).assertExists()
        compose.onNode(hasText("1 open trade is not counted.")).assertExists()
        compose.onNode(hasText(words(R.string.trades_this_year))).assertDoesNotExist()

        compose.tap(R.string.trades_previous_year)
        compose.waitForText("No closed trades in 2025.")
        // TalkBack announces the new year.
        compose.onNode(hasText("2025") and isHeading()).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.tap(R.string.trades_this_year)
        compose.waitFor(hasText("2026") and isHeading())
    }

    @Test
    fun inTheLastYearNextYearIsOff() {
        testApp.test.clock.nowMillis = LocalDateTime.of(2100, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        start()
        compose.destination(R.string.trades_results)

        compose.waitFor(hasText("2100") and isHeading())
        compose.onNode(hasContentDescription(words(R.string.trades_next_year))).assertIsNotEnabled()
        compose.onNode(hasContentDescription(words(R.string.trades_previous_year)) and isEnabled()).assertExists()
    }

    @Test
    fun aChosenSettingsCurrencyIsWrittenAndANewTradeStartsInIt() {
        start()
        compose.destination(R.string.trades_settings)
        compose.waitForText(words(R.string.trades_currency_help), substring = true)
        openTheCurrencyDialog()
        compose.onNode(field(words(MoneyR.string.money_search_currencies))).performTextInput("eur")
        compose.tap(hasText(format.currencyRow("EUR")))
        compose.waitForText(format.currencyRow("EUR"), substring = true)
        compose.waitUntil(5_000) { storedCurrency() == "EUR" }

        // Back goes to Trades.
        pressBack()
        compose.waitForText(words(R.string.trades_empty_title))
        compose.openNewTrade()
        compose.onNode(readsAs("${words(R.string.trades_currency)}, ${format.currencyRow("EUR")}")).assertExists()
    }

    @Test
    fun aCurrencyTheDatabaseRefusesSaysSo() {
        start()
        refuseWritesTo("settings")
        compose.destination(R.string.trades_settings)
        openTheCurrencyDialog()
        compose.onNode(field(words(MoneyR.string.money_search_currencies))).performTextInput("eur")
        compose.tap(hasText(format.currencyRow("EUR")))

        compose.waitForText(words(R.string.trades_currency_not_saved))
        assertEquals("USD", storedCurrency())
    }

    @Test
    fun anotherDestinationEndsTheUndoOfADeletedTrade() {
        val aapl = seed { newAapl() }
        start(ready = "AAPL")
        compose.openTrade("AAPL")
        askToDelete("AAPL")
        compose.tap(R.string.trades_delete)
        compose.waitForText(words(R.string.trades_trade_deleted))
        compose.destination(R.string.trades_results)

        compose.waitForGone(hasText(words(R.string.trades_trade_deleted)))
        compose.waitUntil(5_000) { storedAsset(aapl.id) == "" }
    }

    // The keyboard.

    /**
     * What is typed is the user's own: the keyboard is asked not to learn
     * it, and may still suggest (spec, "Rules of the three forms", point
     * 10). A form is a sheet and the currency dialog a window of its own.
     */
    @Test
    fun theKeyboardIsAskedNotToLearnWhatIsTyped() {
        seed { newAapl() }
        start(ready = "AAPL")
        compose.openNewTrade()
        listOf(R.string.trades_asset, R.string.trades_quantity, R.string.trades_price, R.string.trades_fee, R.string.trades_reason)
            .forEach(::assertTheKeyboardDoesNotLearn)
        openTheCurrencyDialog()
        assertTheKeyboardDoesNotLearn(MoneyR.string.money_search_currencies)
        compose.tap(hasText(words(DesignR.string.shk_cancel)) and hasAnyAncestor(hasAnyDescendant(field(words(MoneyR.string.money_search_currencies)))))
        compose.waitForGone(field(words(MoneyR.string.money_search_currencies)))
        compose.tap(R.string.trades_cancel)
        compose.waitForGone(field(words(R.string.trades_asset)))

        compose.openTrade("AAPL")
        compose.openTradeForm()
        listOf(R.string.trades_asset, R.string.trades_reason, R.string.trades_lesson).forEach(::assertTheKeyboardDoesNotLearn)
    }

    /** Fills in what a new trade needs: 10 AAPL at 100. */
    private fun fillInABuy() {
        type(R.string.trades_asset, "AAPL")
        type(R.string.trades_quantity, "10")
        type(R.string.trades_price, "100")
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.trades_save)) and hasClickAction() }

    /** Scrolls the open form to its end, where Save is. */
    private fun scrollToSave() {
        compose.onNode(save).performScrollTo()
    }

    /** What [matcher] finds is on the screen from its top to its bottom. */
    private fun assertShowsWhole(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Its height on the screen", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** All of [below] shows, and so does all of [above], which ends where it starts or before. */
    private fun assertIsUnder(below: SemanticsMatcher, above: SemanticsMatcher) {
        listOf(below, above).forEach(::assertShowsWhole)
        val top = compose.onNode(below).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNode(above).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("It starts at $top, and what is above it ends at $bottom", top >= bottom)
    }

    /** Puts [text] in the field with the words of string [label]. */
    private fun type(label: Int, text: String) {
        compose.waitFor(field(words(label)))
        compose.onNode(field(words(label))).performTextReplacement(text)
        compose.waitForIdle()
    }

    /** Starts Trades, turns the phone between [open] and [close], and gives what Android keeps when it stops Trades after that. */
    private fun turnThenStop(open: () -> Unit, close: () -> Unit): Bundle {
        use24HourClock()
        val state = Bundle()
        Robolectric.buildActivity(TradesActivity::class.java).setup().use { activity ->
            open()
            compose.waitForIdle()
            activity.recreate()
            compose.waitForIdle()
            close()
            compose.waitForIdle()
            activity.saveInstanceState(state)
        }
        return state
    }

    /** Every text in [kept], at any depth. */
    private fun textsIn(kept: Any?): List<String> = when (kept) {
        is CharSequence -> listOf(kept.toString())
        is Bundle -> kept.keySet().flatMap { @Suppress("DEPRECATION") textsIn(kept.get(it)) }
        is Map<*, *> -> kept.values.flatMap(::textsIn)
        is Iterable<*> -> kept.flatMap(::textsIn)
        is Array<*> -> kept.flatMap(::textsIn)
        else -> emptyList()
    }

    /** The chip **Buy** or **Sell** of the open form. */
    private fun chip(label: Int) = compose.onNode(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    private fun chooseTheDay(day: String) {
        compose.tap(rowMatcher("${words(R.string.trades_date)}, "))
        compose.tap(hasText(day, substring = true))
        compose.tap(DesignR.string.shk_ok)
        compose.waitForGone(hasText(words(DesignR.string.shk_ok)))
    }

    private fun chooseTheTime(hour: String, minute: String) {
        compose.tap(rowMatcher("${words(R.string.trades_time)}, "))
        compose.waitFor(field(words(DesignR.string.shk_hour)))
        compose.onNode(field(words(DesignR.string.shk_hour))).performTextReplacement(hour)
        compose.onNode(field(words(DesignR.string.shk_minute))).performTextReplacement(minute)
        compose.tap(DesignR.string.shk_ok)
    }

    private fun openTheCurrencyDialog() {
        compose.tap(rowMatcher("${words(R.string.trades_currency)}, "))
        compose.waitFor(field(words(MoneyR.string.money_search_currencies)))
    }

    private fun askToDelete(asset: String) {
        compose.openMenu()
        compose.tap(R.string.trades_delete_trade)
        compose.waitForText(words(R.string.trades_delete_question, asset))
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Nothing shows [text]. */
    private fun assertNoText(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    /** The asset of the trade [id] as the database holds it, also of a deleted one. */
    private fun storedAsset(id: String): String? = runBlocking { testApp.test.database.trades().find(id) }?.asset

    /** The card of the open trade, which TalkBack reads as [start] and more. */
    private fun cardReads(start: String) = hasContentDescription(start, substring = true)

    /** A row whose tap, as TalkBack offers it, has the words of string [action]. */
    private fun hasAction(action: Int) = SemanticsMatcher("has the action ${words(action)}") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(action)
    }

    /** The field labelled [label] gets the focus, and asks the keyboard not to learn what is typed, and still lets it suggest. The newest window has it: a dialog's, not the form's behind it. */
    private fun assertTheKeyboardDoesNotLearn(label: Int) {
        val what = words(label)
        compose.onNode(field(what)).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(field(what)).assertIsFocused()
        compose.waitForIdle()
        val info = EditorInfo()
        compose.runOnUiThread { checkNotNull(rootViews().asReversed().firstNotNullOfOrNull(::textEditor)) { "no field has the focus" }.onCreateInputConnection(info) }
        assertTrue("$what: no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("$what: suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }

    /**
     * The root view of every window of the app: the screen's, and those of
     * a sheet or a dialog. Android keeps them in `WindowManagerGlobal`,
     * which it does not show to apps, so the test reads it by reflection.
     */
    @Suppress("UNCHECKED_CAST")
    private fun rootViews(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
        return views.toList()
    }

    /** The view that takes the keyboard's input: a Compose view, once one of its fields has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
