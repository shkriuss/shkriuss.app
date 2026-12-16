package app.shkriuss.feature.budget.ui

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.feature.budget.AmountProblem
import app.shkriuss.feature.budget.BudgetLimits
import app.shkriuss.feature.budget.CategoryLine
import app.shkriuss.feature.budget.Currencies
import app.shkriuss.feature.budget.CurrencyCard
import app.shkriuss.feature.budget.CurrencyNames
import app.shkriuss.feature.budget.DecimalMarks
import app.shkriuss.feature.budget.AmountText
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.LimitRow
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.MoneyFormat
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.Total
import java.math.BigInteger
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Every amount, month, date and count that Budget's screens show, and the
 * words TalkBack reads for them (docs/apps/budget/spec.md, "Screens" and
 * "TalkBack"). Amounts are in the phone's number format with the code
 * after them, "1,240.50 GEL", and TalkBack reads them with the currency's
 * full name, "1,240.50 Georgian laris" ([MoneyFormat]). Months and dates
 * are in the phone's language. A short date and a day's heading leave out
 * the year when it is this year. The time a backup was made is in the
 * phone's 12-hour or 24-hour format ([is24Hour]).
 *
 * It is plain code, so the rules are tested without a screen.
 */
class BudgetFormat(
    private val resources: Resources,
    private val locale: Locale,
    is24Hour: Boolean = true,
) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val clock = pattern(if (is24Hour) "Hm" else "hm")
    private val madeOn = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)

    /** The phone's decimal mark and grouping, as an amount is typed. */
    private val marks = DecimalMarks.of(locale)
    private val monthAndYear = pattern("MMMMy")
    private val shortDate = pattern("EEEdMMM")
    private val shortDateWithYear = pattern("EEEdMMMy")
    private val longDate = pattern("EEEEdMMMM")
    private val longDateWithYear = pattern("EEEEdMMMMy")

    /** [number] in the phone's format: "1,250". */
    fun number(number: Int): String = numbers.format(number.toLong())

    /** How many entries a backup holds, in the phone's number format, for the plurals of the backup dialogs: "1,250". */
    fun count(count: Long): String = numbers.format(count)

    /**
     * When a backup was made, in the phone's long date format and its
     * clock, for the question before a restore: "16 December 2026, 14:05".
     */
    fun madeAt(at: LocalDateTime): String =
        resources.getString(R.string.budget_made_at, madeOn.format(at), clock.format(at.toLocalTime()))

    /** The month [month] ([Months]) with its year: "December 2026". */
    fun month(month: Int): String = monthAndYear.format(Months.yearMonthOf(month).atDay(1))

    /** [minor] units of [currency] with the code: "1,240.50 GEL". */
    fun amount(minor: BigInteger, currency: String): String = MoneyFormat.amount(minor, currency, locale)

    /** [money] with the code: "12.50 GEL". */
    fun amount(money: Money): String = MoneyFormat.amount(money, locale)

    /** [minor] units of [currency] as TalkBack reads them: "1,240.50 Georgian laris". */
    fun spoken(minor: BigInteger, currency: String): String = MoneyFormat.spoken(minor, currency, locale)

    /** [money] as TalkBack reads it: "12.50 Georgian laris". */
    fun spoken(money: Money): String = spoken(BigInteger.valueOf(money.minor), money.currency)

    /** The number alone, without the code: "320.50". */
    private fun number(minor: BigInteger, currency: String): String = MoneyFormat.number(minor, currency, locale)

    /** The name of [code] in the phone's language, "Georgian lari", or the code when Android has none. */
    fun currencyName(code: String): String = CurrencyNames.nameOf(code, locale) ?: code

    /** A row of a currency: "Georgian lari (GEL)", or the code alone when Android has no name. */
    fun currencyRow(code: String, name: String? = CurrencyNames.nameOf(code, locale)): String =
        name?.let { resources.getString(R.string.budget_currency_name, it, code) } ?: code

    /** A short date, with the year when it is not [thisYear]: "Wed 16 Dec", "Tue 16 Dec 2025". */
    fun shortDay(day: LocalDate, thisYear: Int): String = (if (day.year == thisYear) shortDate else shortDateWithYear).format(day)

    /** The date of the form, always with its year: "Wed 16 Dec 2026". */
    fun formDate(day: LocalDate): String = shortDateWithYear.format(day)

    /** The heading of a day on Entries, and a date as TalkBack reads it: "Wednesday 16 December", with the year when it is not [thisYear]. */
    fun longDay(day: LocalDate, thisYear: Int): String = (if (day.year == thisYear) longDate else longDateWithYear).format(day)

    /** The first line of a card: "Spent 1,240.50 GEL", or "Nothing spent". */
    fun cardSpent(card: CurrencyCard): String =
        if (card.spent.signum() == 0) {
            resources.getString(R.string.budget_nothing_spent)
        } else {
            resources.getString(R.string.budget_card_spent, amount(card.spent, card.currency))
        }

    /** The second line of a card: "Income 3,000.00 GEL", or "Nothing received". */
    fun cardIncome(card: CurrencyCard): String =
        if (card.received.signum() == 0) {
            resources.getString(R.string.budget_nothing_received)
        } else {
            resources.getString(R.string.budget_card_income, amount(card.received, card.currency))
        }

    /** A card as TalkBack reads it, one item: "Georgian lari, spent 1,240.50 Georgian laris, received 3,000.00 Georgian laris". */
    fun cardSpoken(card: CurrencyCard): String =
        parts(currencyName(card.currency), spentSpoken(card.spent, card.currency), receivedSpoken(card.received, card.currency))

    /**
     * The line under a category's name in the section of [kind]: "320.50
     * of 500.00 GEL · 179.50 left", "540.50 of 500.00 GEL · 40.50 over",
     * each with "· Also 40.00 USD" for spending in other currencies; or
     * each currency's sum, "85.00 GEL · 12.00 USD"; or "Nothing spent" and
     * "Nothing received".
     */
    fun line(line: CategoryLine, kind: Kind): String = when (line) {
        is CategoryLine.AgainstLimit -> {
            val currency = line.limit.currency
            val against = resources.getString(
                R.string.budget_of_limit,
                number(line.spent, currency),
                amount(BigInteger.valueOf(line.limit.minor), currency),
            )
            val leftOrOver = line.over?.let { resources.getString(R.string.budget_over, number(it, currency)) }
                ?: resources.getString(R.string.budget_left, number(line.left ?: BigInteger.ZERO, currency))
            val also = line.also.map { amount(it.minor, it.currency) }
                .reduceOrNull { all, next -> joined(all, next) }
                ?.let { resources.getString(R.string.budget_also, it) }
            listOfNotNull(against, leftOrOver, also).reduce(::joined)
        }
        is CategoryLine.Totals -> if (line.totals.isEmpty()) {
            resources.getString(if (kind == Kind.SPENDING) R.string.budget_nothing_spent else R.string.budget_nothing_received)
        } else {
            line.totals.map { amount(it.minor, it.currency) }.reduce(::joined)
        }
    }

    /**
     * A category's row, or the head of an open category, as TalkBack
     * reads it, one item: "Food, spent 320.50 of 500.00 Georgian laris,
     * 179.50 left", "…, 40.50 over the limit", "…, also spent 40.00 US
     * dollars"; "Food, spent 85.00 Georgian laris, 12.00 US dollars";
     * "Salary, received 3,000.00 Georgian laris"; or "Food, nothing spent".
     */
    fun lineSpoken(name: String, line: CategoryLine, kind: Kind): String = when (line) {
        is CategoryLine.AgainstLimit -> {
            val currency = line.limit.currency
            val against = resources.getString(
                R.string.budget_spent_of_spoken,
                number(line.spent, currency),
                spoken(BigInteger.valueOf(line.limit.minor), currency),
            )
            val leftOrOver = line.over?.let { resources.getString(R.string.budget_over_spoken, number(it, currency)) }
                ?: resources.getString(R.string.budget_left_spoken, number(line.left ?: BigInteger.ZERO, currency))
            val also = line.also.map { spoken(it.minor, it.currency) }
                .reduceOrNull(::parts)
                ?.let { resources.getString(R.string.budget_also_spoken, it) }
            listOfNotNull(name, against, leftOrOver, also).reduce(::parts)
        }
        is CategoryLine.Totals -> parts(name, totalsSpoken(line.totals, kind))
    }

    /** "spent 85.00 Georgian laris, 12.00 US dollars", "received …", or "nothing spent" and "nothing received". */
    private fun totalsSpoken(totals: List<Total>, kind: Kind): String {
        if (totals.isEmpty()) {
            return resources.getString(if (kind == Kind.SPENDING) R.string.budget_nothing_spent_spoken else R.string.budget_nothing_received_spoken)
        }
        val sums = totals.map { spoken(it.minor, it.currency) }.reduce(::parts)
        return resources.getString(if (kind == Kind.SPENDING) R.string.budget_spent_spoken else R.string.budget_received_spoken, sums)
    }

    /** The amount at the end of an entry's row: "12.50 GEL" for spending, "+3,000.00 GEL" for income. */
    fun entryAmount(entry: Entry): String {
        val shown = amount(entry.money)
        return if (entry.kind == Kind.INCOME) resources.getString(R.string.budget_income_amount, shown) else shown
    }

    /**
     * An entry's row as TalkBack reads it, one item: [first], the
     * category's name on Entries or the date on a category, then the note,
     * then "spent 12.50 Georgian laris" or "received 3,000.00 Georgian
     * laris": "Food, Lunch, spent 12.50 Georgian laris".
     */
    fun entrySpoken(first: String, entry: Entry): String {
        val money = spoken(entry.money)
        val amount = resources.getString(if (entry.kind == Kind.INCOME) R.string.budget_received_spoken else R.string.budget_spent_spoken, money)
        return listOfNotNull(first, entry.note.takeIf { it.isNotEmpty() }, amount).reduce(::parts)
    }

    /**
     * The value of the row **Limit**, line by line: "500.00 GEL a month"
     * and "From December 2026", or "No limit"; in a month before this one,
     * then "Past months keep their limit."
     */
    fun limitLines(row: LimitRow): List<String> = buildList {
        val money = row.money
        if (money == null) {
            add(resources.getString(R.string.budget_no_limit))
        } else {
            add(resources.getString(R.string.budget_limit_value, amount(money)))
            row.fromMonth?.let { add(resources.getString(R.string.budget_limit_from, month(it))) }
        }
        if (!row.canChange) add(resources.getString(R.string.budget_past_months))
    }

    /** The row **Limit** as TalkBack reads it: "Limit, 500.00 Georgian laris a month, from December 2026", or "Limit, No limit". */
    fun limitSpoken(row: LimitRow): String {
        val money = row.money
        val lines = buildList {
            add(resources.getString(R.string.budget_limit))
            if (money == null) {
                add(resources.getString(R.string.budget_no_limit))
            } else {
                add(resources.getString(R.string.budget_limit_value, spoken(money)))
                row.fromMonth?.let { add(resources.getString(R.string.budget_from_spoken, month(it))) }
            }
            if (!row.canChange) add(resources.getString(R.string.budget_past_months))
        }
        return lines.reduce(::parts)
    }

    /**
     * The words under the field **Amount** for [problem] in [currency],
     * with the phone's decimal mark: "Enter an amount.", "Enter the
     * amount in digits, such as 12.50.", "Enter an amount above zero.",
     * "GEL has 2 decimal places.", "JPY has no decimal places." or "An
     * amount is at most 9,999,999,999.99 GEL."
     */
    fun amountProblem(problem: AmountProblem, currency: String): String = when (problem) {
        AmountProblem.EMPTY -> resources.getString(R.string.budget_amount_empty)
        AmountProblem.NOT_DIGITS -> resources.getString(R.string.budget_amount_not_digits, example(currency))
        AmountProblem.ZERO -> resources.getString(R.string.budget_amount_zero)
        AmountProblem.TOO_MANY_PLACES -> {
            val places = Currencies.placesOf(currency)
            if (places == 0) {
                resources.getString(R.string.budget_amount_no_places, currency)
            } else {
                resources.getQuantityString(R.plurals.budget_amount_places, places, currency, number(places))
            }
        }
        AmountProblem.TOO_LARGE -> resources.getString(
            R.string.budget_amount_too_large,
            amount(BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR), currency),
        )
    }

    /** Twelve and a half in [currency], as it is typed: "12.50" in GEL, "12" in JPY, "12.500" in KWD. */
    private fun example(currency: String): String {
        val places = Currencies.placesOf(currency)
        val minor = if (places == 0) EXAMPLE_WHOLE else (EXAMPLE_WHOLE * 10 + 5) * TEN.pow(places - 1).toLong()
        return AmountText.of(minor, currency, marks)
    }

    /** "spent 1,240.50 Georgian laris", or "nothing spent". */
    private fun spentSpoken(minor: BigInteger, currency: String): String =
        if (minor.signum() == 0) {
            resources.getString(R.string.budget_nothing_spent_spoken)
        } else {
            resources.getString(R.string.budget_spent_spoken, spoken(minor, currency))
        }

    /** "received 3,000.00 Georgian laris", or "nothing received". */
    private fun receivedSpoken(minor: BigInteger, currency: String): String =
        if (minor.signum() == 0) {
            resources.getString(R.string.budget_nothing_received_spoken)
        } else {
            resources.getString(R.string.budget_received_spoken, spoken(minor, currency))
        }

    /** Two parts of a line: "85.00 GEL · 12.00 USD". */
    private fun joined(first: String, second: String): String = resources.getString(R.string.budget_line_parts, first, second)

    /** Two parts of what TalkBack reads: "Food, Lunch". */
    private fun parts(first: String, second: String): String = resources.getString(R.string.budget_spoken_parts, first, second)

    private fun parts(first: String, second: String, third: String): String = parts(parts(first, second), third)

    private fun pattern(skeleton: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    private companion object {
        /** The whole units of the example amount. */
        const val EXAMPLE_WHOLE = 12L
        val TEN: BigInteger = BigInteger.TEN
    }
}

/** The [BudgetFormat] of the screen: the phone's language. */
@Composable
internal fun rememberBudgetFormat(): BudgetFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { BudgetFormat(resources, locale, is24Hour) }
}
