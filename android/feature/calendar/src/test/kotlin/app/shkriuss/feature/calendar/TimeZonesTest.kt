package app.shkriuss.feature.calendar

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The time zone dialog (docs/apps/calendar/spec.md, "The time zone dialog"). */
@RunWith(RobolectricTestRunner::class)
class TimeZonesTest {
    private val parts = CalendarParts()
    private val winter = LocalDateTime.parse("2026-11-16T14:00")

    /** Few zones, one of them with an older name, and one that `java.time` does not know. */
    private val zones = TimeZones(
        listOf(CityZone("America/Sao_Paulo", "São Paulo"), CityZone("Asia/Tbilisi", "Tbilisi"), CityZone("Asia/Calcutta", "Kolkata"), CityZone("Europe/Berlin", "Berlin"), CityZone("Mars/Base", "Base")),
        Locale.UK,
    ) { if (it == "Asia/Kolkata") "Asia/Calcutta" else it }

    @After
    fun close() = parts.close()

    private fun rows(phone: String = "Asia/Tbilisi", typed: String = "") = zones.rows(phone, winter, typed).map { it.zone.city }

    @Test
    fun thePhonesZoneComesFirstThenTheOthersByTheirCity() {
        assertEquals(listOf("Tbilisi", "Berlin", "Kolkata", "São Paulo"), rows())
        assertEquals("Also by its other name, and once", listOf("Kolkata", "Berlin", "São Paulo", "Tbilisi"), rows("Asia/Kolkata"))
        assertEquals("One that has no city", listOf("Etc/GMT+5", "Berlin", "Kolkata", "São Paulo", "Tbilisi"), rows("Etc/GMT+5"))
    }

    @Test
    fun theOffsetIsThatAtTheStartInTheForm() {
        fun berlin(at: String) = zones.rows("Asia/Tbilisi", LocalDateTime.parse(at), "Berlin").single().offset
        assertEquals(ZoneOffset.ofHours(1), berlin("2026-11-16T14:00"))
        assertEquals(ZoneOffset.ofHours(2), berlin("2027-07-01T14:00"))
        assertEquals("A time that the clock jumps over is after the jump, as in the event", ZoneOffset.ofHours(2), berlin("2027-03-28T02:30"))
        assertEquals("A time that happens twice is the first", ZoneOffset.ofHours(2), berlin("2027-10-31T02:30"))
    }

    @Test
    fun theSearchLooksAtTheCityAndTheIdWithoutCaseAndAccents() {
        assertEquals(listOf("São Paulo"), rows(typed = "sao p"))
        assertEquals(listOf("São Paulo"), rows(typed = "SÃO"))
        assertEquals("The older name is found by its ID", listOf("Kolkata"), rows(typed = "calcutta"))
        assertEquals(listOf("Tbilisi", "Kolkata"), rows(typed = " asia/ "))
        assertEquals(emptyList<String>(), rows(typed = "Atlantis"))
    }

    @Test
    fun aZoneShowsByItsCityOrAsItIs() {
        assertEquals("Berlin", zones.cityOf("Europe/Berlin"))
        assertEquals("Kolkata", zones.cityOf("Asia/Kolkata"))
        assertEquals("Mars/Unknown", zones.cityOf("Mars/Unknown"))
    }

    @Test
    fun theDialogOpensSearchesAndCloses() {
        val model = parts.started(TimeZoneViewModel(parts.now, parts.work, { Locale.UK }) { zones })
        assertFalse(model.state.await { it.zones != null }.isOpen)
        model.open(winter)
        assertEquals(listOf("Tbilisi", "Berlin", "Kolkata", "São Paulo"), model.state.await { it.isOpen }.rows.map { it.zone.city })
        model.onSearchChange("ber")
        assertEquals("Europe/Berlin", model.state.await { it.typed == "ber" }.rows.single().zone.id)
        model.close()
        model.state.await { !it.isOpen }
        model.open(winter)
        assertEquals("It opens with an empty search", "", model.state.await { it.isOpen }.typed)
    }

    @Test
    fun theZonesOfThePhoneHaveCitiesAndCanAllBeStored() {
        val phone = TimeZones.ofThePhone(Locale.UK)
        val rows = phone.rows("Asia/Tbilisi", winter, typed = "")
        assertTrue("Only ${rows.size} time zones", rows.size > 300)
        assertEquals("Tbilisi", rows.first().zone.city)
        rows.forEach { assertTrue(it.zone.id, CalendarRules.isZoneName(it.zone.id) && zoneOf(it.zone.id) != null) }
        assertEquals("Each once", rows.size, rows.map { it.zone.id }.toSet().size)
        assertEquals("Berlin", phone.cityOf("Europe/Berlin"))
        assertEquals("In the language of the phone", "Tiflis", TimeZones.ofThePhone(Locale.GERMAN).cityOf("Asia/Tbilisi"))
        assertEquals("An older name of the phone's zone", "Kolkata", phone.rows("Asia/Kolkata", winter, "").first().zone.city)
    }
}
