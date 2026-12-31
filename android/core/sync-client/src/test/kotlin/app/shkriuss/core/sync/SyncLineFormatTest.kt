package app.shkriuss.core.sync

import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How the line of the section "Sync" writes its times and spans (docs/apps/water/spec.md, "The line", points 1 and 5). */
@RunWith(RobolectricTestRunner::class)
class SyncLineFormatTest {
    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val uk = SyncLineFormat(resources, Locale.UK, is24Hour = true)
    private val us = SyncLineFormat(resources, Locale.US, is24Hour = false)

    @Test
    fun theSyncLineSaysWhenInTheWordsOfTheDay() {
        val today = LocalDate.of(2026, 11, 13)
        assertEquals("today at 14:05", uk.syncedWhen(today.atTime(14, 5), today))
        assertEquals("yesterday at 09:10", uk.syncedWhen(today.minusDays(1).atTime(9, 10), today))
        assertEquals("on Mon 9 Nov", uk.syncedWhen(LocalDate.of(2026, 11, 9).atTime(8, 0), today))
        assertEquals("on Tue, 9 Dec 2025", uk.syncedWhen(LocalDate.of(2025, 12, 9).atTime(8, 0), today))
        assertEquals("today at 2:05 PM", us.syncedWhen(today.atTime(14, 5), today))
        assertEquals("00:00", uk.timeOf(today.atStartOfDay()))
    }

    @Test
    fun aClockThatIsOffIsSaidInMinutesHoursOrDays() {
        val minute = 60_000L
        assertEquals("1 minute", uk.clockOff(1))
        assertEquals("7 minutes", uk.clockOff(-(6 * minute + 1)))
        assertEquals("119 minutes", uk.clockOff(119 * minute))
        assertEquals("2 hours", uk.clockOff(119 * minute + 1))
        assertEquals("47 hours", uk.clockOff(47 * 60 * minute + 59 * minute))
        assertEquals("2 days", uk.clockOff(48 * 60 * minute))
    }

    /** Android's settings offer neither Toki Pona nor a calendar in the language. `java.time` refuses the patterns for both. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsDatesToo() {
        val today = LocalDate.of(2026, 11, 13)
        assertEquals("#14:05", SyncLineFormat(resources, Locale.forLanguageTag("tok"), is24Hour = true).timeOf(today.atTime(14, 5)))
        val withCalendar = SyncLineFormat(resources, Locale.forLanguageTag("en-US-u-ca-chinese"), is24Hour = true)
        assertEquals("on Tue, Dec 9, 2025", withCalendar.syncedWhen(LocalDate.of(2025, 12, 9).atTime(8, 0), today))
    }
}
