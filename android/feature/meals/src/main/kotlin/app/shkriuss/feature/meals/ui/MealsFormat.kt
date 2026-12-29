package app.shkriuss.feature.meals.ui

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.feature.meals.DaySummary
import app.shkriuss.feature.meals.Meal
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.R
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Every date, time, size and count that Meals' screens show, and the words
 * TalkBack reads for them (docs/apps/meals/spec.md, "Screens", "Limits,
 * defaults and units" and "TalkBack"). Dates and times follow the phone's
 * language and its 12- or 24-hour setting, through Android's patterns, as
 * in Budget: "Wed, 16 Dec 2026", "Thursday, 12 November 2026", "13:05".
 * Sizes are in steps of 1,000, as Android shows them: "2.4 MB", one
 * decimal under 10.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class MealsFormat(
    private val resources: Resources,
    private val locale: Locale,
    is24Hour: Boolean = true,
) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val clock = pattern(if (is24Hour) "Hm" else "hm")
    private val shortDate = pattern("EEEdMMM")
    private val shortDateWithYear = pattern("EEEdMMMy")
    private val longDate = pattern("EEEEdMMMM")
    private val longDateWithYear = pattern("EEEEdMMMMy")
    private val madeAtDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)

    /** [number] in the phone's format: "50,000". */
    fun number(number: Int): String = numbers.format(number.toLong())

    /** A count of a backup in the phone's format: "50,000". */
    fun count(count: Long): String = numbers.format(count)

    /**
     * When a backup was made, [at] in the phone's time zone, in its long
     * date format and its clock, for the question before a restore:
     * "19 December 2026, 14:05", as in Notes.
     */
    fun madeAt(at: LocalDateTime): String = resources.getString(R.string.meals_made_at, madeAtDate.format(at), clock.format(at))

    /** The time [minuteOfDay] minutes after midnight, in the phone's clock: "13:05" or "1:05 PM". */
    fun time(minuteOfDay: Int): String = clock.format(LocalTime.of(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR))

    /** The field Date of the form: "Wed, 16 Dec 2026". */
    fun formDate(day: LocalDate): String = shortDateWithYear.format(day)

    /** The title of an open day that is not today: "Thursday, 12 November 2026". */
    fun fullDate(day: LocalDate): String = longDateWithYear.format(day)

    /** The day of a row of History: "Today", "Yesterday", or "Thu, 12 Nov", with its year when it is not this year. */
    fun historyDay(day: LocalDate, today: LocalDate): String = when (day) {
        today -> resources.getString(R.string.meals_today)
        today.minusDays(1) -> resources.getString(R.string.meals_yesterday)
        else -> (if (day.year == today.year) shortDate else shortDateWithYear).format(day)
    }

    /** The day of a row of History as TalkBack reads it, in full words: "Thursday, 12 November". */
    private fun spokenDay(day: LocalDate, today: LocalDate): String = when (day) {
        today, today.minusDays(1) -> historyDay(day, today)
        else -> (if (day.year == today.year) longDate else longDateWithYear).format(day)
    }

    /** The name of [kind]: "Lunch". */
    fun kind(kind: MealKind): String = resources.getString(
        when (kind) {
            MealKind.BREAKFAST -> R.string.meals_breakfast
            MealKind.LUNCH -> R.string.meals_lunch
            MealKind.DINNER -> R.string.meals_dinner
            MealKind.SNACK -> R.string.meals_snack
        },
    )

    /** The name of [kind] inside a sentence, as TalkBack reads it after the name: "lunch". */
    private fun spokenKind(kind: MealKind): String = resources.getString(
        when (kind) {
            MealKind.BREAKFAST -> R.string.meals_breakfast_spoken
            MealKind.LUNCH -> R.string.meals_lunch_spoken
            MealKind.DINNER -> R.string.meals_dinner_spoken
            MealKind.SNACK -> R.string.meals_snack_spoken
        },
    )

    /** The title of a meal's row: what you ate, or the kind when there is no name. */
    fun mealTitle(meal: Meal): String = meal.name.ifEmpty { kind(meal.kind) }

    /**
     * The line under a meal's title: "Lunch · 13:05 · 2 photos". With no
     * name it starts at the time, "13:05 · 2 photos"; with no photo it ends
     * at the time.
     */
    fun mealLine(meal: Meal, photos: Int): String {
        val parts = buildList {
            if (meal.name.isNotEmpty()) add(kind(meal.kind))
            add(time(meal.minuteOfDay))
            if (photos > 0) add(photoCount(photos))
        }
        return parts.reduce { line, next -> resources.getString(R.string.meals_line_parts, line, next) }
    }

    /** A meal's row as TalkBack reads it: "Khachapuri, lunch at 13:05, 2 photos", or "Lunch at 13:05". */
    fun mealSpoken(meal: Meal, photos: Int): String {
        val time = time(meal.minuteOfDay)
        val first = if (meal.name.isEmpty()) {
            resources.getString(R.string.meals_spoken_at, kind(meal.kind), time)
        } else {
            parts(meal.name, resources.getString(R.string.meals_spoken_at, spokenKind(meal.kind), time))
        }
        return if (photos > 0) parts(first, photoCount(photos)) else first
    }

    /** The line under a day of History: "3 meals · 2 photos", or "1 meal" with no photo. */
    fun dayLine(summary: DaySummary): String {
        val meals = mealCount(summary.meals)
        return if (summary.photos > 0) resources.getString(R.string.meals_line_parts, meals, photoCount(summary.photos)) else meals
    }

    /** A day of History as TalkBack reads it: "Yesterday, 3 meals, 2 photos". */
    fun daySpoken(summary: DaySummary, today: LocalDate): String {
        val first = parts(spokenDay(summary.day, today), mealCount(summary.meals))
        return if (summary.photos > 0) parts(first, photoCount(summary.photos)) else first
    }

    /** "2 photos". */
    fun photoCount(count: Int): String = resources.getQuantityString(R.plurals.meals_photo_count, count, number(count))

    /** "3 meals". */
    private fun mealCount(count: Int): String = resources.getQuantityString(R.plurals.meals_meal_count, count, number(count))

    /** "Photo 2 of 3": the photo at [index] among [count]. */
    fun photoOf(index: Int, count: Int): String = resources.getString(R.string.meals_photo_of, number(index + 1), number(count))

    /** The button **Remove** of the photo at [index], as TalkBack reads it: "Remove photo 1". */
    fun removePhoto(index: Int): String = resources.getString(R.string.meals_remove_photo, number(index + 1))

    /** A size in bytes, as Android shows sizes, in steps of 1,000: "2.4 MB", "160 MB", "2 GB", "512 B". */
    fun size(bytes: Long): String {
        val (value, unit) = scaled(bytes)
        return resources.getString(unit.shown, sizeNumber(value))
    }

    /** [first] and [second] as TalkBack reads them, one after the other. */
    fun parts(first: String, second: String): String = resources.getString(R.string.meals_spoken_parts, first, second)

    /** [bytes] in the largest unit that keeps the value, as shown, under 1,000. */
    private fun scaled(bytes: Long): Pair<Double, SizeUnit> {
        var value = bytes.coerceAtLeast(0).toDouble()
        var unit = SizeUnit.entries.first()
        while (unit != SizeUnit.entries.last() && rounded(value) >= STEP) {
            value /= STEP
            unit = SizeUnit.entries[unit.ordinal + 1]
        }
        return rounded(value) to unit
    }

    /** [value] rounded as it shows: one decimal under 10, whole numbers from 10. */
    private fun rounded(value: Double): Double {
        val places = if (value < ONE_DECIMAL_BELOW) 1 else 0
        return value.toBigDecimal().setScale(places, RoundingMode.HALF_UP).toDouble()
    }

    private fun sizeNumber(value: Double): String = NumberFormat.getNumberInstance(locale).apply {
        maximumFractionDigits = if (value < ONE_DECIMAL_BELOW) 1 else 0
        minimumFractionDigits = 0
    }.format(value)

    private fun pattern(skeleton: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    /** The units of a size, in steps of 1,000, with the words that show. */
    private enum class SizeUnit(val shown: Int) {
        BYTES(R.string.meals_size_b),
        KILOBYTES(R.string.meals_size_kb),
        MEGABYTES(R.string.meals_size_mb),
        GIGABYTES(R.string.meals_size_gb),
    }

    private companion object {
        const val MINUTES_PER_HOUR = 60
        const val STEP = 1_000.0
        const val ONE_DECIMAL_BELOW = 10.0
    }
}

/** The [MealsFormat] of the phone's language and clock, made again when they change. */
@Composable
internal fun rememberMealsFormat(): MealsFormat {
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, configuration, is24Hour) { MealsFormat(resources, configuration.locales[0], is24Hour) }
}
