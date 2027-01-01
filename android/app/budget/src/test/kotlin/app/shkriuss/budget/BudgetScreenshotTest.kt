package app.shkriuss.budget

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.R as MoneyR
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
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import app.shkriuss.feature.budget.ui.BudgetFormat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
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
 * Screenshots of every screen, sheet, dialog and menu of Budget
 * (docs/apps/budget/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, a count is full or a month
 * has ended, and the snackbars of those, in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0,
 * tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user
 * would have, on Wednesday 16 December 2026 at 09:30, with Georgian lari
 * as the settings currency.
 *
 * A screen that scrolls is captured to its end, in parts, and so is the
 * form, a bottom sheet at every width. On the phone an open category is
 * in place of Month; on the tablet it is beside Month. A dialog or a menu
 * is captured once, over the screen. Settings waits for its sections
 * Backup, Sync and Security, which show once the keys and the state of
 * sync were read.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedBudgetApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<BudgetActivity>? = null

    /** Holds a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        scenario?.close()
    }

    // Month.

    @Test
    fun monthEmpty() {
        seed { setCurrency("GEL") }
        start()
        compose.captureWholeScreen("MonthEmpty", config)
    }

    /**
     * A part named to scroll that does not scroll down fails the capture:
     * it does not pass with one image and leave the end of a long screen
     * unchecked. The same screen and image as [monthEmpty], so it needs no
     * image of its own.
     */
    @Test
    fun aScrollerThatDoesNotScrollDownFailsTheCapture() {
        seed { setCurrency("GEL") }
        start()
        val failure = assertThrows(IllegalStateException::class.java) {
            compose.captureWholeScreen("MonthEmpty", config, hasText(words(R.string.budget_month_empty_body)))
        }
        assertTrue(failure.message.orEmpty().contains("VerticalScrollAxisRange"))
    }

    /**
     * Two currencies on their cards; a category under its limit, with
     * spending in another currency, one over its limit, one without a
     * limit in two currencies, one with nothing spent; No category; and an
     * income category.
     */
    @Test
    fun month() {
        seedMonth()
        start(ready = "Food")
        compose.captureWholeScreen("Month", config, LIST)
    }

    /** November: **This month** under the top bar, and a category with one entry. */
    @Test
    fun anotherMonth() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_previous_month)
        compose.waitFor(hasText("November 2026") and isHeading())
        compose.waitForText(words(R.string.budget_this_month))
        compose.captureWholeScreen("MonthNovember", config, LIST)
    }

    /**
     * What Month says when the database cannot be read. As on a phone,
     * Month draws the shown month before its first read fails, and its top
     * bar stays, with **Previous month** and **Next month**.
     */
    @Test
    fun monthWhenTheDatabaseCannotBeRead() {
        runBlocking { testApp.test.database.useWriterConnection { it.executeSQL("DROP TABLE ${EntryEntity.TABLE}") } }
        testApp.test.databaseWork.close()
        start(ready = "December 2026")
        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.budget_could_not_open))
        compose.captureWholeScreen("MonthCouldNotOpen", config)
    }

    /** The menu of Month, with **New category**. */
    @Test
    fun theMenuOfMonth() {
        seedMonth()
        start(ready = "Food")
        openMenu()
        captureWindows("MonthMenu")
    }

    // A category.

    /** Food: its line and bar, its limit, and its entries, the latest day first. */
    @Test
    fun aCategory() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.waitForText("Groceries")
        compose.captureWholeScreen("Category", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    /** Transport in November, a past month: its limit with "Past months keep their limit.", and no entry. */
    @Test
    fun aCategoryInAPastMonth() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_previous_month)
        compose.waitFor(hasText("November 2026") and isHeading())
        compose.tap(rowMatcher("Transport, "))
        compose.waitForText(words(R.string.budget_no_entries, "November 2026"))
        compose.captureWholeScreen("CategoryPastMonth", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    /** An open category when the database cannot be read: "Could not open your budget." in its pane. */
    @Test
    fun aCategoryWhenTheDatabaseCannotBeRead() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.waitForText("Groceries")
        refuseReadsOf(EntryEntity.TABLE)
        compose.waitForGone(hasText("Groceries"))
        compose.waitForText(words(R.string.budget_could_not_open))
        compose.captureWholeScreen("CategoryCouldNotOpen", config)
    }

    /** The menu of a category, with **Rename** and **Delete category**. */
    @Test
    fun theMenuOfACategory() {
        seedMonth()
        start(ready = "Food")
        compose.openCategory("Food")
        openMenu()
        captureWindows("CategoryMenu")
    }

    /** "Delete the category Food?", with the count of its entries. */
    @Test
    fun theQuestionOfDeleteCategory() {
        seedMonth()
        start(ready = "Food")
        compose.openCategory("Food")
        openMenu()
        compose.tap(R.string.budget_delete_category)
        compose.waitForText(words(R.string.budget_delete_category_question, "Food"))
        captureWindows("DeleteCategory")
    }

    /** "Limit for Food", with the limit that counts, and **No limit**. */
    @Test
    fun theLimitDialog() {
        openTheLimitOfFood()
        captureWindows("LimitDialog")
    }

    /** The limit dialog with an amount past the largest: "An amount is at most 9,999,999,999.99 GEL." under it. */
    @Test
    fun theLimitDialogWithAnAmountTooLarge() {
        openTheLimitOfFood()
        compose.onNode(field(words(R.string.budget_amount))).performTextReplacement("10000000000")
        compose.tap(R.string.budget_save)
        compose.waitFor(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        captureWindows("LimitAmountTooLarge")
    }

    /** A limit the database refuses: "Could not save the limit. Try again." under the amount, and the dialog stays. */
    @Test
    fun theLimitDialogWhenTheDatabaseRefuses() {
        openTheLimitOfFood()
        compose.onNode(field(words(R.string.budget_amount))).performTextReplacement("600")
        refuseWritesTo(MonthLimitEntity.TABLE)
        compose.tap(R.string.budget_save)
        compose.waitFor(hasError(words(R.string.budget_limit_not_saved)))
        captureWindows("LimitNotSaved")
    }

    // Entries.

    @Test
    fun entries() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_entries)
        compose.waitForText("Groceries")
        compose.captureWholeScreen("Entries", config, LIST)
    }

    @Test
    fun entriesEmpty() {
        seed { setCurrency("GEL") }
        start()
        compose.tap(R.string.budget_entries)
        compose.waitForText(words(R.string.budget_no_entries, "December 2026"))
        compose.captureWholeScreen("EntriesEmpty", config)
    }

    /** Entries when the database cannot be read: "Could not open your budget." under the month. */
    @Test
    fun entriesWhenTheDatabaseCannotBeRead() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_entries)
        compose.waitForText("Groceries")
        refuseReadsOf(EntryEntity.TABLE)
        compose.waitForGone(hasText("Groceries"))
        compose.waitForText(words(R.string.budget_could_not_open))
        compose.captureWholeScreen("EntriesCouldNotOpen", config)
    }

    // The entry form.

    /** A new entry from Month: spending, in No category, today, with the keyboard on the amount. */
    @Test
    fun aNewEntry() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_add_entry)
        compose.waitForText(words(R.string.budget_new_entry))
        compose.captureWholeWindows("NewEntry", config, FORM)
    }

    /**
     * A part named to scroll in the form that the capture cannot go down
     * fails it: it does not pass with one image and leave the end of the
     * form unchecked. The same screen and image as [aNewEntry], so it
     * needs no image of its own.
     */
    @Test
    fun aFormScrollerThatDoesNotScrollDownFailsTheCapture() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_add_entry)
        compose.waitForText(words(R.string.budget_new_entry))
        val failure = assertThrows(IllegalStateException::class.java) {
            compose.captureWholeWindows("NewEntry", config, hasText(words(R.string.budget_new_entry)))
        }
        assertTrue(failure.message.orEmpty().contains("VerticalScrollAxisRange"))
    }

    /** "Lunch" in Food, open to edit: **Delete** and **Add again** with Save and Cancel. */
    @Test
    fun anEntryOpenToEdit() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_entries)
        compose.tap(rowMatcher("Food, Lunch"))
        compose.waitForText(words(R.string.budget_edit_entry))
        compose.captureWholeWindows("EditEntry", config, FORM)
    }

    /** Save with an amount of too many decimal places and a note too long: both say why. */
    @Test
    fun theFormWithItsErrors() {
        seed { setCurrency("GEL") }
        start()
        compose.openNewEntry()
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("12.505")
        compose.onNode(field(words(R.string.budget_note))).performTextInput("A long note about the market. ".repeat(4))
        compose.tap(R.string.budget_save)
        compose.waitFor(hasError("GEL has 2 decimal places."))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** A save the database refuses: "Could not save the entry. Try again." above the buttons, and the form stays with what was typed. */
    @Test
    fun theFormWhenTheDatabaseRefuses() {
        seed { setCurrency("GEL") }
        start()
        refuseWritesTo(EntryEntity.TABLE)
        compose.openNewEntry()
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("12.50")
        compose.onNode(field(words(R.string.budget_note))).performTextInput("Bread")
        compose.tap(R.string.budget_save)
        compose.waitForText(words(R.string.budget_entry_not_saved))
        compose.captureWholeWindows("FormNotSaved", config, FORM)
    }

    /** A new entry while 100,000 are kept: the words above the buttons, and the form stays with what was typed. */
    @Test
    fun theFormWhen100000EntriesAreKept() {
        seed { setCurrency("GEL") }
        keep100000Entries()
        start()
        compose.openNewEntry()
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("12.50")
        compose.tap(R.string.budget_save)
        compose.waitForText("Budget keeps 100,000 entries. Delete some to add more.")
        compose.captureWholeWindows("FormEntriesLimit", config, FORM)
    }

    /** The form while the database cannot be read: "Could not open your budget.", with Cancel. */
    @Test
    fun theFormWhenTheDatabaseCannotBeRead() {
        seed { setCurrency("GEL") }
        start()
        compose.tap(R.string.budget_add_entry)
        compose.waitFor(field(words(R.string.budget_amount)))
        refuseReadsOf(SettingsEntity.TABLE)
        compose.waitForGone(field(words(R.string.budget_amount)))
        compose.waitForText(words(R.string.budget_could_not_open))
        captureWindows("FormCouldNotOpen")
    }

    /** Back, a swipe down or a tap outside a form with a change: the question, with the sheet gone. */
    @Test
    fun theQuestionToDiscardChanges() {
        seedMonth()
        start(ready = "Food")
        compose.openNewEntry()
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("12.50")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.budget_discard_question))
        compose.waitForGone(hasText(words(R.string.budget_new_entry)))
        captureWindows("DiscardChanges")
    }

    /** A form opened right after a delete: the snackbar, with **Undo**, shows on its sheet and not under it. */
    @Test
    fun theSnackbarOnTheSheetOfTheForm() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_entries)
        compose.tap(rowMatcher("Food, Lunch"))
        compose.tap(R.string.budget_delete)
        compose.waitForText(words(R.string.budget_entry_deleted))
        compose.waitForGone(hasText(words(R.string.budget_edit_entry)))
        compose.tap(R.string.budget_add_entry)
        val sheet = hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))
        compose.waitFor(hasText(words(R.string.budget_entry_deleted)) and hasAnyAncestor(sheet))
        captureWindows("FormSnackbar")
    }

    /** The dialog of the field Category: No category and each spending category, with **New category**. */
    @Test
    fun theCategoryDialogOfTheForm() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_category)}, "))
        compose.waitFor(hasText("Transport") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
        captureWindows("CategoryPicker")
    }

    /**
     * The date picker of the form, on today. Today is 15 June 2100 here,
     * a month that is never the real today, which Material's picker marks
     * in the month it shows.
     */
    @Test
    fun theDatePickerOfTheForm() {
        seed { setCurrency("GEL") }
        testApp.test.clock.nowMillis = LocalDateTime.of(2100, 6, 15, 9, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        start(ready = words(R.string.budget_month_empty_title, "June 2100"))
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_date)}, "))
        captureWindows("DatePicker")
    }

    // The dialogs.

    /** "New category" from Month: Name, and Spending and Income. */
    @Test
    fun theDialogOfNewCategory() {
        seed { setCurrency("GEL") }
        start()
        openMenu()
        compose.tap(R.string.budget_new_category)
        compose.waitFor(field(words(R.string.budget_name)))
        captureWindows("NewCategory")
    }

    /** A new category the database refuses: "Could not save the category. Try again." under the name. */
    @Test
    fun theDialogOfNewCategoryWhenTheDatabaseRefuses() {
        seed { setCurrency("GEL") }
        start()
        openMenu()
        compose.tap(R.string.budget_new_category)
        compose.onNode(field(words(R.string.budget_name))).performTextInput("Food")
        refuseWritesTo(CategoryEntity.TABLE)
        compose.tap(R.string.budget_save)
        compose.waitFor(hasError(words(R.string.budget_category_not_saved)))
        captureWindows("NewCategoryNotSaved")
    }

    /** A new category while 100 are kept: "Budget keeps 100 categories. Delete one to add another." under the name. */
    @Test
    fun theDialogOfNewCategoryWhen100AreKept() {
        seed {
            setCurrency("GEL")
            repeat(100) { newCategory("Category ${it + 1}") }
        }
        start(ready = "Category 1")
        openMenu()
        compose.tap(R.string.budget_new_category)
        compose.onNode(field(words(R.string.budget_name))).performTextInput("One more")
        compose.tap(R.string.budget_save)
        compose.waitFor(hasError("Budget keeps 100 categories. Delete one to add another."))
        captureWindows("NewCategoryCategoriesLimit")
    }

    /** "Rename category", with a name too long. */
    @Test
    fun theDialogOfRenameWithItsError() {
        seedMonth()
        start(ready = "Food")
        compose.openCategory("Food")
        openMenu()
        compose.tap(R.string.budget_rename)
        compose.onNode(field(words(R.string.budget_name))).performTextInput(" and drinks at the market and the bakery")
        compose.tap(hasText(words(R.string.budget_save)) and hasAnyAncestor(hasAnyDescendant(field(words(R.string.budget_name)))))
        compose.waitFor(hasError("A name has at most 40 characters."))
        captureWindows("RenameCategory")
    }

    /** The currency dialog: In use, then the first of All currencies. */
    @Test
    fun theCurrencyDialog() {
        seedMonth()
        start(ready = "Food")
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.waitFor(hasText(words(MoneyR.string.money_all_currencies)) and isHeading())
        captureWindows("CurrencyDialog")
    }

    /** A search with no match: "No currency matches." */
    @Test
    fun theCurrencyDialogWithNoMatch() {
        seed { setCurrency("GEL") }
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.onNode(field(words(MoneyR.string.money_search_currencies))).performTextInput("zzz")
        compose.waitForText(words(MoneyR.string.money_no_currency_matches))
        captureWindows("CurrencyNoMatch")
    }

    // Settings.

    @Test
    fun settings() {
        openSettings()
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    /** Settings when the database cannot be read: "Could not open your budget." in place of the currency. */
    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        openSettings()
        refuseReadsOf(SettingsEntity.TABLE)
        compose.waitForText(words(R.string.budget_could_not_open))
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    @Test
    @Config(application = NewBudgetApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupBudgetApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Budget has its keys, the row says so, and every section shows. */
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
     * recovery key. Leaving Budget would lock it.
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
        // openSettings stores the settings currency, so a phone that has sent nothing yet has changes to send.
        compose.waitForText(words(SyncR.string.appsync_has_changes))
        compose.captureWholeScreen("SettingsSyncOn", config, SETTINGS)
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        syncOn(SyncAppAnswer.NotInstalled, passes = false)
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_install, "Budget"))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, SETTINGS)
    }

    @Test
    @Config(application = NewBudgetApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    /** Sync is on in Budget, and the Sync app [passes] the check and answers [answer]. */
    private fun syncOn(answer: SyncAppAnswer, passes: Boolean = true) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = passes
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    // Backup and restore.

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewBudgetApp::class)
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
        seedMonth()
        openSettings(ready = "Food")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_written_title))
        captureWindows("BackupWritten")
    }

    /** The wipe before the backup could not write, as on a full disk: no backup was made. */
    @Test
    fun theDialogWhenTheWipeBeforeABackupFails() {
        pickerDocuments()
        seed { deleteEntry(newEntry(1_250, note = "Lunch").id) }
        openSettings()
        refuseWritesTo(EntryEntity.TABLE)
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(R.string.budget_backup_not_wiped_text))
        captureWindows("BackupNotWiped")
    }

    @Test
    fun theDialogWhenABackupCannotBeWritten() {
        pickerDocuments()
        seedMonth()
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        openSettings(ready = "Food")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_written_text))
        captureWindows("BackupNotWritten")
    }

    @Test
    fun theDialogWhenABackupIsWrittenButCannotBeReadAgain() {
        pickerDocuments()
        seedMonth()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        openSettings(ready = "Food")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_checked_title))
        captureWindows("BackupNotChecked")
    }

    @Test
    fun theDialogWhenABackupIsWrittenButFailsItsCheck() {
        pickerDocuments()
        seedMonth()
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file(BACKUP_NAME)
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }
        openSettings(ready = "Food")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, TestDocuments.uri(BACKUP_NAME))
        compose.waitForText(words(BackupR.string.backup_not_usable_title))
        captureWindows("BackupNotUsable")
    }

    @Test
    fun theProgressDialogWhileAFileIsChecked() {
        pickerDocuments()
        seedMonth()
        val backup = writeABackup()
        // The storage does not answer, so "Checking the backup" stays on screen. Then the read fails, and nothing changes.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
        openSettings(ready = "Food")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_checking))
        captureWindows("BackupChecking")
    }

    @Test
    fun theQuestionBeforeARestore() {
        pickerDocuments()
        seedMonth()
        val backup = writeABackup()
        openSettings(ready = "Food")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        captureWindows("RestoreQuestion")
    }

    @Test
    fun theProgressDialogWhileABackupIsRestored() {
        pickerDocuments()
        seedMonth()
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
        openSettings(ready = "Food")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restoring))
        captureWindows("BackupRestoring")
    }

    @Test
    fun theDialogWhenABackupIsRestored() {
        pickerDocuments()
        seedMonth()
        val backup = writeABackup()
        openSettings(ready = "Food")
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
    fun theAnswerForABackupOfANewerVersion() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Budget"))
        captureWindows("RestoreNewerVersion")
    }

    @Test
    fun theAnswerForABackupOfAnotherApp() {
        pickerDocuments()
        val water = AppName.of("water")
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(water), appName = water)
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_app_title))
        captureWindows("RestoreOtherApp")
    }

    /** The longest words of a restore: the short name of the key comes from fixed words, so it is the same in every run. */
    @Test
    fun theAnswerForABackupMadeWithOtherWords() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(BudgetServices.APP_NAME))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_key_title))
        captureWindows("RestoreOtherKey")
    }

    @Test
    fun theAnswerForAFileThatIsCutShort() {
        pickerDocuments()
        seedMonth()
        val backup = writeABackup()
        val file = TestDocuments.file(BACKUP_NAME)
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())
        openSettings(ready = "Food")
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
        seedMonth()
        val backup = writeABackup()
        openSettings(ready = "Food")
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
    fun theAnswerForABackupWithSomethingBudgetCannotRead() {
        pickerDocuments()
        val backup = writeABackupOf(OtherContent(dataVersion = 1, listOf(otherRecord("note"))))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_unreadable_title, "Budget"))
        captureWindows("RestoreUnreadable")
    }

    // Licences.

    @Test
    fun licences() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Budget"))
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

    /** Month right after **Delete category**, with "Category deleted" and Undo at the bottom. */
    @Test
    fun theSnackbarOfDeleteCategory() {
        seedMonth()
        start(ready = "Food")
        compose.openCategory("Rent")
        openMenu()
        compose.tap(R.string.budget_delete_category)
        compose.tap(R.string.budget_delete)
        compose.waitForText(words(R.string.budget_category_deleted))
        compose.waitForGone(rowMatcher("Rent, "))
        captureWindows("CategoryDeleted")
    }

    /** An Undo the database refuses: "Could not change your budget. Try again.", still with Undo. */
    @Test
    fun theSnackbarOfAnUndoTheDatabaseRefuses() {
        seedMonth()
        start(ready = "Food")
        compose.openCategory("Rent")
        openMenu()
        compose.tap(R.string.budget_delete_category)
        compose.tap(R.string.budget_delete)
        compose.waitForText(words(R.string.budget_category_deleted))
        refuseWritesTo(CategoryEntity.TABLE)
        compose.tap(DesignR.string.shk_undo)
        compose.waitForText(words(R.string.budget_could_not_change))
        captureWindows("UndoFailedSnackbar")
    }

    /** A limit saved after its month ended: "December 2026 has ended. Nothing was changed." */
    @Test
    fun theSnackbarOfALimitSavedAfterItsMonthEnded() {
        openTheLimitOfFood()
        compose.onNode(field(words(R.string.budget_amount))).performTextReplacement("600")
        // After December ended.
        testApp.test.clock.nowMillis = LocalDateTime.of(2027, 1, 2, 0, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        compose.tap(R.string.budget_save)
        compose.waitForText(words(R.string.budget_month_ended, "December 2026"))
        compose.waitForGone(hasText(words(R.string.budget_limit_for, "Food")))
        // Behind the snackbar, the screen moves on to January, on the tablet in both panes. That takes another read.
        compose.waitForText(words(R.string.budget_no_entries, "January 2027"))
        if (config.device == ScreenshotConfig.Device.Tablet) compose.waitForText("January 2027")
        captureWindows("MonthEndedSnackbar")
    }

    /** A currency the database refuses: "Could not save the currency. Try again." over Settings. */
    @Test
    fun theSnackbarOfACurrencyTheDatabaseRefuses() {
        openSettings()
        refuseWritesTo(SettingsEntity.TABLE)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.onNode(field(words(MoneyR.string.money_search_currencies))).performTextInput("eur")
        compose.tap(hasText(BudgetFormat(RuntimeEnvironment.getApplication().resources, Locale.getDefault()).currencyRow("EUR")))
        compose.waitForText(words(R.string.budget_currency_not_saved))
        captureWindows("CurrencyNotSavedSnackbar")
    }

    /** Starts Budget on [seedMonth] and opens the limit dialog of Food, which holds its limit of 500.00 GEL. */
    private fun openTheLimitOfFood() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.waitForText(words(R.string.budget_limit_for, "Food"))
    }

    /**
     * Opens the menu of the top bar in front: on a tablet with a category
     * open beside Month, the category's, the one furthest to the right.
     */
    private fun openMenu() {
        val menu = hasContentDescription(words(DesignR.string.shk_more_options)) and hasClickAction()
        compose.waitFor(menu)
        val menus = compose.onAllNodes(menu)
        val last = menus.fetchSemanticsNodes().withIndex().maxBy { it.value.boundsInRoot.left }.index
        menus[last].tapAsTalkBack()
        compose.waitForIdle()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Budget on Month, and waits until it shows [ready]. The clock of the phone is the 24-hour one of the spec's examples. */
    private fun start(ready: String = words(R.string.budget_month_empty_body)) {
        use24HourClock()
        scenario = ActivityScenario.launch(BudgetActivity::class.java)
        compose.waitForText(ready)
    }

    // The damaged file.

    /** The question in place of every screen, while `budget.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.budget_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.budget_damaged_start_empty))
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

    /** The question on a phone that lost `budget.db`, but not its write-ahead file. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.budget_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), BudgetDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where nothing of `budget.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.budget_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The file is lost before Budget makes its objects, as at a start of the app. */
    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), BudgetDatabase.FILE_NAME)
        start(words(R.string.budget_lost_title))
    }

    /** The write-ahead file is there before Budget makes its objects, as at a start of the app. */
    private fun startWithALostFile() {
        loseAllButChanges(ApplicationProvider.getApplicationContext(), BudgetDatabase.FILE_NAME)
        start(words(R.string.budget_lost_title))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), BudgetDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    /** Starts Budget with GEL as the settings currency, waits until Month shows [ready], and opens Settings, with all of its sections. */
    private fun openSettings(ready: String = words(R.string.budget_month_empty_body)) {
        seed { setCurrency("GEL") }
        start(ready)
        compose.tap(R.string.budget_settings)
        compose.waitForSettings()
    }

    /** Taps the row [row] of Settings and picks [document] in the file picker that Budget opens with [action]. */
    private fun pick(row: Int, action: String, document: Uri) {
        compose.tap(row)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == action }
        compose.theOpenedScreenCloses(shown, picked = document)
    }

    /**
     * December 2026, in Georgian lari: Food, 320.50 of a limit of 500.00
     * GEL, and 40.00 USD; Transport, 60.00 of 50.00 GEL, over; Gifts,
     * without a limit, 85.00 GEL and 12.00 USD; Rent, with nothing spent;
     * a coffee in No category; and Salary, 3,000.00 GEL received. In
     * November, a card for Gifts, and Transport's limit of 50.00 GEL.
     */
    private fun seedMonth() = seed {
        setCurrency("GEL")
        val food = newCategory("Food")
        setLimit(food.id, DECEMBER, Money(50_000, "GEL"))
        newEntry(30_800, food, note = "Groceries", day = TODAY.minusDays(2))
        newEntry(1_250, food, note = "Lunch")
        newEntry(4_000, food, note = "Dinner in Berlin", day = TODAY.minusDays(5), currency = "USD")
        val transport = newCategory("Transport")
        setLimit(transport.id, Months.of(YearMonth.of(2026, 11)), Money(5_000, "GEL"))
        newEntry(6_000, transport, note = "Taxi to the airport", day = TODAY.minusDays(1))
        val gifts = newCategory("Gifts")
        newEntry(8_500, gifts, note = "Flowers", day = TODAY.minusDays(1))
        newEntry(1_200, gifts, note = "Card", day = TODAY.minusDays(5), currency = "USD")
        newEntry(2_400, gifts, note = "Card shop", day = TODAY.minusMonths(1))
        newCategory("Rent")
        newEntry(780, note = "Coffee")
        newEntry(300_000, newCategory("Salary", Kind.INCOME), day = TODAY.withDayOfMonth(1))
    }

    companion object {
        private const val THREE_DAYS = 3 * 86_400_000L

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.budget_version)))

        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.budget_save)))

        /** A list of rows, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val IS_A_LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        /** The list of Month, of an open category on a phone, or of Entries. */
        private val LIST = hasScrollAction() and IS_A_LIST

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
