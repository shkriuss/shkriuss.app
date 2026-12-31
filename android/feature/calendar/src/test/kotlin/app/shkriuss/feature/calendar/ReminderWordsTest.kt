package app.shkriuss.feature.calendar

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The words of a notification, by the moment it shows (docs/apps/calendar/spec.md, "The notification", point 1). */
@RunWith(RobolectricTestRunner::class)
class ReminderWordsTest {
    private val meeting = timed(NOV_16, "14:00", "15:00")

    /** The text for [span], shown at [at] in [zone]. */
    private fun textOf(span: Span, at: String, place: String = "", zone: ZoneId = TBILISI, locale: Locale = Locale.UK, is24Hour: Boolean = true): String {
        val item = item("Standup", once(span)).copy(place = place)
        val clock = reading(LocalDateTime.parse(at), zone)
        val words = ReminderWords(context.createConfigurationContext(context.resources.configuration.apply { setLocale(locale) }).resources, locale, is24Hour)
        // On some phones a narrow space stands before "pm".
        return words.text(Occurrences.of(item, span.startDay, calendar = null, zone), clock).replace('\u202f', ' ')
    }

    @Test
    fun beforeTheStart() {
        assertEquals("14:00", textOf(meeting, "2026-11-16T13:45"))
        assertEquals("14:00", textOf(meeting, "2026-11-16T00:00"))
        assertEquals("Tomorrow, 14:00", textOf(meeting, "2026-11-15T23:59"))
        assertEquals("Mon 16 Nov, 14:00", textOf(meeting, "2026-11-14T14:00").replace("Mon,", "Mon"))
        assertEquals("With the year when it is another one", "Fri 1 Jan 2027, 14:00", textOf(timed(day("2027-01-01"), "14:00", "15:00"), "2026-12-25T14:00").replace("Fri,", "Fri"))
    }

    @Test
    fun fromTheStartOn() {
        assertEquals("Now", textOf(meeting, "2026-11-16T14:00"))
        assertEquals("Now", textOf(meeting, "2026-11-16T14:00:59.999"))
        assertEquals("Started at 14:00", textOf(meeting, "2026-11-16T14:01"))
        assertEquals("Started at 14:00", textOf(meeting, "2026-11-16T14:59:59"))
        assertEquals("Missed: 14:00", textOf(meeting, "2026-11-16T15:00"))
        assertEquals("Missed: Mon 16 Nov, 14:00", textOf(meeting, "2026-11-17T00:00").replace("Mon,", "Mon"))
        val overnight = timed(NOV_16, "22:00", "06:00", endDay = day("2026-11-17"))
        assertEquals("Started at Mon 16 Nov, 22:00", textOf(overnight, "2026-11-17T01:00").replace("Mon,", "Mon"))
        val noLength = timed(NOV_16, "14:00", "14:00")
        assertEquals("Now", textOf(noLength, "2026-11-16T14:00"))
        assertEquals("Missed: 14:00", textOf(noLength, "2026-11-16T14:01"))
    }

    @Test
    fun allDay() {
        val trip = allDay(NOV_16, day("2026-11-18"))
        assertEquals("Mon 16 Nov", textOf(trip, "2026-11-14T09:00").replace("Mon,", "Mon"))
        assertEquals("Tomorrow", textOf(trip, "2026-11-15T18:00"))
        assertEquals("Today", textOf(trip, "2026-11-16T00:00"))
        assertEquals("Today", textOf(trip, "2026-11-16T09:00"))
        assertEquals("Since Mon 16 Nov", textOf(trip, "2026-11-18T09:00").replace("Mon,", "Mon"))
        assertEquals("Missed: Mon 16 Nov", textOf(trip, "2026-11-19T00:00").replace("Mon,", "Mon"))
    }

    @Test
    fun thePlaceComesAfterIt() {
        assertEquals("Tomorrow, 14:00 · Room 2", textOf(meeting, "2026-11-15T14:00", place = "Room 2"))
        assertEquals("Today · Room 2", textOf(allDay(NOV_16), "2026-11-16T09:00", place = "Room 2"))
        assertEquals("Its signs are not read as places for words", "14:00 · 100% %1\$s", textOf(meeting, "2026-11-16T13:45", place = "100% %1\$s"))
    }

    @Test
    fun theTimesAreThoseOfThePhone() {
        assertEquals("11:00", textOf(meeting, "2026-11-16T10:45", zone = BERLIN))
        assertEquals("Another day there", "Tomorrow, 00:00", textOf(meeting, "2026-11-16T12:00", zone = ZoneId.of("Pacific/Kiritimati")))
        assertEquals("An all-day one keeps its date", "Tomorrow", textOf(allDay(NOV_16), "2026-11-15T09:00", zone = BERLIN))
    }

    @Test
    fun theClockAndTheDatesFollowThePhone() {
        assertEquals("2:00 pm", textOf(meeting, "2026-11-16T13:45", is24Hour = false).lowercase())
        assertEquals("Mon, Nov 16, 2:00 PM", textOf(meeting, "2026-11-14T14:00", locale = Locale.US, is24Hour = false))
        assertEquals("Mo., 16. Nov., 14:00", textOf(meeting, "2026-11-14T14:00", locale = Locale.GERMANY))
    }

    /** Android's settings offer neither Toki Pona nor a calendar in the language. `java.time` refuses the patterns for both. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsDatesToo() {
        assertEquals("#14:00", textOf(meeting, "2026-11-16T13:45", locale = Locale.forLanguageTag("tok")))
        assertEquals("Mon, Nov 16, 2026, 14:00", textOf(meeting, "2027-01-02T14:00", locale = Locale.forLanguageTag("en-US-u-ca-chinese")).removePrefix("Missed: "))
    }

    @Test
    fun theButtonSaysHowLong() = assertEquals("Snooze 10 min", ReminderWords.of(context).snooze(10))
}
