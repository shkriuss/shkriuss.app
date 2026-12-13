package app.shkriuss.budget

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
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.EntryEntity
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.shkriuss.core.design.R as DesignR

/**
 * Screenshots of every screen, sheet, dialog and menu of Budget
 * (docs/apps/budget/spec.md, "Screens"), in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0,
 * tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user
 * would have, on Wednesday 16 December 2026 at 09:30, with Georgian lari
 * as the settings currency.
 *
 * A screen that scrolls is captured to its end, in parts, and so is the
 * form, a bottom sheet at every width. On the phone an open category is
 * in place of Month; on the tablet it is beside Month. A dialog or a menu
 * is captured once, over the screen.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedBudgetApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<BudgetActivity>? = null

    @After
    fun closeTheScreen() {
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
     * bar keeps that month.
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

    /** The menu of a category, with **Rename** and **Delete category**. */
    @Test
    fun theMenuOfACategory() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        openMenu()
        captureWindows("CategoryMenu")
    }

    /** "Delete the category Food?", with the count of its entries. */
    @Test
    fun theQuestionOfDeleteCategory() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        openMenu()
        compose.tap(R.string.budget_delete_category)
        compose.waitForText(words(R.string.budget_delete_category_question, "Food"))
        captureWindows("DeleteCategory")
    }

    /** "Limit for Food", with the limit that counts, and **No limit**. */
    @Test
    fun theLimitDialog() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.waitForText(words(R.string.budget_limit_for, "Food"))
        captureWindows("LimitDialog")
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
        compose.tap(R.string.budget_add_entry)
        compose.onNode(field(words(R.string.budget_amount))).performTextInput("12.505")
        compose.onNode(field(words(R.string.budget_note))).performTextInput("A long note about the market. ".repeat(4))
        compose.tap(R.string.budget_save)
        compose.waitFor(hasError("GEL has 2 decimal places."))
        compose.captureWholeWindows("FormErrors", config, FORM)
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

    /** "Rename category", with a name too long. */
    @Test
    fun theDialogOfRenameWithItsError() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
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
        compose.waitFor(hasText(words(R.string.budget_all_currencies)) and isHeading())
        captureWindows("CurrencyDialog")
    }

    /** A search with no match: "No currency matches." */
    @Test
    fun theCurrencyDialogWithNoMatch() {
        seed { setCurrency("GEL") }
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.onNode(field(words(R.string.budget_search_currencies))).performTextInput("zzz")
        compose.waitForText(words(R.string.budget_no_currency_matches))
        captureWindows("CurrencyNoMatch")
    }

    // Settings.

    @Test
    fun settings() {
        seed { setCurrency("GEL") }
        start()
        compose.tap(R.string.budget_settings)
        compose.waitFor(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.captureWholeScreen("Settings", config)
    }

    /** Month right after **Delete category**, with "Category deleted" and Undo at the bottom. */
    @Test
    fun theSnackbarOfDeleteCategory() {
        seedMonth()
        start(ready = "Food")
        compose.tap(rowMatcher("Rent, "))
        openMenu()
        compose.tap(R.string.budget_delete_category)
        compose.tap(R.string.budget_delete)
        compose.waitForText(words(R.string.budget_category_deleted))
        compose.waitForGone(rowMatcher("Rent, "))
        captureWindows("CategoryDeleted")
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
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Budget on Month, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.budget_month_empty_body)) {
        scenario = ActivityScenario.launch(BudgetActivity::class.java)
        compose.waitForText(ready)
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
        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.budget_save)))

        /** A list of rows, not the navigation rail, which scrolls too on a tablet at font scale 2.0. */
        private val IS_A_LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        /** The list of Month, of an open category on a phone, or of Entries. */
        private val LIST = hasScrollAction() and IS_A_LIST

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
