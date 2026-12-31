package app.shkriuss.budget

import android.content.Intent
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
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
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.EntryEntity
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
 * (docs/apps/budget/spec.md, "As in Water, Tasks and Notes", and Water's
 * spec, "Settings screen", "Backup and restore screens", "The recovery key
 * when first needed" and "Licences"), with the real activity, on
 * Wednesday 16 December 2026 at 09:30.
 *
 * Robolectric shows no file picker and no screen of core/security. The
 * test reads which screen Budget opened, and closes it as the user would:
 * with the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedBudgetApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<BudgetActivity>

    private val document = TestDocuments.uri(BACKUP_NAME)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Budget and opens Settings. The two sections show once the keys were read. */
    private fun openSettings(ready: String = words(R.string.budget_month_empty_body)) {
        use24HourClock()
        scenario = ActivityScenario.launch(BudgetActivity::class.java)
        compose.waitForText(ready)
        compose.tap(R.string.budget_settings)
        compose.waitForSettings()
    }

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Budget opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    private fun notes() = storedEntries().map { it.note }.sorted()

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Taps [row] of Settings and picks [picked] in the file picker that Budget opens with [action]. */
    private fun pick(row: Int, action: String, picked: android.net.Uri?) {
        compose.tap(row)
        compose.waitForOpened(scenario) { it.action == action }
        compose.theOpenedScreenCloses(scenario, picked = picked)
    }

    // What Settings shows.

    @Test
    fun withARecoveryKeyThereIsNoNoteAndTheRowsSayTheirState() {
        openSettings()

        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
        compose.onNode(hasContentDescription("Recovery key, Set up") and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("App lock, Off") and hasClickAction()).assertExists()
        listOf(R.string.budget_section_money, BackupR.string.backup_section, SecurityR.string.sec_settings_section, R.string.budget_section_about)
            .forEach { compose.onNode(hasText(words(it))).assert(isHeading()) }
        listOf(BackupR.string.backup_make_backup, BackupR.string.backup_restore_backup, DesignR.string.shk_licences).forEach {
            compose.onNode(hasText(words(it)) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }
    }

    @Test
    fun theSectionsComeInTheOrderOfTheSpec() {
        openSettings()

        // Money, then Backup, Security and About, top to bottom.
        val tops = listOf(R.string.budget_section_money, BackupR.string.backup_section, SecurityR.string.sec_settings_section, R.string.budget_section_about)
            .map { compose.onNode(hasText(words(it)) and isHeading()).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    @Config(application = NewBudgetApp::class)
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
    @Config(application = StoppedSetupBudgetApp::class)
    fun afterASetupThatStoppedTheNoteAndTheRowSaySo() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()
        compose.onNode(hasContentDescription("Recovery key, Setup not finished")).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))
        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }

    /** Broken storage: Android cannot say whether Budget has its recovery key. The row says so, and its screen says what to do. */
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
    @Config(application = AppLockOnBudgetApp::class)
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
    fun aBackupGoesToTheFilePickerWithTheSuggestedNameAndSaysHowManyEntriesItHolds() {
        seed {
            val food = newCategory("Food")
            newEntry(1_250, food, note = "Lunch")
            newEntry(150, note = "Bus")
            deleteEntry(newEntry(500, note = "Old").id)
        }
        openSettings(ready = "Food")

        compose.tap(BackupR.string.backup_make_backup)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/octet-stream", picker.type)
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))

        compose.theOpenedScreenCloses(scenario, picked = document)

        compose.waitForText(words(BackupR.string.backup_written_title))
        compose.onNode(hasText("The backup is written and checked. It holds 2 entries.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun aWipeThatTheDatabaseRefusesSaysNoBackupWasWritten() {
        seed { deleteEntry(newEntry(1_250, note = "Lunch").id) }
        openSettings()
        // As on a full disk: the wipe before the backup cannot write.
        refuseWritesTo(EntryEntity.TABLE)

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, document)

        compose.waitForText(words(BackupR.string.backup_not_written_title))
        compose.onNode(hasText(words(R.string.budget_backup_not_wiped_text))).assertExists()
        assertEquals("no file was written", 0L, TestDocuments.file(BACKUP_NAME).length())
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

    // A restore.

    @Test
    fun aRestoreChecksTheFileAsksAndThenTakesIt() {
        writeABackupOfAnotherPhone {
            val food = newCategory("Food")
            newEntry(1_250, food, note = "Lunch")
            newEntry(150, note = "Bus")
        }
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
            hasText("Made on December 16, 2026, 09:30. It holds 2 entries. A restore cannot undo a deletion or an edit you made after the backup."),
        ).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_cancel)) and hasClickAction()).assertExists()

        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_restored_title))
        assertEquals(listOf("Bus", "Lunch"), notes())
        assertEquals(listOf("Food"), storedCategories().map { it.name })
        compose.waitUntil(5_000) { pokes.get() == 2 }
        // Month shows them at once: it reads the database through a flow.
        compose.tap(R.string.budget_month)
        compose.waitFor(rowMatcher("Food, "))
    }

    @Test
    fun cancelAtTheQuestionClosesItAndRestoresNothing() {
        seed { newEntry(1_250, note = "Lunch") }
        writeABackup()
        // An entry deleted after the backup: a restore would leave it deleted, and so does Cancel.
        val lunch = storedEntries().single()
        seed { deleteEntry(lunch.id) }
        openSettings()

        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, document)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(hasText("It holds 1 entry.", substring = true)).assertExists()
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        assertNotShown(words(BackupR.string.backup_restored_title))
        assertEquals(emptyList<String>(), notes())
    }

    @Test
    fun aFileThatIsNoBackupIsNamedAndNothingChanges() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()

        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))

        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        compose.onNode(hasText(words(BackupR.string.backup_refused_not_a_backup_text, "Budget"))).assertExists()
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    // The recovery key when first needed.

    @Test
    @Config(application = NewBudgetApp::class)
    fun aBackupWithNoRecoveryKeyAsksFirstAndGoesOnToTheFilePickerWithoutAnotherTap() {
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_backup_text))).assertExists()
        // The owner's sentence: a key made in another app, such as Water, is entered with "I already have one".
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_other_app))).assertExists()
        assertNull("nothing is opened before the user chooses", scenario.openedForResult())

        compose.tap(words(SecurityR.string.sec_first_need_create))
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
    @Config(application = NewBudgetApp::class)
    fun aKeyOfAnotherAppIsEnteredWithIAlreadyHaveOneAndLeavingTheFlowLeavesSettingsAsItWas() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.tap(words(SecurityR.string.sec_first_need_have_one))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())

        compose.theOpenedScreenCloses(scenario)

        assertNull("no file picker", scenario.openedForResult())
        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasContentDescription("Recovery key, Not set up")).assertExists()
    }

    @Test
    @Config(application = NewBudgetApp::class)
    fun aRestoreWithNoRecoveryKeyAsksForTheWordsAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_enter_title))
        assertNotShown(words(SecurityR.string.sec_first_need_create))
        assertNotShown(words(SecurityR.string.sec_first_need_other_app))
        compose.tap(words(SecurityR.string.sec_first_need_enter))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }

    @Test
    @Config(application = NewBudgetApp::class)
    fun theAppLockWithNoRecoveryKeyAsksFirstAndNotNowClosesIt() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_app_lock_text))).assertExists()
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_other_app))).assertExists()
        compose.tap(words(SecurityR.string.sec_first_need_not_now))

        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))
        assertNull(scenario.openedForResult())
    }

    // Licences.

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        openSettings()

        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Budget"))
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

        // Back closes the notice, then Licences, then goes to Month.
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Budget"))
        pressBack()
        compose.waitForText(words(R.string.budget_version))
        assertNotShown(words(DesignR.string.shk_licences_intro, "Budget"))
        pressBack()
        compose.waitForText(words(R.string.budget_month_empty_body))
    }

    @Test
    fun theNoticeOfAndroidXNamesBudget() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)

        compose.tap("AndroidX libraries")

        compose.waitForText("In Budget: Activity", substring = true)
    }

    @Test
    @Config(application = UnlockedBudgetApp::class, qualifiers = TABLET)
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
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
