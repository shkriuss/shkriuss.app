package app.shkriuss.feature.calendar

import android.icu.text.Normalizer2
import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import java.text.Collator
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** A time zone that Android names by a city. */
data class CityZone(
    /** Its name in the time zone database, as stored: `Europe/Berlin`. */
    val id: String,
    /** Its city in the phone's language: "Berlin". */
    val city: String,
)

/** One row of the time zone dialog: "Berlin", with "GMT+1" under it. */
data class ZoneRow(
    /** The time zone. */
    val zone: CityZone,
    /** Its offset at the start in the form. */
    val offset: ZoneOffset,
)

/**
 * The time zones of the time zone dialog (docs/apps/calendar/spec.md, "The
 * time zone dialog"): every zone that Android names by a city.
 */
class TimeZones(
    /** Every zone with its city, in no order. */
    private val cities: List<CityZone>,
    private val locale: Locale,
    /** The one name of a zone that has several, so that the phone's own zone is not there twice. */
    private val canonical: (id: String) -> String,
) {
    private val sorted: List<CityZone> by lazy {
        val collator = Collator.getInstance(locale)
        cities.map { it to collator.getCollationKey(it.city) }
            .sortedWith(compareBy({ it.second }, { it.first.id }))
            .map { it.first }
    }

    /**
     * The rows: first the phone's zone, [phoneZone], then the others by
     * their city, in the phone's language order. The offsets are those at
     * [start], a clock time in each zone, read as [momentsOn] reads it when
     * the clock jumps. A zone that `java.time` does not know is not there:
     * the times would not count in it. The search [typed] keeps the rows
     * whose city or ID holds it, with case and accents ignored.
     */
    fun rows(phoneZone: String, start: LocalDateTime, typed: String): List<ZoneRow> {
        val phone = canonical(phoneZone)
        val own = CityZone(phoneZone, cityOf(phoneZone))
        val searched = folded(typed.trim())
        return (listOf(own) + sorted.filter { canonical(it.id) != phone })
            .filter { folded(it.city).contains(searched) || folded(it.id).contains(searched) || folded(it.id.replace('_', ' ')).contains(searched) }
            .mapNotNull { city -> zoneOf(city.id)?.let { ZoneRow(city, start.atZone(it).offset) } }
    }

    /** The city that Android names the zone [id] by, or [id] itself if it names none: for the form, which can hold any name. */
    fun cityOf(id: String): String = canonical(id).let { one -> cities.firstOrNull { canonical(it.id) == one } }?.city ?: id

    /** How the phone's time zones are read. */
    companion object {
        /** The time zones as Android names them in the language of [locale]. It takes a moment, so it runs off the main thread. */
        fun ofThePhone(locale: Locale): TimeZones {
            val names = TimeZoneNames.getInstance(locale)
            val cities = TimeZone.getAvailableIDs(TimeZone.SystemTimeZoneType.CANONICAL_LOCATION, null, null)
                .mapNotNull { id -> names.getExemplarLocationName(id)?.let { CityZone(id, it) } }
            return TimeZones(cities, locale) { TimeZone.getCanonicalID(it) ?: it }
        }

        private val ACCENTS = Regex("\\p{Mn}+")

        /** [text] with no case and no accents, so that "sao" finds "São Paulo". */
        private fun folded(text: String): String = Normalizer2.getNFKDInstance().normalize(text).replace(ACCENTS, "").lowercase(Locale.ROOT)
    }
}
