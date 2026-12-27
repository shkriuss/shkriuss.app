package app.shkriuss.feature.calendar

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A public holiday or a feast that Calendar shows on a day. It is worked out from the year, never stored (docs/apps/calendar/spec.md, "Holidays"). */
sealed interface Holiday

/** On which day of a year a holiday is. */
sealed interface HolidayRule {
    /** The same date of the ordinary (Gregorian) calendar each year. */
    data class Fixed(val month: Int, val day: Int) : HolidayRule

    /** The same date of the Julian calendar each year. */
    data class Julian(val month: Int, val day: Int) : HolidayRule

    /** So many days after Orthodox Easter Sunday, or before it with a negative number. */
    data class FromEaster(val days: Long) : HolidayRule
}

/**
 * The Georgian public holidays, from Article 30 of Georgia's Labour Code,
 * in the order of the year (docs/apps/calendar/spec.md, "Georgian public
 * holidays"). They are shown for the years 2020 to 2100. A day off that the
 * government gives once is not there.
 *
 * NOT CONFIRMED: the list comes from secondary sources. The owner compares
 * it with the law before the first release (spec, "Open", point 1).
 */
enum class PublicHoliday(
    /** When it is. */
    val rule: HolidayRule,
    /** The first year it is shown for. */
    val firstYear: Int = 2020,
) : Holiday {
    /** New Year, 1 January. */
    NEW_YEAR(HolidayRule.Fixed(1, 1)),

    /** New Year, 2 January. */
    SECOND_DAY_OF_NEW_YEAR(HolidayRule.Fixed(1, 2)),

    /** Christmas. */
    CHRISTMAS(HolidayRule.Fixed(1, 7)),

    /** Epiphany. */
    EPIPHANY(HolidayRule.Fixed(1, 19)),

    /** Mother's Day. */
    MOTHERS_DAY(HolidayRule.Fixed(3, 3)),

    /** International Women's Day. */
    WOMENS_DAY(HolidayRule.Fixed(3, 8)),

    /** Day of National Unity. */
    NATIONAL_UNITY(HolidayRule.Fixed(4, 9)),

    /** Good Friday. */
    GOOD_FRIDAY(HolidayRule.FromEaster(-2)),

    /** Holy Saturday. */
    HOLY_SATURDAY(HolidayRule.FromEaster(-1)),

    /** Easter Sunday. */
    EASTER_SUNDAY(HolidayRule.FromEaster(0)),

    /** Easter Monday. */
    EASTER_MONDAY(HolidayRule.FromEaster(1)),

    /** Day of Victory over Fascism. */
    VICTORY_DAY(HolidayRule.Fixed(5, 9)),

    /** Saint Andrew's Day. */
    SAINT_ANDREW(HolidayRule.Fixed(5, 12)),

    /** Day of Family Purity and Respect for Parents, from 2025 on. */
    FAMILY_PURITY(HolidayRule.Fixed(5, 17), firstYear = 2025),

    /** Independence Day. */
    INDEPENDENCE_DAY(HolidayRule.Fixed(5, 26)),

    /** Mariamoba, the Dormition of the Mother of God. */
    MARIAMOBA(HolidayRule.Fixed(8, 28)),

    /** Svetitskhovloba. */
    SVETITSKHOVLOBA(HolidayRule.Fixed(10, 14)),

    /** Giorgoba, Saint George's Day. */
    GIORGOBA(HolidayRule.Fixed(11, 23)),
}

/**
 * Easter, the twelve great feasts and six Georgian ones, as the Georgian
 * Orthodox Church keeps them, by the Julian calendar
 * (docs/apps/calendar/spec.md, "Orthodox feasts"). They are shown for every
 * year Calendar shows. [publicHoliday] is the public holiday of the same
 * name: on the same day, the two have one row.
 */
enum class Feast(
    /** When it is. */
    val rule: HolidayRule,
    /** The public holiday of the same name, or null. */
    val publicHoliday: PublicHoliday? = null,
) : Holiday {
    /** Christmas. */
    CHRISTMAS(HolidayRule.Julian(12, 25), PublicHoliday.CHRISTMAS),

    /** Epiphany. */
    EPIPHANY(HolidayRule.Julian(1, 6), PublicHoliday.EPIPHANY),

    /** Ninooba, Saint Nino. */
    NINOOBA(HolidayRule.Julian(1, 14)),

    /** Meeting of the Lord. */
    MEETING_OF_THE_LORD(HolidayRule.Julian(2, 2)),

    /** Annunciation. */
    ANNUNCIATION(HolidayRule.Julian(3, 25)),

    /** Palm Sunday. */
    PALM_SUNDAY(HolidayRule.FromEaster(-7)),

    /** Easter. */
    EASTER(HolidayRule.FromEaster(0), PublicHoliday.EASTER_SUNDAY),

    /** Giorgoba, Saint George, in spring. */
    GIORGOBA_IN_SPRING(HolidayRule.Julian(4, 23)),

    /** Saint Andrew. */
    SAINT_ANDREW(HolidayRule.Julian(4, 29), PublicHoliday.SAINT_ANDREW),

    /** Ninooba, Saint Nino's arrival in Georgia. */
    NINOS_ARRIVAL(HolidayRule.Julian(5, 19)),

    /** Ascension. */
    ASCENSION(HolidayRule.FromEaster(39)),

    /** Pentecost. */
    PENTECOST(HolidayRule.FromEaster(49)),

    /** Transfiguration. */
    TRANSFIGURATION(HolidayRule.Julian(8, 6)),

    /** Mariamoba, the Dormition of the Mother of God. */
    MARIAMOBA(HolidayRule.Julian(8, 15), PublicHoliday.MARIAMOBA),

    /** Nativity of the Mother of God. */
    NATIVITY_OF_THE_MOTHER_OF_GOD(HolidayRule.Julian(9, 8)),

    /** Exaltation of the Cross. */
    EXALTATION_OF_THE_CROSS(HolidayRule.Julian(9, 14)),

    /** Svetitskhovloba. */
    SVETITSKHOVLOBA(HolidayRule.Julian(10, 1), PublicHoliday.SVETITSKHOVLOBA),

    /** Giorgoba, Saint George, in autumn. */
    GIORGOBA(HolidayRule.Julian(11, 10), PublicHoliday.GIORGOBA),

    /** Entry of the Mother of God into the Temple. */
    ENTRY_INTO_THE_TEMPLE(HolidayRule.Julian(11, 21)),
}

/** Works out the days of the holidays and the feasts from the year (docs/apps/calendar/spec.md, "Holidays"). */
object Holidays {
    /**
     * What each day from [first] to [last] holds, the public holidays
     * first, then the feasts, each only if it is shown. A feast that is a
     * public holiday of the same name on the same day is left out while the
     * public holidays are shown. A day with none is not there.
     */
    fun between(first: LocalDate, last: LocalDate, publicHolidays: Boolean, feasts: Boolean): Map<LocalDate, List<Holiday>> {
        val days = HashMap<LocalDate, MutableList<Holiday>>()
        for (year in first.year..last.year) {
            if (publicHolidays) {
                PublicHoliday.entries.forEach { holiday -> dayOf(holiday, year)?.let { days.getOrPut(it, ::ArrayList) += holiday } }
            }
            if (feasts) {
                Feast.entries.forEach { feast ->
                    val onItsDay = days.getOrPut(dayOf(feast, year), ::ArrayList)
                    if (feast.publicHoliday == null || feast.publicHoliday !in onItsDay) onItsDay += feast
                }
            }
        }
        return days.filter { (day, holidays) -> day in first..last && holidays.isNotEmpty() }
    }

    /** The day of [holiday] in [year], or null if it is not shown for that year. */
    fun dayOf(holiday: PublicHoliday, year: Int): LocalDate? =
        if (year in holiday.firstYear..LAST_YEAR) dayOf(holiday.rule, year) else null

    /** The day of [feast] in [year]. */
    fun dayOf(feast: Feast, year: Int): LocalDate = dayOf(feast.rule, year)

    /**
     * Orthodox Easter Sunday of [year], in the ordinary (Gregorian)
     * calendar: the Easter of the Julian calendar by Meeus' method (Jean
     * Meeus, Astronomical Algorithms, chapter 8), changed by the day number.
     */
    fun orthodoxEaster(year: Int): LocalDate {
        val a = year % 4
        val b = year % 7
        val c = year % 19
        val d = (19 * c + 15) % 30
        val e = (2 * a + 4 * b - d + 34) % 7
        val sum = d + e + 114
        return fromJulian(year, month = sum / 31, day = sum % 31 + 1)
    }

    /**
     * The date of the Julian calendar [day].[month].[year] in the ordinary
     * calendar. Every fourth year of the Julian calendar is a leap year.
     * Its years are counted from 1 March here, so the leap day is the last
     * of a year. Its 1 March of the year 0 is 28 February of the ordinary
     * calendar.
     */
    fun fromJulian(year: Int, month: Int, day: Int): LocalDate {
        val monthsFromMarch = Math.floorMod(month - MARCH, 12)
        val yearFromMarch = if (month < MARCH) year - 1 else year
        val daysToMonth = (153 * monthsFromMarch + 2) / 5
        val days = 365L * yearFromMarch + Math.floorDiv(yearFromMarch, 4) + daysToMonth + day - 1
        return JULIAN_1_MARCH_OF_YEAR_0.plus(days, ChronoUnit.DAYS)
    }

    private fun dayOf(rule: HolidayRule, year: Int): LocalDate = when (rule) {
        is HolidayRule.Fixed -> LocalDate.of(year, rule.month, rule.day)
        is HolidayRule.FromEaster -> orthodoxEaster(year).plusDays(rule.days)
        // A date late in the Julian year is early in the next ordinary year.
        is HolidayRule.Julian -> listOf(year - 1, year).map { fromJulian(it, rule.month, rule.day) }.single { it.year == year }
    }

    private const val MARCH = 3

    /** The last year Calendar shows. */
    private val LAST_YEAR = ShownDays.LAST.year

    private val JULIAN_1_MARCH_OF_YEAR_0: LocalDate = LocalDate.of(0, 2, 28)
}
