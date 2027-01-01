package app.shkriuss.reminders

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.RemindersAlarms
import app.shkriuss.feature.reminders.Repeat
import app.shkriuss.feature.reminders.Schedule
import app.shkriuss.feature.reminders.Weekdays
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet and dialog of Reminders
 * (docs/apps/reminders/spec.md, "Screens"), in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0,
 * tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user
 * would have, on Monday 16 November 2026 at 09:30, with the 24-hour clock
 * of the spec's examples.
 *
 * A screen that scrolls is captured to its end, in parts, and so is the
 * form. On the phone the form is a sheet over the list. On the tablet it
 * is a pane beside the list. A dialog is captured with the screen dimmed
 * behind it, and a snackbar over the screen, once.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedRemindersApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<RemindersActivity>? = null

    /** Holds a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        scenario?.close()
    }

    // Upcoming.

    @Test
    fun upcomingEmpty() {
        start()
        compose.captureWholeScreen("UpcomingEmpty", config)
    }

    /**
     * A part named to scroll that does not scroll down fails the capture:
     * it does not pass with one image and leave the end of a long screen
     * unchecked. The same screen and image as [upcomingEmpty], so it needs no
     * image of its own.
     */
    @Test
    fun aScrollerThatDoesNotScrollDownFailsTheCapture() {
        start()
        val failure = assertThrows(IllegalStateException::class.java) {
            compose.captureWholeScreen("UpcomingEmpty", config, hasText(words(R.string.reminders_upcoming_empty_title)))
        }
        assertTrue(failure.message.orEmpty().contains("VerticalScrollAxisRange"))
    }

    /**
     * In a window too short for the empty Upcoming at font scale 2.0, its
     * words, scrolled to their end, stay above **Add a reminder**. No
     * screenshot: it checks where the words end.
     */
    @Test
    fun theEmptyUpcomingEndsAboveTheButtonInAShortWindow() {
        RuntimeEnvironment.setQualifiers("+h320dp")
        start()

        val title = words(R.string.reminders_upcoming_empty_title)
        val scroll = hasScrollAction() and hasAnyDescendant(hasText(title))
        if (compose.onAllNodes(scroll).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(scroll).performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, TO_THE_END) }
        }

        val end = compose.onNode(hasText(words(R.string.reminders_upcoming_empty_body)), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val button = compose.onNode(hasContentDescription(words(R.string.reminders_add)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("the end of the words, $end, is under the button, $button", end.bottom <= button.top)
    }

    /** Every kind of row: due now, today, tomorrow, this year, another year, and a title that wraps. */
    @Test
    fun upcomingWithReminders() {
        seedUpcoming()
        start(ready = "Pills")
        compose.captureWholeScreen("UpcomingReminders", config, LIST)
    }

    /** Upcoming right after a Save, with "Reminder set for Mon, Nov 16, 10:00." at the bottom. */
    @Test
    fun upcomingWithTheSnackbarAfterASave() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Pills")
        compose.tap(R.string.reminders_every_day)
        compose.tap(R.string.reminders_save)
        compose.waitForText(words(R.string.reminders_saved, "Mon, Nov 16, 10:00"))
        // The snackbar comes as soon as the reminder is written. The row comes
        // a moment later, when Room tells the list of the change.
        compose.waitFor(hasText("Pills") and hasClickAction())
        compose.waitForGone(hasText(words(R.string.reminders_new_reminder)))
        captureWindows("UpcomingSnackbar")
    }

    /** While notifications cannot show: the line at the top, before the list, with **Allow**. */
    @Test
    fun upcomingWithTheLineAboutNotifications() {
        NotifyTestDevice(ApplicationProvider.getApplicationContext()).allowNotifications(false)
        seedUpcoming()
        start(ready = "Pills")
        compose.waitForText(words(R.string.reminders_line_not_asked))
        compose.captureWholeScreen("UpcomingNotificationsLine", config, LIST)
    }

    /** After a no to Android's question: the line says the reminders are silent, with **Open settings**. */
    @Test
    fun upcomingWithTheLineWhenNotificationsAreOff() {
        NotifyTestDevice(ApplicationProvider.getApplicationContext()).allowNotifications(false)
        testApp.test.notify.permissionAnswered()
        seedUpcoming()
        start(ready = "Pills")
        compose.waitForText(words(R.string.reminders_line_denied))
        compose.captureWholeScreen("UpcomingLineDenied", config, LIST)
    }

    /** With the channel of the reminders turned off in Android's settings: the line says so, with **Open settings**. */
    @Test
    fun upcomingWithTheLineWhenTheChannelIsOff() {
        seedUpcoming()
        NotifyTestDevice(ApplicationProvider.getApplicationContext()).turnOff(RemindersAlarms.CHANNEL)
        start(ready = "Pills")
        compose.waitForText(words(R.string.reminders_line_channel_off))
        compose.captureWholeScreen("UpcomingLineChannelOff", config, LIST)
    }

    /** Upcoming right after Delete in the form, with "Reminder deleted" and **Undo** at the bottom. */
    @Test
    fun upcomingWithTheSnackbarAfterADelete() {
        seedUpcoming()
        start(ready = "Pills")
        compose.tap("Pills")
        compose.waitForText(words(R.string.reminders_edit_reminder))
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.waitForGone(hasText("Pills") and hasClickAction())
        compose.waitForGone(hasText(words(R.string.reminders_edit_reminder)))
        captureWindows("UpcomingDeletedSnackbar")
    }

    /** The question before Android's own, after **Allow**. */
    @Test
    fun theQuestionForNotifications() {
        NotifyTestDevice(ApplicationProvider.getApplicationContext()).allowNotifications(false)
        seedUpcoming()
        start(ready = "Pills")
        compose.tap(R.string.reminders_allow)
        compose.waitForText(words(R.string.reminders_question_text))
        captureWindows("NotificationsQuestion")
    }

    // The reminder form.

    /** A new reminder: Once, today, at the next full hour, with the keyboard on the title. */
    @Test
    fun aNewReminder() {
        seedUpcoming()
        start(ready = "Pills")
        compose.tap(R.string.reminders_add)
        compose.waitForText(words(R.string.reminders_new_reminder))
        compose.captureWholeWindows("NewReminder", config, FORM)
    }

    /**
     * A part named to scroll in the form that the capture cannot go down
     * fails it: it does not pass with one image and leave the end of the
     * form unchecked. The same screen and image as [aNewReminder], so it
     * needs no image of its own.
     */
    @Test
    fun aFormScrollerThatDoesNotScrollDownFailsTheCapture() {
        seedUpcoming()
        start(ready = "Pills")
        compose.tap(R.string.reminders_add)
        compose.waitForText(words(R.string.reminders_new_reminder))
        val failure = assertThrows(IllegalStateException::class.java) {
            compose.captureWholeWindows("NewReminder", config, hasText(words(R.string.reminders_new_reminder)))
        }
        assertTrue(failure.message.orEmpty().contains("not a part that scrolls down"))
    }

    /** "Gym", every Monday, Wednesday and Friday: the days of the week, and on the tablet its row marked. */
    @Test
    fun aReminderOpenToEdit() {
        seedUpcoming()
        start(ready = "Pills")
        compose.tap("Gym")
        compose.waitForText(words(R.string.reminders_edit_reminder))
        compose.captureWholeWindows("EditReminder", config, FORM)
    }

    /** Save with no title and Every week with no day: both say why under them. */
    @Test
    fun theFormWithItsErrors() {
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_every_week)
        compose.onNode(hasContentDescription("Monday") and hasClickAction()).tapAsTalkBack()
        compose.tap(R.string.reminders_save)
        compose.waitForText(words(R.string.reminders_choose_a_day))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** A form opened right after a delete: the snackbar, with **Undo**, shows on its sheet and not under it. Beside the list, it stays there. */
    @Test
    fun theFormWithTheSnackbarAfterADelete() {
        seedUpcoming()
        start(ready = "Pills")
        compose.tap("Pills")
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_deleted))
        compose.waitForGone(hasText("Pills") and hasClickAction())
        compose.tap("Gym")
        compose.waitForText(words(R.string.reminders_edit_reminder))
        // The snackbar moves with the form, in one step.
        compose.waitForText(words(R.string.reminders_deleted))
        captureWindows("FormSnackbar")
    }

    /**
     * Back, a swipe down or a tap outside a form with a change: the
     * question, with the sheet gone. On a tablet the form stands beside the
     * list and nothing there asks. The question can show there only after
     * the window grew, as when a phone unfolds.
     */
    @Test
    fun theQuestionToDiscardChanges() {
        seedUpcoming()
        RuntimeEnvironment.setQualifiers(config.copy(device = ScreenshotConfig.Device.Phone).qualifiers)
        start(ready = "Pills")
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.reminders_discard_question))
        compose.waitForGone(hasText(words(R.string.reminders_new_reminder)))
        if (config.device == ScreenshotConfig.Device.Tablet) {
            RuntimeEnvironment.setQualifiers(config.qualifiers)
            checkNotNull(scenario).recreate()
            compose.waitForText(words(R.string.reminders_new_reminder))
        }
        captureWindows("DiscardChanges")
    }

    /** A save that the database refused: the words above the buttons, and what was typed. */
    @Test
    fun theFormAfterASaveThatFailed() {
        start()
        compose.tap(R.string.reminders_add)
        compose.field(words(R.string.reminders_title)).performTextInput("Call the bank")
        runBlocking {
            testApp.test.database.useWriterConnection {
                it.executeSQL("CREATE TRIGGER refuse BEFORE INSERT ON ${ReminderEntity.TABLE} BEGIN SELECT RAISE(ABORT, 'refused'); END")
            }
        }
        compose.tap(R.string.reminders_save)
        compose.waitForText(words(R.string.reminders_reminder_not_saved))
        compose.captureWholeWindows("FormNotSaved", config, FORM)
    }

    /** The time picker after a time that has passed: "That time has passed.", and it stays open. */
    @Test
    fun theTimePickerRefusesATimeThatHasPassed() {
        start()
        compose.tap(R.string.reminders_add)
        compose.tap(R.string.reminders_time)
        compose.field(words(DesignR.string.shk_hour)).performTextReplacement("09")
        compose.field(words(DesignR.string.shk_minute)).performTextReplacement("15")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText(words(R.string.reminders_time_passed))
        captureWindows("TimePassed")
    }

    /**
     * The date picker of the form. Material's picker marks the real today,
     * which the test's clock does not set, in the month it shows. So it
     * shows a reminder in June 2100, a month that is never today when the
     * tests run, and the image is the same on every day.
     */
    @Test
    fun theDatePicker() {
        seed { addSaved("Open the time capsule", Schedule(Repeat.ONCE, LocalDate.of(2100, 6, 15), 12 * 60)) }
        start(ready = "Open the time capsule")
        compose.tap("Open the time capsule")
        compose.tap(R.string.reminders_date)
        compose.waitFor(hasText(words(DesignR.string.shk_ok)) and hasClickAction())
        captureWindows("DatePicker")
    }

    /** Upcoming while the database cannot be read: "Could not open your reminders." **Add a reminder** stays. */
    @Test
    fun upcomingWhenTheDatabaseCannotBeRead() {
        noReminderCanBeRead()
        start(ready = words(R.string.reminders_could_not_open))
        compose.captureWholeScreen("UpcomingCouldNotOpen", config)
    }

    // Past.

    /** Past while the database cannot be read, with no **Delete all**. */
    @Test
    fun pastWhenTheDatabaseCannotBeRead() {
        noReminderCanBeRead()
        start(ready = words(R.string.reminders_could_not_open))
        compose.tap(R.string.reminders_past)
        compose.waitForText(words(R.string.reminders_could_not_open))
        compose.captureWholeScreen("PastCouldNotOpen", config)
    }

    @Test
    fun pastEmpty() {
        start()
        compose.tap(R.string.reminders_past)
        compose.waitForText(words(R.string.reminders_past_empty_title))
        compose.captureWholeScreen("PastEmpty", config)
    }

    /** Past, newest first, one of them from last year, with Delete all in the top bar. */
    @Test
    fun pastWithReminders() {
        seedPast()
        start()
        compose.tap(R.string.reminders_past)
        compose.waitForText("Dentist")
        compose.captureWholeScreen("PastReminders", config, LIST)
    }

    @Test
    fun theQuestionOfDeleteAll() {
        seedPast()
        start()
        compose.tap(R.string.reminders_past)
        compose.tap(R.string.reminders_delete_all)
        compose.waitForText(words(R.string.reminders_delete_all_question))
        captureWindows("DeleteAllQuestion")
    }

    /** Past right after **Delete all**: empty, with "4 reminders deleted" and **Undo** at the bottom. */
    @Test
    fun pastWithTheSnackbarAfterDeleteAll() {
        seedPast()
        start()
        compose.tap(R.string.reminders_past)
        compose.tap(R.string.reminders_delete_all)
        compose.waitForText(words(R.string.reminders_delete_all_question))
        compose.tap(R.string.reminders_delete)
        compose.waitForText("4 reminders deleted")
        compose.waitForText(words(R.string.reminders_past_empty_title))
        captureWindows("PastDeletedSnackbar")
    }

    /** Past after a **Delete all** that the database refused: the rows stay, with "Could not change your reminders. Try again." and no Undo. */
    @Test
    fun pastWithTheSnackbarAfterARefusedDeleteAll() {
        seedPast()
        start()
        compose.tap(R.string.reminders_past)
        compose.waitForText("Dentist")
        runBlocking {
            testApp.test.database.useWriterConnection {
                it.executeSQL("CREATE TRIGGER refuse BEFORE UPDATE ON ${ReminderEntity.TABLE} BEGIN SELECT RAISE(ABORT, 'refused'); END")
            }
        }
        compose.tap(R.string.reminders_delete_all)
        compose.waitForText(words(R.string.reminders_delete_all_question))
        compose.tap(R.string.reminders_delete)
        compose.waitForText(words(R.string.reminders_could_not_change))
        captureWindows("PastNotChangedSnackbar")
    }

    // Settings, Backup, Security and Licences.

    @Test
    fun settings() {
        openSettings()
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupRemindersApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Reminders has its keys, the row says so, and every section shows. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        openSettings()
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, SETTINGS)
    }

    /**
     * While nobody can tell whether the app lock is on, its row says
     * "Needs repair", as the app lock screen does. The first bytes of the
     * file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Reminders would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        openSettings()
        val fileKey = File(RuntimeEnvironment.getApplication().filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, SETTINGS)
    }

    // Sync.

    @Test
    fun settingsWithSyncOn() {
        syncOn(SyncAppAnswer.Answered(SyncAppState(true, THE_TIME.minusHours(2).toInstant(ZoneOffset.UTC).toEpochMilli(), SyncStop.NONE, 0, false)))
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_synced, "today at 07:30"))
        compose.captureWholeScreen("SettingsSyncOn", config, SETTINGS)
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        syncOn(SyncAppAnswer.NotInstalled, passes = false)
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_install, "Reminders"))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, SETTINGS)
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewRemindersApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForABackup() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        captureWindows("FirstNeedBackup")
    }

    @Test
    fun theProgressDialogWhileABackupIsWritten() {
        pickerDocuments()
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        openSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_writing))
        captureWindows("BackupWriting")
    }

    @Test
    fun theDialogWhenABackupIsWrittenAndChecked() {
        pickerDocuments()
        seedUpcoming()
        openSettings(ready = "Pills")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_written_title))
        captureWindows("BackupWritten")
    }

    @Test
    fun theQuestionBeforeARestore() {
        pickerDocuments()
        seedUpcoming()
        val backup = writeABackup()
        openSettings(ready = "Pills")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        captureWindows("RestoreQuestion")
    }

    @Test
    fun theDialogWhenABackupIsRestored() {
        pickerDocuments()
        seedUpcoming()
        val backup = writeABackup()
        openSettings(ready = "Pills")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        captureWindows("BackupRestored")
    }

    @Test
    fun theAnswerForAFileThatIsNoBackup() {
        pickerDocuments()
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))
        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        captureWindows("RestoreNotABackup")
    }

    @Test
    fun licences() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Reminders"))
        compose.captureWholeScreen("Licences", config, LIST)
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
    }

    // The damaged file.

    /** The question in place of every screen, while `reminders.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.reminders_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.reminders_damaged_start_empty))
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

    /** The question on a phone that lost `reminders.db`, but not its write-ahead file. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.reminders_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), RemindersDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where nothing of `reminders.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.reminders_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The file is lost before Reminders makes its objects, as at a start of the app. */
    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), RemindersDatabase.FILE_NAME)
        start(words(R.string.reminders_lost_title))
    }

    /** The write-ahead file is there before Reminders makes its objects, as at a start of the app. */
    private fun startWithALostFile() {
        loseAllButChanges(ApplicationProvider.getApplicationContext(), RemindersDatabase.FILE_NAME)
        start(words(R.string.reminders_lost_title))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), RemindersDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    /** Starts Reminders, waits until Upcoming shows [ready], and opens Settings, with all of its sections. */
    private fun openSettings(ready: String = words(R.string.reminders_upcoming_empty_title)) {
        start(ready)
        compose.tap(R.string.reminders_settings)
        compose.waitForSettings()
    }

    /** Taps the row [row] of Settings and picks [document] in the file picker that Reminders opens with [action]. */
    private fun pick(row: Int, action: String, document: Uri) {
        compose.tap(row)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == action }
        compose.theOpenedScreenCloses(shown, picked = document)
    }

    /** Every window once, as they are: a sheet, a dialog or a snackbar over the screen. Roborazzi marks this as experimental. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** The reminders cannot be read from now on, as when the database cannot. */
    private fun noReminderCanBeRead() = testApp.test.database.rename("${ReminderEntity.TABLE} RENAME TO reminder_away")

    /** Starts Reminders on Upcoming, and waits until it shows [ready]: a row, or the line for none. */
    private fun start(ready: String = words(R.string.reminders_upcoming_empty_title)) {
        use24HourClock()
        scenario = ActivityScenario.launch(RemindersActivity::class.java)
        compose.waitForText(ready)
    }

    /** Sync is on in Reminders, and the Sync app [passes] the check and answers [answer]. */
    private fun syncOn(answer: SyncAppAnswer, passes: Boolean = true) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = passes
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    /** The reminders of the spec's examples, and three more, so that every kind of row shows. */
    private fun seedUpcoming() = seed {
        addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 9 * 60), savedAt = TODAY.atTime(8, 0))
        addSaved("Pills", Schedule(Repeat.DAILY, TODAY.minusDays(1), 9 * 60))
        addSaved("Gym", Schedule(Repeat.WEEKLY, TODAY, 18 * 60 + 30, Weekdays.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)))
        addSaved("Rent", Schedule(Repeat.MONTHLY, LocalDate.of(2026, 10, 31), 10 * 60))
        addSaved("Take the winter tyres to the garage before the first snow", Schedule(Repeat.ONCE, LocalDate.of(2026, 11, 20), 17 * 60))
        addSaved("Mum's birthday", Schedule(Repeat.YEARLY, LocalDate.of(2027, 2, 2), 8 * 60))
    }

    /** One-time reminders saved after their time, so they are past: one today, two before, one last year. */
    private fun seedPast() = seed {
        addSaved("Renew the passport", Schedule(Repeat.ONCE, LocalDate.of(2025, 12, 1), 11 * 60))
        addSaved("Parcel at the post office", Schedule(Repeat.ONCE, LocalDate.of(2026, 10, 2), 15 * 60 + 30))
        addSaved("Dentist", Schedule(Repeat.ONCE, LocalDate.of(2026, 11, 13), 10 * 60))
        addSaved("Call the bank", Schedule(Repeat.ONCE, TODAY, 8 * 60))
    }

    companion object {
        private const val THREE_DAYS = 3 * 86_400_000L

        /** The day the tests start on: Monday 16 November 2026. */
        private val TODAY: LocalDate = THE_TIME.toLocalDate()

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.reminders_version)))

        /** The form, in its sheet or in its pane: the part that scrolls and holds the repeats. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.reminders_repeat)))

        /**
         * The list of Upcoming, of Past or of the parts of Licences: the
         * part that scrolls and is a list. On a tablet the navigation rail
         * beside it has a scroll action too, and is not a list.
         */
        private val LIST = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}

/** More than any state scrolls: a scroll by this goes to its end. */
private const val TO_THE_END = 100_000f
