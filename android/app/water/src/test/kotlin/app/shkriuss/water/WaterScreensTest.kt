package app.shkriuss.water

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.water.R
import app.shkriuss.feature.water.SettingsRules
import app.shkriuss.feature.water.WaterUnit
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Water's screens do and what TalkBack hears
 * (docs/apps/water/spec.md, "Screens" and "TalkBack and accessibility"),
 * with the real activity and the app lock off, on Friday 13 November 2026
 * at 14:05 with the 24-hour clock. The rules behind the screens have their
 * own tests in feature/water; these check what the user sees and does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedWaterApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaterScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<WaterActivity>

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun start() {
        use24HourClock()
        scenario = ActivityScenario.launch(WaterActivity::class.java)
        // Today shows its buttons once the first read of the database is in.
        compose.waitForText(words(R.string.water_other_amount))
    }

    // Sync.

    @Test
    fun theSwitchTurnsSyncOnAndThenEachWriteOfWaterPokesTheSyncApp() {
        val sync = testApp.test.syncApp
        sync.passes = true
        sync.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SyncR.string.appsync_not_synced))
        assertTrue(runBlocking { testApp.test.services.sync.now()!!.isOn })
        assertEquals("turning on pokes", 1, sync.pokes.get())

        seed { addDrink(THE_DAY, 9 * 60, 250) }
        compose.waitUntil(5_000) { sync.pokes.get() == 2 }

        // The switch turns it off again. That a write then pokes nothing is checked without timing in DataAppSyncTest of core/sync-client.
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(5_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == false } }
    }

    @Test
    fun openSyncShowsOnlyWhileTheSyncAppPasses() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.onAllNodes(hasText(words(SyncR.string.appsync_open_sync))).assertCountEquals(0)

        testApp.test.syncApp.passes = true
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.tap(SyncR.string.appsync_open_sync)
        // The Sync app is checked again off the main thread before it opens.
        compose.waitUntil(5_000) {
            var opened: Intent? = null
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { assertEquals("open.sync", shadowOf(it).nextStartedActivity.action) }
    }

    // Today.

    @Test
    fun theSummaryIsReadAsOneItemAndTheBarIsNotASecondOne() {
        seed {
            addDrink(THE_DAY, 9 * 60, 1_000)
            addDrink(THE_DAY, 11 * 60, 250)
        }
        start()

        compose.waitFor(hasContentDescription("1,250 of 2,000 millilitres today, 62 percent"))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun goalReachedFollowsTheSummaryInWordsOnceTheGoalIsMet() {
        seed { addDrink(THE_DAY, 9 * 60, 2_000) }
        start()

        compose.waitFor(hasContentDescription("2,000 of 2,000 millilitres today, 100 percent. Goal reached"))
    }

    @Test
    fun aQuickAmountIsReadInWordsAndLogsADrinkThatUndoTakesAway() {
        start()
        compose.waitForText(words(R.string.water_no_drinks_today))

        // The button's 48dp touch target is checked with the design system's buttons (ShkComponentsTest).
        compose.onNode(hasContentDescription("Add 250 millilitres") and hasClickAction()).tapAsTalkBack()
        compose.waitForText("Added 250 ml")
        compose.waitForText("14:05 · 250 ml")
        val row = compose.onNode(hasText("14:05 · 250 ml") and hasClickAction())
        row.assert(hasContentDescription("14:05, 250 millilitres"))
            .assert(SemanticsMatcher("its action is Edit") { it.config[SemanticsActions.OnClick].label == "Edit" })
            .assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)

        compose.tap(DesignR.string.shk_undo)
        compose.waitForText(words(R.string.water_no_drinks_today))
    }

    @Test
    fun theSheetNamesAWrongAmountAndStaysOpen() {
        start()
        compose.tap(R.string.water_other_amount)
        compose.waitForText(words(R.string.water_add_drink))

        compose.tap(R.string.water_save)
        compose.waitFor(hasError("Enter an amount from 1 to 3,000 ml."))
        compose.onNode(hasText(words(R.string.water_add_drink))).assertIsDisplayed()
        // TalkBack reads the unit after the field in words.
        field(R.string.water_amount).assert(hasText("millilitres"))

        field(R.string.water_amount).performTextReplacement("330")
        compose.tap(R.string.water_save)
        compose.waitForText("14:05 · 330 ml")
    }

    @Test
    fun aDrinkIsEditedAndDeletedAndUndoBringsItBack() {
        seed { addDrink(THE_DAY, 9 * 60 + 30, 300) }
        start()
        compose.waitForText("09:30 · 300 ml")

        compose.tap("09:30 · 300 ml")
        compose.waitForText(words(R.string.water_edit_drink))
        field(R.string.water_amount).performTextReplacement("350")
        compose.tap(R.string.water_save)
        compose.waitForText("09:30 · 350 ml")

        compose.tap("09:30 · 350 ml")
        compose.tap(R.string.water_delete)
        compose.waitForText(words(R.string.water_drink_deleted))
        compose.waitForText(words(R.string.water_no_drinks_today))
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("09:30 · 350 ml")
    }

    @Test
    fun aSaveThatTheDatabaseRefusesKeepsTheSheetAndTheNextSaveWorks() {
        start()
        compose.tap(R.string.water_other_amount)
        field(R.string.water_amount).performTextReplacement("330")
        refuseWritesTo(IntakeEntity.TABLE)

        compose.tap(R.string.water_save)

        val refused = words(R.string.water_drink_not_saved)
        compose.waitForText(refused)
        // TalkBack announces it when it appears.
        compose.onNode(hasText(refused)).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        field(R.string.water_amount).assert(hasText("330"))

        acceptWritesTo(IntakeEntity.TABLE)
        compose.tap(R.string.water_save)

        compose.waitForText("14:05 · 330 ml")
        compose.waitForText("Added 330 ml")
        compose.waitForGone(hasText(refused))
    }

    /** The sheet covers the bottom of the screen, where the snackbar was. */
    @Test
    fun aSheetThatOpensWhileUndoShowsHasItInReach() {
        start()
        compose.onNode(hasContentDescription("Add 250 millilitres") and hasClickAction()).tapAsTalkBack()
        compose.waitForText("Added 250 ml")
        compose.tap(R.string.water_other_amount)
        compose.waitFor(amountField)
        field(R.string.water_amount).performTextReplacement("330")

        // On the sheet, under its buttons, and there alone.
        compose.waitFor(hasText("Added 250 ml") and ON_THE_SHEET)
        compose.onAllNodes(hasText("Added 250 ml")).assertCountEquals(1)
        assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)
        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(5_000) { drinksOf(THE_DAY).isEmpty() }

        // What was typed stays, and its own snackbar shows on the screen.
        field(R.string.water_amount).assert(hasText("330"))
        compose.tap(R.string.water_save)
        compose.waitFor(hasText("Added 330 ml") and !ON_THE_SHEET)
        assertEquals(listOf(330), drinksOf(THE_DAY))
    }

    @Test
    fun undoOfANewDrinkInItsOwnSheetClosesTheSheet() {
        start()
        compose.onNode(hasContentDescription("Add 250 millilitres") and hasClickAction()).tapAsTalkBack()
        compose.tap("14:05 · 250 ml")
        compose.waitFor(hasText("Added 250 ml") and ON_THE_SHEET)
        compose.tap(DesignR.string.shk_undo)

        compose.waitForGone(hasText(words(R.string.water_edit_drink)))
        compose.waitForText(words(R.string.water_no_drinks_today))
        assertTrue(drinksOf(THE_DAY).isEmpty())
    }

    /** A day of History has a snackbar of its own. It goes back to the screen with the sheet. */
    @Test
    fun theUndoOfADayMovesToASheetThatOpensAndBackToTheDay() {
        val day = THE_DAY.minusDays(1)
        seed {
            addDrink(day, 9 * 60, 500)
            addDrink(day, 10 * 60, 300)
        }
        start()
        compose.tap(R.string.water_history)
        compose.tap(words(R.string.water_yesterday))
        compose.tap("09:00 · 500 ml")
        compose.tap(R.string.water_delete)
        val deleted = hasText(words(R.string.water_drink_deleted))
        compose.waitFor(deleted)
        compose.tap("10:00 · 300 ml")
        compose.waitFor(deleted and ON_THE_SHEET)
        compose.onAllNodes(deleted).assertCountEquals(1)

        compose.tap(R.string.water_cancel)
        compose.waitFor(deleted and !ON_THE_SHEET)
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("09:00 · 500 ml")
    }

    /**
     * The words and Save under them are in sight, also while the snackbar
     * takes its room under them, and at each Save that is refused. Words at
     * the edge of the window would be under a phone's navigation bar, which
     * Robolectric does not have.
     */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE, fontScale = 2f)
    fun onAPhoneHeldSidewaysARefusedSaveIsInSightAlsoWhileUndoShows() {
        start()
        compose.onNode(hasContentDescription("Add 250 millilitres") and hasClickAction()).tapAsTalkBack()
        compose.waitForText("Added 250 ml")
        refuseWritesTo(IntakeEntity.TABLE)
        compose.onNode(hasText(words(R.string.water_other_amount)) and hasClickAction()).performScrollTo()
        compose.tap(R.string.water_other_amount)
        compose.waitFor(amountField)
        field(R.string.water_amount).performTextReplacement("330")
        val undo = hasText(words(DesignR.string.shk_undo))
        // Save closes the sheet. It comes back once it has gone, or while it still slides down.
        for (stillSlides in listOf(false, false, true)) {
            compose.onNode(save).performScrollTo()
            compose.mainClock.autoAdvance = !stillSlides
            whileTheDatabaseIsHeld {
                compose.tap(R.string.water_save)
                if (stillSlides) compose.mainClock.advanceTimeBy(SLIDING_MILLIS) else compose.waitForGone(amountField)
            }
            compose.mainClock.autoAdvance = true

            compose.waitFor(undo and ON_THE_SHEET)
            compose.waitForIdle()
            assertShowsWhole(hasText(words(R.string.water_drink_not_saved)))
            assertIsUnder(undo, save)
        }
    }

    @Test
    fun turningThePhoneKeepsWhatWasTyped() {
        start()
        compose.tap(R.string.water_other_amount)
        field(R.string.water_amount).performTextReplacement("320")

        scenario.recreate()
        compose.waitForIdle()

        compose.waitFor(hasText("320") and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
    }

    /**
     * Android keeps that the time picker is open, and the time typed in
     * it, also when it stops Water. The sheet itself goes then, so its
     * picker must not open by itself over the next one.
     */
    @Test
    fun aPickerStaysOverItsSheetAfterATurnAndIsGoneAfterAStop() {
        val picker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()
        val time = hasText(words(R.string.water_time)) and hasClickAction()
        use24HourClock()
        val state = Bundle()
        Robolectric.buildActivity(WaterActivity::class.java).setup().use { first ->
            compose.tap(R.string.water_other_amount)
            compose.waitFor(time)
            compose.onNode(time).tapAsTalkBack()
            compose.waitFor(picker)

            first.recreate()
            compose.waitFor(picker)
            compose.waitForIdle()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(WaterActivity::class.java).setup(state).use {
            compose.tap(R.string.water_other_amount)
            compose.waitFor(time)
            compose.waitForIdle()
            compose.onAllNodes(picker).assertCountEquals(0)
        }
    }

    @Test
    fun atMidnightTodayMovesToTheNewDayWhenTheScreenComesBack() {
        seed { addDrink(THE_DAY, 9 * 60, 300) }
        start()
        compose.waitForText("09:00 · 300 ml")

        testApp.test.clock.nowMillis = THE_DAY.plusDays(1).atTime(0, 1).toInstant(ZoneOffset.UTC).toEpochMilli()
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitForText(words(R.string.water_no_drinks_today))
    }

    @Test
    fun theHeadersAreHeadings() {
        start()
        compose.waitForText(words(R.string.water_drinks_today))
        compose.onNode(hasText(words(R.string.water_drinks_today))).assert(isHeading())

        compose.tap(R.string.water_settings)
        listOf(R.string.water_section_drinking, R.string.water_section_reminders, R.string.water_section_about).forEach {
            compose.onNode(hasText(words(it))).assert(isHeading())
        }
    }

    // The quick amounts by width.

    @Test
    fun onAPhoneTheFourButtonsAreTwoRowsOfTwo() {
        start()
        compose.waitForText(words(R.string.water_other_amount))
        val tops = quickButtonBounds().map { it.top }
        assertEquals(tops[0], tops[1], 1f)
        assertEquals(tops[2], tops[3], 1f)
        assertTrue("two rows", tops[2] > tops[0])
    }

    @Test
    fun onAPhoneAtALargeFontEachButtonTakesItsOwnRow() {
        RuntimeEnvironment.setFontScale(2f)
        start()
        compose.waitForText(words(R.string.water_other_amount))
        val tops = quickButtonBounds().map { it.top }
        assertEquals("four rows", tops.sorted(), tops)
        assertEquals(4, tops.distinct().size)
    }

    @Test
    @Config(qualifiers = MEDIUM)
    fun inAMediumWindowTheFourButtonsShareOneRow() {
        start()
        compose.waitForText(words(R.string.water_other_amount))
        assertEquals(1, quickButtonBounds().map { it.top.toInt() }.distinct().size)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun inAnExpandedWindowTheDrinksAreInAPaneOfTheirOwn() {
        start()
        compose.waitForText(words(R.string.water_drinks_today))
        val header = compose.onNode(hasText(words(R.string.water_drinks_today))).fetchSemanticsNode().boundsInRoot
        val other = compose.onNode(hasText(words(R.string.water_other_amount))).fetchSemanticsNode().boundsInRoot
        assertTrue("the drinks pane is at the end, beside the buttons", header.left > other.right)
    }

    // Navigation.

    @Test
    fun backFromHistoryOrSettingsGoesToTodayAndBackFromTodayLeaves() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_version))
        pressBack()
        destination(R.string.water_today).assertIsSelected()

        compose.tap(R.string.water_history)
        pressBack()
        destination(R.string.water_today).assertIsSelected()

        // On Today nothing of Water takes Back, so Android leaves the app.
        scenario.onActivity { assertFalse(it.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    @Test
    fun aDayOpensInPlaceAndBackReturnsToTheListAtTheSamePlace() {
        seed { (0L until 40L).forEach { addDrink(THE_DAY.minusDays(it), 9 * 60, 500) } }
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_yesterday))
        compose.onNode(hasScrollAction()).performScrollToIndex(30)
        // 30 days before Friday 13 November.
        val row = "Wed, Oct 14"
        compose.waitForText(row)

        compose.tap(row)
        compose.waitForText("Wednesday, October 14, 2026")
        // The title shows at once, and the rest once that day's drinks are read.
        compose.waitForText(words(R.string.water_add_drink))
        compose.onNode(hasText(words(R.string.water_add_drink)) and hasClickAction()).assertIsDisplayed()
        pressBack()

        compose.onNode(hasText(row) and hasClickAction()).assertIsDisplayed()
        destination(R.string.water_history).assertIsSelected()
    }

    @Test
    fun eachDestinationKeepsItsOpenDay() {
        seed { addDrink(THE_DAY.minusDays(1), 9 * 60, 500) }
        start()
        compose.tap(R.string.water_history)
        compose.tap(words(R.string.water_yesterday))
        compose.waitForText("Thursday, November 12, 2026")

        compose.tap(R.string.water_today)
        compose.waitForText(words(R.string.water_drinks_today))
        compose.tap(R.string.water_history)

        compose.waitForText("Thursday, November 12, 2026")
    }

    @Test
    fun aHistoryRowIsReadAsOneItemWithTheGoalThatDayHad() {
        seed {
            addDrink(THE_DAY.minusDays(1), 9 * 60, 1_800)
            setGoal(THE_DAY, 2_500)
        }
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_yesterday))

        compose.onNode(hasText(words(R.string.water_yesterday)) and hasClickAction())
            .assert(hasContentDescription("Yesterday, 1,800 of 2,000 millilitres"))
        compose.onNode(hasText(words(R.string.water_today)) and hasClickAction() and hasText("0 of 2,500 ml"))
            .assert(hasContentDescription("Today, 0 of 2,500 millilitres"))
    }

    @Test
    fun withNoDrinkEverHistorySaysSo() {
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_history_empty_title))
    }

    @Test
    @Config(qualifiers = TABLET)
    fun inAnExpandedWindowWithNoDayOpenTheSecondPaneSaysChooseADay() {
        seed { addDrink(THE_DAY, 9 * 60, 500) }
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_choose_a_day))
    }

    // Settings.

    @Test
    fun settingsAreReadWithTheUnitInWords() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_version))
        compose.onNode(hasText(words(R.string.water_daily_goal)) and hasClickAction())
            .assert(hasContentDescription("Daily goal, 2,000 millilitres"))
        compose.onNode(hasText(words(R.string.water_quick_amounts)) and hasClickAction())
            .assert(hasContentDescription("Quick amounts, 150 millilitres, 250 millilitres, 500 millilitres"))
    }

    @Test
    fun theGoalDialogKeepsTheOldGoalAndStaysOpenOnAGoalTooSmall() {
        openSetting(R.string.water_daily_goal)

        field(R.string.water_daily_goal).performTextReplacement("400")
        compose.tap(R.string.water_save)
        compose.waitFor(hasError("Enter a goal from 500 to 10,000 ml."))
        assertEquals(2_000, goalOfToday())

        field(R.string.water_daily_goal).performTextReplacement("2500")
        compose.tap(R.string.water_save)
        compose.waitForText("2,500 ml")
        assertEquals(2_500, goalOfToday())
    }

    @Test
    fun aNewUnitTakesItsOwnDefaultQuickAmounts() {
        openSetting(R.string.water_unit)
        compose.tap(R.string.water_unit_fluid_ounces)
        compose.tap(R.string.water_save)

        compose.waitForText(words(R.string.water_unit_fluid_ounces))
        compose.waitForText("5 fl oz, 8 fl oz, 16 fl oz")
        compose.waitForText("68 fl oz")
    }

    @Test
    fun theQuickAmountsDialogNamesOnlyTheWrongFieldAndKeepsTheOldAmounts() {
        openSetting(R.string.water_quick_amounts)
        field(R.string.water_second).performTextReplacement("4000")
        compose.tap(R.string.water_save)

        compose.waitFor(hasError("Enter an amount from 1 to 3,000 ml."))
        field(R.string.water_second).assert(hasError("Enter an amount from 1 to 3,000 ml."))
        field(R.string.water_first).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        assertEquals(listOf(150, 250, 500), settings().quickAmountsMl)

        field(R.string.water_second).performTextReplacement("300")
        compose.tap(R.string.water_save)
        compose.waitForText("150 ml, 300 ml, 500 ml")
    }

    @Test
    fun theQuickAmountsDialogKeepsTheUnitItOpenedWithWhenSyncChangesTheUnit() {
        seed { changeSettings { SettingsRules.withUnit(it, WaterUnit.US_FLUID_OUNCES) } }
        openSetting(R.string.water_quick_amounts)
        field(R.string.water_first).assert(hasText("5"))

        // The other phone changed the unit, and with it the default amounts.
        seed { changeSettings { SettingsRules.withUnit(it, WaterUnit.MILLILITRES) } }
        // The row behind the dialog shows the new unit.
        compose.waitForText("150 ml, 250 ml, 500 ml")
        field(R.string.water_first).assert(hasText("5")).assert(hasText("fluid ounces", substring = true))
        field(R.string.water_second).performTextReplacement("10")
        compose.tap(R.string.water_save)

        // The two fields that were not changed leave the amounts that sync brought.
        compose.waitForText("150 ml, 296 ml, 500 ml")
        assertEquals(listOf(150, 296, 500), settings().quickAmountsMl)
    }

    @Test
    fun theGoalDialogKeepsTheUnitItOpenedWithWhenSyncChangesTheUnit() {
        seed { changeSettings { it.copy(unit = WaterUnit.US_FLUID_OUNCES) } }
        openSetting(R.string.water_daily_goal)

        seed { changeSettings { it.copy(unit = WaterUnit.MILLILITRES) } }
        compose.waitForText("2,000 ml")
        field(R.string.water_daily_goal).performTextReplacement("70")
        compose.tap(R.string.water_save)

        compose.waitForText("2,070 ml")
        assertEquals(2_070, goalOfToday())
    }

    @Test
    fun everyChangesTheIntervalAndSaysWhenNoReminderFits() {
        seed { changeSettings { it.copy(fromMinute = 20 * 60) } }
        openSetting(R.string.water_every)
        compose.tap(R.string.water_every_180)
        compose.tap(R.string.water_save)

        compose.waitForText(words(R.string.water_no_reminder_fits))
        assertEquals(180, settings().intervalMinutes)
    }

    @Test
    fun untilRefusesATimeLessThanThirtyMinutesAfterFromInThePicker() {
        openSetting(R.string.water_until)
        field(DesignR.string.shk_hour).performTextReplacement("08")
        field(DesignR.string.shk_minute).performTextReplacement("20")
        compose.tap(DesignR.string.shk_ok)

        compose.waitForText(words(R.string.water_until_too_early))
        assertEquals(22 * 60, settings().untilMinute)

        field(DesignR.string.shk_hour).performTextReplacement("21")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText("21:20")
        assertEquals(21 * 60 + 20, settings().untilMinute)
    }

    @Test
    fun fromRefusesATimeLessThanThirtyMinutesBeforeUntil() {
        openSetting(R.string.water_from)
        field(DesignR.string.shk_hour).performTextReplacement("21")
        field(DesignR.string.shk_minute).performTextReplacement("45")
        compose.tap(DesignR.string.shk_ok)

        compose.waitForText(words(R.string.water_until_too_early))
        assertEquals(8 * 60, settings().fromMinute)
    }

    // Reminders.

    private fun notificationsAllowed(allowed: Boolean) = NotifyTestDevice(testAppContext()).allowNotifications(allowed)

    private fun testAppContext() = RuntimeEnvironment.getApplication()

    private fun openSettings() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_version))
    }

    /** Android's own question was asked, for the notification permission. */
    private fun androidWasAsked() = scenario.onActivity { activity ->
        val asked = checkNotNull(shadowOf(activity).lastRequestedPermission) { "Android's question was not asked" }
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
    }

    @Test
    fun theSwitchTurnsRemindersOnAndTodayAndSettingsSayWhenTheNextOneComes() {
        openSettings()
        compose.onNode(hasText(words(R.string.water_remind_me)) and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        compose.tap(R.string.water_remind_me)

        compose.waitForText("Next reminder at 15:00")
        assertTrue(settings().remindersOn)
        compose.onNode(hasText(words(R.string.water_remind_me)) and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        compose.tap(R.string.water_today)
        compose.waitForText("Next reminder at 15:00")
    }

    @Test
    fun turningRemindersOffTakesTheLineAway() {
        seed { changeSettings { it.copy(remindersOn = true) } }
        openSettings()
        compose.waitForText("Next reminder at 15:00")

        compose.tap(R.string.water_remind_me)

        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Next reminder at 15:00")).fetchSemanticsNodes().isEmpty() }
        assertFalse(settings().remindersOn)
    }

    @Test
    fun beforeAndroidAskedTheSwitchExplainsFirstAndNotNowKeepsRemindersOn() {
        notificationsAllowed(false)
        openSettings()

        compose.tap(R.string.water_remind_me)
        compose.waitForText(words(R.string.water_question_text))
        compose.waitForText(words(R.string.water_question_title))
        compose.tap(R.string.water_not_now)

        compose.waitForText(words(R.string.water_reminder_not_asked))
        assertTrue(settings().remindersOn)
        scenario.onActivity { assertNull("Android was not asked", shadowOf(it).lastRequestedPermission) }
    }

    @Test
    fun aSwitchThatCannotBeStoredStaysOffAndAsksNothing() {
        notificationsAllowed(false)
        openSettings()
        refuseWritesTo(SettingsEntity.TABLE)

        compose.tap(R.string.water_remind_me)

        compose.waitForText(words(R.string.water_setting_not_saved))
        compose.onNode(hasText(words(R.string.water_remind_me)) and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        compose.onAllNodes(hasText(words(R.string.water_question_text))).assertCountEquals(0)
    }

    @Test
    fun allowOnTodayStartsTheQuestionAndAYesNamesTheNextReminder() {
        notificationsAllowed(false)
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.waitForText(words(R.string.water_reminder_not_asked))

        compose.tap(R.string.water_allow)
        compose.waitForText(words(R.string.water_question_text))
        // The user says yes in Android's question: Android grants the permission and allows notifications.
        notificationsAllowed(true)
        compose.tap(R.string.water_continue)

        compose.waitForText("Next reminder at 15:00")
    }

    @Test
    fun aNoMakesTheLineSayRemindersAreSilentAndWaterNeverAsksAgain() {
        notificationsAllowed(false)
        openSettings()
        compose.tap(R.string.water_remind_me)

        compose.tap(R.string.water_continue)

        androidWasAsked()
        // Robolectric shows no question: the request comes back without a yes, as a no does.
        compose.waitForText(words(R.string.water_reminder_denied))
        compose.waitForText(words(R.string.water_open_settings))
        // Off and on again: no question. The switch shows the new value once the database has it, so wait for that first.
        compose.tap(R.string.water_remind_me)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(words(R.string.water_reminder_denied))).fetchSemanticsNodes().isEmpty() }
        compose.tap(R.string.water_remind_me)
        compose.waitForText(words(R.string.water_reminder_denied))
        assertTrue(compose.onAllNodes(hasText(words(R.string.water_question_text))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun openSettingsOpensAndroidsNotificationPageForWater() {
        notificationsAllowed(false)
        testApp.test.notify.permissionAnswered()
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.waitForText(words(R.string.water_reminder_denied))

        compose.tap(R.string.water_open_settings)

        val opened = checkNotNull(shadowOf(testAppContext()).nextStartedActivity)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(testAppContext().packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun theReminderLineIsReadAfterTheQuickAmountsAndItsButtonAfterIt() {
        notificationsAllowed(false)
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.waitForText(words(R.string.water_reminder_not_asked))

        val other = compose.onNode(hasText(words(R.string.water_other_amount)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val line = compose.onNode(hasText(words(R.string.water_reminder_not_asked))).fetchSemanticsNode().boundsInRoot
        val allow = compose.onNode(hasText(words(R.string.water_allow)) and hasClickAction())
        assertTrue("the line is under the quick amounts", line.top >= other.bottom)
        assertTrue("its button is under the line", allow.fetchSemanticsNode().boundsInRoot.top >= line.bottom)
    }

    private fun openSetting(name: Int) {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_version))
        compose.tap(name)
    }

    private fun field(label: Int) = compose.onNode(
        hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText),
    )

    /** The field of the open sheet. */
    private val amountField by lazy { hasText(words(R.string.water_amount)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) }

    /** **Save** of the open sheet. */
    private val save by lazy { hasText(words(R.string.water_save)) and hasClickAction() }

    /** The amounts of the drinks of [day] in the database, in millilitres. */
    private fun drinksOf(day: LocalDate): List<Int> =
        runBlocking { testApp.test.services.repository.drinksOf(day).first().getOrThrow().map { it.amountMl } }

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

    private fun destination(label: Int) = compose.onNode(
        hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
    )

    private fun quickButtonBounds(): List<Rect> =
        listOf("Add 150 millilitres", "Add 250 millilitres", "Add 500 millilitres").map {
            compose.onNode(hasContentDescription(it)).fetchSemanticsNode().boundsInRoot
        } + compose.onNode(hasText(words(R.string.water_other_amount)) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun goalOfToday(): Int = runBlocking {
        testApp.test.services.repository.goals().first().getOrThrow().goalOf(THE_DAY.toEpochDay().toInt())
    }

    private fun settings() = runBlocking { testApp.test.services.repository.settings().first().getOrThrow() }
}

/** In the window of an open sheet: the one with the handle. */
private val ON_THE_SHEET: SemanticsMatcher
    get() = hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))

/** So long after a Save the sheet still slides down. */
private const val SLIDING_MILLIS = 64L

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** A medium window, from 600dp: a small tablet, or a phone on its side. */
private const val MEDIUM = "w700dp-h900dp-xlarge-port-xhdpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
