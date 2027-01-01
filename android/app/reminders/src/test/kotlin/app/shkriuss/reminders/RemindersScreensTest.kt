package app.shkriuss.reminders

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.ReminderLimits
import app.shkriuss.feature.reminders.Repeat
import app.shkriuss.feature.reminders.Schedule
import app.shkriuss.feature.reminders.Weekdays
import app.shkriuss.feature.reminders.data.ReminderEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.sync.R as SyncR

/**
 * What Reminders' screens do and what TalkBack hears
 * (docs/apps/reminders/spec.md, "Screens" and "TalkBack"), with the real
 * activity and the app lock off, on Monday 16 November 2026 at 09:30 with
 * the 24-hour clock. The phone's language is US English, so dates read
 * "Mon, Nov 16" and the week starts on Sunday. The rules behind the
 * screens have their own tests in feature/reminders; these check what the
 * user sees and does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRemindersApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RemindersActivity>

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Reminders on Upcoming, and waits until it shows [ready]: a row, or the line for none. */
    private fun start(ready: String = words(R.string.reminders_upcoming_empty_title)) {
        use24HourClock()
        scenario = ActivityScenario.launch(RemindersActivity::class.java)
        compose.waitForText(ready)
    }

    // Sync.

    @Test
    fun theSwitchTurnsSyncOnAndThenEachWriteOfRemindersPokesTheSyncApp() {
        val sync = testApp.test.syncApp
        sync.passes = true
        sync.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        start()
        compose.tap(R.string.reminders_settings)
        compose.waitForSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SyncR.string.appsync_not_synced))
        assertTrue(runBlocking { testApp.test.services.sync.now()!!.isOn })
        assertEquals("turning on pokes", 1, sync.pokes.get())

        val pills = runBlocking { testApp.test.services.repository.addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 2 }
        seed { delete(listOf(pills.id)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 3 }

        // The switch turns it off again. That a write then pokes nothing is checked without timing in DataAppSyncTest of core/sync-client.
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(5_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == false } }
    }

    @Test
    fun openSyncShowsOnlyWhileTheSyncAppPasses() {
        start()
        compose.tap(R.string.reminders_settings)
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

    // Upcoming.

    @Test
    fun withNoReminderUpcomingSaysHowToMakeOne() {
        start()
        compose.waitForText(words(R.string.reminders_upcoming_empty_body))
        compose.onNode(hasContentDescription(words(R.string.reminders_add)) and hasClickAction()).assertExists()
    }

    @Test
    fun theRowsAreSoonestFirstWithWhenTheyShowAndTheirRepeat() {
        seed {
            addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60))
            addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 14 * 60))
            addSaved("Gym", Schedule(Repeat.WEEKLY, TODAY, 18 * 60 + 30, MONDAY_WEDNESDAY_FRIDAY))
        }
        start(ready = "Pills")

        compose.onNode(hasText("Call the bank") and hasText("Today, 14:00")).assertExists()
        compose.onNode(hasText("Gym") and hasText("Today, 18:30 · Mon, Wed, Fri")).assertExists()
        compose.onNode(hasText("Pills") and hasText("Tomorrow, 09:00 · Every day")).assertExists()
        val tops = listOf("Call the bank", "Gym", "Pills").map { rowBounds(it).top }
        assertEquals("soonest first", tops.sorted(), tops)
    }

    @Test
    fun aRowIsReadAsOneItemWithTheActionEdit() {
        seed {
            addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60))
            addSaved("Gym", Schedule(Repeat.WEEKLY, TODAY, 18 * 60 + 30, MONDAY_WEDNESDAY_FRIDAY))
        }
        start(ready = "Pills")

        row("Pills").assert(hasContentDescription("Pills, tomorrow at 09:00, every day")).assert(hasEditAction)
        row("Gym").assert(hasContentDescription("Gym, today at 18:30, Monday, Wednesday, Friday"))
    }

    @Test
    fun aReminderThatIsDueAndNotShownSaysNow() {
        seed { addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 9 * 60), savedAt = TODAY.atTime(8, 0)) }
        start(ready = "Call the bank")

        row("Call the bank").assert(hasText(words(R.string.reminders_now))).assert(hasContentDescription("Call the bank, now"))
    }

    @Test
    fun theYearShowsWhenItIsNotThisYear() {
        seed { addSaved("Birthday", Schedule(Repeat.YEARLY, LocalDate.of(2027, 2, 2), 8 * 60)) }
        start(ready = "Birthday")

        row("Birthday").assert(hasText("Tue, Feb 2, 2027, 08:00 · Every year"))
            .assert(hasContentDescription("Birthday, Tuesday, February 2, 2027 at 08:00, every year"))
    }

    // The reminder form.

    @Test
    fun aNewReminderIsOnceTodayAtTheNextFullHourWithTheKeyboardOnTheTitle() {
        start()
        compose.tap(R.string.reminders_add)
        compose.waitForText(words(R.string.reminders_new_reminder))

        compose.field(words(R.string.reminders_title)).assertIsFocused()
        radio(R.string.reminders_once).assertIsSelected()
        compose.onNode(hasText(words(R.string.reminders_date)) and hasText("Mon, Nov 16, 2026")).assertExists()
        compose.onNode(hasText(words(R.string.reminders_time)) and hasText("10:00")).assertExists()
        compose.waitForText("Next: Mon, Nov 16, 10:00")
        // No Delete for a new reminder.
        assertTrue(compose.onAllNodes(hasText(words(R.string.reminders_delete)) and hasClickAction()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun onAPhoneTheFormIsASheetInAWindowOfItsOwn() {
        start()
        val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
        compose.tap(R.string.reminders_add)
        compose.waitForText(words(R.string.reminders_new_reminder))
        assertTrue(compose.onAllNodes(isRoot()).fetchSemanticsNodes().size > windowsBefore)
    }

    @Test
    fun saveAddsTheReminderAndSaysWhenItShows() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Pills")
        compose.tap(R.string.reminders_every_day)
        compose.tap(R.string.reminders_save)

        compose.waitForText(words(R.string.reminders_saved, "Mon, Nov 16, 10:00"))
        compose.waitFor(hasText("Pills") and hasText("Today, 10:00 · Every day"))
        val stored = storedReminders().single()
        assertEquals("Pills", stored.title)
        assertEquals(Schedule(Repeat.DAILY, TODAY, 10 * 60), stored.schedule)
    }

    @Test
    fun aWrongFieldShowsItsWordsAndSaveWritesNothing() {
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_save)

        compose.waitFor(hasError(words(R.string.reminders_title_empty)))
        compose.onNode(hasText(words(R.string.reminders_new_reminder))).assertExists()
        assertTrue(storedReminders().isEmpty())

        compose.field(words(R.string.reminders_title)).performTextReplacement("x".repeat(201))
        compose.waitFor(hasError("A title has at most 200 characters."))
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysASaveWithAWrongTitleScrollsToIt() {
        start()
        compose.tap(R.string.reminders_add)
        repeat(2) {
            compose.onNode(hasText(words(R.string.reminders_save)) and hasClickAction()).performScrollTo()
            compose.field(words(R.string.reminders_title)).assertIsNotDisplayed()
            compose.tap(R.string.reminders_save)

            compose.waitFor(hasError(words(R.string.reminders_title_empty)))
            compose.field(words(R.string.reminders_title)).assertIsDisplayed()
        }
    }

    @Test
    fun aTimeThatPassedWhileTheFormWasOpenIsNamedAtSaveAndTalkBackHearsIt() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        testApp.test.clock.nowMillis = TODAY.atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        compose.tap(R.string.reminders_save)

        errorLine(words(R.string.reminders_time_passed)).assertIsDisplayed()
        assertTrue(storedReminders().isEmpty())
    }

    @Test
    fun aSaveTheDatabaseRefusesSaysSoAndTalkBackHearsIt() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        refuseNewReminders()
        compose.tap(R.string.reminders_save)

        errorLine(words(R.string.reminders_reminder_not_saved)).assertIsDisplayed()
        compose.field(words(R.string.reminders_title)).assert(hasText("Call the bank"))
    }

    /** Words at the edge of the window would be under a phone's navigation bar, which Robolectric does not have. So Save shows under them. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatComesBackShowsThatItsSaveWasRefused() {
        start()
        refuseNewReminders()
        compose.tap(R.string.reminders_add)
        aRefusedSaveSaysSoInSight(swipe = true)
        // The keyboard would cover the words.
        compose.field(words(R.string.reminders_title)).assertIsNotFocused()
    }

    /** The snackbar takes its room from the form, also once the form has come back and scrolled. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun aRefusedSaveIsInSightAlsoWhileUndoShowsUnderTheForm() {
        deletePills()
        refuseNewReminders()
        val undo = hasText(words(DesignR.string.shk_undo))
        for (swipe in listOf(false, true)) {
            compose.tap(R.string.reminders_add)
            aRefusedSaveSaysSoInSight(swipe)
            assertIsUnder(undo, save)

            // The same after Keep editing, at once too, when the sheet has not quite gone.
            for (atOnce in listOf(false, true)) {
                askAndKeepEditing(atOnce)
                assertShowsWhole(hasText(words(R.string.reminders_reminder_not_saved)))
                assertIsUnder(undo, save)
            }
            compose.tap(R.string.reminders_cancel)
            compose.waitForGone(hasText(words(R.string.reminders_new_reminder)))
        }
    }

    /** A large phone held sideways: the form stands beside the list, and there is little height. */
    @Test
    @Config(qualifiers = LARGE_SIDEWAYS_PHONE)
    fun besideTheListARefusedSaveIsInSightToo() {
        start()
        refuseNewReminders()
        compose.tap(R.string.reminders_add)
        aRefusedSaveSaysSoInSight(swipe = false)
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun withFiveHundredRemindersSaveSaysWhyInSightAndTheFormStays() {
        seed { repeat(ReminderLimits.MOST_REMINDERS) { addSaved("Reminder ${it + 1}", Schedule(Repeat.DAILY, TODAY, 12 * 60)) } }
        start(ready = "Reminder 1")
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("One more")
        compose.tap(R.string.reminders_save)

        errorLine("Reminders keeps 500 reminders. Delete one to add another.")
        assertShowsWhole(hasText("Reminders keeps 500 reminders. Delete one to add another."))
        assertShowsWhole(save)
        compose.field(words(R.string.reminders_title)).assert(hasText("One more"))
        assertEquals(ReminderLimits.MOST_REMINDERS, storedReminders().size)
    }

    @Test
    fun everyWeekChoosesTheDayOfTheDateAndNeedsAtLeastOneDay() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Gym")
        compose.tap(R.string.reminders_every_week)

        // A chip reads the whole day. The date was Monday.
        val monday = compose.onNode(hasContentDescription("Monday") and hasClickAction())
        monday.assertIsSelected()
        monday.tapAsTalkBack()
        compose.tap(R.string.reminders_save)

        errorLine(words(R.string.reminders_choose_a_day)).assertIsDisplayed()
        assertTrue(storedReminders().isEmpty())
    }

    @Test
    fun theTimePickerRefusesATimeThatHasPassed() {
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_time)
        compose.field(words(DesignR.string.shk_hour)).performTextReplacement("09")
        compose.field(words(DesignR.string.shk_minute)).performTextReplacement("15")
        compose.tap(DesignR.string.shk_ok)

        compose.waitForText(words(R.string.reminders_time_passed))
        compose.field(words(DesignR.string.shk_hour)).performTextReplacement("11")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText("Next: Mon, Nov 16, 11:15")
    }

    /**
     * A date before today cannot be chosen again, so the date picker opens
     * on this month with no date chosen, and OK stays off until one is.
     * The stored date stays until then. On the tablet the form is a pane,
     * so the only Cancel in a dialog is the picker's.
     */
    @Test
    @Config(qualifiers = TABLET)
    fun theDatePickerOfADateBeforeTodayOpensOnThisMonthWithNoDateChosen() {
        seed {
            // Earlier this year: Material would open on it, chosen, though it cannot be chosen.
            addSaved("Dentist", Schedule(Repeat.ONCE, TODAY.minusDays(3), 10 * 60))
            // An earlier year: Material leaves it out of its years, and opens on the real today's month.
            addSaved("Rent", Schedule(Repeat.MONTHLY, LocalDate.of(2025, 10, 31), 10 * 60))
        }
        start(ready = "Rent")

        compose.tap(R.string.reminders_past)
        compose.tap("Dentist")
        pickerOnThisMonthWithNoDateChosen(stored = "Fri, Nov 13, 2026")

        compose.tap(R.string.reminders_upcoming)
        compose.tap("Rent")
        pickerOnThisMonthWithNoDateChosen(stored = "Fri, Oct 31, 2025")
    }

    @Test
    fun aDateChosenInThePickerReachesTheForm() {
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_date)
        compose.tap("November 20, 2026", substring = true)
        compose.tap(DesignR.string.shk_ok)

        compose.waitFor(hasText(words(R.string.reminders_date)) and hasText("Fri, Nov 20, 2026"))
        compose.waitForText("Next: Fri, Nov 20, 10:00")
    }

    @Test
    fun withAClockPast2100TheDatePickerOpensAndOffersToday() {
        testApp.test.clock.nowMillis = LocalDate.of(2101, 1, 5).atTime(9, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_date)
        compose.waitForText("January 2101", substring = true)
        compose.tap(DesignR.string.shk_ok)

        compose.waitFor(hasText(words(R.string.reminders_date)) and hasText("Wed, Jan 5, 2101"))
    }

    /**
     * Opens the date picker of the open form, checks that it shows this month with OK off, cancels it, and checks the form
     * still shows [stored]. With no date chosen, Material opens on the month of the real today, not of the tests' clock.
     */
    private fun pickerOnThisMonthWithNoDateChosen(stored: String) {
        compose.tap(R.string.reminders_date)
        compose.waitForText(YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)), substring = true)
        compose.onNode(hasText(words(DesignR.string.shk_ok)) and hasClickAction()).assertIsNotEnabled()
        compose.tap(hasText(words(DesignR.string.shk_cancel)) and hasAnyAncestor(isDialog()))
        compose.onNode(hasText(words(R.string.reminders_date)) and hasText(stored)).assertExists()
    }

    // Closing a form.

    @Test
    fun closingAFormWithAChangeAsksFirstAndKeepEditingBringsItBack() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.reminders_discard_question))
        // The question stands alone: the sheet under it has gone.
        compose.waitForGone(hasText(words(R.string.reminders_new_reminder)))

        compose.tap(R.string.reminders_keep_editing)
        compose.field(words(R.string.reminders_title)).assert(hasText("Call the bank"))
        compose.onNode(hasText(words(R.string.reminders_discard_question))).assertDoesNotExist()
        compose.swipeTheSheetDown()
        compose.tap(R.string.reminders_discard)

        compose.waitForGone(hasText(words(R.string.reminders_discard_question)))
        compose.onNode(hasText(words(R.string.reminders_new_reminder))).assertDoesNotExist()
        assertTrue(storedReminders().isEmpty())
        // What was under the sheet can be used, and the next form starts empty.
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).assert(!hasText("Call the bank"))
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnceAndItOpensAgain() {
        start()
        repeat(2) {
            compose.tap(R.string.reminders_add)
            compose.field(words(R.string.reminders_title))
            compose.swipeTheSheetDown()
            compose.waitForGone(hasText(words(R.string.reminders_new_reminder)))
            compose.onNode(hasText(words(R.string.reminders_discard_question))).assertDoesNotExist()
        }
    }

    @Test
    fun aFormWhoseSaveWasRefusedAsksBeforeItClosesAndStillSaysSo() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        refuseNewReminders()
        compose.tap(R.string.reminders_save)
        errorLine(words(R.string.reminders_reminder_not_saved))
        compose.swipeTheSheetDown()

        compose.tap(R.string.reminders_keep_editing)
        errorLine(words(R.string.reminders_reminder_not_saved)).assertIsDisplayed()
        compose.field(words(R.string.reminders_title)).assert(hasText("Call the bank"))
    }

    /** The sheet has gone while the question shows, so an Undo that showed on it goes back to the list. */
    @Test
    fun theUndoOnAFormThatAsksMovesBackToTheList() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Vitamins")
        compose.waitFor(hasText(words(R.string.reminders_deleted)) and ON_THE_SHEET)
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.reminders_discard_question))

        compose.waitFor(hasText(words(R.string.reminders_deleted)) and !ON_THE_SHEET)
        compose.tap(R.string.reminders_discard)
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("Pills")
    }

    /** A phone that unfolds, or a window that grows, while the question shows: it stays, and the form then stands beside the list. */
    @Test
    fun theQuestionStaysWhenTheWindowGrows() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.reminders_discard_question))
        RuntimeEnvironment.setQualifiers(TABLET)
        scenario.recreate()

        compose.tap(R.string.reminders_keep_editing)
        compose.onNode(hasText(words(R.string.reminders_discard_question))).assertDoesNotExist()
        compose.field(words(R.string.reminders_title)).assert(hasText("Call the bank"))
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).assertDoesNotExist()
    }

    /** Nothing covers the list there. Back would leave the screen, and a row open its own form, and take what was typed with them. */
    @Test
    @Config(qualifiers = TABLET)
    fun besideTheListBackAndARowAskBeforeAFormWithAChangeCloses() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title))
        scenario.onActivity { assertFalse("With no change Back leaves", it.onBackPressedDispatcher.hasEnabledCallbacks()) }
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        compose.waitForIdle()

        pressBack()
        compose.waitForText(words(R.string.reminders_discard_question))
        compose.tap(R.string.reminders_keep_editing)
        compose.field(words(R.string.reminders_title)).assert(hasText("Call the bank"))
        row("Pills").performClick()
        compose.tap(R.string.reminders_discard)
        compose.waitForText(words(R.string.reminders_edit_reminder))
        compose.field(words(R.string.reminders_title)).assert(hasText("Pills")).performTextReplacement("Vitamins")
        compose.waitForIdle()
        pressBack()
        compose.tap(R.string.reminders_discard)
        compose.waitForText(words(R.string.reminders_choose_a_reminder))
        assertEquals(listOf("Pills"), storedReminders().map { it.title })
    }

    @Test
    fun aRowOpensItsFormAndDeleteHasUndo() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")

        compose.waitForText(words(R.string.reminders_edit_reminder))
        // The form of an existing reminder opens without the keyboard.
        compose.field(words(R.string.reminders_title)).assert(hasText("Pills")).assertIsNotFocused()
        radio(R.string.reminders_every_day).assertIsSelected()
        compose.tap(R.string.reminders_delete)

        compose.waitForText(words(R.string.reminders_deleted))
        compose.waitForText(words(R.string.reminders_upcoming_empty_title))
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("Pills")
        assertEquals(listOf("Pills"), storedReminders().map { it.title })
    }

    /** The sheet of a form covers the bottom of the list, where the snackbar was. */
    @Test
    fun aFormThatOpensWhileUndoShowsHasItInReach() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Vitamins")

        // On the sheet, and there alone.
        compose.waitFor(hasText(words(R.string.reminders_deleted)) and ON_THE_SHEET)
        compose.onAllNodes(hasText(words(R.string.reminders_deleted))).assertCountEquals(1)
        compose.tap(hasText(words(DesignR.string.shk_undo)) and ON_THE_SHEET)

        compose.waitUntil(5_000) { storedReminders().map { it.title } == listOf("Pills") }
        // What was typed stays.
        compose.field(words(R.string.reminders_title)).assert(hasText("Vitamins"))
        compose.tap(R.string.reminders_cancel)
        compose.waitForText("Pills")
    }

    /**
     * **Undo** pressed in the moment the next delete ends, before the
     * screen shows its snackbar: the reminder of the snackbar on screen
     * comes back, not the one just deleted, whose own Undo then shows.
     */
    @Test
    fun undoPressedAsTheNextDeleteEndsBringsBackItsOwnReminder() {
        seed {
            addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60))
            addSaved("Gym", Schedule(Repeat.WEEKLY, TODAY, 18 * 60 + 30, MONDAY_WEDNESDAY_FRIDAY))
        }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.tap("Gym")
        compose.waitForText(words(R.string.reminders_edit_reminder))

        // From here on no frame is drawn, so the first snackbar is still on screen when the second delete has ended.
        compose.mainClock.autoAdvance = false
        compose.tap(R.string.reminders_delete)
        compose.waitUntil(5_000) { storedReminders().isEmpty() }
        // The ViewModel hears of it a moment after the database has it.
        Thread.sleep(A_MOMENT)
        compose.tap(DesignR.string.shk_undo)
        compose.mainClock.autoAdvance = true

        compose.waitUntil(5_000) { storedReminders().isNotEmpty() }
        assertEquals(listOf("Pills"), storedReminders().map { it.title })
        compose.waitForText(words(R.string.reminders_deleted))
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("Gym")
        assertEquals(setOf("Pills", "Gym"), storedReminders().map { it.title }.toSet())
    }

    @Test
    fun cancelClosesTheFormAndWritesNothing() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.field(words(R.string.reminders_title)).performTextReplacement("Vitamins")
        compose.tap(R.string.reminders_cancel)

        compose.waitForGone(hasText(words(R.string.reminders_edit_reminder)))
        assertEquals(listOf("Pills"), storedReminders().map { it.title })
    }

    // Past.

    @Test
    fun pastIsNewestFirstAndReadAsOneItem() {
        seed {
            addSaved("Dentist", Schedule(Repeat.ONCE, TODAY.minusDays(3), 10 * 60))
            addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 8 * 60))
        }
        start()
        compose.tap(R.string.reminders_past)
        compose.waitForText("Dentist")

        row("Call the bank").assert(hasText("Mon, Nov 16, 08:00"))
            .assert(hasContentDescription("Call the bank, Monday, November 16 at 08:00"))
            .assert(hasEditAction)
        row("Dentist").assert(hasText("Fri, Nov 13, 10:00"))
        assertTrue("newest first", rowBounds("Call the bank").top < rowBounds("Dentist").top)
    }

    @Test
    fun deleteAllAsksFirstAndHasUndo() {
        seed {
            addSaved("Dentist", Schedule(Repeat.ONCE, TODAY.minusDays(3), 10 * 60))
            addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 8 * 60))
            addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60))
        }
        start(ready = "Pills")
        compose.tap(R.string.reminders_past)
        compose.tap(R.string.reminders_delete_all)

        compose.waitForText(words(R.string.reminders_delete_all_question))
        compose.waitForText("This deletes 2 reminders.")
        compose.tap(R.string.reminders_delete)

        compose.waitForText("2 reminders deleted")
        compose.waitForText(words(R.string.reminders_past_empty_title))
        assertEquals(listOf("Pills"), storedReminders().map { it.title })
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("Dentist")
        assertEquals(setOf("Pills", "Dentist", "Call the bank"), storedReminders().map { it.title }.toSet())
    }

    /** Past has a form of its own: its snackbar moves to the sheet too, and back to the list once the sheet closes. */
    @Test
    fun theUndoOfPastMovesToAFormThatOpensAndBackToTheList() {
        seed {
            addSaved("Dentist", Schedule(Repeat.ONCE, TODAY.minusDays(3), 10 * 60))
            addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 8 * 60))
        }
        start()
        compose.tap(R.string.reminders_past)
        compose.tap("Dentist")
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.tap("Call the bank")
        compose.waitFor(hasText(words(R.string.reminders_deleted)) and ON_THE_SHEET)
        compose.onAllNodes(hasText(words(R.string.reminders_deleted))).assertCountEquals(1)

        compose.tap(R.string.reminders_cancel)
        compose.waitFor(hasText(words(R.string.reminders_deleted)) and !ON_THE_SHEET)
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText("Dentist")
        assertEquals(setOf("Dentist", "Call the bank"), storedReminders().map { it.title }.toSet())
    }

    @Test
    @Config(qualifiers = TABLET)
    fun deleteAllClosesAFormOpenBesideTheListOnAReminderItDeletes() {
        seed { addSaved("Dentist", Schedule(Repeat.ONCE, TODAY.minusDays(3), 10 * 60)) }
        start()
        compose.tap(R.string.reminders_past)
        compose.tap("Dentist")
        compose.waitForText(words(R.string.reminders_edit_reminder))

        compose.tap(R.string.reminders_delete_all)
        // The question's Delete, not the form's: on the tablet the form is a pane, not a dialog.
        compose.tap(hasText(words(R.string.reminders_delete)) and hasAnyAncestor(isDialog()))

        compose.waitForText(words(R.string.reminders_choose_a_reminder))
        compose.waitForGone(hasText(words(R.string.reminders_edit_reminder)))
    }

    @Test
    fun withNoPastReminderPastSaysSoAndHasNoDeleteAll() {
        start()
        compose.tap(R.string.reminders_past)
        compose.waitForText(words(R.string.reminders_past_empty_title))
        compose.waitForText(words(R.string.reminders_past_empty_body))
        assertTrue(compose.onAllNodes(hasContentDescription(words(R.string.reminders_delete_all))).fetchSemanticsNodes().isEmpty())
    }

    // From 840dp.

    @Test
    @Config(qualifiers = TABLET)
    fun inAnExpandedWindowTheFormOpensBesideTheList() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.waitForText(words(R.string.reminders_choose_a_reminder))

        val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
        compose.tap("Pills")
        compose.waitForText(words(R.string.reminders_edit_reminder))
        assertEquals("no window of its own", windowsBefore, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size)
        row("Pills").assertIsSelected()
        val form = compose.onNode(hasText(words(R.string.reminders_edit_reminder))).fetchSemanticsNode().boundsInRoot
        assertTrue("the form is beside the list", form.left > rowBounds("Pills").right)

        compose.tap(R.string.reminders_cancel)
        compose.waitForText(words(R.string.reminders_choose_a_reminder))
    }

    /**
     * The title is the user's own text: the keyboard is asked not to learn
     * it, and may still suggest (the owner's decision 13). On the tablet,
     * where the form is in the screen's own window.
     */
    @Test
    @Config(qualifiers = TABLET)
    fun theKeyboardIsAskedNotToLearnTheTitle() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performClick().assertIsFocused()
        compose.waitForIdle()

        val info = EditorInfo()
        scenario.onActivity { checkNotNull(textEditor(it.window.decorView)).onCreateInputConnection(info) }
        assertTrue("no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }

    /** The view that takes the keyboard's input: the Compose view, once a field has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    /**
     * **Add a reminder** stays beside a new form. Tapped again, it asks
     * about what was typed, then starts a new form: empty, at its top, with
     * the keyboard on the title, though the form before was scrolled down.
     * At font scale 2.0 the form scrolls.
     */
    @Test
    @Config(qualifiers = TABLET)
    fun addBesideANewFormStartsANewOneAtItsTop() {
        RuntimeEnvironment.setFontScale(2f)
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        val form = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.reminders_save)))
        compose.onNode(form).performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, 10_000f) }
        assertTrue("the form is scrolled down", scrolled(form) > 0f)

        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_discard)
        compose.waitForGone(hasText("Call the bank"))
        assertEquals(0f, scrolled(form))
        compose.field(words(R.string.reminders_title)).assertIsFocused()
    }

    /** How far the scrolling [node] is scrolled down. */
    private fun scrolled(node: SemanticsMatcher): Float =
        compose.onNode(node).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** On a phone, where the form is a sheet. */
    @Test
    fun aPickerStaysOverItsFormAfterATurnAndIsGoneAfterAStop() = aPickerIsOpenAtATurnAndThenAtAStop()

    /** On a tablet, where the form is beside the list. */
    @Test
    @Config(qualifiers = TABLET)
    fun aPickerStaysOverItsFormBesideTheListAfterATurnAndIsGoneAfterAStop() = aPickerIsOpenAtATurnAndThenAtAStop()

    /**
     * A date picker is open when the phone is turned, and stays. Then
     * Android stops Reminders in the background, and brings it back later
     * with its saved state alone. No form is open then, and the next one
     * opens without the picker.
     */
    private fun aPickerIsOpenAtATurnAndThenAtAStop() {
        seed {
            addSaved("Pills", Schedule(Repeat.MONTHLY, LocalDate.of(2100, 6, 10), 9 * 60))
            addSaved("Gym", Schedule(Repeat.MONTHLY, LocalDate.of(2100, 6, 20), 9 * 60))
        }
        use24HourClock()
        val picker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()
        val state = Bundle()
        Robolectric.buildActivity(RemindersActivity::class.java).setup().use { first ->
            compose.tap("Pills")
            compose.tap(R.string.reminders_date)
            compose.waitFor(picker)
            first.recreate()
            compose.waitFor(picker)
            compose.waitForIdle()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(RemindersActivity::class.java).setup(state).use {
            compose.waitForText("Gym")
            compose.onNode(hasText(words(R.string.reminders_edit_reminder))).assertDoesNotExist()
            compose.tap("Gym")
            compose.field(words(R.string.reminders_title)).assert(hasText("Gym"))
            compose.waitForIdle()
            compose.onNode(picker).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = TABLET)
    fun eachListKeepsItsOpenForm() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.waitForText(words(R.string.reminders_edit_reminder))

        compose.tap(R.string.reminders_past)
        compose.waitForText(words(R.string.reminders_choose_a_reminder))
        compose.tap(R.string.reminders_upcoming)
        compose.waitForText(words(R.string.reminders_edit_reminder))
    }

    // Navigation and Settings.

    @Test
    fun backFromPastOrSettingsGoesToUpcomingAndBackFromUpcomingLeaves() {
        start()
        compose.tap(R.string.reminders_settings)
        compose.waitForText(words(R.string.reminders_version))
        pressBack()
        destination(R.string.reminders_upcoming).assertIsSelected()

        compose.tap(R.string.reminders_past)
        pressBack()
        destination(R.string.reminders_upcoming).assertIsSelected()

        // On Upcoming nothing of Reminders takes Back, so Android leaves the app.
        scenario.onActivity { assertFalse(it.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    @Test
    fun settingsShowTheVersionOfTheInstalledApp() {
        start()
        compose.tap(R.string.reminders_settings)
        var versionName = ""
        scenario.onActivity { versionName = it.packageManager.getPackageInfo(it.packageName, 0).versionName.orEmpty() }
        assertTrue(versionName.isNotEmpty())
        compose.waitFor(hasText(words(R.string.reminders_version)) and hasText(versionName))
    }

    /** The row of the reminder [title]: not the title field of its form. */
    private fun row(title: String) = compose.onNode(
        hasText(title) and hasClickAction() and !SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText),
    )

    /** The database takes no new reminder from now on, as on a full disk. */
    private fun refuseNewReminders() = runBlocking {
        testApp.test.database.useWriterConnection {
            it.executeSQL("CREATE TRIGGER refuse BEFORE INSERT ON ${ReminderEntity.TABLE} BEGIN SELECT RAISE(ABORT, 'refused'); END")
        }
    }

    /** Starts Reminders with "Pills", and deletes it. Its **Undo** shows then. */
    private fun deletePills() {
        seed { addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60)) }
        start(ready = "Pills")
        compose.tap("Pills")
        compose.field(words(R.string.reminders_title))
        compose.onNode(hasText(words(R.string.reminders_delete)) and hasClickAction()).performScrollTo()
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.waitForGone(hasText(words(R.string.reminders_edit_reminder)))
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.reminders_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        compose.swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.reminders_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /**
     * Saves the open form of a new item, which the database refuses: the
     * words and Save under them are in sight. With [swipe] the sheet is
     * swiped away while Save writes, and the form comes back.
     */
    private fun aRefusedSaveSaysSoInSight(swipe: Boolean) {
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        compose.onNode(save).performScrollTo()
        whileTheDatabaseIsHeld {
            compose.tap(R.string.reminders_save)
            if (swipe) {
                compose.swipeTheSheetDown()
                compose.waitForGone(hasText(words(R.string.reminders_title)))
            }
        }

        compose.waitForText(words(R.string.reminders_reminder_not_saved))
        compose.waitForIdle()
        assertShowsWhole(hasText(words(R.string.reminders_reminder_not_saved)))
        assertShowsWhole(save)
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.reminders_save)) and hasClickAction() }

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

    /** The line [text] that refuses a field or the Save. It waits for it, and checks that TalkBack announces it by itself. */
    private fun errorLine(text: String): SemanticsNodeInteraction {
        compose.waitForText(text)
        return compose.onNode(hasText(text)).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    private fun rowBounds(title: String): Rect = row(title).fetchSemanticsNode().boundsInRoot

    private fun radio(label: Int) = compose.onNode(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    private fun destination(label: Int) = compose.onNode(
        hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
    )

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** A row whose action, as TalkBack offers it, is "Edit". */
    private val hasEditAction = SemanticsMatcher("has the action Edit") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.reminders_edit)
    }
}

/** The day the tests start on: Monday 16 November 2026. */
private val TODAY: LocalDate = THE_TIME.toLocalDate()

/** Monday, Wednesday and Friday, as "Gym" in the spec's examples. */
private val MONDAY_WEDNESDAY_FRIDAY: Int = Weekdays.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)

/** In the window of an open sheet: the one with the handle. */
private val ON_THE_SHEET: SemanticsMatcher
    get() = hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))

/** Long enough for the end of a write to reach a ViewModel, in milliseconds. */
private const val A_MOMENT = 200L

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width, so the form is still a sheet, and little height. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** A large phone held sideways: expanded, so the form stands beside the list, and little height. */
private const val LARGE_SIDEWAYS_PHONE = "w915dp-h411dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
