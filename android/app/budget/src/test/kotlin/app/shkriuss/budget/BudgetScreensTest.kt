package app.shkriuss.budget

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.budget.CategoryLine
import app.shkriuss.feature.budget.CurrencyCard
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.NewEntry
import app.shkriuss.feature.budget.Progress
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.ui.BudgetFormat
import java.math.BigInteger
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Budget's screens do and what TalkBack hears
 * (docs/apps/budget/spec.md, "Screens" and "TalkBack"), with the real
 * activity and the app lock off, on Wednesday 16 December 2026 at 09:30,
 * with Georgian lari as the settings currency. The phone's language is US
 * English, so dates read "Wed, Dec 16". The rules behind the screens have
 * their own tests in feature/budget; these check what the user sees and
 * does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedBudgetApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<BudgetActivity>

    /** What the screens write, in the test's language. */
    private val format = BudgetFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.getDefault())

    @Before
    fun inGeorgianLari() {
        seed { setCurrency("GEL") }
    }

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Budget on Month, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.budget_month_empty_title, "December 2026")) {
        scenario = ActivityScenario.launch(BudgetActivity::class.java)
        compose.waitForText(ready)
    }

    // The month bar.

    @Test
    fun budgetStartsOnThisMonthAndAnEmptyMonthSaysWhatToDo() {
        start()

        compose.onNode(hasText("December 2026") and isHeading())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(words(R.string.budget_month_empty_body)).assertExists()
        compose.onNode(hasContentDescription(words(R.string.budget_previous_month)) and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription(words(R.string.budget_next_month)) and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription(words(R.string.budget_add_entry)) and hasClickAction()).assertExists()
        assertNoText(words(R.string.budget_this_month))
    }

    @Test
    fun aMoveOnMonthMovesEntriesTooAndThisMonthComesBack() {
        start()
        compose.tap(R.string.budget_previous_month)

        compose.waitFor(hasText("November 2026") and isHeading())
        compose.onNodeWithText(words(R.string.budget_month_empty_title, "November 2026")).assertExists()
        destination(R.string.budget_entries)
        compose.waitForText(words(R.string.budget_no_entries, "November 2026"))
        compose.onNode(hasText("November 2026") and isHeading()).assertExists()
        compose.tap(R.string.budget_this_month)

        compose.waitForText(words(R.string.budget_no_entries, "December 2026"))
        assertNoText(words(R.string.budget_this_month))
        compose.tap(R.string.budget_next_month)
        compose.waitForText(words(R.string.budget_no_entries, "January 2027"))
    }

    @Test
    fun inTheLastMonthNextMonthIsOff() {
        // The phone's clock is in the last month Budget keeps.
        testApp.test.clock.nowMillis = LocalDateTime.of(2100, 12, 31, 9, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        start(ready = words(R.string.budget_month_empty_title, "December 2100"))

        compose.onNode(hasContentDescription(words(R.string.budget_next_month)) and hasClickAction()).assertIsNotEnabled()
        compose.tap(R.string.budget_previous_month)
        compose.waitFor(hasText("November 2100") and isHeading())
    }

    // Month.

    @Test
    fun anEntryAddedFromMonthShowsOnItsCardAndUnderNoCategory() {
        start()
        compose.tap(R.string.budget_add_entry)
        compose.waitForText(words(R.string.budget_new_entry))

        compose.field(words(R.string.budget_amount)).assertIsFocused()
        compose.onNode(hasText(words(R.string.budget_spending)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        compose.onNode(readsAs("${words(R.string.budget_currency)}, ${format.currencyRow("GEL")}")).assertExists()
        compose.onNode(readsAs("${words(R.string.budget_category)}, ${words(R.string.budget_no_category)}")).assertExists()
        compose.onNode(readsAs("${words(R.string.budget_date)}, ${format.formDate(TODAY)}")).assertExists()
        // No Delete and no Add again for a new entry.
        assertNoText(words(R.string.budget_delete))
        assertNoText(words(R.string.budget_add_again))
        compose.field(words(R.string.budget_amount)).performTextInput("12.50")
        compose.field(words(R.string.budget_note)).performTextInput("Lunch")
        compose.tap(R.string.budget_save)

        compose.waitForText(words(R.string.budget_entry_added))
        val card = format.cardSpoken(CurrencyCard("GEL", BigInteger.valueOf(1250), BigInteger.ZERO))
        compose.waitFor(readsAs(card))
        compose.onNode(hasText(words(R.string.budget_spending)) and isHeading()).assertExists()
        compose.row("${words(R.string.budget_no_category)}, ").assert(hasText("12.50 GEL"))
        val stored = storedEntries().single()
        assertEquals(Money(1250, "GEL"), stored.money)
        assertEquals(Kind.SPENDING, stored.kind)
        assertEquals(NO_CATEGORY, stored.categoryId)
        assertEquals(TODAY, stored.day)
        assertEquals("Lunch", stored.note)
    }

    /** There Android has a format of its own for the euro, the currency of the region (`MoneyFormat.spoken`). */
    @Test
    @Config(qualifiers = "+en-rDE")
    fun aMonthWithAmountsShowsInEnglishWithGermanyAsRegion() {
        seed {
            addEntry(NewEntry(Kind.SPENDING, Money(1250, "GEL"), NO_CATEGORY, TODAY, "Lunch"))
            addEntry(NewEntry(Kind.SPENDING, Money(300, "EUR"), NO_CATEGORY, TODAY, "Coffee"))
        }
        start(ready = words(R.string.budget_spending))

        assertEquals(Locale.forLanguageTag("en-DE"), Locale.getDefault())
        compose.waitFor(readsAs(format.cardSpoken(CurrencyCard("GEL", BigInteger.valueOf(1250), BigInteger.ZERO))))
        compose.waitFor(readsAs(format.cardSpoken(CurrencyCard("EUR", BigInteger.valueOf(300), BigInteger.ZERO))))
        destination(R.string.budget_entries)
        compose.waitForText("Lunch")
        compose.row("${words(R.string.budget_no_category)}, Coffee").assert(hasText("3,00 EUR", substring = true))
    }

    @Test
    fun aWrongAmountSaysWhyUnderTheFieldAndNothingIsWritten() {
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(R.string.budget_save)

        compose.waitFor(hasError(words(MoneyR.string.money_amount_empty)))
        compose.field(words(R.string.budget_amount)).performTextInput("12.505")
        compose.waitFor(hasError("GEL has 2 decimal places."))
        compose.field(words(R.string.budget_amount)).performTextReplacement("0")
        compose.waitFor(hasError(words(MoneyR.string.money_amount_zero)))
        assertTrue(storedEntries().isEmpty())
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysASaveWithAWrongAmountScrollsToIt() {
        start()
        compose.openNewEntry()
        repeat(2) {
            compose.onNode(hasText(words(R.string.budget_save)) and hasClickAction()).performScrollTo()
            compose.field(words(R.string.budget_amount)).assertIsNotDisplayed()
            compose.tap(R.string.budget_save)

            compose.waitFor(hasError(words(MoneyR.string.money_amount_empty)))
            compose.field(words(R.string.budget_amount)).assertIsDisplayed()
        }
        assertTrue(storedEntries().isEmpty())
    }

    @Test
    fun theAmountIsReadWithTheNameOfItsCurrency() {
        start()
        compose.tap(R.string.budget_add_entry)
        compose.waitForText(words(R.string.budget_new_entry))

        // The box shows "GEL"; TalkBack reads the name, with the label.
        compose.field(words(R.string.budget_amount)).assert(hasText(format.currencyName("GEL"))).assert(!hasText("GEL"))
    }

    @Test
    fun aDayChosenInTheDatePickerIsTheDayOfTheEntry() {
        val tenth = TODAY.withDayOfMonth(10)
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(readsAs("${words(R.string.budget_date)}, ${format.formDate(TODAY)}"))
        // Material 3 reads a day as "Thursday, December 10, 2026".
        compose.tap(hasText("December 10, 2026", substring = true))
        compose.tap(DesignR.string.shk_ok)

        compose.waitFor(readsAs("${words(R.string.budget_date)}, ${format.formDate(tenth)}"))
        compose.field(words(R.string.budget_amount)).performTextInput("3")
        compose.tap(R.string.budget_save)
        compose.waitForText(words(R.string.budget_entry_added))
        assertEquals(tenth, storedEntries().single().day)
    }

    @Test
    fun aRowAgainstALimitIsOneItemAndItsBarIsNone() {
        val food = seed {
            val food = newCategory("Food")
            setLimit(food.id, DECEMBER, Money(50_000, "GEL"))
            newEntry(32_050, food, note = "Lunch")
            food
        }
        start(ready = "Food")

        val line = "320.50 of 500.00 GEL · 179.50 left"
        compose.row("Food, ").assert(hasText(line))
        compose.row("Food, ").assert(hasContentDescription(format.lineSpoken("Food", lineOf(32_050, 50_000), Kind.SPENDING)))
        assertTrue(compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().isEmpty())
        assertEquals(food.id, storedCategories().single().id)
    }

    @Test
    fun aSectionWithNoRowIsLeftOut() {
        seed { newCategory("Salary", Kind.INCOME) }
        start(ready = "Salary")

        compose.onNode(hasText(words(R.string.budget_income)) and isHeading()).assertExists()
        compose.row("Salary, ").assert(hasContentDescription("Salary, ${words(R.string.budget_nothing_received_spoken)}"))
        assertNoText(words(R.string.budget_spending))
    }

    @Test
    fun aCategoryOpensInPlaceWithItsLimitAndEntriesAndBackGoesToMonth() {
        val lunch = seed {
            val food = newCategory("Food")
            setLimit(food.id, DECEMBER, Money(50_000, "GEL"))
            newEntry(32_050, food, note = "Lunch")
        }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))

        compose.waitFor(hasContentDescription(words(DesignR.string.shk_back)) and hasClickAction())
        compose.onNode(hasText("Food") and isHeading()).assertExists()
        compose.row("${words(R.string.budget_limit)}, ").assert(hasText("500.00 GEL a month\nFrom December 2026"))
        val spoken = format.entrySpoken(format.longDay(TODAY, TODAY.year), lunch)
        compose.onNode(readsAs(spoken))
            .assert(hasText(format.shortDay(TODAY, TODAY.year)))
            .assert(hasText("Lunch"))
            .assert(hasEditAction)
        pressBack()

        compose.waitFor(hasText(words(R.string.budget_spending)) and isHeading())
        assertNoText(words(R.string.budget_limit))
    }

    @Test
    @Config(qualifiers = TABLET)
    fun fromEightHundredFortyDpTheCategoryOpensBesideMonth() {
        seed { newCategory("Food") }
        start(ready = "Food")

        compose.onNodeWithText(words(R.string.budget_choose_category)).assertExists()
        compose.tap(rowMatcher("Food, "))

        compose.waitForText(words(R.string.budget_no_entries, "December 2026"))
        compose.row("Food, ").assertIsSelected()
        // The list is beside it: no Back.
        assertTrue(compose.onAllNodes(hasContentDescription(words(DesignR.string.shk_back))).fetchSemanticsNodes().isEmpty())
        compose.onNode(hasText(words(R.string.budget_month_empty_title, "December 2026"))).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = TABLET)
    fun besideMonthEachCategoryOpensAtItsTop() {
        seed {
            val food = newCategory("Food")
            val drinks = newCategory("Drinks")
            for (day in 1..30) {
                newEntry(100, food, day = TODAY.withDayOfMonth(day))
                newEntry(200, drinks, day = TODAY.withDayOfMonth(day))
            }
        }
        start(ready = "Food")
        val limit = rowMatcher("${words(R.string.budget_limit)}, ")
        compose.tap(rowMatcher("Food, "))
        compose.waitFor(limit)
        // To the last row of the category's list.
        val list = compose.onNode(hasScrollAction() and hasAnyDescendant(limit))
        list.performScrollToIndex(list.fetchSemanticsNode().config[SemanticsProperties.CollectionInfo].rowCount - 1)
        compose.waitForGone(limit)

        compose.tap(rowMatcher("Drinks, "))
        compose.waitFor(hasText("Drinks") and isHeading())
        compose.waitFor(limit)
        compose.onNode(limit).assertIsDisplayed()
    }

    @Test
    fun theLimitDialogSetsALimitFromTheShownMonth() {
        seed {
            val food = newCategory("Food")
            newEntry(32_050, food)
        }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, ${words(R.string.budget_no_limit)}"))

        compose.waitForText(words(R.string.budget_limit_for, "Food"))
        compose.onNodeWithText(words(R.string.budget_limit_counts_from, "December 2026")).assertExists()
        // No limit counts yet, so there is none to take away.
        assertTrue(compose.onAllNodes(inDialog(hasText(words(R.string.budget_no_limit)) and hasClickAction())).fetchSemanticsNodes().isEmpty())
        compose.field(words(R.string.budget_amount)).assertIsFocused()
        compose.field(words(R.string.budget_amount)).performTextInput("500")
        compose.tap(R.string.budget_save)

        compose.waitForText("500.00 GEL a month\nFrom December 2026")
        pressBack()
        compose.waitForText("320.50 of 500.00 GEL · 179.50 left")
    }

    @Test
    fun noLimitTakesAwayTheLimitThatCounts() {
        seed {
            val food = newCategory("Food")
            setLimit(food.id, DECEMBER, Money(50_000, "GEL"))
        }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))

        compose.waitForText(words(R.string.budget_limit_for, "Food"))
        compose.onNode(hasText("500.00") and IS_EDITABLE).assertExists()
        compose.tap(inDialog(hasText(words(R.string.budget_no_limit))))

        compose.waitFor(rowMatcher("${words(R.string.budget_limit)}, ${words(R.string.budget_no_limit)}"))
        compose.onNode(hasText("500.00 GEL a month", substring = true)).assertDoesNotExist()
    }

    @Test
    fun inAPastMonthTheRowLimitOpensNothing() {
        val november = Months.of(YearMonth.of(2026, 11))
        seed {
            val food = newCategory("Food")
            setLimit(food.id, november, Money(50_000, "GEL"))
        }
        start(ready = "Food")
        compose.tap(R.string.budget_previous_month)
        compose.waitFor(hasText("November 2026") and isHeading())
        compose.tap(rowMatcher("Food, "))

        compose.waitForText(words(R.string.budget_past_months), substring = true)
        val limit = compose.onNode(hasText(words(R.string.budget_limit)) and hasText(words(R.string.budget_past_months), substring = true))
        assertFalse(limit.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
    }

    @Test
    fun deleteCategoryAsksWithTheCountOfItsEntriesAndUndoBringsItBack() {
        seed {
            val food = newCategory("Food")
            newEntry(1_250, food)
            newEntry(2_000, food, day = TODAY.minusMonths(1))
        }
        start(ready = "Food")
        compose.openCategory("Food")
        openMenu()
        compose.tap(R.string.budget_delete_category)

        compose.waitForText(words(R.string.budget_delete_category_question, "Food"))
        compose.onNodeWithText("Its 2 entries stay, under No category.").assertExists()
        compose.tap(R.string.budget_delete)

        compose.waitForText(words(R.string.budget_category_deleted))
        compose.waitFor(hasText(words(R.string.budget_spending)) and isHeading())
        assertTrue(storedCategories().isEmpty())
        // Its entries are not changed.
        assertEquals(1, storedEntries().size)
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(rowMatcher("Food, "))
        assertEquals(listOf("Food"), storedCategories().map { it.name })
    }

    @Test
    fun noCategoryHasNoMenu() {
        seed { newEntry(1_250) }
        start(ready = words(R.string.budget_no_category))
        compose.tap(rowMatcher("${words(R.string.budget_no_category)}, "))

        compose.waitFor(hasText(words(R.string.budget_no_category)) and isHeading())
        assertTrue(compose.onAllNodes(hasContentDescription(words(DesignR.string.shk_more_options))).fetchSemanticsNodes().isEmpty())
        // No category has no limit.
        assertNoText(words(R.string.budget_limit))
    }

    // The category dialog.

    @Test
    fun aNewCategoryFromMonthHasItsKindToChoose() {
        start()
        openMenu()
        compose.tap(R.string.budget_new_category)

        compose.field(words(R.string.budget_name)).assertIsFocused()
        compose.field(words(R.string.budget_name)).performTextInput("Salary")
        compose.tap(R.string.budget_income)
        compose.tap(R.string.budget_save)

        compose.waitFor(rowMatcher("Salary, "))
        compose.onNode(hasText(words(R.string.budget_income)) and isHeading()).assertExists()
        assertEquals(Kind.INCOME, storedCategories().single().kind)
    }

    @Test
    fun aNameTooLongSaysSoUnderTheField() {
        start()
        openMenu()
        compose.tap(R.string.budget_new_category)
        compose.field(words(R.string.budget_name)).performTextInput("x".repeat(41))
        compose.tap(R.string.budget_save)

        compose.waitFor(hasError("A name has at most 40 characters."))
        assertTrue(storedCategories().isEmpty())
    }

    // The entry form.

    @Test
    fun newCategoryFromTheFormIsOfTheEntrysKindAndIsChosen() {
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(readsAs("${words(R.string.budget_category)}, ${words(R.string.budget_no_category)}"))

        compose.waitFor(hasText(words(R.string.budget_no_category)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
        compose.onNode(hasText(words(R.string.budget_no_category)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
        compose.tap(R.string.budget_new_category)
        compose.field(words(R.string.budget_name)).performTextInput("Food")
        // The Save of the dialog, the one beside the field Name, over the form's.
        compose.tap(hasText(words(R.string.budget_save)) and hasAnyAncestor(hasAnyDescendant(field(words(R.string.budget_name)))))

        compose.waitFor(readsAs("${words(R.string.budget_category)}, Food"))
        assertEquals(Kind.SPENDING, storedCategories().single().kind)
    }

    @Test
    fun theCurrencyDialogSearchesByCodeOrNameAndChoosesOne() {
        start()
        compose.tap(R.string.budget_add_entry)
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))

        compose.waitFor(hasText(words(MoneyR.string.money_in_use)) and isHeading())
        compose.onNode(hasText(words(MoneyR.string.money_all_currencies)) and isHeading()).assertExists()
        compose.field(words(MoneyR.string.money_search_currencies)).performTextInput("zzz")
        compose.waitForText(words(MoneyR.string.money_no_currency_matches))
        compose.onNodeWithText(words(MoneyR.string.money_no_currency_matches))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.field(words(MoneyR.string.money_search_currencies)).performTextReplacement("usd")
        compose.tap(hasText(format.currencyRow("USD")))

        compose.waitFor(readsAs("${words(R.string.budget_currency)}, ${format.currencyRow("USD")}"))
        compose.field(words(R.string.budget_amount)).performTextInput("3")
        compose.tap(R.string.budget_save)
        compose.waitForText(words(R.string.budget_entry_added))
        assertEquals(Money(300, "USD"), storedEntries().single().money)
    }

    /**
     * An amount, a note, a category's name and a search are the user's
     * own: the keyboard is asked not to learn them, and may still suggest
     * (spec, "The entry form", points 2 and 6, "The category dialog",
     * point 1, "The limit dialog", point 1, and "The currency dialog",
     * point 1). The form is a sheet and each dialog a window of its own.
     */
    @Test
    fun theKeyboardIsAskedNotToLearnWhatIsTyped() {
        seed { setLimit(newCategory("Food").id, DECEMBER, Money(50_000, "GEL")) }
        start(ready = "Food")
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).assertIsFocused()
        assertTheKeyboardDoesNotLearn("the amount of an entry")
        focus(words(R.string.budget_note))
        assertTheKeyboardDoesNotLearn("the note")

        // Each dialog's Cancel is the one beside its field, over the form's.
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        focus(words(MoneyR.string.money_search_currencies))
        assertTheKeyboardDoesNotLearn("the search of currencies")
        compose.tap(hasText(words(R.string.budget_cancel)) and hasAnyAncestor(hasAnyDescendant(field(words(MoneyR.string.money_search_currencies)))))
        compose.waitForGone(field(words(MoneyR.string.money_search_currencies)))

        compose.tap(rowMatcher("${words(R.string.budget_category)}, "))
        compose.tap(R.string.budget_new_category)
        compose.field(words(R.string.budget_name)).assertIsFocused()
        assertTheKeyboardDoesNotLearn("a category's name")
        compose.tap(hasText(words(R.string.budget_cancel)) and hasAnyAncestor(hasAnyDescendant(field(words(R.string.budget_name)))))
        compose.waitForGone(field(words(R.string.budget_name)))
        compose.tap(R.string.budget_cancel)
        compose.waitForGone(hasText(words(R.string.budget_new_entry)))

        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.waitForText(words(R.string.budget_limit_for, "Food"))
        compose.field(words(R.string.budget_amount)).assertIsFocused()
        assertTheKeyboardDoesNotLearn("the amount of a limit")
    }

    @Test
    fun anEntryOpensFromEntriesAndDeleteHasUndo() {
        val lunch = seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        start(ready = "Food")
        destination(R.string.budget_entries)

        compose.waitFor(hasText(format.longDay(TODAY, TODAY.year)) and isHeading())
        compose.onNode(readsAs(format.entrySpoken("Food", lunch))).assert(hasEditAction).assert(hasText("12.50 GEL"))
        compose.tap(readsAs(format.entrySpoken("Food", lunch)))

        compose.waitForText(words(R.string.budget_edit_entry))
        compose.onNode(hasText("12.50") and IS_EDITABLE).assertExists()
        compose.onNodeWithText(words(R.string.budget_add_again)).assertExists()
        compose.tap(R.string.budget_delete)

        compose.waitForText(words(R.string.budget_entry_deleted))
        assertTrue(storedEntries().isEmpty())
        compose.tap(DesignR.string.shk_undo)
        compose.waitFor(readsAs(format.entrySpoken("Food", lunch)))
        assertEquals(listOf(lunch.id), storedEntries().map { it.id })
    }

    @Test
    fun addAgainOpensANewEntryLikeTheStoredOneForToday() {
        val earlier = TODAY.minusDays(3)
        val lunch = seed { newEntry(1_250, newCategory("Food"), note = "Lunch", day = earlier) }
        start(ready = "Food")
        destination(R.string.budget_entries)
        compose.tap(readsAs(format.entrySpoken("Food", lunch)))
        compose.waitForText(words(R.string.budget_edit_entry))

        // Only while the form has no change.
        compose.field(words(R.string.budget_note)).performTextInput("!")
        compose.waitForGone(hasText(words(R.string.budget_add_again)))
        compose.field(words(R.string.budget_note)).performTextReplacement("Lunch")
        compose.tap(R.string.budget_add_again)

        compose.waitForText(words(R.string.budget_new_entry))
        compose.onNode(hasText("12.50") and IS_EDITABLE).assertExists()
        compose.onNode(hasText("Lunch") and IS_EDITABLE).assertExists()
        compose.onNode(readsAs("${words(R.string.budget_category)}, Food")).assertExists()
        compose.onNode(readsAs("${words(R.string.budget_date)}, ${format.formDate(TODAY)}")).assertExists()
        assertEquals(listOf(lunch.id), storedEntries().map { it.id })
        compose.tap(R.string.budget_save)

        compose.waitForText(words(R.string.budget_entry_added))
        val again = storedEntries().single { it.id != lunch.id }
        assertEquals(listOf(lunch.money, lunch.categoryId, lunch.note, TODAY), listOf(again.money, again.categoryId, again.note, again.day))
    }

    /** A sheet covers the bottom of the screen under it, where the snackbar was. */
    @Test
    fun aFormThatOpensWhileUndoShowsHasItInReach() {
        val lunch = deleteLunch()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")

        // In the window of the sheet, and there alone.
        compose.waitFor(hasText(words(R.string.budget_entry_deleted)) and onTheSheet)
        compose.onAllNodes(hasText(words(R.string.budget_entry_deleted))).assertCountEquals(1)
        // Under the form's buttons, not over them.
        assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)
        compose.tap(hasText(words(DesignR.string.shk_undo)) and onTheSheet)

        compose.waitUntil(5_000) { storedEntries().map { it.id } == listOf(lunch.id) }
        // What was typed stays, and its Save says so on the screen.
        compose.onNode(field(words(R.string.budget_amount)) and hasText("7", substring = true)).assertExists()
        compose.tap(R.string.budget_save)
        compose.waitForGone(hasText(words(R.string.budget_new_entry)))
        compose.waitFor(hasText(words(R.string.budget_entry_added)))
        assertEquals(setOf(1_250L, 700L), storedEntries().map { it.money.minor }.toSet())
    }

    /** The words of a Save belong to the screen: on the sheet, which goes, TalkBack would announce them once more. */
    @Test
    fun entryAddedShowsOnTheScreenAndNeverOnTheSheet() {
        start()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.tap(R.string.budget_save)

        val added = hasText(words(R.string.budget_entry_added))
        compose.waitUntil(30_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(added and onTheSheet).assertCountEquals(0)
            compose.onAllNodes(added).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.autoAdvance = true
    }

    // Closing a form.

    @Test
    fun closingAFormWithAChangeAsksFirstAndKeepEditingBringsItBack() {
        start()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.budget_discard_question))
        // The question stands alone: the sheet under it has gone.
        compose.waitForGone(hasText(words(R.string.budget_new_entry)))

        compose.tap(R.string.budget_keep_editing)
        compose.waitFor(field(words(R.string.budget_amount)))
        compose.field(words(R.string.budget_amount)).assert(hasText("7"))
        compose.onNode(hasText(words(R.string.budget_discard_question))).assertDoesNotExist()
        compose.swipeTheSheetDown()
        compose.tap(R.string.budget_discard)

        compose.waitForGone(hasText(words(R.string.budget_discard_question)))
        compose.onNode(hasText(words(R.string.budget_new_entry))).assertDoesNotExist()
        assertTrue(storedEntries().isEmpty())
        // What was under the sheet can be used, and the next form starts empty.
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).assert(!hasText("7"))
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnceAndItOpensAgain() {
        start()
        repeat(2) {
            compose.openNewEntry()
            compose.swipeTheSheetDown()
            compose.waitForGone(hasText(words(R.string.budget_new_entry)))
            compose.onNode(hasText(words(R.string.budget_discard_question))).assertDoesNotExist()
        }
    }

    @Test
    fun aFormWhoseSaveWasRefusedAsksBeforeItClosesAndStillSaysSo() {
        start()
        refuseWritesTo("entry")
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        compose.tap(R.string.budget_save)
        errorLine(words(R.string.budget_entry_not_saved))
        compose.swipeTheSheetDown()

        compose.tap(R.string.budget_keep_editing)
        errorLine(words(R.string.budget_entry_not_saved)).assertIsDisplayed()
        compose.field(words(R.string.budget_amount)).assert(hasText("7"))
    }

    /** The sheet has gone while the question shows, so an Undo that showed on it goes back to the screen. */
    @Test
    fun theUndoOnAFormThatAsksMovesBackToTheScreen() {
        val lunch = deleteLunch()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        compose.waitFor(hasText(words(R.string.budget_entry_deleted)) and onTheSheet)
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.budget_discard_question))

        compose.waitFor(hasText(words(R.string.budget_entry_deleted)) and !onTheSheet)
        compose.tap(R.string.budget_discard)
        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(5_000) { storedEntries().map { it.id } == listOf(lunch.id) }
    }

    /** A tap on **Currency** can come just before the sheet goes. A dialog over the question would change a form that takes no change. */
    @Test
    fun theDialogsOfTheFormGoWhenTheQuestionShows() {
        start()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        val dialogs = listOf(R.string.budget_currency to field(words(MoneyR.string.money_search_currencies)), R.string.budget_date to hasText(words(DesignR.string.shk_ok)))
        for ((row, dialog) in dialogs) {
            compose.tap(rowMatcher("${words(row)}, "))
            compose.waitFor(dialog)
            compose.swipeTheSheetDown()
            compose.waitForText(words(R.string.budget_discard_question))
            compose.waitForGone(dialog)
            compose.tap(R.string.budget_keep_editing)
            compose.waitFor(field(words(R.string.budget_amount)))
            compose.onNode(dialog).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatComesBackShowsThatItsSaveWasRefused() {
        start()
        refuseWritesTo("entry")
        compose.openNewEntry()
        aRefusedSaveSaysSoInSight(swipe = true)
        // The keyboard would cover the words.
        compose.field(words(R.string.budget_amount)).assertIsNotFocused()
    }

    /** The snackbar takes its room from the form, also once the form has come back and scrolled. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun aRefusedSaveIsInSightAlsoWhileUndoShowsUnderTheForm() {
        deleteLunch()
        refuseWritesTo("entry")
        for (swipe in listOf(false, true)) {
            compose.openNewEntry()
            compose.waitFor(hasText(words(R.string.budget_entry_deleted)) and onTheSheet)
            aRefusedSaveSaysSoInSight(swipe)
            assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)

            // The same after Keep editing, at once too, when the sheet has not quite gone.
            for (atOnce in listOf(false, true)) {
                askAndKeepEditing(atOnce)
                assertShowsWhole(hasText(words(R.string.budget_entry_not_saved)))
                assertShowsWhole(save)
                assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)
            }
            compose.tap(R.string.budget_cancel)
            compose.waitForGone(hasText(words(R.string.budget_new_entry)))
        }
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.budget_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        compose.swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.budget_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /**
     * Saves the open form of a new entry while the database waits, which
     * refuses it then. With [swipe] the sheet is swiped away meanwhile, and
     * the form comes back. Its words are in sight with Save under them:
     * at the edge of the window they would be under a phone's navigation
     * bar, which Robolectric does not have.
     */
    private fun aRefusedSaveSaysSoInSight(swipe: Boolean) {
        compose.field(words(R.string.budget_amount)).performTextInput("7")
        testApp.test.databaseWork.close()
        compose.onNode(save).performScrollTo()
        compose.tap(R.string.budget_save)
        if (swipe) {
            compose.swipeTheSheetDown()
            compose.waitForGone(field(words(R.string.budget_amount)))
        }
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.budget_entry_not_saved))
        compose.waitForIdle()
        assertShowsWhole(hasText(words(R.string.budget_entry_not_saved)))
        assertShowsWhole(save)
    }

    /** A tap right after the start, before the database has answered. */
    @Test
    fun addAnEntryBeforeTheMonthIsReadOpensTheFormOnceItIs() {
        testApp.test.databaseWork.close()
        scenario = ActivityScenario.launch(BudgetActivity::class.java)
        repeat(2) { compose.tap(R.string.budget_add_entry) }
        assertNoText(words(R.string.budget_new_entry))
        testApp.test.databaseWork.open()

        compose.waitFor(field(words(R.string.budget_amount)))
        compose.onNode(readsAs("${words(R.string.budget_currency)}, ${format.currencyRow("GEL")}")).assertExists()
    }

    /**
     * Android keeps which dialog of the form is open, also when it stops
     * Budget. The form itself goes then, so its dialog must not open by
     * itself over the next one.
     */
    @Test
    fun aPickerStaysOverItsFormAfterATurnAndIsGoneAfterAStop() {
        val picker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()
        val monthIsRead = words(R.string.budget_month_empty_body)
        val state = Bundle()
        Robolectric.buildActivity(BudgetActivity::class.java).setup().use { first ->
            compose.waitForText(monthIsRead)
            compose.tap(R.string.budget_add_entry)
            compose.tap(rowMatcher("${words(R.string.budget_date)}, "))
            compose.waitFor(picker)

            first.recreate()
            compose.waitFor(picker)
            compose.waitForIdle()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(BudgetActivity::class.java).setup(state).use {
            compose.waitForText(monthIsRead)
            compose.openNewEntry()
            compose.waitForIdle()
            compose.onAllNodes(picker).assertCountEquals(0)
        }
    }

    @Test
    fun whenItsEntryIsDeletedElsewhereTheDatePickerGoesWithTheForm() {
        val lunch = seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        start(ready = "Food")
        destination(R.string.budget_entries)
        compose.tap(readsAs(format.entrySpoken("Food", lunch)))
        compose.tap(rowMatcher("${words(R.string.budget_date)}, "))
        val picker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()
        compose.waitFor(picker)

        // Frame by frame: the picker goes at once, while the sheet still slides down.
        compose.mainClock.autoAdvance = false
        seed { deleteEntry(lunch.id) }
        compose.waitUntil(5_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(picker).fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(hasText(words(R.string.budget_edit_entry))).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForGone(hasText(words(R.string.budget_edit_entry)))
    }

    @Test
    fun whenItsEntryIsDeletedElsewhereTheCurrencyDialogAndNewCategoryGoWithTheForm() {
        val (lunch, dinner) = seed {
            val food = newCategory("Food")
            newEntry(1_250, food, note = "Lunch") to newEntry(2_000, food, note = "Dinner")
        }
        start(ready = "Food")
        destination(R.string.budget_entries)
        val search = field(words(MoneyR.string.money_search_currencies))
        val name = field(words(R.string.budget_name))

        compose.tap(readsAs(format.entrySpoken("Food", lunch)))
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.waitFor(search)
        seed { deleteEntry(lunch.id) }
        compose.waitForGone(search)
        compose.waitForGone(hasText(words(R.string.budget_edit_entry)))

        compose.tap(readsAs(format.entrySpoken("Food", dinner)))
        compose.tap(rowMatcher("${words(R.string.budget_category)}, "))
        compose.tap(R.string.budget_new_category)
        compose.waitFor(name)
        compose.onNode(name).performTextInput("Gifts")
        seed { deleteEntry(dinner.id) }
        compose.waitForGone(name)
        compose.waitForGone(hasText(words(R.string.budget_edit_entry)))
        assertEquals(listOf("Food"), storedCategories().map { it.name })
    }

    @Test
    fun whenItsCategoryIsDeletedElsewhereTheCurrencyDialogGoesWithTheLimitDialog() {
        val food = seed { newCategory("Food").also { newEntry(1_250, it) } }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.tap(inDialog(rowMatcher("${words(R.string.budget_currency)}, ")))
        val search = field(words(MoneyR.string.money_search_currencies))
        compose.waitFor(search)

        seed { deleteCategory(food.id) }
        compose.waitForGone(search)
        compose.waitForGone(hasText(words(R.string.budget_limit_for, "Food")))
    }

    @Test
    fun incomeShowsWithAPlusAndIsReadAsReceived() {
        val salary = seed { newEntry(300_000, newCategory("Salary", Kind.INCOME)) }
        start(ready = "Salary")
        destination(R.string.budget_entries)

        compose.waitFor(readsAs(format.entrySpoken("Salary", salary)))
        compose.onNode(readsAs(format.entrySpoken("Salary", salary))).assert(hasText("+3,000.00 GEL"))
        assertTrue(format.entrySpoken("Salary", salary).contains(words(R.string.budget_received_spoken, "")))
    }

    @Test
    fun backFromEntriesAndSettingsGoesToMonth() {
        start()
        destination(R.string.budget_entries)
        compose.waitForText(words(R.string.budget_no_entries, "December 2026"))
        pressBack()
        compose.waitForText(words(R.string.budget_month_empty_body))

        destination(R.string.budget_settings)
        compose.waitForText(words(R.string.budget_section_money))
        pressBack()
        compose.waitForText(words(R.string.budget_month_empty_body))
        scenario.onActivity { assertFalse(it.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    // Settings.

    @Test
    fun settingsShowsTheCurrencyAndChoosingOneWritesIt() {
        start()
        destination(R.string.budget_settings)

        val row = "${words(R.string.budget_currency)}, ${format.currencyRow("GEL")}, ${words(R.string.budget_currency_help)}"
        compose.waitFor(readsAs(row))
        compose.onNode(hasText(words(R.string.budget_version))).assertExists()
        compose.tap(readsAs(row))
        compose.field(words(MoneyR.string.money_search_currencies)).performTextInput("eur")
        compose.tap(hasText(format.currencyRow("EUR")))

        compose.waitFor(readsAs("${words(R.string.budget_currency)}, ${format.currencyRow("EUR")}, ${words(R.string.budget_currency_help)}"))
        assertEquals("EUR", storedCurrency())
    }

    @Test
    fun aCurrencyTheDatabaseRefusesSaysSo() {
        start()
        destination(R.string.budget_settings)
        refuseWritesTo("settings")
        compose.tap(rowMatcher("${words(R.string.budget_currency)}, "))
        compose.field(words(MoneyR.string.money_search_currencies)).performTextInput("eur")
        compose.tap(hasText(format.currencyRow("EUR")))

        compose.waitForText(words(R.string.budget_currency_not_saved))
        assertEquals("GEL", storedCurrency())
    }

    @Test
    fun anEntryTheDatabaseRefusesSaysSoAboveTheButtonsAndTheFormStays() {
        start()
        refuseWritesTo("entry")
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("5")
        compose.tap(R.string.budget_save)

        val line = errorLine(words(R.string.budget_entry_not_saved)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val save = compose.onNode(hasText(words(R.string.budget_save)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("The line is above the buttons", line.bottom <= save.top)
        compose.onNode(hasText("5") and IS_EDITABLE).assertExists()
        assertTrue(storedEntries().isEmpty())
    }

    @Test
    fun aNewEntryWhile100000AreKeptIsRefusedAndTalkBackHearsWhy() {
        start()
        keep100000Entries()
        compose.openNewEntry()
        compose.field(words(R.string.budget_amount)).performTextInput("5")
        compose.tap(R.string.budget_save)

        errorLine("Budget keeps 100,000 entries. Delete some to add more.").assertIsDisplayed()
        compose.onNode(hasText("5") and IS_EDITABLE).assertExists()
        assertTrue(storedEntries().isEmpty())
    }

    @Test
    fun aCategoryTheDatabaseRefusesSaysSoUnderTheName() {
        start()
        openMenu()
        compose.tap(R.string.budget_new_category)
        compose.field(words(R.string.budget_name)).performTextInput("Food")
        refuseWritesTo("category")
        compose.tap(R.string.budget_save)

        compose.waitFor(hasError(words(R.string.budget_category_not_saved)))
        compose.onNode(hasText("Food") and IS_EDITABLE).assertExists()
        assertTrue(storedCategories().isEmpty())
    }

    // Sync.

    @Test
    fun theSwitchTurnsSyncOnAndThenEachWriteOfBudgetPokesTheSyncApp() {
        val sync = testApp.test.syncApp
        sync.passes = true
        sync.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        start()
        destination(R.string.budget_settings)
        compose.waitForSettings()
        compose.tap(SyncR.string.appsync_switch)
        // The settings record of the set-up waits to be sent.
        compose.waitForText(words(SyncR.string.appsync_has_changes))
        assertTrue(runBlocking { testApp.test.services.sync.now()!!.isOn })
        assertEquals("turning on pokes", 1, sync.pokes.get())

        val food = seed { checkNotNull(addCategory("Food", Kind.SPENDING)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 2 }
        val lunch = seed { checkNotNull(addEntry(NewEntry(Kind.SPENDING, Money(1_250, "GEL"), food.id, TODAY, "Lunch"))) }
        compose.waitUntil(5_000) { sync.pokes.get() == 3 }
        seed { setLimit(food.id, DECEMBER, Money(50_000, "GEL")) }
        compose.waitUntil(5_000) { sync.pokes.get() == 4 }
        seed { setCurrency("USD") }
        compose.waitUntil(5_000) { sync.pokes.get() == 5 }
        val undo = seed { checkNotNull(deleteEntry(lunch.id)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 6 }
        // The wipe lets the deletion go.
        seed { wipe(undo) }
        compose.waitUntil(5_000) { sync.pokes.get() == 7 }

        // The switch turns it off again. That a write then pokes nothing is checked without timing in DataAppSyncTest of core/sync-client.
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(5_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == false } }
    }

    @Test
    fun openSyncShowsOnlyWhileTheSyncAppPasses() {
        start()
        destination(R.string.budget_settings)
        compose.waitForSettings()
        compose.onAllNodes(hasText(words(SyncR.string.appsync_open_sync))).assertCountEquals(0)

        testApp.test.syncApp.passes = true
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.tap(SyncR.string.appsync_open_sync)
        // The Sync app is checked again off the main thread before it opens.
        compose.waitUntil(5_000) {
            var opened: android.content.Intent? = null
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { assertEquals("open.sync", shadowOf(it).nextStartedActivity.action) }
    }

    @Test
    fun aLimitTheDatabaseRefusesSaysSoUnderTheAmount() {
        seed { newEntry(1_250, newCategory("Food")) }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.field(words(R.string.budget_amount)).performTextInput("500")
        refuseWritesTo("month_limit")
        compose.tap(R.string.budget_save)

        compose.waitFor(hasError(words(R.string.budget_limit_not_saved)))
        compose.onNode(hasText(words(R.string.budget_limit_for, "Food"))).assertExists()
    }

    @Test
    fun aDeleteTheDatabaseRefusesSaysSoInTheSnackbar() {
        val lunch = seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        start(ready = "Food")
        destination(R.string.budget_entries)
        compose.tap(readsAs(format.entrySpoken("Food", lunch)))
        refuseWritesTo("entry")
        compose.tap(R.string.budget_delete)

        compose.waitForText(words(R.string.budget_could_not_change))
        compose.onNode(readsAs(format.entrySpoken("Food", lunch))).assertExists()
        assertEquals(listOf(lunch.id), storedEntries().map { it.id })
    }

    @Test
    fun aLimitSavedAfterItsMonthHasEndedWritesNothingAndSaysSo() {
        seed { newEntry(1_250, newCategory("Food")) }
        start(ready = "Food")
        compose.tap(rowMatcher("Food, "))
        compose.tap(rowMatcher("${words(R.string.budget_limit)}, "))
        compose.field(words(R.string.budget_amount)).performTextInput("500")
        // After midnight on the 1st.
        testApp.test.clock.nowMillis = LocalDateTime.of(2027, 1, 2, 0, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        compose.tap(R.string.budget_save)

        compose.waitForText(words(R.string.budget_month_ended, "December 2026"))
        compose.waitForGone(hasText(words(R.string.budget_limit_for, "Food")))
        assertTrue(storedLimits().isEmpty())
    }

    private fun lineOf(spent: Long, limit: Long) = CategoryLine.AgainstLimit(
        spent = BigInteger.valueOf(spent),
        limit = Money(limit, "GEL"),
        left = BigInteger.valueOf(limit - spent),
        over = null,
        progress = Progress.of(BigInteger.valueOf(spent), limit),
        also = emptyList(),
    )

    /** Starts Budget with one entry, and deletes it on Entries. Its **Undo** shows then. */
    private fun deleteLunch(): Entry {
        val lunch = seed { newEntry(1_250, newCategory("Food"), note = "Lunch") }
        start(ready = "Food")
        destination(R.string.budget_entries)
        compose.tap(readsAs(format.entrySpoken("Food", lunch)))
        compose.waitFor(hasText(words(R.string.budget_delete)))
        compose.onNode(hasText(words(R.string.budget_delete))).performScrollTo()
        compose.tap(R.string.budget_delete)
        compose.waitForText(words(R.string.budget_entry_deleted))
        compose.waitForGone(hasText(words(R.string.budget_edit_entry)))
        return lunch
    }

    /** In the window of the form's sheet. */
    private val onTheSheet by lazy { hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))) }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.budget_save)) and hasClickAction() }

    /** What [matcher] finds is on the screen from its top to its bottom. */
    private fun assertShowsWhole(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Its height on the screen", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** All of [below] shows, and so does all of [above], which ends where it starts or before. */
    private fun assertIsUnder(below: SemanticsMatcher, above: SemanticsMatcher) {
        listOf(below, above).forEach(::assertShowsWhole)
        val top = compose.onNode(below).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNode(above).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("It starts at $top, and what is above it ends at $bottom", top >= bottom)
    }

    /** The text field labelled [label]. */
    private fun ComposeTestRule.field(label: String): SemanticsNodeInteraction = onNode(app.shkriuss.budget.field(label))

    /** Taps the destination [label] in the navigation. */
    private fun destination(label: Int) = compose.tap(
        hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading(),
    )

    private fun openMenu() = compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))

    /** Gives the focus to the text field labelled [label], as a tap on it does. */
    private fun focus(label: String) {
        compose.field(label).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.field(label).assertIsFocused()
    }

    /** The field that has the focus asks the keyboard not to learn what is typed, and still lets it suggest. The newest window has it: a dialog's, not the form's behind it. */
    private fun assertTheKeyboardDoesNotLearn(what: String) {
        compose.waitForIdle()
        val info = EditorInfo()
        compose.runOnUiThread { checkNotNull(rootViews().asReversed().firstNotNullOfOrNull(::textEditor)) { "no field has the focus" }.onCreateInputConnection(info) }
        assertTrue("$what: no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("$what: suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }

    /**
     * The root view of every window of the app: the screen's, and those of
     * a sheet or a dialog. Android keeps them in `WindowManagerGlobal`,
     * which it does not show to apps, so the test reads it by reflection.
     */
    @Suppress("UNCHECKED_CAST")
    private fun rootViews(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
        return views.toList()
    }

    /** The view that takes the keyboard's input: a Compose view, once one of its fields has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    /** The line [text] above the form's buttons, which refuses the Save. It waits for it, and checks that TalkBack announces it by itself. */
    private fun errorLine(text: String): SemanticsNodeInteraction {
        compose.waitForText(text)
        return compose.onNode(hasText(text)).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    /** Nothing shows [text]. */
    private fun assertNoText(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    /** What [matcher] finds in a dialog's window. */
    private fun inDialog(matcher: SemanticsMatcher) = matcher and hasAnyAncestor(isDialog())

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** A row whose tap, as TalkBack offers it, is "Edit". */
    private val hasEditAction = SemanticsMatcher("has the action Edit") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.budget_edit)
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
