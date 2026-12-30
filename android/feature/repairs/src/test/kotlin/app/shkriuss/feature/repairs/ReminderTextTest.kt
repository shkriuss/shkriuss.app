package app.shkriuss.feature.repairs

import android.provider.Settings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The words under the title of a reminder (docs/apps/repairs/spec.md, "The notification", point 1) in some languages, with both clocks. */
@RunWith(RobolectricTestRunner::class)
class ReminderTextTest {
    private val day = LocalDate.of(2027, 12, 24)

    @Before
    fun twentyFourHours() = clock("24")

    private fun clock(hours: String) {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, hours)
    }

    private fun millis(time: String): Long = LocalDateTime.parse(time).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun text(now: String, thing: String? = null, snooze: Boolean = false): String {
        val alarm = ReminderAlarm(if (snooze) millis("2027-12-25T09:05") else millis("2027-12-24T09:05"), snooze)
        // No space that breaks no line: some languages have one before "AM".
        return ReminderText.of(context).of(thing, day, alarm, PhoneReading(millis(now), ZoneOffset.UTC, Locale.UK)).replace('\u202f', ' ')
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun inBritishEnglish() {
        assertEquals("Due today", text("2027-12-24T09:05"))
        assertEquals("Missed: 09:05", text("2027-12-24T10:00"))
        assertEquals("Car · Missed: Fri 24 Dec, 09:05", text("2027-12-26T10:00", "Car"))
        assertEquals("It was due on Fri 24 Dec.", text("2027-12-25T09:05", snooze = true))
        assertEquals("Late too", "Car · It was due on Fri 24 Dec.", text("2027-12-29T09:05", "Car", snooze = true))
        assertEquals("In another year", "It was due on Fri, 24 Dec 2027.", text("2028-01-01T09:05", snooze = true))
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun inAmericanEnglishWithTheTwelveHourClock() {
        clock("12")
        assertEquals("Missed: 9:05 AM", text("2027-12-24T10:00"))
        assertEquals("Missed: Fri, Dec 24, 9:05 AM", text("2027-12-26T10:00"))
    }

    /** The words are not translated yet, the dates are. */
    @Test
    @Config(qualifiers = "ka-rGE")
    fun inGeorgian() {
        assertEquals("მანქანა · Missed: პარ, 24 დეკ, 09:05", text("2027-12-26T10:00", "მანქანა"))
    }

    /** What the user typed is never read as a pattern. */
    @Test
    @Config(qualifiers = "en-rGB")
    fun aNameWithSigns() {
        assertEquals("100% %1\$s 'x' {0} · Due today", text("2027-12-24T09:05", "100% %1\$s 'x' {0}"))
    }

    /** Android's settings do not offer Toki Pona, and `java.time` refuses its patterns. */
    @Test
    @Config(qualifiers = "b+tok")
    fun aLanguageThatNoSettingOffersHasItsTimesToo() {
        assertEquals("Missed: #09:05", text("2027-12-24T10:00"))
    }
}
