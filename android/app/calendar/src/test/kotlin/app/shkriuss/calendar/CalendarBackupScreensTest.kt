package app.shkriuss.calendar

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarRepository
import app.shkriuss.feature.calendar.DateDelete
import app.shkriuss.feature.calendar.EventEdit
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.NewEvent
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.Saved
import app.shkriuss.feature.calendar.Timing
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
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
 * The section Backup of Settings, a backup and a restore
 * (docs/apps/calendar/spec.md, "Backup contents", and Water's, "Backup and
 * restore screens" and "The recovery key when first needed"), with the real
 * activity on a phone, on Monday 16 November 2026 at 09:30.
 *
 * Robolectric shows no file picker and no screen of core/security. The test
 * reads which screen Calendar opened, and closes it as the user would: with
 * the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<CalendarActivity>

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        testApp.test.work.open()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    private fun start(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        use24HourClock()
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(ready)
    }

    private fun openSettings(ready: String = words(R.string.calendar_nothing_on_this_day)) {
        start(ready)
        compose.openSettings()
    }

    /** A tap closes every screen of Calendar and starts it anew (`CalendarApp`). */
    private fun tapTheReminderOf(id: String) {
        scenario.close()
        scenario = ActivityScenario.launch(
            Intent(testApp as Application, CalendarActivity::class.java).setIdentifier(id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Calendar opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    // The section.

    @Test
    fun withARecoveryKeyTheTwoRowsStandWithoutANote() {
        openSettings()

        listOf(BackupR.string.backup_make_backup, BackupR.string.backup_restore_backup)
            .forEach { compose.onNode(hasText(words(it)) and hasClickAction()).assertExists() }
        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
    }

    @Test
    @Config(application = NewCalendarApp::class)
    fun withoutARecoveryKeyTheNoteSaysWhenItIsSetUp() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_no_key))).assertExists()
    }

    /** Else a row would say "Not set up" for a moment, in an app that has its recovery key. */
    @Test
    fun backupSyncAndSecurityShowOnlyOnceTheKeysWereRead() {
        testApp.test.work.close()
        start()
        compose.goTo(R.string.calendar_settings)
        compose.waitForText(words(R.string.calendar_orthodox_feasts))
        assertNotShown(words(BackupR.string.backup_section))
        assertNotShown(words(SyncR.string.appsync_section))
        assertNotShown(words(SecurityR.string.sec_settings_section))

        testApp.test.work.open()

        compose.waitForTheKeys()
        compose.onNode(hasContentDescription("Recovery key, Set up")).assertExists()
        val tops = listOf(BackupR.string.backup_section, SyncR.string.appsync_section, SecurityR.string.sec_settings_section)
            .map { compose.onNode(hasText(words(it)) and isHeading()).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("in the order of the specification", tops.sorted(), tops)
    }

    // A backup.

    @Test
    fun aBackupGoesToTheFilePickerWithTheSuggestedNameAndSaysHowManyEventsItHolds() {
        seed {
            newEvent("Dentist", timed(TODAY, "14:00", "15:00"), newCalendar("Work"))
            newEvent("Standup", STANDUP)
            deleteEvent(newEvent("Lunch", allDay(TODAY)))
        }
        openSettings(ready = "Dentist")

        val picker = compose.makeABackup(scenario)

        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitForText(words(BackupR.string.backup_written_title))
        compose.onNode(hasText("The backup is written and checked. It holds 2 events.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun aWipeThatTheStorageRefusesSaysThatNoBackupWasMade() {
        seed { deleteEvent(newEvent("Dentist", allDay(TODAY))) }
        openSettings()
        refuseWritesTo("event")

        compose.makeABackup(scenario)

        compose.waitForText(words(BackupR.string.backup_not_written_title))
        compose.onNode(hasText("Calendar could not finish deleting some events first. Try again.", substring = true)).assertExists()
        assertEquals("no file was written", 0L, TestDocuments.file(BACKUP_NAME).length())
    }

    @Test
    fun leavingTheFilePickerWritesNothingAndShowsNothing() {
        openSettings()

        compose.makeABackup(scenario, to = null)

        assertNotShown(words(BackupR.string.backup_writing))
        assertNotShown(words(BackupR.string.backup_written_title))
        assertEquals(0L, TestDocuments.file(BACKUP_NAME).length())
    }

    /**
     * The event of the tap waits for **OK**: over the dialog, its **Delete** would change what the backup reads. Then its sheet
     * opens as the event is by then.
     */
    @Test
    fun anEventTappedWhileABackupIsWrittenOpensOnceItsDialogIsClosed() {
        // Its reminder came at 09:00, half an hour ago.
        val dentist = seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(5 * 60)) }
        openSettings(ready = "Dentist")
        val answers = CountDownLatch(1)
        TestDocuments.onOpen = { mode -> if (mode == "wt") check(answers.await(60, TimeUnit.SECONDS)) { "The test never goes on" } }
        try {
            compose.makeABackup(scenario)
            compose.waitForText(words(BackupR.string.backup_writing))

            tapTheReminderOf(dentist)

            compose.waitForText(words(BackupR.string.backup_writing))
            val yesterday = Timing(timed(TODAY.minusDays(1), "14:00", "15:00"), repeat = null)
            seed { changeEvent(dentist, EventEdit(wasAllDay = false, title = "Doctor", timing = yesterday)) }
            compose.waitForIdle()
            assertNotShown(words(R.string.calendar_edit))
        } finally {
            answers.countDown()
        }
        compose.waitForText("The backup is written and checked. It holds 1 event.")
        assertNotShown(words(R.string.calendar_edit))
        compose.tap(BackupR.string.backup_ok)
        compose.waitForText(words(R.string.calendar_edit))
        compose.waitFor(hasText("Doctor") and isHeading())
        compose.waitForText("Sun, Nov 15, 2026, 14:00 – 15:00")
        compose.waitFor(rowMatcher("Sunday, November 15") and isSelected())
    }

    // A restore.

    @Test
    fun aRestoreAsksFirstAndThenTodayShowsTheEventsAndTheirAlarmsAreSet() {
        seed { newEvent("Lunch", allDay(TODAY)) }
        val backup = writeABackupOfAnotherPhone {
            addEvent(NewEvent(MY_CALENDAR, "Dentist", "", "", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(15)))
            addEvent(NewEvent(MY_CALENDAR, "Standup", "", "", STANDUP, reminders = emptyList()))
        }
        testApp.test.syncApp.passes = true
        runBlocking { testApp.test.services.sync.setOn(true) }
        openSettings(ready = "Lunch")
        val pokesBefore = testApp.test.syncApp.pokes.get()

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The date is in the phone's format; the phone of the test is set to American English.
        val question = "Made on November 16, 2026, 09:30. It holds 2 events. A restore cannot undo a deletion or an edit you made after the backup."
        compose.onNode(hasText(question)).assertExists()
        assertEquals("nothing is taken before the answer", listOf("Lunch"), storedTitles())
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.tap(BackupR.string.backup_ok)

        assertEquals(setOf("Lunch", "Dentist", "Standup"), storedTitles().toSet())
        compose.waitUntil(5_000) { testApp.test.syncApp.pokes.get() > pokesBefore }
        assertEquals(
            "a quarter of an hour before the dentist",
            listOf(LocalDateTime.of(2026, 11, 16, 13, 45)),
            NotifyTestDevice(ApplicationProvider.getApplicationContext()).waitingAlarms()
                .map { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), testApp.test.zone) },
        )
        compose.goTo(R.string.calendar_month)
        listOf("Lunch", "Dentist", "Standup").forEach { compose.waitFor(rowMatcher("$it, ")) }
    }

    /**
     * The user taps the reminder of Thursday's "Standup" at the question, and restores a backup of the same event, which was added
     * the same way on another phone and edited there with [edit] since. Ends after **OK**.
     */
    private fun tapOnThursdayAndRestore(edit: suspend CalendarRepository.(id: String) -> Unit) {
        val id = standupOnScreen(NotifyTestDevice(testApp as Application).also { it.allowNotifications(true) })
        val backup = writeABackupOfAnotherPhone(ids = TestIdSource()) {
            addEvent(NewEvent(MY_CALENDAR, "Standup", "", "", STANDUP, reminders = listOf(1_440)))
            edit(id)
        }
        openSettings()
        compose.pickABackup(scenario, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))

        tapTheReminderOf(id)

        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        assertNotShown(words(R.string.calendar_edit))
        compose.tap(BackupR.string.backup_ok)
    }

    @Test
    fun aDateTappedBeforeARestoreOpensAfterItAlsoWhenItRemindsAnew() {
        tapOnThursdayAndRestore { assertEquals(Saved.Stored, changeEvent(it, EventEdit(wasAllDay = false, title = "Daily", reminders = listOf(15)))) }

        compose.waitForText(words(R.string.calendar_edit))
        compose.waitFor(hasText("Daily") and isHeading())
        compose.waitForText("Thu, Nov 19, 2026, 14:00 – 15:00")
        compose.waitFor(rowMatcher("Thursday, November 19") and isSelected())
    }

    /** No other date opens in its place: a quick **Delete** there would take the wrong one. */
    @Test
    fun aTappedDateThatTheRestoreDeletesLeavesMonthOnToday() {
        tapOnThursdayAndRestore { assertTrue(deleteDate(it, TODAY.plusDays(3)) is DateDelete.Deleted) }

        compose.waitFor(rowMatcher("Wednesday, November 18") and isSelected())
        // The sheet would open from another thread. Once Upcoming has read all events, that would be over.
        compose.goTo(R.string.calendar_upcoming)
        compose.waitFor(rowMatcher("Standup, "))
        assertNotShown(words(R.string.calendar_edit))
    }

    @Test
    fun cancelAtTheQuestionRestoresNothing() {
        val backup = writeABackupOfAnotherPhone { addEvent(NewEvent(MY_CALENDAR, "Dentist", "", "", STANDUP, reminders = emptyList())) }
        openSettings()

        compose.pickABackup(scenario, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(hasText("It holds 1 event.", substring = true)).assertExists()
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        assertEquals(emptyList<String>(), storedTitles())
    }

    @Test
    fun aBackupOfANewerVersionOfCalendarIsNamedAndNothingChanges() {
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        openSettings()

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Calendar"))
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_newer_title, "Calendar"))
    }

    // Sync.

    @Test
    fun theSwitchTurnsSyncOnAndOff() {
        testApp.test.syncApp.passes = true
        testApp.test.syncApp.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SyncR.string.appsync_not_synced))
        assertTrue(syncIsOn())
        assertEquals("turning it on pokes", 1, testApp.test.syncApp.pokes.get())
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(5_000) { !syncIsOn() }
    }

    /** On the way back from the Sync app, and from Android's settings, Settings asks it again. */
    @Test
    fun theSectionAsksTheSyncAppAgainWhenCalendarComesBack() {
        openSettings()
        assertNotShown(words(SyncR.string.appsync_open_sync))
        testApp.test.syncApp.passes = true
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForText(words(SyncR.string.appsync_open_sync))
    }

    private fun syncIsOn(): Boolean = runBlocking { testApp.test.services.sync.now(withLine = false) }?.isOn == true

    // The recovery key when first needed.

    @Test
    @Config(application = NewCalendarApp::class)
    fun aBackupWithoutARecoveryKeyAsksForItAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_backup_text))
        assertNull("nothing opens before the user chooses", scenario.openedForResult())
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitFor(hasContentDescription("Recovery key, Set up"))
        assertNotShown(words(BackupR.string.backup_note_no_key))
    }

    @Test
    @Config(application = NewCalendarApp::class)
    fun aRestoreWithoutARecoveryKeyAsksForItsWordsAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_enter_title))
        compose.tap(words(SecurityR.string.sec_first_need_enter))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }

    @Test
    @Config(application = NewCalendarApp::class)
    fun syncWithoutARecoveryKeyAsksForItAndIsThenOn() {
        openSettings()

        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        assertEquals("not on before the key is there", 0, testApp.test.syncApp.pokes.get())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForText(words(SyncR.string.appsync_install, "Calendar"))
        assertTrue(syncIsOn())
    }

    @Test
    @Config(application = StoppedSetupCalendarApp::class)
    fun afterASetupThatStoppedTheNoteSaysSoAndABackupOffersToFinishIt() {
        openSettings()
        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))

        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }
}
