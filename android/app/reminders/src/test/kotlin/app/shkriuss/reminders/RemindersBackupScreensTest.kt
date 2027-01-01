package app.shkriuss.reminders

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.security.AppLockActivity
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.Repeat
import app.shkriuss.feature.reminders.Schedule
import java.time.LocalDate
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sections Backup and Security of Settings, a backup and a restore,
 * the moment the recovery key is first needed, and Licences
 * (docs/apps/reminders/spec.md, "As in Water", and Water's spec, "Settings
 * screen", "Backup and restore screens", "The recovery key when first
 * needed" and "Licences"), with the real activity, on Monday 16 November
 * 2026 at 09:30.
 *
 * Robolectric shows no file picker and no screen of core/security. The
 * test reads which screen Reminders opened, and closes it as the user
 * would: with the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRemindersApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RemindersActivity>

    private val document = TestDocuments.uri(BACKUP_NAME)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Reminders and opens Settings. The two sections show once the keys were read. */
    private fun openSettings() {
        use24HourClock()
        scenario = ActivityScenario.launch(RemindersActivity::class.java)
        compose.waitFor(hasText(words(R.string.reminders_add)) or hasContentDescription(words(R.string.reminders_add)))
        compose.tap(R.string.reminders_settings)
        compose.waitForText(words(BackupR.string.backup_make_backup))
    }

    private fun securityWords(id: Int): String = words(id)

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Reminders opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    private fun titles() = storedReminders().map { it.title }.sorted()

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    // What Settings shows.

    @Test
    fun withARecoveryKeyThereIsNoNoteAndTheRowsSayTheirState() {
        openSettings()

        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
        compose.onNode(hasContentDescription("Recovery key, Set up") and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("App lock, Off") and hasClickAction()).assertExists()
        listOf(BackupR.string.backup_section, SecurityR.string.sec_settings_section, R.string.reminders_section_about).forEach {
            compose.onNode(hasText(words(it))).assert(isHeading())
        }
        listOf(BackupR.string.backup_make_backup, BackupR.string.backup_restore_backup, DesignR.string.shk_licences).forEach {
            compose.onNode(hasText(words(it)) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun withNoRecoveryKeyTheNoteSaysWhenItIsSetUpAndTheRowsStayEnabled() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_no_key))).assertExists()
        assertTrue(
            "the note is text, not a button",
            compose.onAllNodes(hasText(words(BackupR.string.backup_note_no_key)) and hasClickAction()).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNode(hasContentDescription("Recovery key, Not set up")).assertExists()
        compose.onNode(hasContentDescription("App lock, Off")).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_make_backup)) and hasClickAction()).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_restore_backup)) and hasClickAction()).assertExists()
    }

    @Test
    @Config(application = StoppedSetupRemindersApp::class)
    fun afterASetupThatStoppedTheNoteAndTheRowSaySo() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()
        compose.onNode(hasContentDescription("Recovery key, Setup not finished")).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(securityWords(SecurityR.string.sec_first_need_finish_title))
        compose.tap(securityWords(SecurityR.string.sec_first_need_open_security))
        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }

    /** Broken storage: Android cannot say whether Reminders has its recovery key. The row says so, and its screen says what to do. */
    @Test
    fun whileTheRecoveryKeyCannotBeReadItsRowSaysSoAndNothingIsLeftOut() {
        keyFileCannotBeRead("record")
        openSettings()

        compose.onNode(hasContentDescription("Recovery key, Could not be read now") and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("App lock, Off") and hasClickAction()).assertExists()
        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
        compose.onNode(hasText(words(BackupR.string.backup_make_backup)) and hasClickAction()).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_restore_backup)) and hasClickAction()).assertExists()
        compose.waitForText(words(SyncR.string.appsync_switch))

        compose.tap(SecurityR.string.sec_settings_recovery_key)
        scenario.onActivity { assertEquals(SecurityActivity::class.java.name, shadowOf(it).nextStartedActivity.component?.className) }
    }

    @Test
    @Config(application = AppLockOnRemindersApp::class)
    fun withTheAppLockOnTheRowSaysOn() {
        openSettings()

        compose.onNode(hasContentDescription("App lock, On")).assertExists()
    }

    @Test
    fun recoveryKeyAlwaysOpensTheSecurityScreenAndAppLockItsScreen() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_recovery_key)
        scenario.onActivity { assertEquals(SecurityActivity::class.java.name, shadowOf(it).nextStartedActivity.component?.className) }

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitUntil(5_000) {
            var opened: Intent? = null
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { assertEquals(AppLockActivity::class.java.name, shadowOf(it).nextStartedActivity.component?.className) }
    }

    // A backup.

    @Test
    fun aBackupGoesToTheFilePickerWithTheSuggestedNameAndSaysHowManyRemindersItHolds() {
        seed {
            addSaved("Pills", daily(9))
            addSaved("Gym", daily(18))
            val gone = addSaved("Old", daily(20))
            delete(listOf(gone.id))
        }
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/octet-stream", picker.type)
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))

        compose.theOpenedScreenCloses(scenario, picked = document)

        compose.waitForText(words(BackupR.string.backup_written_title))
        compose.onNode(hasText("The backup is written and checked. It holds 2 reminders.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun leavingTheFilePickerWritesNothingAndShowsNothing() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }

        compose.theOpenedScreenCloses(scenario, picked = null)

        assertNotShown(words(BackupR.string.backup_writing))
        assertNotShown(words(BackupR.string.backup_written_title))
        assertTrue(TestDocuments.file(BACKUP_NAME).length() == 0L)
    }

    /**
     * A tap closes every screen of Reminders and starts it anew (`RemindersApp`). The reminder of the tap waits for **OK**: over the
     * dialog, its **Delete** would change what the backup reads. Then its form opens as the reminder is by then.
     */
    @Test
    fun aReminderTappedWhileABackupIsWrittenOpensOnceItsDialogIsClosed() {
        val pills = runBlocking { testApp.test.services.repository.addSaved("Pills", Schedule(Repeat.DAILY, THE_TIME.toLocalDate(), 9 * 60)) }
        openSettings()
        val answers = CountDownLatch(1)
        TestDocuments.onOpen = { mode -> if (mode == "wt") check(answers.await(60, TimeUnit.SECONDS)) { "The test never goes on" } }
        val form = hasText(words(R.string.reminders_edit_reminder)) and isHeading()
        try {
            compose.tap(BackupR.string.backup_make_backup)
            compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
            compose.theOpenedScreenCloses(scenario, picked = document)
            compose.waitForText(words(BackupR.string.backup_writing))

            scenario.close()
            scenario = ActivityScenario.launch(openReminders(testApp as Application).setIdentifier(pills.id))

            compose.waitForText(words(BackupR.string.backup_writing))
            seed { changeTitle(pills.id, "Vitamins") }
            compose.waitForIdle()
            compose.onAllNodes(form).assertCountEquals(0)
        } finally {
            answers.countDown()
        }
        compose.waitForText("The backup is written and checked. It holds 1 reminder.")
        compose.onAllNodes(form).assertCountEquals(0)
        compose.tap(BackupR.string.backup_ok)
        compose.waitFor(form)
        compose.waitFor(hasText("Vitamins") and hasSetTextAction())
    }

    // A restore.

    @Test
    @Config(application = NotifyingRemindersApp::class)
    fun aRestoreChecksTheFileAsksAndThenTakesIt() {
        seed {
            addSaved("Pills", daily(9))
            addSaved("Gym", daily(18))
        }
        writeABackup()
        // As a new phone with the same recovery words: the database starts empty.
        (testApp as NotifyingRemindersApp).startOnAPhoneWithNoData()
        assertEquals(emptyList<String>(), titles())
        // Sync is on: a restore pokes the Sync app, which sends the restored records. Turning it on pokes once.
        runBlocking { testApp.test.services.sync.setOn(true) }
        val pokes = testApp.test.syncApp.pokes
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals("every file is offered: storage apps name the type differently", "*/*", picker.type)
        compose.theOpenedScreenCloses(scenario, picked = document)

        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(
            // The date is in the phone's format; the test's phone is set to American English.
            hasText("Made on November 16, 2026, 09:30. It holds 2 reminders. A restore cannot undo a deletion or an edit you made after the backup."),
        ).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_cancel)) and hasClickAction()).assertExists()

        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_restored_title))
        assertEquals(listOf("Gym", "Pills"), titles())
        compose.waitUntil(5_000) { pokes.get() == 2 }
        // Upcoming shows them at once: its list reads the database through a flow.
        compose.tap(R.string.reminders_upcoming)
        compose.waitForText("Pills")
        compose.waitForText("Gym")
    }

    @Test
    fun cancelAtTheQuestionClosesItAndRestoresNothing() {
        seed { addSaved("Pills", daily(9)) }
        writeABackup()
        // A reminder deleted after the backup: a restore would leave it deleted, and so does Cancel.
        val pills = storedReminders().single()
        seed { delete(listOf(pills.id)) }
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario, picked = document)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(hasText("It holds 1 reminder.", substring = true)).assertExists()
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        assertNotShown(words(BackupR.string.backup_restored_title))
        assertEquals(emptyList<String>(), titles())
    }

    @Test
    fun aFileThatIsNoBackupIsNamedAndNothingChanges() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario, picked = TestDocuments.uri("photo.jpg"))

        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        compose.onNode(hasText(words(BackupR.string.backup_refused_not_a_backup_text, "Reminders"))).assertExists()
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    // The recovery key when first needed.

    @Test
    @Config(application = NewRemindersApp::class)
    fun aBackupWithNoRecoveryKeyAsksFirstAndGoesOnToTheFilePickerWithoutAnotherTap() {
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(securityWords(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(securityWords(SecurityR.string.sec_first_need_backup_text))).assertExists()
        // The owner's sentence: a key made in another app, such as Water, is entered with "I already have one".
        compose.onNode(hasText(securityWords(SecurityR.string.sec_first_need_other_app))).assertExists()
        assertNull("nothing is opened before the user chooses", scenario.openedForResult())

        compose.tap(securityWords(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        // The flow stores the keys, then its screen closes.
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitFor(hasContentDescription("Recovery key, Set up"))
        assertNotShown(words(BackupR.string.backup_note_no_key))
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun aKeyOfAnotherAppIsEnteredWithIAlreadyHaveOneAndLeavingTheFlowLeavesSettingsAsItWas() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(securityWords(SecurityR.string.sec_first_need_set_up_title))
        compose.tap(securityWords(SecurityR.string.sec_first_need_have_one))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())

        compose.theOpenedScreenCloses(scenario)

        assertNull("no file picker", scenario.openedForResult())
        assertNotShown(securityWords(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasContentDescription("Recovery key, Not set up")).assertExists()
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun aRestoreWithNoRecoveryKeyAsksForTheWordsAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForText(securityWords(SecurityR.string.sec_first_need_enter_title))
        assertNotShown(securityWords(SecurityR.string.sec_first_need_create))
        assertNotShown(securityWords(SecurityR.string.sec_first_need_other_app))
        compose.tap(securityWords(SecurityR.string.sec_first_need_enter))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }

    @Test
    @Config(application = NewRemindersApp::class)
    fun theAppLockWithNoRecoveryKeyAsksFirstAndNotNowClosesIt() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(securityWords(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(securityWords(SecurityR.string.sec_first_need_app_lock_text))).assertExists()
        compose.onNode(hasText(securityWords(SecurityR.string.sec_first_need_other_app))).assertExists()
        compose.tap(securityWords(SecurityR.string.sec_first_need_not_now))

        assertNotShown(securityWords(SecurityR.string.sec_first_need_set_up_title))
        assertNull(scenario.openedForResult())
    }

    // Licences.

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        openSettings()

        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Reminders"))
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach {
            compose.onNode(hasText(it) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }

        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.onNode(hasText(words(DesignR.string.shk_licence_notice))).assert(isHeading())
        compose.onNode(hasText("MIT License")).assert(isHeading())
        compose.onNode(hasText("Permission is hereby granted, free of charge", substring = true)).assertExists()

        // Back closes the notice, then Licences, then goes to Upcoming.
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Reminders"))
        pressBack()
        compose.waitForText(words(R.string.reminders_version))
        assertNotShown(words(DesignR.string.shk_licences_intro, "Reminders"))
        pressBack()
        compose.waitFor(hasText(words(R.string.reminders_add)) or hasContentDescription(words(R.string.reminders_add)))
    }

    @Test
    @Config(application = UnlockedRemindersApp::class, qualifiers = TABLET)
    fun onATabletTheNoticeOpensBesideTheList() {
        openSettings()

        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_choose_a_part))

        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        compose.onNode(hasText("AndroidX libraries") and hasClickAction()).assertExists()
        compose.onNode(hasText("Apache License 2.0") and isHeading()).assertExists()

        // Scroll far down one notice, then open another beside the list: it opens at its top.
        compose.onNode(hasText("END OF TERMS AND CONDITIONS", substring = true)).performScrollTo()
        compose.tap("Kotlin standard library")
        compose.waitForText("Copyright 2010-2024 JetBrains", substring = true)
        compose.onNode(hasText(words(DesignR.string.shk_licence_notice)) and isHeading()).assertIsDisplayed()
    }

    /** Every day at [hour]:00, from the day of the tests. */
    private fun daily(hour: Int) = Schedule(Repeat.DAILY, TODAY, hour * 60, 0)
}

/** The day the tests start on: Monday 16 November 2026. */
private val TODAY: LocalDate = THE_TIME.toLocalDate()

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
