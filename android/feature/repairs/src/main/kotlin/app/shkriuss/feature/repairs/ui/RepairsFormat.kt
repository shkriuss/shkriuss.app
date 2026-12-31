package app.shkriuss.feature.repairs.ui

import android.content.res.Resources
import android.icu.number.NumberFormatter
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.shkDateTimeFormatter
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.MoneyFormat
import app.shkriuss.core.money.MoneyWords
import app.shkriuss.feature.repairs.DeleteThingQuestion
import app.shkriuss.feature.repairs.DueWork
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.EntryRow
import app.shkriuss.feature.repairs.NextRow
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsRules
import app.shkriuss.feature.repairs.ThingRow
import app.shkriuss.feature.repairs.Total
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Every date, time, amount, size and count that Repairs' screens show, and
 * the words TalkBack reads for them (docs/apps/repairs/spec.md, "Screens"
 * and "TalkBack"). They are in the phone's language, with its 12- or
 * 24-hour clock: "Thu, 24 Dec", "09:00", "180.00 GEL", "42 MB". A date has
 * its year only when that is not this year. TalkBack reads a day in full
 * words and a currency by its name: "Thursday, 24 December, 180.00 Georgian
 * laris".
 *
 * It is plain code, so the rules are tested without a screen.
 */
class RepairsFormat(private val resources: Resources, private val locale: Locale, is24Hour: Boolean) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val moneyWords = MoneyWords(resources, locale)
    private val clock = pattern(if (is24Hour) "Hm" else "hm")
    private val shortDate = pattern("EEEdMMM")
    private val shortDateWithYear = pattern("EEEdMMMy")
    private val longDate = pattern("EEEEdMMMM")
    private val longDateWithYear = pattern("EEEEdMMMMy")

    /** The time [minute] minutes after midnight: "09:00" or "9:00 AM". */
    fun time(minute: Int): String = clock.format(timeOf(minute))

    /** A date in the form, always with its year: "Thu, 24 Dec 2026". */
    fun formDate(day: LocalDate): String = shortDateWithYear.format(day)

    // Things.

    /** Under the name of a thing: "12 entries · Next: Oil change, Fri, 24 Dec 2027", "… · Overdue: Oil change, Sat, 12 Dec" or "No entries". */
    fun thingLine(row: ThingRow, today: LocalDate): String {
        if (row.entries == 0) return text(R.string.repairs_no_entries)
        return line(listOfNotNull(entryCount(row.entries), row.next?.let { due(it, today) }))
    }

    /** The row of the thing [name] as TalkBack reads it: "Car, 12 entries, next: Oil change on Friday, 24 December 2027". */
    fun thingSpoken(name: String, row: ThingRow, today: LocalDate): String {
        if (row.entries == 0) return parts(name, text(R.string.repairs_no_entries_spoken))
        return parts(listOfNotNull(name, entryCount(row.entries), row.next?.let { dueSpoken(it, today) }))
    }

    private fun due(work: DueWork, today: LocalDate): String =
        text(if (work.isOverdue) R.string.repairs_overdue_of_thing else R.string.repairs_next_of_thing, work.title, date(work.next.day, today))

    private fun dueSpoken(work: DueWork, today: LocalDate): String = text(
        if (work.isOverdue) R.string.repairs_overdue_of_thing_spoken else R.string.repairs_next_of_thing_spoken,
        work.title,
        spokenDate(work.next.day, today),
    )

    // A thing.

    /** One line of the card "Total": "540.50 GEL". */
    fun total(total: Total): String = MoneyFormat.amount(total.minor, total.currency, locale)

    /** The card "Total" as TalkBack reads it, one item: "Total, 540.50 Georgian laris, 40.00 US dollars". */
    fun totalsSpoken(totals: List<Total>): String =
        parts(listOf(text(R.string.repairs_total)) + totals.map { MoneyFormat.spoken(it.minor, it.currency, locale) })

    /** Under what was done, the parts that the entry has: "Thu, 24 Dec · Service · 180.00 GEL · 2 photos · Next: Fri, 24 Dec 2027". */
    fun entryLine(row: EntryRow, today: LocalDate): String = line(
        listOfNotNull(
            date(row.day, today),
            kind(row.kind),
            row.cost?.let { MoneyFormat.amount(it, locale) },
            row.photos.takeIf { it > 0 }?.let(::photoCount),
            row.next?.let { text(R.string.repairs_next_on, date(it.day, today)) },
        ),
    )

    /** An entry as TalkBack reads it: "Oil change, service, Thursday, 24 December, 180.00 Georgian laris, 2 photos, next on Friday, 24 December 2027". */
    fun entrySpoken(row: EntryRow, today: LocalDate): String = parts(
        listOfNotNull(
            row.title,
            spokenKind(row.kind),
            spokenDate(row.day, today),
            row.cost?.let(::spoken),
            row.photos.takeIf { it > 0 }?.let(::photoCount),
            row.next?.let { text(R.string.repairs_next_on_spoken, spokenDate(it.day, today)) },
        ),
    )

    /** The question of **Delete thing**: "Delete the thing Car?" */
    fun deleteQuestion(question: DeleteThingQuestion): String = text(R.string.repairs_delete_question, question.thing.name)

    /** Under it: "This deletes its 23 entries and their 40 photos.", "This deletes its 23 entries." or "It has no entries." */
    fun deleteText(question: DeleteThingQuestion): String {
        val entries = question.entries
        return when {
            entries == 0 -> text(R.string.repairs_delete_no_entries)
            question.photos == 0 -> counted(R.plurals.repairs_delete_entries, entries)
            else -> resources.getQuantityString(
                R.plurals.repairs_delete_entries_and_photos,
                entries,
                entryCount(entries),
                photoCount(question.photos),
            )
        }
    }

    // Next.

    /** Under what was done: "Car · Fri, 24 Dec 2027, 09:00", "Boiler · Today, 09:00", or with no thing "Today, 09:00". */
    fun nextLine(row: NextRow, today: LocalDate): String {
        val day = if (row.next.day == today) text(R.string.repairs_today) else date(row.next.day, today)
        return line(listOfNotNull(row.thing, text(R.string.repairs_day_and_time, day, time(row.next.minute))))
    }

    /** The same row as TalkBack reads it: "Oil change, Car, Friday, 24 December 2027 at 09:00", and with [isOverdue] "overdue" at its end. */
    fun nextSpoken(row: NextRow, today: LocalDate, isOverdue: Boolean): String {
        val day = if (row.next.day == today) text(R.string.repairs_today_spoken) else spokenDate(row.next.day, today)
        return parts(
            listOfNotNull(
                row.title,
                row.thing,
                text(R.string.repairs_day_at_time_spoken, day, time(row.next.minute)),
                if (isOverdue) text(R.string.repairs_overdue_spoken) else null,
            ),
        )
    }

    // The form.

    /** The name of [kind] on its chip and in a row: "Service". */
    fun kind(kind: EntryKind): String = text(
        when (kind) {
            EntryKind.REPAIR -> R.string.repairs_repair
            EntryKind.SERVICE -> R.string.repairs_service
        },
    )

    private fun spokenKind(kind: EntryKind): String = text(
        when (kind) {
            EntryKind.REPAIR -> R.string.repairs_repair_spoken
            EntryKind.SERVICE -> R.string.repairs_service_spoken
        },
    )

    /** The row **Currency**: "Georgian lari (GEL)". */
    fun currencyRow(code: String): String = moneyWords.currencyRow(code)

    /** The name of the currency [code], which TalkBack reads after the cost. */
    fun currencyName(code: String): String = moneyWords.currencyName(code)

    /** The words under **Cost**, in [currency]: "Enter an amount above zero." */
    fun costProblem(problem: AmountProblem, currency: String): String = moneyWords.amountProblem(problem, currency, RepairsRules.MOST_COST_MINOR)

    // Photos.

    /** "2 photos". */
    fun photoCount(count: Int): String = counted(R.plurals.repairs_photo_count, count)

    /** "Photo 2 of 3": the photo at [index], from 0, among [count]. */
    fun photoOf(index: Int, count: Int): String = text(R.string.repairs_photo_of, number(index + 1), number(count))

    /** The button **Remove** of the photo at [index], from 0, as TalkBack reads it: "Remove photo 1". */
    fun removePhoto(index: Int): String = text(R.string.repairs_remove_photo, number(index + 1))

    /** A size in steps of 1,000, with one decimal under 10: "2.4 MB", "42 MB", "2 GB". */
    fun size(bytes: Long): String {
        var value = BigDecimal(bytes)
        var unit = 0
        while (unit < SIZE_UNITS.lastIndex && rounded(value) >= SIZE_STEP) {
            value = value.divide(SIZE_STEP)
            unit++
        }
        return NumberFormatter.withLocale(locale).unit(SIZE_UNITS[unit]).unitWidth(NumberFormatter.UnitWidth.SHORT).format(rounded(value)).toString()
    }

    /** The words of [plural] for [count], which stands in them in the phone's format: "Repairs keeps 20,000 entries. Delete some to add more." */
    fun counted(@PluralsRes plural: Int, count: Int): String = resources.getQuantityString(plural, count, number(count))

    /** [first] and [second] as TalkBack reads them, one after the other. */
    fun parts(first: String, second: String): String = text(R.string.repairs_spoken_parts, first, second)

    private fun parts(parts: List<String>): String = parts.reduce(::parts)

    /** [parts] in one line, with a dot between two. */
    private fun line(parts: List<String>): String = parts.reduce { line, next -> text(R.string.repairs_line_parts, line, next) }

    private fun entryCount(count: Int): String = counted(R.plurals.repairs_entry_count, count)

    private fun number(count: Int): String = numbers.format(count.toLong())

    private fun spoken(cost: Money): String = MoneyFormat.spoken(BigInteger.valueOf(cost.minor), cost.currency, locale)

    /** "Thu, 24 Dec", with its year when that is not this year. */
    private fun date(day: LocalDate, today: LocalDate): String = (if (day.year == today.year) shortDate else shortDateWithYear).format(day)

    private fun spokenDate(day: LocalDate, today: LocalDate): String = (if (day.year == today.year) longDate else longDateWithYear).format(day)

    private fun rounded(value: BigDecimal): BigDecimal = value.setScale(if (value < BigDecimal.TEN) 1 else 0, RoundingMode.HALF_UP)

    private fun text(@StringRes id: Int, vararg values: String): String = resources.getString(id, *values)

    private fun pattern(skeleton: String): DateTimeFormatter = shkDateTimeFormatter(locale, skeleton)

    private companion object {
        val SIZE_UNITS = listOf(MeasureUnit.BYTE, MeasureUnit.KILOBYTE, MeasureUnit.MEGABYTE, MeasureUnit.GIGABYTE)
        val SIZE_STEP: BigDecimal = BigDecimal.valueOf(1_000)
    }
}

/** The time [minute] minutes after midnight. */
internal fun timeOf(minute: Int): LocalTime = LocalTime.of(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR)

/** The minute of the day of [time]. */
internal fun minuteOf(time: LocalTime): Int = time.hour * MINUTES_PER_HOUR + time.minute

private const val MINUTES_PER_HOUR = 60

/** The [RepairsFormat] of the screen: the phone's language and its 12- or 24-hour clock. */
@Composable
internal fun rememberRepairsFormat(): RepairsFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { RepairsFormat(resources, locale, is24Hour) }
}
