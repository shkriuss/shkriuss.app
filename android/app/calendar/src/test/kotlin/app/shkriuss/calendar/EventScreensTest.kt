package app.shkriuss.calendar

import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.EventEdit
import app.shkriuss.feature.calendar.EventRepeat
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RepeatKind
import app.shkriuss.feature.calendar.Timing
import java.time.DayOfWeek
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the event sheet, the event form and its dialogs do, and what
 * TalkBack hears (docs/apps/calendar/spec.md, "The event sheet", "The event
 * form", "The time zone dialog" and "Deleting and the wipe"), with the real
 * activity and the app lock off, on Monday 16 November 2026 at 09:30 in
 * Tbilisi, in US English. The rules behind them have their own tests in
 * feature/calendar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EventScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<CalendarActivity>
    private val thursday = TODAY.plusDays(3)
    private val titleField = field(words(R.string.calendar_title))

    @Before
    fun with24Hours() = use24HourClock()

    @After
    fun closeTheScreen() {
        testApp.test.databaseWork.open()
        if (::scenario.isInitialized) scenario.close()
    }

    private fun start(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(ready)
    }

    /** Starts Calendar and opens the sheet of [title], which today shows. */
    private fun openSheet(title: String) {
        start(ready = title)
        compose.tap(rowMatcher("$title, "))
        compose.waitForText(words(R.string.calendar_edit))
    }

    /** Starts Calendar and opens the form of a new event, today. */
    private fun openNewEvent() {
        start()
        addEvent()
    }

    private fun addEvent() {
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun nothingShows(matcher: SemanticsMatcher) {
        compose.waitForIdle()
        assertTrue("${matcher.description} shows", compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty())
    }

    /** A row of the form that TalkBack reads as its [name], then its [value]. */
    private fun setting(name: Int, value: String) = readsAs("${words(name)}, $value")

    private fun inDialog(matcher: SemanticsMatcher) = matcher and hasAnyAncestor(isDialog())

    // The event sheet.

    @Test
    fun theSheetShowsWhatTheEventHolds() {
        seed {
            newEvent(
                "Standup",
                STANDUP.copy(span = timed(TODAY, "14:00", "15:00", zone = "Europe/Berlin"), repeat = STANDUP.repeat?.copy(lastDay = TODAY.plusYears(1))),
                newCalendar("Work", CalendarColour.PURPLE),
                place = "Room 2",
                note = "Bring the numbers. www.example.org",
                reminders = listOf(15, 1_440),
            )
        }
        openSheet("Standup")
        val shown = listOf(
            "Mon, Nov 16, 2026, 17:00 – 18:00",
            "14:00 – 15:00 in Berlin",
            "Every 2 weeks on Mon and Thu, until Tue, Nov 16, 2027",
            "Room 2",
            "Work",
            "15 minutes before\n1 day before",
            "Bring the numbers. www.example.org",
        )
        shown.forEach { compose.waitForText(it) }
    }

    @Test
    fun editOfAnEventThatDoesNotRepeatOpensItsForm() {
        seed { newEvent("Dentist", timed(TODAY, "14:00", "15:00"), place = "Main Street 5") }
        openSheet("Dentist")
        compose.tap(R.string.calendar_edit)
        compose.waitForText(words(R.string.calendar_edit_event))
        compose.onNode(titleField).assert(hasText("Dentist"))
        compose.onNode(setting(R.string.calendar_start_time, "14:00")).assertExists()
        nothingShows(hasText(words(R.string.calendar_first_date)))
    }

    @Test
    fun onlyThisDateOpensTheFormOfThatDateWithoutCalendarAndRepeat() {
        seed { newEvent("Standup", STANDUP) }
        openSheet("Standup")
        compose.tap(R.string.calendar_edit)
        compose.waitForText(words(R.string.calendar_edit_the_event))
        nothingShows(hasText(words(R.string.calendar_all_dates_delete)))
        compose.tap("Only Mon, Nov 16")
        compose.waitForText("Edit Mon, Nov 16")
        nothingShows(hasText(words(R.string.calendar_repeat)))
        nothingShows(rowMatcher("${words(R.string.calendar_calendar)}, "))
        compose.onNode(titleField).performTextReplacement("Long standup")
        compose.tap(R.string.calendar_save)
        compose.waitFor(rowMatcher("Long standup, "))
        compose.tap(rowMatcher("Long standup, "))
        compose.waitForText(words(R.string.calendar_changed_on_its_own))
    }

    @Test
    fun allDatesOpensTheFormOfTheEventAtItsFirstDate() {
        seed { newEvent("Standup", STANDUP) }
        start(ready = "Standup")
        compose.tap(rowMatcher(format.longDay(thursday, TODAY)))
        compose.tap(rowMatcher("Standup, "))
        compose.tap(R.string.calendar_edit)
        compose.tap(R.string.calendar_all_dates)
        compose.waitForText(words(R.string.calendar_edit_event))
        compose.waitFor(setting(R.string.calendar_start_date, "Mon, Nov 16, 2026"))
        compose.onNode(hasText(words(R.string.calendar_first_date))).assertExists()
        compose.waitForText("Dates: Mon, Nov 16, Thu, Nov 19, Mon, Nov 30, …")
    }

    @Test
    fun deleteOfOneDateLeavesTheOthersAndUndoBringsItBack() {
        seed { newEvent("Standup", STANDUP) }
        openSheet("Standup")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_all_dates_delete))
        compose.tap("Only Mon, Nov 16")
        compose.waitForText(words(R.string.calendar_date_deleted))
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.waitFor(readsAs("Thursday, November 19, 1 event"))
        compose.tap(DesignR.string.shk_undo)
        compose.waitFor(rowMatcher("Standup, "))
    }

    @Test
    fun deleteHasUndoAndOnceTheSnackbarIsGoneTheTextIsWiped() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        openSheet("Dentist")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.tap(DesignR.string.shk_undo)
        compose.tap(rowMatcher("Dentist, "))
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        assertEquals("While Undo shows", "Dentist", titleInTheDatabase())

        // The snackbar goes by itself after some seconds.
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForGone(hasText(words(R.string.calendar_event_deleted)))
        compose.waitUntil(30_000) { titleInTheDatabase().isEmpty() }
    }

    private fun titleInTheDatabase(): String = runBlocking { testApp.test.database.events().changedSince(0, 10).single().title }

    /** A sheet covers the bottom of the screen under it, where the snackbar was. */
    @Test
    fun aSheetThatOpensWhileUndoShowsHasItInReach() {
        seed {
            newEvent("Dentist", allDay(TODAY))
            newEvent("Lunch", allDay(TODAY))
        }
        openSheet("Dentist")
        compose.tap(R.string.calendar_delete)
        val deleted = hasText(words(R.string.calendar_event_deleted))
        compose.waitFor(deleted)
        compose.tap(rowMatcher("Lunch, "))
        val inTheSheet = hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))
        compose.waitFor(deleted and inTheSheet)
        compose.onAllNodes(deleted).assertCountEquals(1)
        // Under the sheet's buttons, not over them.
        val undo = hasText(words(DesignR.string.shk_undo))
        assertIsUnder(undo, hasText(words(R.string.calendar_edit)) and hasClickAction())

        compose.tap(R.string.calendar_edit)
        compose.waitFor(field(words(R.string.calendar_title)) and hasText("Lunch"))
        compose.waitFor(deleted and inTheSheet)
        compose.onAllNodes(deleted).assertCountEquals(1)
        compose.onNode(field(words(R.string.calendar_title))).performTextReplacement("Late lunch")
        scrollToSave()
        assertIsUnder(undo, save)
        compose.tap(undo and inTheSheet)
        compose.waitForGone(deleted)
        compose.onNode(field(words(R.string.calendar_title))).assert(hasText("Late lunch"))

        compose.tap(R.string.calendar_save)
        compose.waitFor(rowMatcher("Late lunch, "))
        compose.waitFor(rowMatcher("Dentist, "))
    }

    @Test
    fun anotherDestinationEndsTheUndo() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        openSheet("Dentist")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        compose.goTo(R.string.calendar_upcoming)
        compose.waitForGone(hasText(words(R.string.calendar_event_deleted)))
        compose.waitUntil(30_000) { titleInTheDatabase().isEmpty() }
    }

    @Test
    fun aDeleteTheDatabaseRefusesSaysSo() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        openSheet("Dentist")
        refuseWritesTo("event")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_could_not_change))
        assertEquals(listOf("Dentist"), storedTitles())
    }

    @Test
    fun theSheetAndItsQuestionCloseWhenTheEventIsDeletedElsewhere() {
        val id = seed { newEvent("Standup", STANDUP) }
        openSheet("Standup")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_delete_the_event))
        seed { deleteEvent(id) }
        compose.waitForGone(hasText(words(R.string.calendar_delete_the_event)))
        compose.waitForGone(hasText("Every 2 weeks on Mon and Thu"))
    }

    // The event form.

    @Test
    fun aNewEventStartsWithTheKeyboardOnTheTitleAndTheFirstValues() {
        openNewEvent()
        compose.onNode(titleField).assertIsFocused()
        listOf(
            setting(R.string.calendar_start_date, "Mon, Nov 16, 2026"),
            setting(R.string.calendar_start_time, "10:00"),
            setting(R.string.calendar_end_date, "Mon, Nov 16, 2026"),
            setting(R.string.calendar_end_time, "11:00"),
            setting(R.string.calendar_time_zone, "Tbilisi"),
            setting(R.string.calendar_calendar, words(R.string.calendar_my_calendar)),
        ).forEach { compose.onNode(it).assertExists() }
        compose.onNode(hasText(words(R.string.calendar_does_not_repeat)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        compose.onNode(readsAs("Remove the reminder 15 minutes before")).assertExists()
        nothingShows(hasText(words(R.string.calendar_every)))
        nothingShows(hasText(words(R.string.calendar_delete)))
    }

    @Test
    fun allDayTakesTheTimesAndTheZoneAwayAndHasItsOwnReminders() {
        openNewEvent()
        compose.tap(R.string.calendar_all_day)
        compose.waitFor(readsAs("Remove the reminder On the day at 09:00"))
        nothingShows(rowMatcher("${words(R.string.calendar_start_time)}, "))
        nothingShows(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.tap(R.string.calendar_add_reminder)
        compose.tap("The day before at 18:00")
        compose.waitFor(readsAs("Remove the reminder The day before at 18:00"))
        compose.tap(readsAs("Remove the reminder On the day at 09:00"))
        compose.waitForGone(readsAs("Remove the reminder On the day at 09:00"))
    }

    @Test
    fun withThreeRemindersNoMoreCanBeAdded() {
        openNewEvent()
        for (choice in listOf("At the start", "1 week before")) {
            compose.tap(R.string.calendar_add_reminder)
            nothingShows(inDialog(hasText("15 minutes before") and hasClickAction()))
            compose.tap(inDialog(hasText(choice)))
        }
        compose.waitForGone(hasText(words(R.string.calendar_add_reminder)))
    }

    @Test
    fun aDayAndATimeChosenInThePickersMoveTheEndToo() {
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_start_date)}, "))
        // Material 3 reads a day as "Thursday, November 19, 2026".
        compose.tap(inDialog(hasText("November 19, 2026", substring = true)))
        compose.tap(DesignR.string.shk_ok)
        compose.waitFor(setting(R.string.calendar_start_date, "Thu, Nov 19, 2026"))
        compose.waitFor(setting(R.string.calendar_end_date, "Thu, Nov 19, 2026"))
    }

    @Test
    fun aRepeatHasItsNumberItsDaysItsLastDateAndItsFirstDates() {
        openNewEvent()
        compose.tap(R.string.calendar_every_week)
        compose.onNode(hasText(words(R.string.calendar_every_week)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        compose.onNode(readsAs("Monday")).assertIsSelected().assert(hasText("Mon"))
        compose.waitForText("Dates: Mon, Nov 16, Mon, Nov 23, Mon, Nov 30, …")
        compose.onNode(field(words(R.string.calendar_every))).assert(hasText("week", substring = true)).performTextReplacement("2")
        compose.tap(readsAs("Thursday"))
        compose.waitForText("Dates: Mon, Nov 16, Thu, Nov 19, Mon, Nov 30, …")
        compose.onNode(field(words(R.string.calendar_every))).assert(hasText("weeks", substring = true))
        compose.onNode(readsAs("Last date, No last date")).assertExists()
        compose.tap(R.string.calendar_add_last_date)
        compose.waitFor(setting(R.string.calendar_last_date, "Tue, Nov 16, 2027"))
        compose.tap(readsAs(words(R.string.calendar_remove_last_date)))
        compose.waitFor(readsAs("Last date, No last date"))
        compose.onNode(titleField).performTextInput("Standup")
        compose.tap(R.string.calendar_save)
        compose.waitFor(rowMatcher("Standup, from "))
        compose.waitFor(readsAs("Thursday, November 19, 1 event"))
    }

    @Test
    fun wrongFieldsSayWhyAndTheFirstOneComesIntoSight() {
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        compose.tap(R.string.calendar_every_day)
        compose.onNode(field(words(R.string.calendar_every))).performTextReplacement("0")
        compose.onNode(field(words(R.string.calendar_note))).performTextInput("n".repeat(2_001))
        scrollToSave()
        compose.onNode(field(words(R.string.calendar_every))).assertIsNotDisplayed()
        compose.tap(R.string.calendar_save)
        compose.waitFor(hasError("Enter a number from 1 to 99."))
        compose.waitFor(hasError("A note has at most 2,000 characters."))
        compose.onNode(field(words(R.string.calendar_every))).assertIsDisplayed()
        compose.onNode(titleField).performTextReplacement(" ")
        compose.tap(R.string.calendar_save)
        compose.waitFor(hasError(words(R.string.calendar_title_empty)))
        compose.waitForIdle()
        compose.onNode(titleField).assertIsDisplayed()
        assertEquals(emptyList<String>(), storedTitles())
    }

    @Test
    fun theFieldsAskTheKeyboardNotToLearn() {
        openNewEvent()
        for (label in listOf(R.string.calendar_title, R.string.calendar_place, R.string.calendar_note)) compose.assertTheKeyboardDoesNotLearn(label)
        compose.tap(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.waitForText(words(R.string.calendar_search_time_zones))
        compose.assertTheKeyboardDoesNotLearn(R.string.calendar_search_time_zones)
    }

    @Test
    fun cancelAsksOnlyAfterAChangeAndTheTextStaysUntilDiscard() {
        openNewEvent()
        compose.tap(R.string.calendar_cancel)
        compose.waitForGone(hasText(words(R.string.calendar_new_event)))
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
        compose.onNode(titleField).performTextInput("Dentist")
        compose.tap(R.string.calendar_cancel)
        compose.waitForText(words(R.string.calendar_discard_question))
        compose.tap(R.string.calendar_keep_editing)
        compose.waitFor(titleField and hasText("Dentist"))
        compose.tap(R.string.calendar_cancel)
        compose.tap(R.string.calendar_discard)
        compose.waitForGone(hasText(words(R.string.calendar_discard_question)))
        compose.waitForGone(hasText(words(R.string.calendar_new_event)))
        assertEquals(emptyList<String>(), storedTitles())
    }

    @Test
    fun turningThePhoneKeepsTheFormWithWhatWasTypedAndItsOpenPicker() {
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        compose.tap(rowMatcher("${words(R.string.calendar_end_time)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
        scenario.recreate()
        compose.waitForText(words(DesignR.string.shk_ok))
        compose.onNode(titleField).assert(hasText("Dentist"))
    }

    /** Android stops Calendar in the background, and brings it back later with its saved state alone. The form is not kept, so its picker is not either. */
    @Test
    fun thePickerOfAFormThatEndedWithAStopDoesNotOpenInTheNextOne() {
        val state = Bundle()
        Robolectric.buildActivity(CalendarActivity::class.java).setup().use { first ->
            compose.waitForText(words(R.string.calendar_nothing_on_this_day))
            addEvent()
            compose.tap(rowMatcher("${words(R.string.calendar_end_time)}, "))
            compose.waitForText(words(DesignR.string.shk_ok))
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(CalendarActivity::class.java).setup(state).use {
            compose.waitForText(words(R.string.calendar_nothing_on_this_day))
            addEvent()
            nothingShows(hasText(words(DesignR.string.shk_ok)))
        }
    }

    @Test
    fun aSaveTheDatabaseRefusesKeepsTheFormAndSaysSo() {
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        refuseWritesTo("event")
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_event_not_saved))
        compose.onNode(titleField).assert(hasText("Dentist"))
    }

    /** A new event opens with the keyboard on its title. One that comes back does not: the keyboard would cover its words. */
    @Test
    fun aNewEventThatComesBackShowsThatItsSaveWasRefused() {
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
        compose.onNode(titleField).assert(hasText("Dentist")).assertIsNotFocused()
    }

    @Test
    fun anEventThatComesBackShowsThatItsSaveWasRefused() {
        seed { newEvent("Dentist", timed(TODAY, "14:00", "15:00")) }
        openSheet("Dentist")
        compose.tap(R.string.calendar_edit)
        compose.waitFor(titleField)
        compose.onNode(field(words(R.string.calendar_note))).performTextReplacement("Bring the card.\n".repeat(20) + "Be early.")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    /**
     * Swipes the form away while its Save waits for the database, which then
     * refuses it: the form comes back, and its words are in sight with Save
     * under them. Words at the edge of the window would be under a phone's
     * navigation bar, which Robolectric does not have.
     */
    private fun aSaveRefusedAfterTheSwipeSaysSoInSight() {
        refuseWritesTo("event")
        testApp.test.databaseWork.close()
        scrollToSave()
        compose.tap(R.string.calendar_save)
        swipeTheFormAway()
        compose.waitForGone(titleField)
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.calendar_event_not_saved))
        assertShowsWhole(hasText(words(R.string.calendar_event_not_saved)))
        assertShowsWhole(save)
    }

    /** After the refusal, and after **Keep editing**, the sheet makes room for the snackbar again. That room hides neither the words nor Save. */
    @Test
    fun whileUndoShowsAFormSaysInSightThatItsSaveWasRefused() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        openSheet("Dentist")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        addEvent()
        compose.onNode(titleField).performTextInput("Lunch")
        refuseWritesTo("event")
        scrollToSave()
        compose.tap(R.string.calendar_save)

        compose.waitForText(words(R.string.calendar_event_not_saved))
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
        assertIsUnder(save, hasText(words(R.string.calendar_event_not_saved)))
        assertIsUnder(undo, save)
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.calendar_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        swipeTheFormAway()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.calendar_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /** What a swipe down on the sheet does, as TalkBack does it. */
    private fun swipeTheFormAway() {
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).performSemanticsAction(SemanticsActions.Dismiss)
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.calendar_save)) and hasClickAction() }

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

    @Test
    fun anEventOfAHiddenCalendarSaysWhereItWent() {
        seed { flipShown(newCalendar("Work").id) }
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        compose.tap(setting(R.string.calendar_calendar, words(R.string.calendar_my_calendar)))
        compose.onNode(inDialog(hasText(words(R.string.calendar_my_calendar)) and isSelected())).assertExists()
        compose.tap(inDialog(hasText("Work")))
        compose.waitFor(setting(R.string.calendar_calendar, "Work"))
        compose.tap(R.string.calendar_save)
        compose.waitForText("Event added to Work, which is not shown.")
    }

    @Test
    fun aNewRepeatThatLeavesOutAChangedDateAsksFirst() {
        seed {
            val id = newEvent("Standup", STANDUP)
            changeDate(id, thursday, EventEdit(wasAllDay = false, title = "Long standup"))
        }
        openSheet("Standup")
        compose.tap(R.string.calendar_edit)
        compose.tap(R.string.calendar_all_dates)
        compose.tap(readsAs("Thursday"))
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_left_out_question))
        compose.onNode(hasText("Thu, Nov 19", substring = true) and hasAnyAncestor(isDialog()) and hasText("The new repeat", substring = true)).assertExists()
        compose.tap(inDialog(hasText(words(R.string.calendar_cancel))) and hasAnyDialogWith(R.string.calendar_delete_and_save))
        compose.waitForGone(hasText(words(R.string.calendar_left_out_question)))
        compose.tap(R.string.calendar_save)
        compose.tap(R.string.calendar_delete_and_save)
        compose.waitForGone(hasText(words(R.string.calendar_edit_event)))
        compose.waitFor(readsAs("Thursday, November 19"))
    }

    /** In the dialog that shows the words of string [id], and not in the sheet behind it. */
    private fun hasAnyDialogWith(id: Int) = hasAnyAncestor(isDialog() and hasAnyDescendant(hasText(words(id))))

    @Test
    fun theFormAndItsDialogCloseWhenTheEventIsDeletedElsewhere() {
        val id = seed { newEvent("Dentist", timed(TODAY, "14:00", "15:00")) }
        openSheet("Dentist")
        compose.tap(R.string.calendar_edit)
        compose.tap(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.waitForText(words(R.string.calendar_search_time_zones))
        seed { deleteEvent(id) }
        compose.waitForGone(hasText(words(R.string.calendar_search_time_zones)))
        compose.waitForGone(hasText(words(R.string.calendar_edit_event)))
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
        nothingShows(hasText(words(R.string.calendar_search_time_zones)))
    }

    // The time zone dialog.

    @Test
    fun aZoneIsFoundByItsCityAndTheTimesOfThisPhoneShowUnderIt() {
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.waitForText(words(R.string.calendar_search_time_zones))
        compose.onNode(inDialog(hasText("Tbilisi") and hasText("GMT+4"))).assertExists()
        val search = compose.onNode(field(words(R.string.calendar_search_time_zones)))
        search.performTextInput("xyz")
        compose.waitForText(words(R.string.calendar_no_time_zone))
        search.performTextReplacement("berlin")
        compose.waitForGone(hasText(words(R.string.calendar_no_time_zone)))
        compose.tap(inDialog(hasText("Berlin") and hasText("GMT+1")))
        compose.waitFor(setting(R.string.calendar_time_zone, "Berlin"))
        compose.onNode(setting(R.string.calendar_start_time, "10:00")).assertExists()
        compose.onNode(hasText("13:00 – 14:00 on this phone")).assertExists()
    }

    /** The zones do not say what the phone calls them: a zone of another version of its list shows by its ID. */
    @Test
    fun aZoneThePhoneDoesNotKnowShowsByItsId() {
        seed { newEvent("Base", Timing(timed(TODAY, "14:00", "15:00", zone = "Mars/Base"), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.MONDAY)))) }
        openSheet("Base")
        compose.waitForText("The time zone Mars/Base is not known to this phone. The times show as they were typed.")
        compose.tap(R.string.calendar_edit)
        compose.tap(R.string.calendar_all_dates)
        compose.waitFor(setting(R.string.calendar_time_zone, "Mars/Base"))
    }

    /** Another app in front ends the Undo, but the form keeps what was typed. */
    @Test
    fun aFormStaysWhileAnotherAppIsInFront() {
        openNewEvent()
        compose.onNode(titleField).performTextInput("Dentist")
        compose.tap(R.string.calendar_all_day)
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNode(titleField).assert(hasText("Dentist"))
        compose.onNode(hasText(words(R.string.calendar_all_day)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).assertIsOn()
        pressBack()
    }
}
