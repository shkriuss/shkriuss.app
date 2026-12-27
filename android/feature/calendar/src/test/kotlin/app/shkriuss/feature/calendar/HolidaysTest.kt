package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The holidays against published dates (docs/apps/calendar/spec.md, "Tests
 * of the holidays"). Every date here was typed from a source and is not
 * worked out by the code.
 *
 * Sources:
 *
 * - Orthodox Easter, 2020 to 2040: the table of Orthodox Easter dates of
 *   truecalendar.com, and Wikipedia's "List of dates for Easter".
 * - The public holidays: "Public holidays in Georgia" on Wikipedia, and the
 *   list for Georgia in the Python package `holidays`, version 0.111,
 *   which names Article 30 of the Labour Code. Both are secondary. The
 *   owner compares the list with the law before the first release (spec,
 *   "Open", point 1).
 * - The feasts: the Georgian church calendar of 2024, a leap year
 *   (paparazzi.ge, article 84819, and 08.ge), of 2025 (karibche.ge) and of
 *   2026 (orthodoxy.ge and locvani.ge).
 */
class HolidaysTest {
    /** Orthodox Easter Sunday of each year. */
    private val easters: List<String> = listOf(
        "2020-04-19", "2021-05-02", "2022-04-24", "2023-04-16", "2024-05-05", "2025-04-20", "2026-04-12",
        "2027-05-02", "2028-04-16", "2029-04-08", "2030-04-28", "2031-04-13", "2032-05-02", "2033-04-24",
        "2034-04-09", "2035-04-29", "2036-04-20", "2037-04-05", "2038-04-25", "2039-04-17", "2040-05-06",
    )

    /** Good Friday and Easter Monday of each year. Holy Saturday and Easter Sunday are the two days between them. */
    private val goodFridayToEasterMonday: List<Pair<String, String>> = listOf(
        "2020-04-17" to "2020-04-20", "2021-04-30" to "2021-05-03", "2022-04-22" to "2022-04-25", "2023-04-14" to "2023-04-17",
        "2024-05-03" to "2024-05-06", "2025-04-18" to "2025-04-21", "2026-04-10" to "2026-04-13", "2027-04-30" to "2027-05-03",
        "2028-04-14" to "2028-04-17", "2029-04-06" to "2029-04-09", "2030-04-26" to "2030-04-29", "2031-04-11" to "2031-04-14",
        "2032-04-30" to "2032-05-03", "2033-04-22" to "2033-04-25", "2034-04-07" to "2034-04-10", "2035-04-27" to "2035-04-30",
        "2036-04-18" to "2036-04-21", "2037-04-03" to "2037-04-06", "2038-04-23" to "2038-04-26", "2039-04-15" to "2039-04-18",
        "2040-05-04" to "2040-05-07",
    )

    /** The public holidays with a fixed date, by month and day. */
    private val fixed: Map<PublicHoliday, String> = mapOf(
        PublicHoliday.NEW_YEAR to "01-01",
        PublicHoliday.SECOND_DAY_OF_NEW_YEAR to "01-02",
        PublicHoliday.CHRISTMAS to "01-07",
        PublicHoliday.EPIPHANY to "01-19",
        PublicHoliday.MOTHERS_DAY to "03-03",
        PublicHoliday.WOMENS_DAY to "03-08",
        PublicHoliday.NATIONAL_UNITY to "04-09",
        PublicHoliday.VICTORY_DAY to "05-09",
        PublicHoliday.SAINT_ANDREW to "05-12",
        PublicHoliday.FAMILY_PURITY to "05-17",
        PublicHoliday.INDEPENDENCE_DAY to "05-26",
        PublicHoliday.MARIAMOBA to "08-28",
        PublicHoliday.SVETITSKHOVLOBA to "10-14",
        PublicHoliday.GIORGOBA to "11-23",
    )

    /** The feasts with a fixed Julian date, by month and day of the ordinary calendar. They are the same in 2024, 2025 and 2026. */
    private val feasts: Map<Feast, String> = mapOf(
        Feast.CHRISTMAS to "01-07",
        Feast.EPIPHANY to "01-19",
        Feast.NINOOBA to "01-27",
        Feast.MEETING_OF_THE_LORD to "02-15",
        Feast.ANNUNCIATION to "04-07",
        Feast.GIORGOBA_IN_SPRING to "05-06",
        Feast.SAINT_ANDREW to "05-12",
        Feast.NINOS_ARRIVAL to "06-01",
        Feast.TRANSFIGURATION to "08-19",
        Feast.MARIAMOBA to "08-28",
        Feast.NATIVITY_OF_THE_MOTHER_OF_GOD to "09-21",
        Feast.EXALTATION_OF_THE_CROSS to "09-27",
        Feast.SVETITSKHOVLOBA to "10-14",
        Feast.GIORGOBA to "11-23",
        Feast.ENTRY_INTO_THE_TEMPLE to "12-04",
    )

    /** The feasts that move with Easter, in the three church calendars. */
    private val movingFeasts: Map<Int, Map<Feast, String>> = mapOf(
        2024 to mapOf(Feast.PALM_SUNDAY to "04-28", Feast.EASTER to "05-05", Feast.ASCENSION to "06-13", Feast.PENTECOST to "06-23"),
        2025 to mapOf(Feast.PALM_SUNDAY to "04-13", Feast.EASTER to "04-20", Feast.ASCENSION to "05-29", Feast.PENTECOST to "06-08"),
        2026 to mapOf(Feast.PALM_SUNDAY to "04-05", Feast.EASTER to "04-12", Feast.ASCENSION to "05-21", Feast.PENTECOST to "05-31"),
    )

    private fun yearOf(year: Int, publicHolidays: Boolean, feasts: Boolean): Map<LocalDate, List<Holiday>> =
        Holidays.between(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), publicHolidays, feasts)

    @Test
    fun orthodoxEasterOfEachYearIsThePublishedOne() {
        assertEquals((2020..2040).toList(), easters.map { day(it).year })
        easters.map(::day).forEach { assertEquals(it, Holidays.orthodoxEaster(it.year)) }
    }

    @Test
    fun thePublicHolidaysOfEachYearAreThePublishedOnesAndNoOther() {
        goodFridayToEasterMonday.forEach { (goodFriday, easterMonday) ->
            val year = day(goodFriday).year
            val published = fixed.filterKeys { it != PublicHoliday.FAMILY_PURITY || year >= 2025 }.map { (holiday, date) -> holiday to day("$year-$date") } + listOf(
                PublicHoliday.GOOD_FRIDAY to day(goodFriday),
                PublicHoliday.HOLY_SATURDAY to day(goodFriday).plusDays(1),
                PublicHoliday.EASTER_SUNDAY to day(easterMonday).minusDays(1),
                PublicHoliday.EASTER_MONDAY to day(easterMonday),
            )
            val shown = yearOf(year, publicHolidays = true, feasts = false).flatMap { (day, holidays) -> holidays.map { it to day } }
            assertEquals("$year", published.toMap<Holiday, LocalDate>(), shown.toMap())
            assertEquals("$year, each once", published.size, shown.size)
        }
        assertEquals((2020..2040).toList(), goodFridayToEasterMonday.map { day(it.first).year })
    }

    @Test
    fun theFeastsOfThreeYearsAreThoseOfTheChurchCalendar() {
        movingFeasts.forEach { (year, moving) ->
            val published = (feasts + moving).mapValues { (_, date) -> day("$year-$date") }
            assertEquals("Every feast is checked", Feast.entries.toSet(), published.keys)
            val shown = yearOf(year, publicHolidays = false, feasts = true).flatMap { (day, holidays) -> holidays.map { it to day } }
            assertEquals("$year", published.toMap<Holiday, LocalDate>(), shown.toMap())
            assertEquals("$year, each once", Feast.entries.size, shown.size)
        }
    }

    @Test
    fun from14March2100TheJulianCalendarIsFourteenDaysBehind() {
        // 29 February 2100 is a day of the Julian calendar only.
        assertEquals(day("2100-03-13"), Holidays.fromJulian(2100, 2, 28))
        assertEquals(day("2100-03-14"), Holidays.fromJulian(2100, 2, 29))
        assertEquals(day("2100-03-15"), Holidays.fromJulian(2100, 3, 1))
        assertEquals(day("2100-02-15"), Holidays.dayOf(Feast.MEETING_OF_THE_LORD, 2100))
        assertEquals(day("2099-04-07"), Holidays.dayOf(Feast.ANNUNCIATION, 2099))
        assertEquals(day("2100-04-08"), Holidays.dayOf(Feast.ANNUNCIATION, 2100))
        assertEquals(day("2100-11-24"), Holidays.dayOf(Feast.GIORGOBA, 2100))
        assertEquals("The day in the law does not move", day("2100-11-23"), Holidays.dayOf(PublicHoliday.GIORGOBA, 2100))
        assertEquals(day("2100-01-07"), Holidays.dayOf(Feast.CHRISTMAS, 2100))
        assertEquals(day("2100-05-02"), Holidays.orthodoxEaster(2100))
    }

    @Test
    fun aFeastThatIsAPublicHolidayHasOneRowOnlyWhileThePublicHolidaysAreShown() {
        val christmas = day("2026-01-07")
        assertEquals(listOf(PublicHoliday.CHRISTMAS), yearOf(2026, publicHolidays = true, feasts = true)[christmas])
        assertEquals(listOf(Feast.CHRISTMAS), yearOf(2026, publicHolidays = false, feasts = true)[christmas])
        assertEquals("Before 2020 no public holiday shows, so the feast does", listOf(Feast.CHRISTMAS), yearOf(2019, publicHolidays = true, feasts = true)[day("2019-01-07")])
        assertEquals("In 2100 they fall on different days", listOf(Feast.GIORGOBA), yearOf(2100, publicHolidays = true, feasts = true)[day("2100-11-24")])
    }

    @Test
    fun differentOnesOnOneDayEachHaveARow() {
        assertEquals(listOf(Feast.ANNUNCIATION, Feast.PALM_SUNDAY), yearOf(2058, publicHolidays = true, feasts = true)[day("2058-04-07")])
        assertEquals(listOf(PublicHoliday.NATIONAL_UNITY, PublicHoliday.EASTER_MONDAY), yearOf(2029, publicHolidays = true, feasts = true)[day("2029-04-09")])
        assertEquals(listOf(PublicHoliday.INDEPENDENCE_DAY, Feast.PENTECOST), yearOf(2075, publicHolidays = true, feasts = true)[day("2075-05-26")])
    }

    @Test
    fun aRunOfDaysAcrossTheTurnOfAYearHasTheHolidaysOfBoth() {
        val days = Holidays.between(day("2025-12-04"), day("2026-01-07"), publicHolidays = true, feasts = true)
        assertEquals(setOf(day("2025-12-04"), day("2026-01-01"), day("2026-01-02"), day("2026-01-07")), days.keys)
    }

    @Test
    fun eachIsThereForEveryYearItIsShownFor() {
        assertNull(Holidays.dayOf(PublicHoliday.NEW_YEAR, 2019))
        assertNull(Holidays.dayOf(PublicHoliday.FAMILY_PURITY, 2024))
        assertNull(Holidays.dayOf(PublicHoliday.NEW_YEAR, 2101))
        (1970..2100).forEach { year ->
            assertEquals("$year", DayOfWeek.SUNDAY, Holidays.orthodoxEaster(year).dayOfWeek)
            Feast.entries.forEach { assertEquals("$it", year, Holidays.dayOf(it, year).year) }
        }
    }
}
