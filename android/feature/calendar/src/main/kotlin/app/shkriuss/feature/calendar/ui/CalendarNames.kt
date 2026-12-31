package app.shkriuss.feature.calendar.ui

import app.shkriuss.core.design.ShkMark
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.Feast
import app.shkriuss.feature.calendar.Holiday
import app.shkriuss.feature.calendar.PublicHoliday
import app.shkriuss.feature.calendar.R

/** The mark that shows this colour, on a day of the grid and at the start of a row. */
internal val CalendarColour.mark: ShkMark
    get() = when (this) {
        CalendarColour.TEAL -> ShkMark.Teal
        CalendarColour.BLUE -> ShkMark.Blue
        CalendarColour.PURPLE -> ShkMark.Purple
        CalendarColour.PINK -> ShkMark.Pink
        CalendarColour.RED -> ShkMark.Red
        CalendarColour.ORANGE -> ShkMark.Orange
        CalendarColour.GREEN -> ShkMark.Green
        CalendarColour.GREY -> ShkMark.Grey
    }

/** The name of this colour, a string resource: "Blue". */
internal val CalendarColour.nameRes: Int
    get() = when (this) {
        CalendarColour.TEAL -> R.string.calendar_colour_teal
        CalendarColour.BLUE -> R.string.calendar_colour_blue
        CalendarColour.PURPLE -> R.string.calendar_colour_purple
        CalendarColour.PINK -> R.string.calendar_colour_pink
        CalendarColour.RED -> R.string.calendar_colour_red
        CalendarColour.ORANGE -> R.string.calendar_colour_orange
        CalendarColour.GREEN -> R.string.calendar_colour_green
        CalendarColour.GREY -> R.string.calendar_colour_grey
    }

/** The name of this holiday, a string resource (docs/apps/calendar/spec.md, "Holidays"). */
internal val Holiday.nameRes: Int
    get() = when (this) {
        is PublicHoliday -> nameRes
        is Feast -> nameRes
    }

/** What this holiday is, a string resource: "Public holiday" or "Orthodox feast". */
internal val Holiday.kindRes: Int
    get() = when (this) {
        is PublicHoliday -> R.string.calendar_public_holiday
        is Feast -> R.string.calendar_orthodox_feast
    }

/** [kindRes] inside a sentence that TalkBack reads. */
internal val Holiday.spokenKindRes: Int
    get() = when (this) {
        is PublicHoliday -> R.string.calendar_public_holiday_spoken
        is Feast -> R.string.calendar_orthodox_feast
    }

private val PublicHoliday.nameRes: Int
    get() = when (this) {
        PublicHoliday.NEW_YEAR, PublicHoliday.SECOND_DAY_OF_NEW_YEAR -> R.string.calendar_holiday_new_year
        PublicHoliday.CHRISTMAS -> R.string.calendar_holiday_christmas
        PublicHoliday.EPIPHANY -> R.string.calendar_holiday_epiphany
        PublicHoliday.MOTHERS_DAY -> R.string.calendar_holiday_mothers_day
        PublicHoliday.WOMENS_DAY -> R.string.calendar_holiday_womens_day
        PublicHoliday.NATIONAL_UNITY -> R.string.calendar_holiday_national_unity
        PublicHoliday.GOOD_FRIDAY -> R.string.calendar_holiday_good_friday
        PublicHoliday.HOLY_SATURDAY -> R.string.calendar_holiday_holy_saturday
        PublicHoliday.EASTER_SUNDAY -> R.string.calendar_holiday_easter_sunday
        PublicHoliday.EASTER_MONDAY -> R.string.calendar_holiday_easter_monday
        PublicHoliday.VICTORY_DAY -> R.string.calendar_holiday_victory_day
        PublicHoliday.SAINT_ANDREW -> R.string.calendar_holiday_saint_andrew
        PublicHoliday.FAMILY_PURITY -> R.string.calendar_holiday_family_purity
        PublicHoliday.INDEPENDENCE_DAY -> R.string.calendar_holiday_independence_day
        PublicHoliday.MARIAMOBA -> R.string.calendar_holiday_mariamoba
        PublicHoliday.SVETITSKHOVLOBA -> R.string.calendar_holiday_svetitskhovloba
        PublicHoliday.GIORGOBA -> R.string.calendar_holiday_giorgoba
    }

private val Feast.nameRes: Int
    get() = when (this) {
        Feast.CHRISTMAS -> R.string.calendar_holiday_christmas
        Feast.EPIPHANY -> R.string.calendar_holiday_epiphany
        Feast.NINOOBA -> R.string.calendar_feast_ninooba
        Feast.MEETING_OF_THE_LORD -> R.string.calendar_feast_meeting_of_the_lord
        Feast.ANNUNCIATION -> R.string.calendar_feast_annunciation
        Feast.PALM_SUNDAY -> R.string.calendar_feast_palm_sunday
        Feast.EASTER -> R.string.calendar_feast_easter
        Feast.GIORGOBA_IN_SPRING -> R.string.calendar_feast_giorgoba
        Feast.SAINT_ANDREW -> R.string.calendar_feast_saint_andrew
        Feast.NINOS_ARRIVAL -> R.string.calendar_feast_ninos_arrival
        Feast.ASCENSION -> R.string.calendar_feast_ascension
        Feast.PENTECOST -> R.string.calendar_feast_pentecost
        Feast.TRANSFIGURATION -> R.string.calendar_feast_transfiguration
        Feast.MARIAMOBA -> R.string.calendar_holiday_mariamoba
        Feast.NATIVITY_OF_THE_MOTHER_OF_GOD -> R.string.calendar_feast_nativity
        Feast.EXALTATION_OF_THE_CROSS -> R.string.calendar_feast_exaltation
        Feast.SVETITSKHOVLOBA -> R.string.calendar_holiday_svetitskhovloba
        Feast.GIORGOBA -> R.string.calendar_feast_giorgoba
        Feast.ENTRY_INTO_THE_TEMPLE -> R.string.calendar_feast_entry
    }
