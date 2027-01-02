package app.shkriuss.calendar

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Settings and the calendar dialog do, and what TalkBack hears
 * (docs/apps/calendar/spec.md, "Settings" and "The calendar dialog"), with
 * the real activity and the app lock off, on Monday 16 November 2026, in US
 * English. The rules behind them have their own tests in feature/calendar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<CalendarActivity>
    private val versionName: String = ApplicationProvider.getApplicationContext<Application>().run { checkNotNull(packageManager.getPackageInfo(packageName, 0).versionName) }

    @Before
    fun with24Hours() = use24HourClock()

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun openSettings(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(ready)
        compose.openSettings()
    }

    /** The row that TalkBack reads as words that start with [start], such as "Work, blue". */
    private fun calendar(start: String) = SemanticsMatcher("the calendar $start") { node ->
        node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith(start) }
    }

    private fun isIn(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

    /** Shows or hides the calendar of the row [start], by the action that TalkBack offers for its tick. */
    private fun tick(start: String) {
        compose.waitFor(calendar(start))
        val names = listOf(words(R.string.calendar_hide), words(R.string.calendar_show))
        val action = compose.onNode(calendar(start)).fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label in names }
        compose.runOnUiThread { action.action() }
        compose.waitForIdle()
    }

    private fun nothingShows(matcher: SemanticsMatcher) {
        compose.waitForIdle()
        assertTrue("${matcher.description} shows", compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty())
    }

    private fun inDialog(matcher: SemanticsMatcher) = matcher and hasAnyAncestor(isDialog())

    @Test
    fun theCalendarsAreInOrderEachWithItsColourAndState() {
        seed {
            newCalendar("Work", CalendarColour.PURPLE)
            flipShown(newCalendar("Family", CalendarColour.GREEN).id)
        }
        openSettings()
        compose.waitFor(calendar("Work, purple"))
        val rows = listOf("My calendar, teal", "Family, green", "Work, purple", "Georgian public holidays", "Orthodox feasts")
        val tops = rows.map { compose.onNode(calendar(it)).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        compose.onNode(calendar("Work")).assert(isIn("shown"))
        compose.onNode(calendar("Family")).assert(isIn("not shown"))
        compose.onNode(hasText(words(R.string.calendar_hidden_still_reminds))).assertExists()
        compose.onNode(hasText(words(R.string.calendar_version)) and hasText(versionName)).assertExists()
        compose.onNode(hasText(words(R.string.calendar_section_calendars)) and isHeading()).assertExists()
    }

    @Test
    fun aTickHidesTheEventsOfACalendarAndShowsThemAgain() {
        seed { newEvent("Dentist", allDay(TODAY), newCalendar("Work")) }
        openSettings(ready = "Dentist")
        nothingShows(hasText(words(R.string.calendar_hidden_still_reminds)))
        tick("Work")
        compose.waitFor(calendar("Work") and isIn("not shown"))
        compose.waitForText(words(R.string.calendar_hidden_still_reminds))
        compose.goTo(R.string.calendar_month)
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.goTo(R.string.calendar_settings)
        tick("Work")
        compose.waitFor(calendar("Work") and isIn("shown"))
        compose.goTo(R.string.calendar_month)
        compose.waitForText("Dentist")
    }

    @Test
    fun aTickTheDatabaseRefusesSaysSo() {
        seed { newCalendar("Work") }
        openSettings()
        compose.waitFor(calendar("Work"))
        refuseWritesTo("calendar")
        tick("Work")
        compose.waitForText(words(R.string.calendar_setting_not_saved))
        compose.onNode(calendar("Work")).assert(isIn("shown"))
    }

    @Test
    fun aTapOnACalendarOfYourOwnOpensItsDialogAndOnTheOthersNothing() {
        seed { newCalendar("Work", CalendarColour.PURPLE) }
        openSettings()
        for (fixed in listOf("My calendar", "Georgian public holidays", "Orthodox feasts")) {
            assertNull(fixed, compose.onNode(calendar(fixed)).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        }
        compose.waitFor(rowMatcher("Work"))
        assertEquals(words(R.string.calendar_edit), compose.row("Work").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        compose.tap(rowMatcher("Work"))
        compose.waitForText(words(R.string.calendar_edit_calendar))
        compose.onNode(field(words(R.string.calendar_name))).assert(hasText("Work"))
        compose.onNode(hasText(words(R.string.calendar_colour_purple)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        compose.onNode(field(words(R.string.calendar_name))).performTextReplacement("Job")
        compose.tap(R.string.calendar_colour_red)
        compose.tap(R.string.calendar_save)
        compose.waitFor(calendar("Job, red"))
        nothingShows(isDialog())
    }

    @Test
    fun aNewCalendarStartsWithTheKeyboardOnItsNameAndSaysWhatIsWrong() {
        seed { newCalendar("Work", CalendarColour.BLUE) }
        openSettings()
        compose.tap(R.string.calendar_new_calendar)
        val name = compose.onNode(field(words(R.string.calendar_name)))
        name.assertIsFocused()
        compose.assertTheKeyboardDoesNotLearn(R.string.calendar_name)
        compose.onNode(hasText(words(R.string.calendar_colour_purple)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        nothingShows(inDialog(hasText(words(R.string.calendar_delete))))
        compose.tap(R.string.calendar_save)
        compose.waitFor(hasError(words(R.string.calendar_name_empty)))
        name.performTextInput("n".repeat(61))
        compose.waitFor(hasError("A name has at most 60 characters."))
        name.performTextReplacement("Family")
        compose.tap(R.string.calendar_save)
        compose.waitFor(calendar("Family, purple"))
        assertEquals(listOf("Work", "Family"), storedCalendars())
    }

    @Test
    fun deleteAsksWithTheCountAndUndoBringsItBack() {
        seed {
            val work = newCalendar("Work")
            newEvent("Dentist", allDay(TODAY), work)
            newEvent("Lunch", allDay(TODAY), work)
        }
        openSettings(ready = "Dentist")
        compose.tap(rowMatcher("Work"))
        compose.tap(R.string.calendar_delete)
        compose.waitForText("Delete the calendar Work?")
        compose.onNode(hasText("This deletes its 2 events.")).assertExists()
        compose.tap(R.string.calendar_cancel)
        compose.waitForText(words(R.string.calendar_edit_calendar))
        compose.tap(R.string.calendar_delete)
        compose.waitForText("Delete the calendar Work?")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_calendar_deleted))
        compose.waitForGone(calendar("Work"))
        assertEquals(emptyList<String>(), storedTitles())
        compose.tap(DesignR.string.shk_undo)
        compose.waitFor(calendar("Work"))
        assertEquals(listOf("Dentist", "Lunch"), storedTitles())
    }

    @Test
    fun aCalendarWithNoEventsSaysSoBeforeItsDelete() {
        seed { newCalendar("Work") }
        openSettings()
        compose.tap(rowMatcher("Work"))
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_delete_calendar_none))
    }

    @Test
    fun whileTheDatabaseCannotBeReadSettingsSaysSoAndStillShowsTheVersion() {
        seed { newCalendar("Work") }
        openSettings()
        compose.waitFor(calendar("Work"))
        refuseReadsOf("calendar")
        compose.waitForText(words(R.string.calendar_could_not_open))
        compose.onNode(hasText(words(R.string.calendar_version))).assertExists()
        nothingShows(isToggleable() and hasClickAction() and !hasText(words(SyncR.string.appsync_switch)))
    }

    // Licences. How the screen works on a tablet is tested in core/design.

    private fun openLicences() {
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.openLicences()
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        openLicences()
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }

        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.onNode(hasText("MIT License")).assert(isHeading())
        compose.onNode(hasText("Permission is hereby granted, free of charge", substring = true)).assertExists()
    }

    @Test
    fun backClosesTheNoticeThenLicencesThenGoesToMonth() {
        openLicences()
        val intro = words(DesignR.string.shk_licences_intro, "Calendar")
        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)

        pressBack()
        compose.waitForText(intro)
        pressBack()
        compose.waitForText(words(R.string.calendar_version))
        nothingShows(hasText(intro))
        pressBack()
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
    }

    @Test
    fun theNoticeOfAndroidXNamesCalendar() {
        openLicences()
        compose.tap("AndroidX libraries")
        compose.waitForText("In Calendar: Activity", substring = true)
    }
}
