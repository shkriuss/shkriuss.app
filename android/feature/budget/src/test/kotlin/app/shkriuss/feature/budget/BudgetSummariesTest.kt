package app.shkriuss.feature.budget

import app.shkriuss.core.money.Money
import java.math.BigInteger
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Month, Entries and a category show, worked out from the records of
 * one month (docs/apps/budget/spec.md, "Month", "A category", "Entries"
 * and "Limits").
 */
class BudgetSummariesTest {
    private val food = Category(FOOD, "Food", Kind.SPENDING, createdAt = 1)
    private val bills = Category(BILLS, "bills", Kind.SPENDING, createdAt = 2)
    private val salary = Category(SALARY, "Salary", Kind.INCOME, createdAt = 3)

    @Test
    fun aCardForEachCurrencyOfAnEntryTheSettingsCurrencyFirstThenByCode() {
        val records = month(
            entry(1, Kind.SPENDING, usd(1200)),
            entry(2, Kind.SPENDING, gel(124_050)),
            entry(3, Kind.INCOME, gel(300_000)),
            entry(4, Kind.INCOME, Money(5, "EUR")),
            currency = "GEL",
        )
        assertEquals(
            listOf(
                CurrencyCard("GEL", BigInteger.valueOf(124_050), BigInteger.valueOf(300_000)),
                CurrencyCard("EUR", BigInteger.ZERO, BigInteger.valueOf(5)),
                CurrencyCard("USD", BigInteger.valueOf(1200), BigInteger.ZERO),
            ),
            BudgetSummaries.cards(records),
        )
    }

    @Test
    fun totalsAreExactPast64Bits() {
        // Just enough entries of the largest amount to pass 64 bits: one entry, which the list gives again at each place.
        val count = 9_223_373
        val largest = entry(1, Kind.SPENDING, gel(BudgetLimits.MOST_AMOUNT_MINOR))
        val many = object : AbstractList<Entry>() {
            override val size = count

            override fun get(index: Int): Entry = largest
        }
        val total = BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR).multiply(BigInteger.valueOf(count.toLong()))
        assertTrue("Past 64 bits", total > BigInteger.valueOf(Long.MAX_VALUE))
        val card = BudgetSummaries.cards(MonthRecords(DECEMBER, emptyList(), emptyList(), many, "GEL")).single()
        assertEquals(total, card.spent)
    }

    @Test
    fun theCategoriesAreByNameInThePhonesLanguageThenNoCategoryWithItsEntries() {
        val twin = Category(TWIN, "Food", Kind.SPENDING, createdAt = 0)
        val records = month(entry(1, Kind.SPENDING, gel(100)), categories = listOf(food, bills, salary, twin))
        val sections = BudgetSummaries.sections(records, Locale.ENGLISH)
        assertEquals(listOf(BILLS, TWIN, FOOD, NO_CATEGORY), sections.spending.map { it.categoryId })
        assertEquals("No category shows only with entries", listOf(SALARY), sections.income.map { it.categoryId })
    }

    @Test
    fun anEntryOfADeletedCategoryOrOfTheOtherKindCountsUnderNoCategoryOfItsKind() {
        val records = month(
            entry(1, Kind.SPENDING, gel(100), categoryId = FOOD),
            entry(2, Kind.SPENDING, gel(200), categoryId = GONE),
            entry(3, Kind.SPENDING, gel(400), categoryId = SALARY),
            entry(4, Kind.INCOME, gel(800), categoryId = FOOD),
            categories = listOf(food, salary),
        )
        val sections = BudgetSummaries.sections(records, Locale.ENGLISH)
        assertEquals(totals(gel(100)), sections.spending.single { it.categoryId == FOOD }.line)
        assertEquals(totals(gel(600)), sections.spending.single { it.categoryId == NO_CATEGORY }.line)
        assertEquals(totals(), sections.income.single { it.categoryId == SALARY }.line)
        assertEquals(totals(gel(800)), sections.income.single { it.categoryId == NO_CATEGORY }.line)
    }

    @Test
    fun withoutALimitALineHoldsEachCurrencysSpendingTheSettingsCurrencyFirst() {
        val records = month(
            entry(1, Kind.SPENDING, usd(1200), categoryId = FOOD),
            entry(2, Kind.SPENDING, gel(8500), categoryId = FOOD),
            entry(3, Kind.SPENDING, Money(3, "AMD"), categoryId = FOOD),
            categories = listOf(food),
        )
        assertEquals(totals(gel(8500), Money(3, "AMD"), usd(1200)), lineOf(food, records))
    }

    @Test
    fun withALimitTheLineHoldsWhatIsLeftAndTheOtherCurrenciesAfterIt() {
        val records = month(
            entry(1, Kind.SPENDING, gel(32_050), categoryId = FOOD),
            entry(2, Kind.SPENDING, usd(4000), categoryId = FOOD),
            categories = listOf(food),
            limits = listOf(MonthLimit(LIMIT, FOOD, DECEMBER - 1, gel(50_000), updatedAt = 1)),
        )
        assertEquals(
            CategoryLine.AgainstLimit(
                spent = BigInteger.valueOf(32_050),
                limit = gel(50_000),
                left = BigInteger.valueOf(17_950),
                over = null,
                progress = 6_410,
                also = listOf(Total("USD", BigInteger.valueOf(4000))),
            ),
            lineOf(food, records),
        )
    }

    @Test
    fun overTheLimitTheBarIsFullAndTheLineSaysByHowMuch() {
        val records = month(
            entry(1, Kind.SPENDING, gel(54_050), categoryId = FOOD),
            categories = listOf(food),
            limits = listOf(MonthLimit(LIMIT, FOOD, DECEMBER, gel(50_000), updatedAt = 1)),
        )
        val line = lineOf(food, records) as CategoryLine.AgainstLimit
        assertNull(line.left)
        assertEquals(BigInteger.valueOf(4_050), line.over)
        assertEquals(Progress.FULL, line.progress)
    }

    @Test
    fun exactlyAtTheLimitNothingIsLeftAndNothingIsOver() {
        val records = month(
            entry(1, Kind.SPENDING, gel(50_000), categoryId = FOOD),
            categories = listOf(food),
            limits = listOf(MonthLimit(LIMIT, FOOD, DECEMBER, gel(50_000), updatedAt = 1)),
        )
        val line = lineOf(food, records) as CategoryLine.AgainstLimit
        assertEquals(BigInteger.ZERO, line.left)
        assertNull(line.over)
        assertEquals(Progress.FULL, line.progress)
    }

    @Test
    fun aLimitWithNoAmountOrALaterOneOrOfAnIncomeCategoryIsNoLimit() {
        val limits = listOf(
            MonthLimit(LIMIT, FOOD, DECEMBER, null, updatedAt = 1),
            MonthLimit(LIMIT_2, BILLS, DECEMBER + 1, gel(100), updatedAt = 1),
            MonthLimit(LIMIT_3, SALARY, DECEMBER, gel(100), updatedAt = 1),
        )
        val records = month(categories = listOf(food, bills, salary), limits = limits)
        assertEquals(totals(), lineOf(food, records))
        assertEquals(totals(), lineOf(bills, records))
        assertEquals(totals(), BudgetSummaries.lineOf(salary, Kind.INCOME, emptyList(), records))
        assertNull(BudgetSummaries.limitRowOf(salary, records, DECEMBER))
    }

    @Test
    fun theLimitRowCanChangeInThisMonthOrALaterOne() {
        val records = month(
            categories = listOf(food),
            limits = listOf(MonthLimit(LIMIT, FOOD, DECEMBER - 2, gel(50_000), updatedAt = 1)),
        )
        assertEquals(LimitRow(gel(50_000), DECEMBER - 2, canChange = true), BudgetSummaries.limitRowOf(food, records, thisMonth = DECEMBER))
        assertEquals(LimitRow(gel(50_000), DECEMBER - 2, canChange = false), BudgetSummaries.limitRowOf(food, records, thisMonth = DECEMBER + 1))
        assertEquals(LimitRow(null, null, canChange = true), BudgetSummaries.limitRowOf(food, records.copy(limits = emptyList()), DECEMBER))
    }

    @Test
    fun theBarIsWorkedOutInMinorUnits() {
        assertEquals(0, Progress.of(BigInteger.ZERO, 3))
        assertEquals(3_333, Progress.of(BigInteger.ONE, 3))
        assertEquals(9_999, Progress.of(BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR - 1), BudgetLimits.MOST_AMOUNT_MINOR))
        assertEquals(Progress.FULL, Progress.of(BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR).pow(3), 1))
    }

    @Test
    fun theEntriesAreByDayTheLatestFirstThenTheLatestCreatedThenById() {
        val records = month(
            entry(1, Kind.SPENDING, gel(1), day = 1, createdAt = 10),
            entry(2, Kind.SPENDING, gel(2), day = 16, createdAt = 10, categoryId = FOOD),
            entry(3, Kind.INCOME, gel(3), day = 16, createdAt = 20),
            entry(4, Kind.SPENDING, gel(4), day = 16, createdAt = 10, categoryId = GONE),
            categories = listOf(food),
        )
        val days = BudgetSummaries.days(records.entries, records.categories)
        assertEquals(listOf(DEC_16, DEC_16.withDayOfMonth(1)), days.map { it.day })
        assertEquals(listOf(id(3), id(2), id(4)), days.first().rows.map { it.entry.id })
        assertEquals(listOf(null, food, null), days.first().rows.map { it.category })
    }

    @Test
    fun aCategorysEntriesAreThoseItsRowCounts() {
        val records = month(
            entry(1, Kind.SPENDING, gel(1), categoryId = FOOD),
            entry(2, Kind.SPENDING, gel(2), categoryId = GONE),
            entry(3, Kind.INCOME, gel(3)),
            categories = listOf(food),
        )
        assertEquals(listOf(id(1)), BudgetSummaries.entriesOf(food, Kind.SPENDING, records).map { it.id })
        assertEquals(listOf(id(2)), BudgetSummaries.entriesOf(null, Kind.SPENDING, records).map { it.id })
        assertEquals(listOf(id(3)), BudgetSummaries.entriesOf(null, Kind.INCOME, records).map { it.id })
    }

    private fun lineOf(category: Category, records: MonthRecords): CategoryLine =
        BudgetSummaries.lineOf(category, category.kind, BudgetSummaries.entriesOf(category, category.kind, records), records)

    private fun totals(vararg money: Money): CategoryLine = CategoryLine.Totals(money.map { Total(it.currency, BigInteger.valueOf(it.minor)) })

    private fun month(
        vararg entries: Entry,
        categories: List<Category> = emptyList(),
        limits: List<MonthLimit> = emptyList(),
        currency: String = "GEL",
    ) = MonthRecords(DECEMBER, categories, limits, entries.toList(), currency)

    private fun entry(number: Int, kind: Kind, money: Money, categoryId: String = NO_CATEGORY, day: Int = 16, createdAt: Long = 1) =
        Entry(id(number), kind, money, categoryId, DEC_16.withDayOfMonth(day), "", createdAt)

    private fun id(number: Int): String = "00000000-0000-4000-8000-%012x".format(number + 100)

    private companion object {
        const val FOOD = "00000000-0000-4000-8000-000000000001"
        const val BILLS = "00000000-0000-4000-8000-000000000002"
        const val SALARY = "00000000-0000-4000-8000-000000000003"
        const val TWIN = "00000000-0000-4000-8000-000000000004"
        const val GONE = "00000000-0000-4000-8000-000000000005"
        const val LIMIT = "00000000-0000-4000-8000-000000000011"
        const val LIMIT_2 = "00000000-0000-4000-8000-000000000012"
        const val LIMIT_3 = "00000000-0000-4000-8000-000000000013"
    }
}
