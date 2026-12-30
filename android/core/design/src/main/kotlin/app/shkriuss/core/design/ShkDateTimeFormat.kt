package app.shkriuss.core.design

import android.text.format.DateFormat
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Writes dates or times in the phone's language, [locale], with the parts
 * that [skeleton] names, in the order and with the signs that Android has
 * for that language. "EEEdMMM" gives "Mon 16 Nov" in British English, and
 * "Mon, Nov 16" in American English.
 *
 * Every date and time made from a skeleton goes through here. Android
 * makes the pattern, and `java.time` reads it. They do not agree on
 * everything, and an app that hands the pattern over as it is closes at
 * every start in a language where they do not:
 *
 * - A language can name a calendar. With the Chinese one, the pattern has
 *   letters for the years of that calendar, which `java.time` refuses. The
 *   apps' dates are days of the Gregorian calendar, so the pattern is
 *   asked for without the other one.
 * - Toki Pona has a "#" before each number. `java.time` keeps that sign,
 *   "{" and "}" for itself. Here they are plain text, as Android means
 *   them.
 *
 * Android's settings offer neither; only a tool sets them. Should another
 * pattern not be readable, such as one of a later Android, the date still
 * has the words of the language, with its parts in the order of Android's
 * pattern for no language: the year, the month, the day.
 */
fun shkDateTimeFormatter(locale: Locale, skeleton: String): DateTimeFormatter =
    formatterFrom(locale) { language -> DateFormat.getBestDateTimePattern(language, skeleton) }

/** [shkDateTimeFormatter] with Android's pattern for a language from [patternOf]. */
internal fun formatterFrom(locale: Locale, patternOf: (Locale) -> String): DateTimeFormatter = try {
    readPattern(patternOf(locale.withoutCalendar()), locale)
} catch (_: IllegalArgumentException) {
    readPattern(patternOf(Locale.ROOT), locale)
}

private fun readPattern(pattern: String, locale: Locale): DateTimeFormatter {
    val builder = DateTimeFormatterBuilder()
    PatternParts.findAll(pattern).forEach { part ->
        if (part.value in KeptSigns) builder.appendLiteral(part.value) else builder.appendPattern(part.value)
    }
    return builder.toFormatter(locale)
}

/** This language with the calendar of its region, also if it names another one. */
internal fun Locale.withoutCalendar(): Locale =
    if (getUnicodeLocaleType(CALENDAR) == null) this else Locale.Builder().setLocale(this).setUnicodeLocaleKeyword(CALENDAR, null).build()

/** The key of the calendar in a language tag, as in "zh-CN-u-ca-chinese". */
private const val CALENDAR = "ca"

/**
 * The signs that `java.time` refuses in a pattern, unless they are in
 * quotes. "[" and "]" it only leaves out. Android has them around the dates
 * of its made-up test language, en-XA, and nowhere else.
 */
private val KeptSigns = setOf("#", "{", "}")

/** One of [KeptSigns], or all of a pattern up to the next one that is not in quotes. */
private val PatternParts = Regex("[#{}]|(?:'[^']*'?|[^'#{}])+")
