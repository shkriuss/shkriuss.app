package app.shkriuss.calendar

import android.app.Application
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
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
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.EventEdit
import app.shkriuss.feature.calendar.EventRepeat
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RepeatKind
import app.shkriuss.feature.calendar.Timing
import app.shkriuss.feature.calendar.data.CalendarDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet and dialog of Calendar
 * (docs/apps/calendar/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, when a field is wrong or when
 * notifications cannot show, and the snackbars of those, in the four
 * standard configurations: phone light at font scale 1.0, phone dark at
 * 2.0, tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user would
 * have, on Monday 16 November 2026 at 09:30 in Tbilisi.
 *
 * A screen that scrolls is captured to its end, in parts, and so are the
 * event sheet and the form. A dialog is captured once, over the screen.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<CalendarActivity>? = null
    private val device by lazy { NotifyTestDevice(ApplicationProvider.getApplicationContext()) }

    @Before
    fun withNotificationsAllowed() = device.allowNotifications(true)

    @After
    fun closeTheScreen() {
        scenario?.close()
    }

    // Month.

    @Test
    fun monthEmpty() {
        start()
        compose.captureWholeScreen("MonthEmpty", config)
    }

    /** Dots of every number, the line of a holiday, and today with every kind of row. */
    @Test
    fun month() {
        openMonth()
        compose.captureWholeScreen("Month", config)
    }

    /** 23 November: a public holiday, a feast and an event, with **Today** under the top bar. */
    @Test
    fun anotherDay() {
        openMonth()
        compose.tap(rowMatcher("Monday, November 23"))
        compose.waitForText("Giorgoba, Saint George's Day")
        compose.captureWholeScreen("MonthHoliday", config)
    }

    @Test
    fun monthWhenTheDatabaseCannotBeRead() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        start(ready = "Dentist")
        refuseReadsOf("event")
        compose.waitForText(words(R.string.calendar_could_not_open))
        compose.captureWholeScreen("MonthCouldNotOpen", config)
    }

    /** Before Android asked: the line with **Allow**, above the grid. */
    @Test
    fun monthBeforeNotificationsAreAllowed() {
        device.allowNotifications(false)
        seedDentist()
        start(ready = words(R.string.calendar_line_not_asked))
        captureWindows("MonthNotAsked")
    }

    /** "Allow notifications", before Android's own question. */
    @Test
    fun theQuestionForNotifications() {
        device.allowNotifications(false)
        seedDentist()
        start(ready = words(R.string.calendar_line_not_asked))
        compose.tap(R.string.calendar_allow)
        compose.waitForText(words(R.string.calendar_question_text))
        captureWindows("NotificationQuestion")
    }

    // Upcoming.

    /** The top of Upcoming, with the holidays among the events. */
    @Test
    fun upcoming() {
        seedMonth()
        openUpcoming(ready = "Standup")
        captureWindows("Upcoming")
    }

    /** Upcoming to its end, with three events. */
    @Test
    fun upcomingToItsEnd() {
        hideTheHolidays()
        seedDentist()
        seed {
            newEvent("Party", timed(TODAY.plusDays(4), "22:00", "02:00", endDay = TODAY.plusDays(5)))
            newEvent("Trip to the mountains", allDay(TODAY.plusDays(50), TODAY.plusDays(54)))
        }
        openUpcoming(ready = "Party")
        compose.captureWholeScreen("UpcomingToItsEnd", config)
    }

    /** With no event: what to do, and the holidays after it. */
    @Test
    fun upcomingEmpty() {
        openUpcoming(ready = words(R.string.calendar_nothing_to_come))
        captureWindows("UpcomingEmpty")
    }

    @Test
    fun upcomingWhenTheDatabaseCannotBeRead() {
        seed { newEvent("Dentist", allDay(TODAY)) }
        openUpcoming(ready = "Dentist")
        refuseReadsOf("event")
        compose.waitForText(words(R.string.calendar_could_not_open))
        compose.captureWholeScreen("UpcomingCouldNotOpen", config)
    }

    /** After a no to Android's question: the line with **Open settings**. */
    @Test
    fun upcomingWhileNotificationsAreOff() {
        device.allowNotifications(false)
        testApp.test.notify.permissionAnswered()
        seedDentist()
        openUpcoming(ready = words(R.string.calendar_line_denied))
        captureWindows("UpcomingDenied")
    }

    // The event sheet.

    /** An event with every part: another time zone, a repeat to a last date, a place, a calendar, three reminders and a note. */
    @Test
    fun theEventSheet() {
        seedFullEvent()
        openSheet("Standup")
        compose.captureWholeWindows("EventSheet", config, scrollerWith(R.string.calendar_edit))
    }

    /** One date that was changed, in a time zone that the phone does not know. */
    @Test
    fun theEventSheetOfAChangedDate() {
        seed {
            val id = newEvent("Standup", STANDUP)
            changeDate(id, TODAY, EventEdit(wasAllDay = false, title = "Long standup", timing = Timing(timed(TODAY, "14:00", "17:00", zone = "Mars/Base"), repeat = null)))
        }
        openSheet("Long standup")
        captureWindows("EventSheetChangedDate")
    }

    @Test
    fun theQuestionWhichDatesToEdit() {
        seedFullEvent()
        openSheet("Standup")
        compose.tap(R.string.calendar_edit)
        compose.waitForText(words(R.string.calendar_edit_the_event))
        captureWindows("WhichDatesToEdit")
    }

    @Test
    fun theQuestionWhichDatesToDelete() {
        seedFullEvent()
        openSheet("Standup")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_delete_the_event))
        captureWindows("WhichDatesToDelete")
    }

    // The event form.

    @Test
    fun aNewEvent() {
        openNewEvent()
        compose.captureWholeWindows("NewEvent", config, FORM)
    }

    /** All dates of an event with every part. */
    @Test
    fun anEventThatRepeats() {
        seedFullEvent()
        openAllDates("Standup")
        compose.waitForText("Dates: ", substring = true)
        compose.captureWholeWindows("EditEvent", config, FORM)
    }

    /** One date, all day: no times, no time zone, no calendar and no repeat. */
    @Test
    fun oneDateOfAnEvent() {
        seed { newEvent("Cleaning", Timing(allDay(TODAY), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(TODAY.dayOfWeek))), reminders = listOf(-540, 360)) }
        openSheet("Cleaning")
        compose.tap(R.string.calendar_edit)
        compose.tap("Only Mon, Nov 16")
        compose.waitForText("Edit Mon, Nov 16")
        compose.captureWholeWindows("EditDate", config, FORM)
    }

    /** Save with every field wrong that can be: each says why, and the first is in sight. */
    @Test
    fun theFormWithItsErrors() {
        openNewEvent()
        compose.tap(R.string.calendar_every_week)
        compose.tap(readsAs("Monday"))
        compose.onNode(field(words(R.string.calendar_every))).performTextReplacement("0")
        compose.onNode(field(words(R.string.calendar_place))).performTextInput("Main Street 5, ".repeat(14))
        compose.tap(R.string.calendar_save)
        compose.waitFor(hasError(words(R.string.calendar_title_empty)))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** A save the database refuses: the words above the buttons. */
    @Test
    fun theFormWhenTheDatabaseRefuses() {
        openNewEvent()
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        refuseWritesTo("event")
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_event_not_saved))
        compose.captureWholeWindows("FormNotSaved", config, FORM)
    }

    @Test
    fun theDatePicker() {
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_start_date)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
        captureWindows("DatePicker")
    }

    @Test
    fun theTimePicker() {
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_start_time)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
        captureWindows("TimePicker")
    }

    @Test
    fun theListOfReminders() {
        openNewEvent()
        compose.tap(R.string.calendar_add_reminder)
        compose.waitForText("30 minutes before")
        captureWindows("AddReminder")
    }

    @Test
    fun theListOfCalendars() {
        seedCalendars()
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_calendar)}, "))
        compose.waitForText("Family")
        captureWindows("ChooseCalendar")
    }

    @Test
    fun theQuestionDiscard() {
        openNewEvent()
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        compose.tap(R.string.calendar_cancel)
        compose.waitForText(words(R.string.calendar_discard_question))
        captureWindows("Discard")
    }

    /** A new repeat that leaves out five changed dates: three by name, "and 2 more". */
    @Test
    fun theQuestionAboutDatesThatAreLeftOut() {
        seed {
            val id = newEvent("Cleaning", Timing(allDay(TODAY), EventRepeat(RepeatKind.DAILY)))
            for (days in 1L..5L) changeDate(id, TODAY.plusDays(days), EventEdit(wasAllDay = true, title = "Cleaning with Nino"))
        }
        openAllDates("Cleaning")
        compose.tap(R.string.calendar_does_not_repeat)
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_left_out_question))
        captureWindows("LeftOutDates")
    }

    @Test
    fun theTimeZoneDialog() {
        openTimeZones()
        captureWindows("TimeZones")
    }

    @Test
    fun theTimeZoneDialogWithNoMatch() {
        openTimeZones()
        compose.onNode(field(words(R.string.calendar_search_time_zones))).performTextInput("Xyz")
        compose.waitForText(words(R.string.calendar_no_time_zone))
        captureWindows("TimeZonesNoMatch")
    }

    // Settings.

    /** Four calendars, one of them hidden. */
    @Test
    fun settings() {
        seedCalendars()
        openSettings()
        compose.waitForText(words(R.string.calendar_hidden_still_reminds))
        compose.captureWholeScreen("Settings", config, scrollerWith(R.string.calendar_version))
    }

    /** Before the recovery key is set up. */
    @Test
    @Config(application = NewCalendarApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, scrollerWith(R.string.calendar_version))
    }

    @Test
    @Config(application = StoppedSetupCalendarApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, scrollerWith(R.string.calendar_version))
    }

    /** While Android cannot read the key file that says whether Calendar has its keys. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        openSettings()
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, scrollerWith(R.string.calendar_version))
    }

    /**
     * While nobody can tell whether the app lock is on. The first bytes of
     * the file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Calendar would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        openSettings()
        val fileKey = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, scrollerWith(R.string.calendar_version))
    }

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewCalendarApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForTheAppLock() {
        openSettings()
        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        captureWindows("FirstNeedAppLock")
    }

    /** The Sync app synced two hours ago, and nothing waits. */
    @Test
    fun settingsWithSyncOn() {
        turnOnSync(SyncAppAnswer.Answered(SyncAppState(true, testApp.test.clock.nowMillis - TWO_HOURS, SyncStop.NONE, 0, filesWaitForUnmetered = false)))
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_synced, words(SyncR.string.appsync_today_at, "07:30")))
        compose.captureWholeScreen("SettingsSyncOn", config, scrollerWith(R.string.calendar_version))
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        turnOnSync(SyncAppAnswer.NotInstalled)
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_install, "Calendar"))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, scrollerWith(R.string.calendar_version))
    }

    @Test
    @Config(application = NewCalendarApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    /** Sync is on in Calendar, and the Sync app gives [answer]. */
    private fun turnOnSync(answer: SyncAppAnswer) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = answer is SyncAppAnswer.Answered
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    @Test
    fun licences() {
        start()
        compose.openLicences()
        compose.captureWholeScreen("Licences", config, hasScrollToNodeAction())
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        start()
        compose.openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
    }

    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        seedCalendars()
        openSettings()
        refuseReadsOf("calendar")
        compose.waitForText(words(R.string.calendar_could_not_open))
        compose.captureWholeScreen("SettingsCouldNotOpen", config)
    }

    @Test
    fun aNewCalendar() {
        openSettings()
        compose.tap(R.string.calendar_new_calendar)
        captureWindows("NewCalendar")
    }

    /** A calendar to edit, with **Delete**, and a name that is too long. */
    @Test
    fun aCalendarToEditWithAWrongName() {
        seedCalendars()
        openSettings()
        compose.tap(rowMatcher("Work"))
        compose.onNode(field(words(R.string.calendar_name))).performTextReplacement("Work and everything else ".repeat(3).trim())
        compose.tap(R.string.calendar_save)
        compose.waitFor(hasError("A name has at most 60 characters."))
        captureWindows("EditCalendarNameTooLong")
    }

    @Test
    fun theQuestionOfDeleteCalendar() {
        val work = seed { newCalendar("Work") }
        seed { newEvent("Dentist", allDay(TODAY), work) }
        openSettings(ready = "Dentist")
        compose.tap(rowMatcher("Work"))
        compose.tap(R.string.calendar_delete)
        compose.waitForText("This deletes its 1 event.")
        captureWindows("DeleteCalendar")
    }

    // The snackbars.

    @Test
    fun theSnackbarOfADeletedEvent() {
        openMonth()
        scrollToAndTap("Dentist")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        compose.waitForGone(rowMatcher("Dentist, "))
        captureWindows("EventDeleted")
    }

    /** A sheet that opens while the snackbar shows has it: the **Undo** stays in reach. */
    @Test
    fun theSheetThatOpensWhileUndoShows() {
        seed {
            newEvent("Cleaning", allDay(TODAY))
            newEvent("Dentist", allDay(TODAY))
        }
        openSheet("Cleaning")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        compose.waitForGone(rowMatcher("Cleaning, "))
        scrollToAndTap("Dentist")
        compose.waitForText(words(R.string.calendar_edit))
        captureWindows("UndoOnTheNextSheet")
    }

    /** The longest words of a snackbar with **Undo**: an Undo the database refuses. */
    @Test
    fun theSnackbarOfAnUndoTheDatabaseRefuses() {
        seedDentist()
        openSheet("Dentist")
        compose.tap(R.string.calendar_delete)
        compose.waitForText(words(R.string.calendar_event_deleted))
        refuseWritesTo("event")
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText(words(R.string.calendar_could_not_change))
        captureWindows("UndoFailedSnackbar")
    }

    // The damaged file.

    /** The question in place of every screen, while `calendar.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.calendar_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.calendar_damaged_start_empty))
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

    /** The question on a phone that lost `calendar.db`, but not its write-ahead file. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.calendar_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), CalendarDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where nothing of `calendar.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.calendar_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The file is lost before Calendar makes its objects, as at a start of the app. */
    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), CalendarDatabase.FILE_NAME)
        start(words(R.string.calendar_lost_title))
    }

    /** The write-ahead file is there before Calendar makes its objects, as at a start of the app. */
    private fun startWithALostFile() {
        loseAllButChanges(ApplicationProvider.getApplicationContext(), CalendarDatabase.FILE_NAME)
        start(words(R.string.calendar_lost_title))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), CalendarDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    // How the tests get there.

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Calendar on Month, and waits until it shows [ready]. The clock of the phone is the 24-hour one of the specification's examples. */
    private fun start(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        use24HourClock()
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(ready)
    }

    /** Month with every kind of row, once the grid has its dots. */
    private fun openMonth() {
        seedMonth()
        start(ready = "November 2026")
        compose.waitFor(rowMatcher("Monday, November 16, ") and hasContentDescription("event", substring = true))
    }

    private fun openUpcoming(ready: String) {
        // Month always shows its name, also with no event today.
        start(ready = "November 2026")
        compose.goTo(R.string.calendar_upcoming)
        compose.waitFor(hasText(words(R.string.calendar_upcoming)) and isHeading())
        compose.waitForText(ready)
    }

    private fun openSettings(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        start(ready)
        compose.openSettings()
    }

    /** Opens the sheet of [title], which today shows. */
    private fun openSheet(title: String) {
        start(ready = title)
        compose.tap(rowMatcher("$title, "))
        compose.waitForText(words(R.string.calendar_edit))
    }

    /** Taps the event [title] of today. At font scale 2.0 the grid alone fills a phone. */
    private fun scrollToAndTap(title: String) {
        val event = rowMatcher("$title, ")
        if (compose.onAllNodes(event).fetchSemanticsNodes().isEmpty()) compose.onNode(hasScrollToNodeAction()).performScrollToNode(event)
        compose.tap(event)
    }

    private fun openAllDates(title: String) {
        openSheet(title)
        compose.tap(R.string.calendar_edit)
        compose.tap(R.string.calendar_all_dates)
        compose.waitForText(words(R.string.calendar_edit_event))
    }

    private fun openNewEvent() {
        start()
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
    }

    private fun openTimeZones() {
        openNewEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.waitForText("GMT+4", substring = true)
    }

    private fun seedDentist() = seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), place = "Main Street 5", reminders = listOf(15)) }

    private fun seedCalendars() = seed {
        newCalendar("Work", CalendarColour.PURPLE)
        newCalendar("Family", CalendarColour.GREEN)
        flipShown(newCalendar("Birthdays of all my friends and colleagues", CalendarColour.ORANGE).id)
    }

    /** Every 2 weeks on Mon and Thu from 14:00 in Berlin, until next November, with a place, a calendar, three reminders and a note. */
    private fun seedFullEvent() = seed {
        newEvent(
            "Standup",
            Timing(timed(TODAY, "14:00", "15:00", zone = "Europe/Berlin"), STANDUP.repeat?.copy(lastDay = TODAY.plusYears(1))),
            newCalendar("Work", CalendarColour.PURPLE),
            place = "Room 2",
            note = "Bring the numbers of the week.\nAsk about the new door.",
            reminders = listOf(0, 15, 1_440),
        )
    }

    /** November 2026 with days of one to five events in several colours, and today with a row of every kind. */
    private fun seedMonth() = seed {
        val work = newCalendar("Work", CalendarColour.PURPLE)
        val family = newCalendar("Family", CalendarColour.ORANGE)
        newEvent("Trip to the mountains with the whole family", allDay(TODAY.minusDays(1), TODAY.plusDays(3)), family)
        newEvent("Night shift", timed(TODAY.minusDays(1), "22:00", "06:00", endDay = TODAY), work)
        newEvent("Standup", STANDUP, work, place = "Room 2")
        newEvent("Dentist", timed(TODAY, "16:30", "17:00"), place = "Main Street 5")
        newEvent("Call Nino", timed(TODAY, "18:00", "18:00"))
        newEvent("Night train", timed(TODAY, "23:10", "07:40", endDay = TODAY.plusDays(1)), family)
        newEvent("Lunch", timed(LocalDate.of(2026, 11, 23), "13:00", "14:00"))
        newEvent("Piano", Timing(timed(LocalDate.of(2026, 11, 6), "17:00", "18:00"), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.FRIDAY))), family)
    }

    companion object {
        private const val THREE_DAYS = 3 * 86_400_000L
        private const val TWO_HOURS = 2 * 3_600_000L

        /** The part that scrolls and holds the words of string [id]: not the navigation rail of a tablet, which has a scroll action too. */
        private fun scrollerWith(id: Int) = hasScrollAction() and hasAnyDescendant(hasText(words(id)))

        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = scrollerWith(R.string.calendar_save)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
