package app.shkriuss.feature.repairs

import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.feature.repairs.data.EntryHead
import app.shkriuss.feature.repairs.data.PhotoHead
import java.math.BigInteger
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the rows of **Things**, of a thing and of **Next** say (docs/apps/repairs/spec.md, "Screens"). */
@RunWith(RobolectricTestRunner::class)
class RowsTest {
    private val phone = PhoneReading(NOON, ZoneOffset.UTC, Locale.UK)
    private val car = Thing(idNumber(1), 0, "Car")
    private val boiler = Thing(idNumber(2), 0, "Boiler")

    private fun head(number: Long, thing: String = OTHER, title: String = "Work $number", next: NextOne? = null, minor: Long? = null, currency: String = "") =
        EntryHead(idNumber(number), 0, thing, 0, title, TODAY.toEpochDay().toInt(), minor, currency, next?.day?.toEpochDay()?.toInt(), next?.minute)

    @Test
    fun eachThingSaysHowManyEntriesItHasAndItsSoonestNextOne() {
        val overdue = NextOne(TODAY.minusDays(12), 540)
        val stored = StoredThings(
            listOf(car, boiler),
            mapOf(car.id to 12),
            listOf(head(10, car.id, "Oil change", overdue), head(11, car.id, "Tyres", NEXT_YEAR)),
        )
        assertEquals(
            listOf(ThingRow(boiler, 0, null), ThingRow(car, 12, DueWork("Oil change", overdue, isOverdue = true))),
            stored.rowsAt(phone),
        )
    }

    @Test
    fun aNextOneOfTodayIsNotOverdue() {
        val passed = NextOne(TODAY, 0)
        val row = StoredThings(listOf(car), mapOf(car.id to 1), listOf(head(10, car.id, next = passed))).rowsAt(phone).single()
        assertEquals(DueWork("Work 10", passed, isOverdue = false), row.next)
    }

    @Test
    fun otherIsLastAndCountsEntriesOfThingsThatAreNotHere() {
        val gone = idNumber(9)
        val stored = StoredThings(listOf(car), mapOf(OTHER to 2, gone to 3, car.id to 1), listOf(head(10, gone, "Pump", NEXT_YEAR), head(11, OTHER, "Tap", NEXT_YEAR)))
        assertEquals(listOf(ThingRow(car, 1, null), ThingRow(null, 5, DueWork("Pump", NEXT_YEAR, false))), stored.rowsAt(phone))
        assertEquals("With no entry, there is no Other", listOf(ThingRow(car, 0, null)), StoredThings(listOf(car), emptyMap(), emptyList()).rowsAt(phone))
        assertEquals(emptyList<ThingRow>(), StoredThings(emptyList(), emptyMap(), emptyList()).rowsAt(phone))
    }

    @Test
    fun namesAreInTheOrderOfTheLanguageThenByAge() {
        fun names(language: String, vararg names: String) = names.mapIndexed { at, name -> Thing(idNumber(at + 1L), 0, name) }.byName(Locale.forLanguageTag(language)).map { it.name }
        assertEquals(listOf("äpple", "Bil", "car", "Zug"), names("en", "Zug", "car", "äpple", "Bil"))
        assertEquals("ä comes after z in Swedish", listOf("Bil", "Zug", "äpple"), names("sv", "Zug", "äpple", "Bil"))
        val twins = listOf(Thing(idNumber(3), 5, "Car"), Thing(idNumber(2), 9, "Car"), Thing(idNumber(4), 5, "Car"))
        assertEquals(listOf(3L, 4L, 2L).map(::idNumber), twins.byName(Locale.UK).map { it.id })
    }

    @Test
    fun aTotalIsExactInEachCurrency() {
        val most = RepairsRules.MOST_COST_MINOR
        val thing = StoredThing(car, listOf(head(1, minor = 100, currency = "USD"), head(2), head(3, minor = 5, currency = "GEL"), head(4, minor = 7, currency = "USD")), emptyMap())
        assertEquals(listOf(Total(BigInteger.valueOf(5), "GEL"), Total(BigInteger.valueOf(107), "USD")), thing.totals())
        val large = StoredThing(car, List(20_000) { head(it + 1L, minor = most, currency = "GEL") }, emptyMap())
        assertEquals(BigInteger.valueOf(most) * BigInteger.valueOf(20_000), large.totals().single().minor)
        assertEquals(emptyList<Total>(), StoredThing(null, listOf(head(2)), emptyMap()).totals())
    }

    @Test
    fun anEntryRowHasTheFirstPhotoAndHowManyThereAre() {
        val entry = head(1, car.id, "Oil change", NEXT_YEAR, 18_000, "GEL").copy(kind = 1)
        val photos = listOf(PhotoHead(idNumber(50), entry.id, 7), PhotoHead(idNumber(51), entry.id, 8))
        val rows = StoredThing(car, listOf(entry, head(2, car.id)), mapOf(entry.id to photos)).rows()
        assertEquals(EntryRow(entry.id, "Oil change", TODAY, EntryKind.SERVICE, gel(18_000), Photo(idNumber(50), 7), 2, NEXT_YEAR), rows[0])
        assertEquals(EntryRow(idNumber(2), "Work 2", TODAY, EntryKind.REPAIR, null, null, 0, null), rows[1])
    }

    @Test
    fun nextIsInTwoPartsAtToday() {
        val dates = listOf(TODAY.minusDays(1), TODAY, TODAY.plusDays(1)).map { NextOne(it, 540) }
        val stored = StoredThings(listOf(car), emptyMap(), listOf(head(1, car.id, next = dates[0]), head(2, idNumber(9), next = dates[1]), head(3, OTHER, next = dates[2])))
        val screen = stored.nextAt(phone)
        assertEquals(listOf(NextRow(idNumber(1), "Work 1", "Car", dates[0])), screen.overdue)
        assertEquals(listOf(NextRow(idNumber(2), "Work 2", null, dates[1]), NextRow(idNumber(3), "Work 3", null, dates[2])), screen.toCome)
        assertEquals(TODAY, screen.today)
        val none = StoredThings(listOf(car), mapOf(car.id to 1), emptyList()).nextAt(phone)
        assertEquals(0, none.overdue.size + none.toCome.size)
    }

    @Test
    fun aDayAndACostComeFromTheirColumns() {
        assertEquals(LocalDate.of(2027, 12, 24), dateOf(21_176))
        assertNull(costOf(null, ""))
        assertNull(nextOneOf(null, null))
        assertEquals(NEXT_YEAR, nextOneOf(21_176, 540))
    }
}
