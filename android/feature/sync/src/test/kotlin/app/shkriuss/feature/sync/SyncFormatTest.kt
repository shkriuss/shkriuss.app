package app.shkriuss.feature.sync

import app.shkriuss.feature.sync.ui.SyncFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The times, sizes and codes of Sync's screens (docs/apps/sync/spec.md,
 * "Units" and "TalkBack"), with the 24-hour clock of the spec's examples.
 */
@RunWith(RobolectricTestRunner::class)
class SyncFormatTest {
    private val resources = RuntimeEnvironment.getApplication().resources

    private fun format(zone: ZoneId = ZoneOffset.UTC) = SyncFormat(resources, Locale.UK, is24Hour = true, zone = zone)

    private fun at(text: String, zone: ZoneId = ZoneOffset.UTC): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private val now = at("2026-11-16T15:00")

    @Test
    fun aTimeSaysTodayYesterdayOrTheDay() {
        val format = format()
        assertEquals("today at 14:05", format.whenWas(at("2026-11-16T14:05"), now))
        assertEquals("yesterday at 09:10", format.whenWas(at("2026-11-15T09:10"), now))
        assertEquals("on Wed 11 Nov", format.whenWas(at("2026-11-11T09:10"), now))
        assertEquals("the year only when it is not this year", "on Thu, 11 Dec 2025", format.whenWas(at("2025-12-11T09:10"), now))
        assertEquals("14:05", format.since(at("2026-11-16T14:05"), now))
    }

    @Test
    fun timesAreShownInThePhonesZone() {
        val tbilisi = ZoneId.of("Asia/Tbilisi")
        assertEquals("00:00 UTC is 04:00 in Tbilisi", "04:00", format(tbilisi).time(at("2026-11-17T00:00")))
    }

    @Test
    fun aDeviceIsAddedOnADateAndSeenOnAUtcDay() {
        val format = format(ZoneId.of("Asia/Tbilisi"))
        assertEquals("16 Nov 2026", format.added(at("2026-11-16T10:00")))
        assertEquals("14 Nov", format.seenDay(at("2026-11-14T00:00"), now))
        assertEquals("14 Nov 2025", format.seenDay(at("2025-11-14T00:00"), now))
        assertEquals("16 November 2026", format.dateSpoken(at("2026-11-16T10:00")))
        // TalkBack reads the day last seen in full: a short month could be spelled out.
        assertEquals("14 November 2026", format.seenDaySpoken(at("2026-11-14T00:00")))
    }

    @Test
    fun aClockThatIsOffIsInMinutesHoursOrDays() {
        val format = format()
        assertEquals("7 minutes", format.clockOff(6 * 60_000L + 1))
        assertEquals("1 minute", format.clockOff(-30_000L))
        assertEquals("119 minutes", format.clockOff(119 * 60_000L))
        assertEquals("what rounds up to 120 minutes", "2 hours", format.clockOff(119 * 60_000L + 30_000))
        assertEquals("2 hours", format.clockOff(2 * 3_600_000L + 59 * 60_000L))
        assertEquals("47 hours", format.clockOff(47 * 3_600_000L))
        assertEquals("3 days", format.clockOff(3 * 86_400_000L))
    }

    @Test
    fun sizesAreInStepsOfAThousand() {
        val format = format()
        assertEquals("999 B", format.size(999))
        assertEquals("1.2 GB", format.size(1_200_000_000))
        assertEquals("120 MB", format.size(120_000_000))
        assertEquals("20 MB", format.size(20_400_000))
        assertEquals("1.0 MB", format.size(999_999))
        assertEquals("120 megabytes", format.sizeSpoken(120_000_000))
        assertEquals("1.2 gigabytes", format.sizeSpoken(1_200_000_000))
        assertEquals("1 byte", format.sizeSpoken(1))
    }

    @Test
    fun aCodeIsReadOneCharacterAtATime() {
        assertEquals("A, B, C, D, 2, 3, 4, 5", format().codeSpoken("ABCD2345"))
    }

    @Test
    fun aDeviceCodeDropsSpacesAndHyphensAndTakesLowerCaseAsUpper() {
        assertEquals("ABCD2345", DeviceCodeInput.of(" abcd-2345 "))
        assertEquals("ABCD2345", DeviceCodeInput.of("ABCD 2345"))
        assertEquals("no I, O, 0 or 1", null, DeviceCodeInput.of("ABCD234I"))
        assertEquals(null, DeviceCodeInput.of("ABCD0345"))
        assertEquals(null, DeviceCodeInput.of("ABCD234"))
        assertEquals(null, DeviceCodeInput.of("ABCD23456"))
    }

    /** Android's settings offer neither Toki Pona nor a calendar in the language. `java.time` refuses the patterns for both. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsDatesToo() {
        fun format(language: String) = SyncFormat(resources, Locale.forLanguageTag(language), is24Hour = true, zone = ZoneOffset.UTC)
        assertEquals("#14:05", format("tok").time(at("2026-11-16T14:05")))
        assertEquals("Nov 16, 2026", format("en-US-u-ca-chinese").added(at("2026-11-16T10:00")))
    }
}
