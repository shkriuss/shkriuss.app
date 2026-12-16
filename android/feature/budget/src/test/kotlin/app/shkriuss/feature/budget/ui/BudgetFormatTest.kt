package app.shkriuss.feature.budget.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.budget.AmountProblem
import app.shkriuss.feature.budget.CategoryLine
import app.shkriuss.feature.budget.CurrencyCard
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.LimitRow
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.Progress
import app.shkriuss.feature.budget.Total
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How Budget's screens write amounts, months, dates and lines, and what
 * TalkBack reads for them (docs/apps/budget/spec.md, "Screens", "The entry
 * form", rules, and "TalkBack"), in British English, whose dates are those
 * of the spec's examples.
 */
@RunWith(RobolectricTestRunner::class)
class BudgetFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = BudgetFormat(resources, Locale.UK)

    private val december = Months.of(YearMonth.of(2026, 12))

    @Test
    fun aMonthHasItsYearAndADateItsDayOfTheWeek() {
        assertEquals("December 2026", format.month(december))
        assertEquals("January 1970", format.month(Months.RANGE.first))
        assertEquals("Wed 16 Dec", format.shortDay(LocalDate.of(2026, 12, 16), thisYear = 2026))
        assertEquals("Tue, 16 Dec 2025", format.shortDay(LocalDate.of(2025, 12, 16), thisYear = 2026))
        assertEquals("Wed, 16 Dec 2026", format.formDate(LocalDate.of(2026, 12, 16)))
        assertEquals("Wednesday 16 December", format.longDay(LocalDate.of(2026, 12, 16), thisYear = 2026))
        assertEquals("Tuesday, 16 December 2025", format.longDay(LocalDate.of(2025, 12, 16), thisYear = 2026))
    }

    @Test
    fun anAmountHasTheCodeAfterItAndTalkBackReadsTheCurrencysName() {
        assertEquals("1,240.50 GEL", format.amount(BigInteger.valueOf(124_050), "GEL"))
        assertEquals("12,500 JPY", format.amount(Money(12_500, "JPY")))
        assertSpoken("1,240.50 Georgian laris", format.spoken(BigInteger.valueOf(124_050), "GEL"))
        assertSpoken("Georgian lari (GEL)", format.currencyRow("GEL"))
        // Android has no name for a code, and the code stands in its place.
        assertEquals("ZZZ", format.currencyRow("ZZZ", name = null))
    }

    @Test
    fun aCardSaysWhatWasSpentAndReceivedAndIsReadAsOneItem() {
        val card = CurrencyCard("GEL", spent = BigInteger.valueOf(124_050), received = BigInteger.valueOf(300_000))
        assertEquals("Spent 1,240.50 GEL", format.cardSpent(card))
        assertEquals("Income 3,000.00 GEL", format.cardIncome(card))
        assertSpoken(
            "Georgian lari, spent 1,240.50 Georgian laris, received 3,000.00 Georgian laris",
            format.cardSpoken(card),
        )
        val noIncome = card.copy(received = BigInteger.ZERO)
        assertEquals("Nothing received", format.cardIncome(noIncome))
        assertEquals("Nothing spent", format.cardSpent(card.copy(spent = BigInteger.ZERO)))
        assertSpoken("Georgian lari, spent 1,240.50 Georgian laris, nothing received", format.cardSpoken(noIncome))
    }

    @Test
    fun aLineAgainstALimitSaysWhatIsLeftOrOverAndTheOtherCurrencies() {
        val left = againstLimit(spent = 32_050, limit = 50_000)
        assertEquals("320.50 of 500.00 GEL · 179.50 left", format.line(left, Kind.SPENDING))
        assertSpoken("Food, spent 320.50 of 500.00 Georgian laris, 179.50 left", format.lineSpoken("Food", left, Kind.SPENDING))

        val over = againstLimit(spent = 54_050, limit = 50_000, also = listOf(Total("USD", BigInteger.valueOf(4_000))))
        assertEquals("540.50 of 500.00 GEL · 40.50 over · Also 40.00 USD", format.line(over, Kind.SPENDING))
        assertSpoken(
            "Food, spent 540.50 of 500.00 Georgian laris, 40.50 over the limit, also spent 40.00 US dollars",
            format.lineSpoken("Food", over, Kind.SPENDING),
        )
    }

    @Test
    fun aLineWithoutALimitHasEachCurrencysSumOrNothing() {
        val totals = CategoryLine.Totals(listOf(Total("GEL", BigInteger.valueOf(8_500)), Total("USD", BigInteger.valueOf(1_200))))
        assertEquals("85.00 GEL · 12.00 USD", format.line(totals, Kind.SPENDING))
        assertSpoken("Food, spent 85.00 Georgian laris, 12.00 US dollars", format.lineSpoken("Food", totals, Kind.SPENDING))
        val salary = CategoryLine.Totals(listOf(Total("GEL", BigInteger.valueOf(300_000))))
        assertSpoken("Salary, received 3,000.00 Georgian laris", format.lineSpoken("Salary", salary, Kind.INCOME))

        val none = CategoryLine.Totals(emptyList())
        assertEquals("Nothing spent", format.line(none, Kind.SPENDING))
        assertEquals("Nothing received", format.line(none, Kind.INCOME))
        assertEquals("Food, nothing spent", format.lineSpoken("Food", none, Kind.SPENDING))
        assertEquals("Salary, nothing received", format.lineSpoken("Salary", none, Kind.INCOME))
    }

    @Test
    fun incomeHasAPlusAndTalkBackReadsReceived() {
        val lunch = entry(Kind.SPENDING, 1_250, note = "Lunch")
        assertEquals("12.50 GEL", format.entryAmount(lunch))
        assertSpoken("Food, Lunch, spent 12.50 Georgian laris", format.entrySpoken("Food", lunch))
        val salary = entry(Kind.INCOME, 300_000, note = "")
        assertEquals("+3,000.00 GEL", format.entryAmount(salary))
        assertSpoken("Salary, received 3,000.00 Georgian laris", format.entrySpoken("Salary", salary))
    }

    @Test
    fun theRowLimitSaysFromWhenOrNoLimitAndThatPastMonthsKeepTheirs() {
        val limit = LimitRow(Money(50_000, "GEL"), fromMonth = december, canChange = true)
        assertEquals(listOf("500.00 GEL a month", "From December 2026"), format.limitLines(limit))
        assertSpoken("Limit, 500.00 Georgian laris a month, from December 2026", format.limitSpoken(limit))
        assertEquals(listOf("No limit"), format.limitLines(LimitRow(null, fromMonth = null, canChange = true)))
        assertEquals("Limit, No limit", format.limitSpoken(LimitRow(null, fromMonth = null, canChange = true)))
        assertEquals(
            listOf("500.00 GEL a month", "From December 2026", "Past months keep their limit."),
            format.limitLines(limit.copy(canChange = false)),
        )
    }

    @Test
    fun theWordsUnderAmountAreInTheCurrencysDecimalPlaces() {
        assertEquals("Enter an amount.", format.amountProblem(AmountProblem.EMPTY, "GEL"))
        assertEquals("Enter the amount in digits, such as 12.50.", format.amountProblem(AmountProblem.NOT_DIGITS, "GEL"))
        assertEquals("Enter the amount in digits, such as 12.", format.amountProblem(AmountProblem.NOT_DIGITS, "JPY"))
        assertEquals("Enter the amount in digits, such as 12.500.", format.amountProblem(AmountProblem.NOT_DIGITS, "KWD"))
        assertEquals("Enter an amount above zero.", format.amountProblem(AmountProblem.ZERO, "GEL"))
        assertEquals("GEL has 2 decimal places.", format.amountProblem(AmountProblem.TOO_MANY_PLACES, "GEL"))
        assertEquals("JPY has no decimal places.", format.amountProblem(AmountProblem.TOO_MANY_PLACES, "JPY"))
        assertEquals("An amount is at most 9,999,999,999.99 GEL.", format.amountProblem(AmountProblem.TOO_LARGE, "GEL"))
    }

    @Test
    fun theExampleAmountTakesThePhonesDecimalMark() {
        val german = BudgetFormat(resources, Locale.GERMANY)
        assertEquals("Enter the amount in digits, such as 12,50.", german.amountProblem(AmountProblem.NOT_DIGITS, "EUR"))
    }

    @Test
    fun aBackupSaysWhenItWasMadeInThePhonesClockAndHowManyEntriesItHolds() {
        // The question before a restore: "Made on 16 December 2026, 09:30. It holds 420 entries."
        val us = BudgetFormat(resources, Locale.US, is24Hour = false)
        assertEquals("16 December 2026, 09:30", format.madeAt(LocalDateTime.of(2026, 12, 16, 9, 30)))
        assertEquals("December 16, 2026, 2:05 PM", us.madeAt(LocalDateTime.of(2026, 12, 16, 14, 5)))
        assertEquals("420", format.count(420))
        assertEquals("100,000", format.count(100_000))
    }

    private fun againstLimit(spent: Long, limit: Long, also: List<Total> = emptyList()): CategoryLine.AgainstLimit {
        val spentMinor = BigInteger.valueOf(spent)
        val rest = BigInteger.valueOf(limit - spent)
        return CategoryLine.AgainstLimit(
            spent = spentMinor,
            limit = Money(limit, "GEL"),
            left = rest.takeIf { it.signum() >= 0 },
            over = rest.negate().takeIf { it.signum() > 0 },
            progress = Progress.of(spentMinor, limit),
            also = also,
        )
    }

    private fun entry(kind: Kind, minor: Long, note: String) =
        Entry("e1", kind, Money(minor, "GEL"), NO_CATEGORY, LocalDate.of(2026, 12, 16), note, createdAt = 1L)

    /** Android may write the names of currencies with capitals, "Georgian Lari", and the spec's examples have none: the case is not compared. */
    private fun assertSpoken(expected: String, actual: String) = assertEquals(expected.lowercase(Locale.UK), actual.lowercase(Locale.UK))
}
