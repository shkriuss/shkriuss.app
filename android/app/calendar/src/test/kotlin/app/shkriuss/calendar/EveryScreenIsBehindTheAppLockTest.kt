package app.shkriuss.calendar

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.EventEdit
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.Timing
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every screen of Calendar is behind the app lock
 * (docs/architecture/security-screens.md, "Every screen is behind the
 * gate"), and so is every sheet and dialog.
 *
 * - With the app lock on and the app locked, it starts every activity of
 *   Calendar's merged manifest, except the screens of core/security, and
 *   fails unless each shows the lock screen and nothing of its own.
 * - With the app lock on and the app open, it opens each sheet and dialog
 *   of Calendar, turns the screen off so that the app locks, and fails
 *   unless only the lock screen shows, in every window. These are the event
 *   sheet with its question; the form, new, to edit and of one date, with
 *   its pickers, its lists to choose from, the time zone dialog and its two
 *   questions; the calendar dialog with its question; the question for
 *   notifications; the dialogs of a backup and a restore; and the
 *   questions about a damaged file.
 *
 * One dialog is not here: the one for the moment the recovery key is first
 * needed. The app lock needs the recovery key, so that dialog never shows
 * while the lock is on. core/security checks it, drawn inside a gate
 * (`FirstNeedBehindTheAppLockTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    /** Calendar as the test that runs now started it, for the answer of a file picker. */
    private var shown: ActivityScenario<CalendarActivity>? = null

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun letTheWorkEnd() {
        held.countDown()
        TestDocuments.onOpen = {}
    }

    @Test
    fun everyScreenShowsTheLockScreenAndNothingOfItsOwn() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("The launcher screen is among those of the merged manifest: $checked", CalendarActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theEventSheetGoesWhenTheAppLocks() {
        seedStandup()
        openThenLock(ready = "Standup") { openSheet() }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionWhichDatesGoesWhenTheAppLocks() {
        seedStandup()
        openThenLock(ready = "Standup") {
            openSheet()
            compose.tap(R.string.calendar_delete)
            compose.waitForText(words(R.string.calendar_all_dates_delete))
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theFormOfANewEventGoesWhenTheAppLocks() = openThenLock { newEvent() }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theFormOfOneDateGoesWhenTheAppLocks() {
        seedStandup()
        openThenLock(ready = "Standup") {
            openSheet()
            compose.tap(R.string.calendar_edit)
            compose.tap("Only Mon, Nov 16")
            compose.waitForText("Edit Mon, Nov 16")
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theDatePickerOfTheFormGoesWhenTheAppLocks() = openThenLock {
        newEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_start_date)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theTimePickerOfTheFormGoesWhenTheAppLocks() = openThenLock {
        newEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_end_time)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theListOfRemindersGoesWhenTheAppLocks() = openThenLock {
        newEvent()
        compose.tap(R.string.calendar_add_reminder)
        compose.waitForText("30 minutes before")
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theListOfCalendarsGoesWhenTheAppLocks() {
        seed { newCalendar("Work") }
        openThenLock {
            newEvent()
            compose.tap(rowMatcher("${words(R.string.calendar_calendar)}, "))
            compose.waitForText("Work")
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theTimeZoneDialogGoesWhenTheAppLocks() = openThenLock {
        newEvent()
        compose.tap(rowMatcher("${words(R.string.calendar_time_zone)}, "))
        compose.waitForText(words(R.string.calendar_search_time_zones))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionDiscardGoesWhenTheAppLocks() = openThenLock {
        newEvent()
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        compose.tap(R.string.calendar_cancel)
        compose.waitForText(words(R.string.calendar_discard_question))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionAboutLeftOutDatesGoesWhenTheAppLocks() {
        val id = seedStandup()
        seed { changeDate(id, TODAY.plusDays(3), EventEdit(wasAllDay = false, title = "Long standup")) }
        openThenLock(ready = "Standup") {
            openSheet()
            compose.tap(R.string.calendar_edit)
            compose.tap(R.string.calendar_all_dates)
            compose.tap(readsAs("Thursday"))
            compose.tap(R.string.calendar_save)
            compose.waitForText(words(R.string.calendar_left_out_question))
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theDialogOfANewCalendarGoesWhenTheAppLocks() = openThenLock {
        compose.goTo(R.string.calendar_settings)
        compose.tap(R.string.calendar_new_calendar)
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionOfDeleteCalendarGoesWhenTheAppLocks() {
        seed { newCalendar("Work") }
        openThenLock {
            compose.goTo(R.string.calendar_settings)
            compose.tap(rowMatcher("Work"))
            compose.tap(R.string.calendar_delete)
            compose.waitForText(words(R.string.calendar_delete_calendar_none))
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theProgressDialogOfABackupGoesWhenTheAppLocks() {
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            compose.openSettings()
            compose.makeABackup(checkNotNull(shown))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theDialogBackupWrittenGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.makeABackup(checkNotNull(shown))
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionBeforeARestoreGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), writeABackup())
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theDialogBackupRestoredGoesWhenTheAppLocks() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), writeABackup())
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theAnswerForAFileThatCalendarDoesNotTakeGoesWhenTheAppLocks() = openThenLock {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), TestDocuments.uri("photo.jpg"))
        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun licencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) { compose.openLicences() }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun anOpenNoticeOfLicencesGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        compose.openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionForNotificationsGoesWhenTheAppLocks() {
        NotifyTestDevice(ApplicationProvider.getApplicationContext()).allowNotifications(false)
        seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(15)) }
        openThenLock(ready = "Dentist") {
            compose.tap(R.string.calendar_allow)
            compose.waitForText(words(R.string.calendar_question_text))
        }
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), CalendarDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.goTo(R.string.calendar_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    private fun seedStandup(): String = seed { newEvent("Standup", STANDUP) }

    private fun openSheet() {
        compose.tap(rowMatcher("Standup, "))
        compose.waitForText(words(R.string.calendar_edit))
    }

    private fun newEvent() {
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
    }

    /**
     * Starts Calendar with the app open, waits until Month shows [ready],
     * does [open], checks that something opened in a window of its own,
     * turns the screen off so that the app locks, and checks that only the
     * lock screen shows. [inAWindowOfItsOwn] is false for Licences, which
     * Calendar shows in place of Settings: it opens no window.
     */
    private fun openThenLock(ready: String = words(R.string.calendar_nothing_on_this_day), inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        use24HourClock()
        ActivityScenario.launch(CalendarActivity::class.java).use {
            shown = it
            compose.waitForText(ready)
            val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            open()
            compose.waitForIdle()
            val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
            if (inAWindowOfItsOwn) assertTrue("A sheet or a dialog opened in a window of its own", windows > windowsBefore)

            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()

            AppLockCheck.checkLockedNow(compose, CalendarActivity::class.java.name)
        }
    }
}
