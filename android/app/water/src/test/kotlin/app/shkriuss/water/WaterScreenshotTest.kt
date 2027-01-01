package app.shkriuss.water

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.water.R
import app.shkriuss.feature.water.SettingsRules
import app.shkriuss.feature.water.WaterReminders
import app.shkriuss.feature.water.WaterServices
import app.shkriuss.feature.water.WaterUnit
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import app.shkriuss.feature.water.data.WaterDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.io.FileNotFoundException
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Screenshots of every screen, sheet and dialog of Water
 * (docs/apps/water/spec.md, "Every screen", point 6), in the four
 * standard configurations: phone light at font scale 1.0, phone dark at
 * 2.0, tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user
 * would have, on Friday 13 November 2026 at 14:05, with the 24-hour clock
 * of the spec's examples.
 *
 * A screen that scrolls is captured to its end, in parts. A sheet or a
 * dialog is captured with the screen dimmed behind it. On the tablet,
 * Today and History show two panes. The reminder line of Today has one
 * screenshot for each of its six states, and a backup and a restore one
 * for each of their dialogs.
 *
 * Two dialogs have none: "No backup was made" and the answer "No keys" of
 * a restore. Each needs keys that exist but cannot be used now, as on a
 * locked phone, and the app classes of the tests cannot make that. The
 * user guide lists them under its known problems.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedWaterApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaterScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<WaterActivity>? = null

    /** Holds a backup that is being written, so that its progress dialog stays for the screenshot. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        scenario?.close()
    }

    // Today.

    @Test
    fun todayEmpty() {
        start()
        compose.waitForText(words(R.string.water_no_drinks_today))
        compose.captureWholeScreen("TodayEmpty", config)
    }

    /**
     * A part named to scroll that does not scroll down fails the capture:
     * it does not pass with one image and leave the end of a long screen
     * unchecked. The same screen and image as [todayEmpty], so it needs no
     * image of its own.
     */
    @Test
    fun aScrollerThatDoesNotScrollDownFailsTheCapture() {
        start()
        compose.waitForText(words(R.string.water_no_drinks_today))
        val failure = assertThrows(IllegalStateException::class.java) {
            compose.captureWholeScreen("TodayEmpty", config, hasText(words(R.string.water_no_drinks_today)))
        }
        assertTrue(failure.message.orEmpty().contains("VerticalScrollAxisRange"))
    }

    @Test
    fun todayWithDrinks() {
        seed {
            addDrink(THE_DAY, 8 * 60 + 10, 300)
            addDrink(THE_DAY, 10 * 60 + 20, 250)
            addDrink(THE_DAY, 12 * 60 + 40, 500)
        }
        start()
        compose.waitForText("12:40", substring = true)
        compose.captureWholeScreen("TodayDrinks", config)
    }

    /**
     * Today right after a tap on "+250 ml": the snackbar "Added 250 ml"
     * with Undo, at the bottom of the screen. The tap is TalkBack's, so no
     * ripple is left on the button. One image: the snackbar stays at the
     * bottom while the screen scrolls, and the whole screen is in
     * TodayDrinks.
     */
    @Test
    fun todayWithTheSnackbarAfterAQuickAmount() {
        seed {
            addDrink(THE_DAY, 8 * 60 + 10, 300)
            addDrink(THE_DAY, 10 * 60 + 20, 250)
            addDrink(THE_DAY, 12 * 60 + 40, 500)
        }
        start()
        compose.waitForText("12:40", substring = true)
        compose.onNode(hasContentDescription("Add 250 millilitres")).tapAsTalkBack()
        compose.waitForText(words(R.string.water_added, "250 ml"))
        compose.waitForText(words(DesignR.string.shk_undo))
        // The snackbar comes as soon as the drink is written. The list and the
        // total come a moment later, when Room tells the screen of the change.
        compose.waitForText("14:05 · 250 ml")
        captureWindows("TodaySnackbar")
    }

    @Test
    fun todayGoalReached() {
        seed {
            addDrink(THE_DAY, 7 * 60 + 30, 800)
            addDrink(THE_DAY, 11 * 60, 700)
            addDrink(THE_DAY, 13 * 60 + 50, 600)
        }
        start()
        compose.waitForText("13:50", substring = true)
        compose.captureWholeScreen("TodayGoalReached", config)
    }

    @Test
    fun todayInFluidOunces() {
        seed {
            changeSettings { SettingsRules.withUnit(it, WaterUnit.US_FLUID_OUNCES) }
            addDrink(THE_DAY, 9 * 60, 237)
            addDrink(THE_DAY, 12 * 60 + 15, 355)
        }
        start()
        compose.waitForText("12 fl oz", substring = true)
        compose.captureWholeScreen("TodayFluidOunces", config)
    }

    @Test
    fun addADrink() {
        start()
        compose.waitForText(words(R.string.water_no_drinks_today))
        compose.tap(R.string.water_other_amount)
        compose.waitForText(words(R.string.water_add_drink))
        captureWindows("AddDrink")
    }

    @Test
    fun editADrinkWithBothErrors() {
        seed { addDrink(THE_DAY, 9 * 60 + 30, 250) }
        start()
        compose.waitForText("09:30", substring = true)
        compose.tap("09:30", substring = true)
        compose.waitForText(words(R.string.water_edit_drink))
        field(R.string.water_amount).performTextReplacement("4000")
        compose.tap(R.string.water_time)
        field(DesignR.string.shk_hour).performTextReplacement("15")
        field(DesignR.string.shk_minute).performTextReplacement("30")
        compose.tap(DesignR.string.shk_ok)
        compose.tap(R.string.water_save)
        compose.waitForText(words(R.string.water_time_not_yet))
        captureWindows("EditDrinkErrors")
    }

    /** The time picker of the sheet "Add a drink", over the sheet, at the time of now. */
    @Test
    fun theTimePickerOfTheSheet() {
        start()
        compose.waitForText(words(R.string.water_no_drinks_today))
        compose.tap(R.string.water_other_amount)
        compose.waitForText(words(R.string.water_add_drink))
        compose.tap(R.string.water_time)
        compose.waitFor(hasText(words(DesignR.string.shk_hour)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        captureWindows("AddDrinkTime")
    }

    /** A Save that the database refuses, as on a full disk: the sheet comes back with what was typed, and says so. */
    @Test
    fun addADrinkThatCannotBeSaved() {
        start()
        compose.tap(R.string.water_other_amount)
        compose.waitForText(words(R.string.water_add_drink))
        field(R.string.water_amount).performTextReplacement("330")
        refuseWritesTo(IntakeEntity.TABLE)
        compose.tap(R.string.water_save)
        compose.waitForText(words(R.string.water_drink_not_saved))
        // The field keeps the focus only if the sheet comes back before it has slid down. The image always has it.
        field(R.string.water_amount).performSemanticsAction(SemanticsActions.RequestFocus)
        captureWindows("AddDrinkNotSaved")
    }

    /** The sheet "Edit drink" that opens right after a quick amount: the snackbar with Undo in the sheet, under the buttons. */
    @Test
    fun editADrinkWithTheSnackbarAfterAQuickAmount() {
        seed { addDrink(THE_DAY, 9 * 60 + 30, 300) }
        start()
        compose.waitForText("09:30", substring = true)
        compose.onNode(hasContentDescription("Add 250 millilitres")).tapAsTalkBack()
        compose.waitForText(words(R.string.water_added, "250 ml"))
        compose.waitForText("14:05 · 250 ml")
        compose.tap("09:30", substring = true)
        compose.waitForText(words(R.string.water_edit_drink))
        // The snackbar moves with the sheet, in one step.
        compose.waitForText(words(R.string.water_added, "250 ml"))
        captureWindows("EditDrinkSnackbar")
    }

    /** A quick amount that the database refuses: nothing is added, and the snackbar says so, with no Undo. */
    @Test
    fun todayWhenAQuickAmountCannotBeSaved() {
        seed { addDrink(THE_DAY, 8 * 60 + 10, 300) }
        start()
        compose.waitForText("08:10", substring = true)
        refuseWritesTo(IntakeEntity.TABLE)
        compose.onNode(hasContentDescription("Add 250 millilitres")).tapAsTalkBack()
        compose.waitForText(words(R.string.water_could_not_change))
        captureWindows("TodayCouldNotChange")
    }

    /** Today while the database cannot be read: "Could not open your drinks." in place of all of it. */
    @Test
    fun todayWhenTheDatabaseCannotBeRead() {
        noGoalsCanBeRead()
        start(ready = words(R.string.water_could_not_open))
        compose.captureWholeScreen("TodayCouldNotOpen", config)
    }

    // History.

    /** History while the database cannot be read. On the tablet, beside "Choose a day." */
    @Test
    fun historyWhenTheDatabaseCannotBeRead() {
        noGoalsCanBeRead()
        start(ready = words(R.string.water_could_not_open))
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_could_not_open))
        compose.captureWholeScreen("HistoryCouldNotOpen", config)
    }

    /** An open day when the database can no longer be read: its date stays in the top bar. On the tablet, both panes say so. */
    @Test
    fun anOpenDayWhenTheDatabaseCannotBeRead() {
        seedAWeek()
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_yesterday))
        compose.tap(words(R.string.water_yesterday))
        compose.waitForText("Thursday, November 12, 2026")
        // The date shows before the drinks of the day do.
        compose.waitForText(words(R.string.water_add_drink))
        testApp.test.database.refuseReadsOfShown(IntakeEntity.TABLE)
        testApp.test.database.writeTo(IntakeEntity.TABLE)
        compose.waitForGone(hasText(words(R.string.water_add_drink)))
        compose.waitForGone(hasText(words(R.string.water_goal_reached)))
        val panes = if (config.device == ScreenshotConfig.Device.Tablet) 2 else 1
        compose.waitUntil(5_000L) {
            compose.onAllNodes(hasText(words(R.string.water_could_not_open))).fetchSemanticsNodes().size == panes
        }
        compose.captureWholeScreen("DayCouldNotOpen", config)
    }

    @Test
    fun historyEmpty() {
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_history_empty_title))
        compose.captureWholeScreen("HistoryEmpty", config)
    }

    @Test
    fun historyWithDays() {
        seedAWeek()
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_yesterday))
        compose.captureWholeScreen("HistoryDays", config)
    }

    @Test
    fun aDayOpen() {
        seedAWeek()
        start()
        compose.tap(R.string.water_history)
        compose.waitForText(words(R.string.water_yesterday))
        compose.tap(words(R.string.water_yesterday))
        compose.waitForText("Thursday, November 12, 2026")
        // The title shows at once, and the rest once that day's drinks are read.
        compose.waitForText(words(R.string.water_add_drink))
        compose.captureWholeScreen("DayOpen", config)
    }

    // Settings.

    @Test
    fun settings() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    /** Settings while the database cannot be read: "Could not open your drinks." in place of Drinking and Reminders. */
    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        noGoalsCanBeRead()
        start(ready = words(R.string.water_could_not_open))
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    /** A setting that the database refuses keeps its old value, and the snackbar says so. */
    @Test
    fun settingsWhenAChangeCannotBeSaved() {
        openSetting(R.string.water_every)
        compose.tap(R.string.water_every_30)
        refuseWritesTo(SettingsEntity.TABLE)
        compose.tap(R.string.water_save)
        compose.waitForText(words(R.string.water_setting_not_saved))
        captureWindows("SettingsNotSaved")
    }

    @Test
    fun settingsWhenNoReminderFits() {
        seed { changeSettings { it.copy(intervalMinutes = 180, fromMinute = 21 * 60) } }
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_no_reminder_fits))
        compose.captureWholeScreen("SettingsNoReminderFits", config, SETTINGS)
    }

    // Reminders: the reminder line of Today in each of its six states, Settings with reminders on, and the question.

    @Test
    fun todayWithTheNextReminder() {
        seed {
            changeSettings { it.copy(remindersOn = true) }
            addDrink(THE_DAY, 10 * 60 + 20, 250)
            addDrink(THE_DAY, 13 * 60 + 50, 500)
        }
        start()
        compose.waitForText("Next reminder at 14:50")
        compose.captureWholeScreen("TodayReminderNext", config)
    }

    @Test
    fun todayWhenTheGoalIsReachedWithRemindersOn() {
        seed {
            changeSettings { it.copy(remindersOn = true) }
            addDrink(THE_DAY, 9 * 60, 1_200)
            addDrink(THE_DAY, 13 * 60 + 30, 900)
        }
        start()
        compose.waitForText(words(R.string.water_reminder_goal_reached))
        compose.captureWholeScreen("TodayReminderGoalReached", config)
    }

    @Test
    fun todayWithNoMoreRemindersToday() {
        seed { changeSettings { it.copy(remindersOn = true, untilMinute = 14 * 60) } }
        start()
        compose.waitForText(words(R.string.water_reminder_none_left))
        compose.captureWholeScreen("TodayReminderNoneLeft", config)
    }

    @Test
    fun todayBeforeAndroidAskedForNotifications() {
        notificationsAllowed(false)
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.waitForText(words(R.string.water_allow))
        compose.captureWholeScreen("TodayNotAsked", config)
    }

    @Test
    fun todayWithNotificationsOff() {
        notificationsAllowed(false)
        testApp.test.notify.permissionAnswered()
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.waitForText(words(R.string.water_reminder_denied))
        compose.captureWholeScreen("TodayDenied", config)
    }

    @Test
    fun todayWithTheChannelOff() {
        seed { changeSettings { it.copy(remindersOn = true) } }
        // The user turns the channel off in Android's settings. The app's start made the channel.
        NotifyTestDevice(RuntimeEnvironment.getApplication()).turnOff(WaterReminders.CHANNEL)
        start()
        compose.waitForText(words(R.string.water_reminder_channel_off))
        compose.captureWholeScreen("TodayChannelOff", config)
    }

    @Test
    fun settingsWithRemindersOn() {
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText("Next reminder at 15:00")
        compose.captureWholeScreen("SettingsRemindersOn", config, SETTINGS)
    }

    @Test
    fun settingsWithNotificationsOff() {
        notificationsAllowed(false)
        testApp.test.notify.permissionAnswered()
        seed { changeSettings { it.copy(remindersOn = true) } }
        start()
        compose.tap(R.string.water_settings)
        compose.waitForText(words(R.string.water_reminder_denied))
        compose.captureWholeScreen("SettingsDenied", config, SETTINGS)
    }

    @Test
    fun theQuestionForNotifications() {
        notificationsAllowed(false)
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.tap(R.string.water_remind_me)
        compose.waitForText(words(R.string.water_question_text))
        captureWindows("NotificationQuestion")
    }

    @Test
    fun theGoalDialogRefusesAGoalTooSmall() {
        openSetting(R.string.water_daily_goal)
        field(R.string.water_daily_goal).performTextReplacement("400")
        compose.tap(R.string.water_save)
        compose.waitFor(hasError(words(R.string.water_goal_error, "500", "10,000 ml")))
        captureWindows("GoalDialogRefused")
    }

    @Test
    fun theUnitDialog() {
        openSetting(R.string.water_unit)
        captureWindows("UnitDialog")
    }

    @Test
    fun theQuickAmountsDialogRefusesAnAmountTooLarge() {
        openSetting(R.string.water_quick_amounts)
        field(R.string.water_second).performTextReplacement("4000")
        compose.tap(R.string.water_save)
        compose.waitFor(hasError(words(R.string.water_amount_error, "1", "3,000 ml")))
        captureWindows("QuickAmountsRefused")
    }

    @Test
    fun theEveryDialog() {
        openSetting(R.string.water_every)
        captureWindows("EveryDialog")
    }

    @Test
    fun untilRefusesATimeTooSoonAfterFrom() {
        openSetting(R.string.water_until)
        field(DesignR.string.shk_hour).performTextReplacement("08")
        field(DesignR.string.shk_minute).performTextReplacement("10")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText(words(R.string.water_until_too_early))
        captureWindows("UntilRefused")
    }

    // Backup, Security and Licences.

    @Test
    @Config(application = NewWaterApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupWaterApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Water has its keys, the row says so, and every section shows. */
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
     * recovery key. Leaving Water would lock it.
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
        compose.waitForText(words(SyncR.string.appsync_synced, "today at 12:05"))
        compose.captureWholeScreen("SettingsSyncOn", config, SETTINGS)
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        syncOn(SyncAppAnswer.NotInstalled, passes = false)
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_install, "Water"))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, SETTINGS)
    }

    @Test
    @Config(application = NewWaterApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    @Test
    @Config(application = NewWaterApp::class)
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
        seedAWeek()
        openSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_written_title))
        captureWindows("BackupWritten")
    }

    @Test
    fun theQuestionBeforeARestore() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        captureWindows("RestoreQuestion")
    }

    @Test
    fun theDialogWhenABackupIsRestored() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        openSettings()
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
    fun theDialogWhenABackupCannotBeWritten() {
        pickerDocuments()
        seedAWeek()
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        openSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_written_title))
        captureWindows("BackupNotWritten")
    }

    /** Android stopped Water in the middle of a backup, and this is its next start. */
    @Test
    fun theDialogAfterABackupThatWasNotFinished() {
        startAfterAStopInTheMiddleOf("backup")
        compose.waitForText(words(BackupR.string.backup_not_finished_title))
        captureWindows("BackupNotFinished")
    }

    @Test
    fun theDialogAfterARestoreThatWasNotFinished() {
        startAfterAStopInTheMiddleOf("restore")
        compose.waitForText(words(BackupR.string.backup_restore_not_finished_title))
        captureWindows("RestoreNotFinished")
    }

    /** Starts Water with the file that a stop in the middle of [work] leaves (`BackupMark` in core/backup). */
    private fun startAfterAStopInTheMiddleOf(work: String) {
        seedAWeek()
        File(ApplicationProvider.getApplicationContext<Context>().noBackupFilesDir, "shk-backup-mark").writeText(work)
        testApp.test.services.backups.start(CoroutineScope(Dispatchers.Unconfined))
        start()
    }

    @Test
    fun theDialogWhenABackupIsWrittenButCannotBeReadAgain() {
        pickerDocuments()
        seedAWeek()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        openSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_checked_title))
        captureWindows("BackupNotChecked")
    }

    @Test
    fun theDialogWhenABackupIsWrittenButFailsItsCheck() {
        pickerDocuments()
        seedAWeek()
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file(BACKUP_NAME)
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }
        openSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_usable_title))
        captureWindows("BackupNotUsable")
    }

    @Test
    fun theProgressDialogWhileAFileIsChecked() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        // The storage does not answer, so "Checking the backup" stays on screen. Then the read fails, and nothing changes.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_checking))
        captureWindows("BackupChecking")
    }

    @Test
    fun theProgressDialogWhileABackupIsRestored() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        // The first read is the check before the question. The storage does not answer the next one, the restore, so
        // "Restoring the backup" stays on screen. Then the read fails, and nothing changes.
        val reads = AtomicInteger()
        TestDocuments.onOpen = { mode ->
            if (mode == "r" && reads.incrementAndGet() > 1) {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restoring))
        captureWindows("BackupRestoring")
    }

    @Test
    fun theAnswerForABackupOfANewerVersion() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Water"))
        captureWindows("RestoreNewerVersion")
    }

    @Test
    fun theAnswerForABackupOfAnotherApp() {
        pickerDocuments()
        val notes = AppName.of("notes")
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(notes), appName = notes)
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_app_title))
        captureWindows("RestoreOtherApp")
    }

    /** The longest words of a restore: the short name of the key comes from fixed words, so it is the same in every run. */
    @Test
    fun theAnswerForABackupMadeWithOtherWords() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(WaterServices.APP_NAME))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_key_title))
        captureWindows("RestoreOtherKey")
    }

    @Test
    fun theAnswerForAFileThatIsCutShort() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        val file = TestDocuments.file(BACKUP_NAME)
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_damaged_title))
        captureWindows("RestoreDamaged")
    }

    @Test
    fun theAnswerForAFileThatCannotBeRead() {
        pickerDocuments()
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_read_title))
        captureWindows("RestoreNotRead")
    }

    @Test
    fun theAnswerWhenTheBackupCannotBePutAside() {
        pickerDocuments()
        seedAWeek()
        val backup = writeABackup()
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The staging folder cannot be made: a file stands in its place.
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, "shk-restore").apply {
            deleteRecursively()
            writeText("in the way")
        }
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_no_room_title))
        captureWindows("RestoreNoRoom")
    }

    @Test
    fun theAnswerForABackupWithSomethingWaterCannotRead() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 1, listOf(otherRecord("note"))))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_unreadable_title, "Water"))
        captureWindows("RestoreUnreadable")
    }

    @Test
    fun licences() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Water"))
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

    /** The question in place of every screen, while `water.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.water_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.water_damaged_start_empty))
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

    /** The question on a phone that lost `water.db`, but not its write-ahead file. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.water_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), WaterDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where nothing of `water.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.water_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The file is lost before Water makes its objects, as at a start of the app. */
    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), WaterDatabase.FILE_NAME)
        start(words(R.string.water_lost_title))
    }

    /** The write-ahead file is there before Water makes its objects, as at a start of the app. */
    private fun startWithALostFile() {
        loseAllButChanges(ApplicationProvider.getApplicationContext(), WaterDatabase.FILE_NAME)
        start(words(R.string.water_lost_title))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), WaterDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    /** Starts Water and opens Settings, with all of its sections. */
    private fun openSettings() {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
    }

    /** Taps the row [row] of Settings and picks [document] in the file picker that Water opens with [action]. */
    private fun pick(row: Int, action: String, document: Uri) {
        compose.tap(row)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == action }
        compose.theOpenedScreenCloses(shown, picked = document)
    }

    /** Whether Android lets Water show notifications. */
    private fun notificationsAllowed(allowed: Boolean) = NotifyTestDevice(RuntimeEnvironment.getApplication()).allowNotifications(allowed)

    /** The goals cannot be read from now on, as when the database cannot: every screen of Water needs them. */
    private fun noGoalsCanBeRead() = testApp.test.database.rename("${GoalEntity.TABLE} RENAME TO goal_away")

    /** Starts Water on Today, which shows its buttons, or [ready], once the first read of the database is in. */
    private fun start(ready: String = words(R.string.water_other_amount)) {
        use24HourClock()
        scenario = ActivityScenario.launch(WaterActivity::class.java)
        compose.waitForText(ready)
    }

    /** Starts Water, opens Settings and the dialog of the setting [name]. */
    private fun openSetting(name: Int) {
        start()
        compose.tap(R.string.water_settings)
        compose.waitForSettings()
        compose.tap(name)
        compose.waitForIdle()
    }

    /**
     * Seven days of drinks before today, two with none, and a goal that
     * changed three days ago: past days keep the goal they had.
     */
    /** Sync is on in Water, and the Sync app [passes] the check and answers [answer]. */
    private fun syncOn(answer: SyncAppAnswer, passes: Boolean = true) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = passes
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    private fun seedAWeek() = seed {
        addDrink(THE_DAY.minusDays(6), 9 * 60, 1_500)
        addDrink(THE_DAY.minusDays(6), 15 * 60, 600)
        addDrink(THE_DAY.minusDays(5), 10 * 60, 1_200)
        addDrink(THE_DAY.minusDays(3), 11 * 60, 1_000)
        setGoal(THE_DAY.minusDays(3), 2_500)
        addDrink(THE_DAY.minusDays(2), 12 * 60, 2_600)
        addDrink(THE_DAY.minusDays(1), 8 * 60 + 45, 750)
        addDrink(THE_DAY.minusDays(1), 13 * 60 + 5, 500)
        addDrink(THE_DAY, 9 * 60, 250)
    }

    /** The text field labelled with string [label]. */
    private fun field(label: Int) = compose.onNode(
        hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText),
    )

    /** The whole screen, every window in it: a sheet or a dialog over the screen. Roborazzi marks this as experimental. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    companion object {
        private const val THREE_DAYS = 3 * 86_400_000L

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.water_version)))

        /** The list of parts of Licences: the part that scrolls and is a list, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val LIST = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
