package app.shkriuss.calendar

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.R
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Month and Upcoming do and what TalkBack hears
 * (docs/apps/calendar/spec.md, "Month", "A day", "Upcoming" and
 * "TalkBack"), with the real activity and the app lock off, on Monday 16
 * November 2026 at 09:30 in Tbilisi. The phone's language is US English, so
 * dates read "Mon, Nov 16". The rules behind the screens have their own
 * tests in feature/calendar; these check what the user sees and does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonthAndUpcomingScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<CalendarActivity>
    private val thursday = TODAY.plusDays(3)

    @Before
    fun with24Hours() = use24HourClock()

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Calendar on Month, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(ready)
    }

    /** A day of the grid, by the words TalkBack reads, such as "Monday, November 16". */
    private fun gridDay(day: LocalDate, today: LocalDate = TODAY) = rowMatcher(format.longDay(day, today))

    private fun heading(day: LocalDate) = hasText(format.longDay(day, TODAY)) and isHeading()

    private fun monthTitle(text: String) = hasText(text) and isHeading()

    private fun nothingShows(matcher: SemanticsMatcher) {
        compose.waitForIdle()
        assertTrue("${matcher.description} shows", compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty())
    }

    private val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    // Month.

    @Test
    fun calendarStartsOnMonthWithTodayChosen() {
        start()
        compose.onNode(monthTitle("November 2026")).assert(isPolite)
        compose.onNode(gridDay(TODAY)).assertIsSelected().assert(readsAs("Monday, November 16, today"))
        compose.onNode(heading(TODAY)).assert(isPolite)
        nothingShows(hasText(words(R.string.calendar_today)) and hasClickAction())
        compose.onNode(destination(R.string.calendar_month)).assertIsSelected()
    }

    @Test
    fun aTapOnADayShowsItsRowsAndTheGridStaysWhereItIs() {
        seed { newEvent("Dentist", timed(thursday, "14:00", "15:00"), newCalendar("Work"), place = "Main Street 5") }
        start()
        val before = compose.onNode(gridDay(thursday)).fetchSemanticsNode().boundsInRoot
        compose.tap(gridDay(thursday))
        compose.waitFor(heading(thursday))
        compose.onNode(gridDay(thursday)).assertIsSelected().assert(readsAs("Thursday, November 19, 1 event"))
        compose.row("Dentist").assert(readsAs("Dentist, from 14:00 to 15:00, Main Street 5, Work")).assert(hasText("14:00 – 15:00 · Main Street 5 · Work"))
        assertEquals("A second tap would land on the same day", before, compose.onNode(gridDay(thursday)).fetchSemanticsNode().boundsInRoot)

        compose.tap(R.string.calendar_today)
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.onNode(gridDay(TODAY)).assertIsSelected()
        nothingShows(hasText(words(R.string.calendar_today)) and hasClickAction())
    }

    @Test
    fun aDaySaysItsEventsAndItsHoliday() {
        val giorgoba = LocalDate.of(2026, 11, 23)
        seed {
            newEvent("Trip", allDay(giorgoba, giorgoba.plusDays(4)))
            newEvent("Lunch", timed(giorgoba, "13:00", "13:00"))
        }
        start()
        // The feast of the same name is not said twice.
        compose.waitFor(readsAs("Monday, November 23, 2 events, Giorgoba, Saint George's Day, public holiday"))
        compose.tap(gridDay(giorgoba))
        compose.waitFor(readsAs("Trip, all day, day 1 of 5, My calendar"))
        val tops = listOf("Giorgoba, Saint George's Day, public holiday", "Trip, all day, day 1 of 5, My calendar", "Lunch, at 13:00, My calendar")
            .map { compose.onNode(readsAs(it)).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("The holiday, all day, then by the time", tops.sorted(), tops)
        // A holiday opens nothing.
        compose.onNode(readsAs("Giorgoba, Saint George's Day, public holiday")).assertHasNoClickAction()

        compose.tap(R.string.calendar_next_month)
        compose.tap(gridDay(LocalDate.of(2026, 12, 4)))
        compose.waitFor(readsAs("Friday, December 4, Entry of the Mother of God into the Temple, Orthodox feast"))
        compose.waitFor(readsAs("Entry of the Mother of God into the Temple, Orthodox feast"))
    }

    @Test
    fun aMoveChoosesTheFirstDayAndBackInThisMonthToday() {
        start()
        compose.tap(R.string.calendar_next_month)
        compose.waitFor(monthTitle("December 2026"))
        compose.waitFor(gridDay(LocalDate.of(2026, 12, 1)) and isSelected())
        compose.tap(R.string.calendar_previous_month)
        compose.waitFor(gridDay(TODAY) and isSelected())
        compose.tap(R.string.calendar_next_month)
        compose.waitFor(monthTitle("December 2026"))
        compose.tap(R.string.calendar_today)
        compose.waitFor(monthTitle("November 2026"))
    }

    @Test
    fun inTheLastMonthNextMonthIsOff() {
        testApp.test.setClock(LocalDateTime.of(2100, 12, 31, 9, 30))
        start()
        compose.waitFor(monthTitle("December 2100"))
        compose.onNode(hasContentDescription(words(R.string.calendar_next_month)) and hasClickAction()).assertIsNotEnabled()
        compose.tap(R.string.calendar_previous_month)
        compose.waitFor(monthTitle("November 2100"))
    }

    @Test
    fun addAnEventMakesOneOnTheChosenDay() {
        start()
        compose.tap(gridDay(thursday))
        compose.waitFor(heading(thursday))
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_event_added))
        compose.waitFor(rowMatcher("Dentist, from "))
        compose.onNode(gridDay(thursday)).assert(readsAs("Thursday, November 19, 1 event"))
        assertEquals(listOf("Dentist"), storedTitles())
    }

    @Test
    fun whileTheDatabaseCannotBeReadMonthSaysSoAndItsBarStays() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        start(ready = "Dentist")
        refuseReadsOf("event")
        compose.waitForText(words(R.string.calendar_could_not_open))
        nothingShows(hasText("Dentist"))
        compose.tap(R.string.calendar_next_month)
        compose.waitFor(monthTitle("December 2026"))
        compose.onNode(hasText(words(R.string.calendar_could_not_open))).assertExists()
    }

    @Test
    @Config(qualifiers = TABLET)
    fun from840dpTheChosenDayIsBesideTheGrid() {
        seed { newEvent("Dentist", allDay(thursday)) }
        start()
        compose.tap(gridDay(thursday))
        compose.waitFor(rowMatcher("Dentist, "))
        val grid = compose.onNode(gridDay(TODAY.minusDays(9))).fetchSemanticsNode().boundsInRoot
        compose.onNode(heading(thursday)).assert(isPolite)
        assertTrue("Beside it", compose.onNode(rowMatcher("Dentist, ")).fetchSemanticsNode().boundsInRoot.left > grid.right)
        compose.tap(R.string.calendar_add_event)
        compose.waitFor(readsAs("${words(R.string.calendar_start_date)}, ${format.fullDay(thursday)}"))
    }

    @Test
    @Config(qualifiers = NARROW)
    fun inANarrowWindowTheDaysAreAListAndTheChosenOneOpensUnderItsRow() {
        seed { newEvent("Dentist", allDay(thursday)) }
        start()
        compose.waitForIdle()
        compose.onNode(gridDay(TODAY)).assertIsDisplayed().assertIsSelected()
        val list = hasScrollAction() and hasAnyDescendant(gridDay(TODAY))
        compose.onNode(list).performScrollToNode(gridDay(thursday))
        compose.onNode(gridDay(thursday)).assert(hasText("19 Thu · 1 event")).assert(readsAs("Thursday, November 19, 1 event"))
        compose.tap(gridDay(thursday))
        compose.waitFor(rowMatcher("Dentist, "))
        val tops = listOf(gridDay(thursday), heading(thursday), rowMatcher("Dentist, "), gridDay(thursday.plusDays(1)))
            .map { compose.onNode(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    /** At midnight the chosen day moves with today, and the snackbar and the screens stay. */
    @Test
    fun whenCalendarComesBackOnAnotherDayTodayIsRight() {
        start()
        scenario.moveToState(Lifecycle.State.CREATED)
        testApp.test.setClock(THE_TIME.plusDays(1))
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(readsAs("Tuesday, November 17, today"))
        compose.onNode(gridDay(TODAY.plusDays(1))).assertIsSelected()
    }

    /** The question of the form would come too late: the snackbar says it before a word is typed. */
    @Test
    fun with20000EventsOnlyTheSnackbarSaysSo() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        keep20000Events()
        start(ready = "Dentist")
        compose.tap(R.string.calendar_add_event)
        compose.waitForText("Calendar keeps 20,000 events. Delete some to add more.")
        nothingShows(hasText(words(R.string.calendar_new_event)))
    }

    /** Copies the one event until there are 20,000, in one statement. They are of the year 2000, so this month stays as it was. */
    private fun keep20000Events() = runBlocking {
        val columns = "calendarId, title, place, note, allDay, startDay, startMinute, endDay, endMinute, zone, repeat, every, weekdays, lastDay, remind1, remind2, remind3"
        val day = LocalDate.of(2000, 1, 1).toEpochDay()
        testApp.test.database.useWriterConnection {
            it.executeSQL(
                "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 19999) " +
                    "INSERT INTO event (id, createdAt, updatedAt, deletedAt, changeNumber, $columns) " +
                    "SELECT printf('%08x-0000-4000-9000-000000000000', i), 1, 1, NULL, 100000 + i, " +
                    "${columns.replace("startDay", "$day").replace("endDay", "$day")} FROM event, n WHERE title = 'Dentist'",
            )
            it.executeSQL("UPDATE change_counter SET lastNumber = 200000")
        }
    }

    // Upcoming.

    @Test
    fun upcomingListsTheDaysWithTheirRows() {
        hideTheHolidays()
        seed {
            newEvent("Dentist", timed(TODAY, "14:00", "15:00"), newCalendar("Work", CalendarColour.RED))
            newEvent("Party", timed(TODAY.plusDays(4), "22:00", "02:00", endDay = TODAY.plusDays(5)))
            newEvent("Trip", allDay(TODAY.plusDays(1), TODAY.plusDays(4)))
        }
        start(ready = "Dentist")
        compose.goTo(R.string.calendar_upcoming)
        compose.waitFor(hasText(words(R.string.calendar_tomorrow)) and isHeading())
        compose.onNode(hasText(words(R.string.calendar_today)) and isHeading()).assertExists()
        compose.onNode(hasText("Friday, November 20") and isHeading()).assertExists()
        compose.onNode(readsAs("Dentist, from 14:00 to 15:00, Work")).assertExists()
        compose.row("Trip").assert(hasText("All day · until Fri, Nov 20 · My calendar")).assert(readsAs("Trip, all day, until Friday, November 20, My calendar"))
        compose.row("Party").assert(hasText("From 22:00 · until Sat, Nov 21, 02:00 · My calendar"))
        compose.onNode(hasText(words(R.string.calendar_next_12_months))).assertExists()
        compose.tap(rowMatcher("Party"))
        compose.waitForText(words(R.string.calendar_edit))
    }

    @Test
    fun withNoEventUpcomingSaysWhatToDoAndTheHolidaysFollow() {
        start()
        compose.goTo(R.string.calendar_upcoming)
        compose.waitForText(words(R.string.calendar_nothing_to_come))
        compose.onNode(hasText(words(R.string.calendar_nothing_to_come_body))).assertExists()
        compose.waitFor(readsAs("Giorgoba, Saint George's Day, public holiday"))
        compose.tap(R.string.calendar_add_event)
        compose.waitFor(readsAs("${words(R.string.calendar_start_date)}, ${format.fullDay(TODAY)}"))
    }

    @Test
    fun whileTheDatabaseCannotBeReadUpcomingSaysSo() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        start(ready = "Dentist")
        compose.goTo(R.string.calendar_upcoming)
        compose.waitFor(rowMatcher("Dentist, "))
        refuseReadsOf("event")
        compose.waitForText(words(R.string.calendar_could_not_open))
        nothingShows(hasText("Dentist"))
    }

    // The destinations.

    @Test
    fun backFromUpcomingAndSettingsGoesToMonthWhichKeepsItsDay() {
        start()
        compose.tap(gridDay(thursday))
        for (label in listOf(R.string.calendar_upcoming, R.string.calendar_settings)) {
            compose.goTo(label)
            compose.waitFor(hasText(words(label)) and isHeading())
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitFor(heading(thursday))
            compose.onNode(destination(R.string.calendar_month)).assertIsSelected()
        }
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        scenario.onActivity { assertTrue("Back from Month leaves Calendar", it.isFinishing) }
    }

    @Test
    fun turningThePhoneKeepsTheDestinationAndTheChosenDay() {
        start()
        compose.tap(gridDay(thursday))
        compose.goTo(R.string.calendar_upcoming)
        compose.waitForText(words(R.string.calendar_nothing_to_come))
        scenario.recreate()
        compose.waitForText(words(R.string.calendar_nothing_to_come))
        compose.goTo(R.string.calendar_month)
        compose.waitFor(heading(thursday))
    }

    @Test
    fun theTimesFollowThePhonesClock() {
        seed { newEvent("Dentist", timed(TODAY, "14:00", "15:00")) }
        Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "12")
        start(ready = "Dentist")
        compose.row("Dentist").assert(hasText("2:00 PM – 3:00 PM", substring = true))
    }
}
