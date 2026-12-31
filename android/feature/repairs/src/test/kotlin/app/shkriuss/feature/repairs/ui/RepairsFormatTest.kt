package app.shkriuss.feature.repairs.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Money
import app.shkriuss.feature.repairs.DeleteThingQuestion
import app.shkriuss.feature.repairs.DueWork
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.EntryRow
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.NextRow
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.Thing
import app.shkriuss.feature.repairs.ThingRow
import app.shkriuss.feature.repairs.Total
import java.math.BigInteger
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How Repairs' screens write dates, times, amounts, sizes and lines, and
 * what TalkBack reads for them (docs/apps/repairs/spec.md, "Screens" and
 * "TalkBack"), in British English. It writes no comma in a date without
 * its year.
 */
@RunWith(RobolectricTestRunner::class)
class RepairsFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = RepairsFormat(resources, Locale.UK, is24Hour = true)

    /** Thursday. */
    private val today = LocalDate.of(2026, 12, 24)
    private val nextYear = NextOne(LocalDate.of(2027, 12, 24), 9 * 60)

    private fun thing(entries: Int, next: DueWork? = null) = ThingRow(Thing("id", 0, "Car"), entries, next)

    private fun entry(cost: Money? = null, photos: Int = 0, next: NextOne? = null, day: LocalDate = today, kind: EntryKind = EntryKind.SERVICE) =
        EntryRow("id", "Oil change", day, kind, cost, photo = null, photos, next)

    @Test
    fun datesAndTimesFollowThePhonesLanguageAndClock() {
        assertEquals("Thu, 24 Dec 2026", format.formDate(today))
        assertEquals("09:00", format.time(9 * 60))
        // ICU puts a narrow space that does not break before "am".
        assertEquals("9:00\u202fam", RepairsFormat(resources, Locale.UK, is24Hour = false).time(9 * 60))
        assertEquals("Thu, Dec 24, 2026", RepairsFormat(resources, Locale.US, is24Hour = true).formDate(today))
    }

    @Test
    fun aThingSaysHowManyEntriesItHasAndItsEarliestNextOne() {
        assertEquals("No entries", format.thingLine(thing(0), today))
        assertEquals("1 entry", format.thingLine(thing(1), today))
        assertEquals("1,200 entries", format.thingLine(thing(1_200), today))
        assertEquals("12 entries · Next: Oil change, Fri, 24 Dec 2027", format.thingLine(thing(12, DueWork("Oil change", nextYear, false)), today))
        val overdue = DueWork("Oil change", NextOne(LocalDate.of(2026, 12, 12), 540), true)
        assertEquals("12 entries · Overdue: Oil change, Sat 12 Dec", format.thingLine(thing(12, overdue), today))
    }

    @Test
    fun aThingIsOneItemForTalkBack() {
        assertEquals("Car, no entries", format.thingSpoken("Car", thing(0), today))
        assertEquals(
            "Car, 12 entries, next: Oil change on Friday, 24 December 2027",
            format.thingSpoken("Car", thing(12, DueWork("Oil change", nextYear, false)), today),
        )
        assertEquals(
            "Other, 1 entry, overdue: Oil change since Saturday 12 December",
            format.thingSpoken("Other", thing(1, DueWork("Oil change", NextOne(LocalDate.of(2026, 12, 12), 540), true)), today),
        )
    }

    @Test
    fun anEntryHasOneLineWithTheParts() {
        assertEquals("Thu 24 Dec · Service", format.entryLine(entry(), today))
        assertEquals(
            "Thu 24 Dec · Service · 180.00 GEL · 2 photos · Next: Fri, 24 Dec 2027",
            format.entryLine(entry(Money(18_000, "GEL"), photos = 2, next = nextYear), today),
        )
        assertEquals("Mon, 1 Dec 2025 · Repair · 1 photo", format.entryLine(entry(photos = 1, day = LocalDate.of(2025, 12, 1), kind = EntryKind.REPAIR), today))
    }

    @Test
    fun anEntryIsOneItemForTalkBackWithItsCurrencyByName() {
        assertEquals("Oil change, repair, Thursday 24 December", format.entrySpoken(entry(kind = EntryKind.REPAIR), today))
        assertEquals(
            "Oil change, service, Thursday 24 December, 180.00 Georgian laris, 2 photos, next on Friday, 24 December 2027",
            format.entrySpoken(entry(Money(18_000, "GEL"), photos = 2, next = nextYear), today),
        )
    }

    @Test
    fun theTotalsAreOneItemForTalkBack() {
        val totals = listOf(Total(BigInteger.valueOf(54_050), "GEL"), Total(BigInteger("12345678901234567890"), "USD"))
        assertEquals(listOf("540.50 GEL", "123,456,789,012,345,678.90 USD"), totals.map(format::total))
        assertEquals("Total, 540.50 Georgian laris, 123,456,789,012,345,678.90 US dollars", format.totalsSpoken(totals))
    }

    @Test
    fun theQuestionOfDeleteThingSaysWhatGoesWithIt() {
        fun question(entries: Int, photos: Int) = DeleteThingQuestion(Thing("id", 0, "Car"), List(entries) { "$it" }.toSet(), photos)
        assertEquals("Delete the thing Car?", format.deleteQuestion(question(0, 0)))
        assertEquals("It has no entries.", format.deleteText(question(0, 0)))
        assertEquals("This deletes its 23 entries.", format.deleteText(question(23, 0)))
        assertEquals("This deletes its 1 entry.", format.deleteText(question(1, 0)))
        assertEquals("This deletes its 23 entries and their 40 photos.", format.deleteText(question(23, 40)))
        assertEquals("This deletes its 1 entry and its 1 photo.", format.deleteText(question(1, 1)))
    }

    @Test
    fun aNextOneNamesItsThingItsDayAndItsTime() {
        assertEquals("Car · Fri, 24 Dec 2027, 09:00", format.nextLine(NextRow("id", "Oil change", "Car", nextYear), today))
        assertEquals("Boiler · Today, 09:00", format.nextLine(NextRow("id", "Service", "Boiler", NextOne(today, 540)), today))
        assertEquals("Sat 12 Dec, 18:30", format.nextLine(NextRow("id", "Filter", null, NextOne(LocalDate.of(2026, 12, 12), 1_110)), today))
    }

    @Test
    fun aNextOneIsOneItemForTalkBack() {
        val row = NextRow("id", "Oil change", "Car", nextYear)
        assertEquals("Oil change, Car, Friday, 24 December 2027 at 09:00", format.nextSpoken(row, today, isOverdue = false))
        assertEquals("Oil change, today at 09:00", format.nextSpoken(row.copy(thing = null, next = NextOne(today, 540)), today, isOverdue = false))
        val late = row.copy(next = NextOne(LocalDate.of(2026, 12, 12), 540))
        assertEquals("Oil change, Car, Saturday 12 December at 09:00, overdue", format.nextSpoken(late, today, isOverdue = true))
    }

    @Test
    fun theFormUsesTheWordsOfMoney() {
        assertEquals("Georgian Lari (GEL)", format.currencyRow("GEL"))
        assertEquals("Georgian Lari", format.currencyName("GEL"))
        assertEquals("Enter an amount above zero.", format.costProblem(AmountProblem.ZERO, "GEL"))
        assertEquals("An amount is at most 9,999,999,999.99 GEL.", format.costProblem(AmountProblem.TOO_LARGE, "GEL"))
    }

    @Test
    fun photosAreCountedNamedAndMeasured() {
        assertEquals(listOf("1 photo", "85 photos"), listOf(1, 85).map(format::photoCount))
        assertEquals("Photo 2 of 3", format.photoOf(1, 3))
        assertEquals("Remove photo 1", format.removePhoto(0))
        assertEquals(
            listOf("0 byte", "999 byte", "1 kB", "2.4 MB", "10 MB", "42 MB", "2 GB"),
            listOf(0L, 999L, 1_000L, 2_400_000L, 9_960_000L, 42_000_000L, RepairsLimits.MOST_PHOTO_BYTES).map(format::size),
        )
    }

    /** The number stands in the phone's format, and the word follows the count itself. */
    @Test
    fun aLimitIsWrittenInThePhonesFormat() {
        assertEquals("Repairs keeps 20,000 entries. Delete some to add more.", format.counted(R.plurals.repairs_too_many_entries, 20_000))
        assertEquals("Repairs keeps 20.000 entries. Delete some to add more.", RepairsFormat(resources, Locale.GERMANY, true).counted(R.plurals.repairs_too_many_entries, 20_000))
    }

    /** Android's settings offer neither Toki Pona nor a calendar in the language. `java.time` refuses the patterns for both. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsDatesToo() {
        listOf("tok", "en-US-u-ca-chinese").map(Locale::forLanguageTag).forEach { language ->
            val other = RepairsFormat(resources, language, is24Hour = true)
            val lines = listOf(other.formDate(today), other.time(540), other.nextLine(NextRow("id", "Oil change", "Car", nextYear), today), other.size(42_000_000))
            assertEquals("$language: $lines", true, lines.all { it.isNotBlank() })
        }
    }
}
