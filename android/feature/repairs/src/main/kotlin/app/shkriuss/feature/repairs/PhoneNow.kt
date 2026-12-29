package app.shkriuss.feature.repairs

import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.ScreenClock
import app.shkriuss.core.data.millisToNextMinute
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** What the phone said at one moment: its clock, its time zone and its language. A rule reads one of these, so it never mixes two moments. */
data class PhoneReading(
    /** The moment, in milliseconds since 1970 UTC. */
    val millis: Long,
    /** The time zone. */
    val zone: ZoneId,
    /** The language, which orders the names and writes the amounts. */
    val language: Locale,
) {
    /** The phone's date, held to the days that Repairs keeps: 1 January 1970 to 31 December 9999. */
    val today: LocalDate
        get() = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().coerceIn(EntryDays.FIRST, EntryDays.LAST)

    /**
     * True if the moment of [next] is not later than the current minute:
     * "That time has passed."
     */
    fun hasPassed(next: NextOne): Boolean = momentOf(next.localMinute) <= millis

    /**
     * The moment of the local [minute], in milliseconds since 1970 UTC. A
     * time that does not exist, when the clock jumps forward, is later by the
     * jump, and of a time that comes twice, the first counts. So two times
     * are compared by their moments, never by what the clock shows.
     */
    internal fun momentOf(minute: Long): Long =
        LocalDateTime.ofEpochSecond(minute * SECONDS_PER_MINUTE, 0, ZoneOffset.UTC).atZone(zone).toInstant().toEpochMilli()

    /** The local minute that the phone's clock shows at the moment [millis], in the time zone of now. */
    internal fun minuteAt(millis: Long): Long =
        Math.floorDiv(Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().toEpochSecond(ZoneOffset.UTC), SECONDS_PER_MINUTE)

    /** True if the day of [next] is before today: it is **overdue**. */
    fun isOverdue(next: NextOne): Boolean = next.day < today

    private companion object {
        const val SECONDS_PER_MINUTE = 60L
    }
}

/** The days of an entry (docs/apps/repairs/spec.md, "Table `entry`"). */
object EntryDays {
    /** 1 January 1970. The date picker starts here. */
    val FIRST: LocalDate = LocalDate.EPOCH

    /** 31 December 9999. The date picker ends at today. */
    val LAST: LocalDate = LocalDate.of(9999, 12, 31)
}

/** The next one that **Add a next one** fills in, and the days it can be set to (docs/apps/repairs/spec.md, "Setting it"). */
object NextOnes {
    /** 31 December 2100, the last day that can be set. A stored one from a restore or sync can be later. */
    val LAST_DAY: LocalDate = LocalDate.of(2100, 12, 31)

    /** 09:00. */
    private const val START_MINUTE = 9 * 60

    /** True while a next one can be set: after [LAST_DAY], **Add a next one** is off. */
    fun canBeSet(today: LocalDate): Boolean = today <= LAST_DAY

    /**
     * One year after [day], the date of the entry, at 09:00, or one year
     * after [today] if that day is not later than today. 29 February becomes
     * 28 February.
     */
    fun after(day: LocalDate, today: LocalDate): NextOne {
        val nextYear = day.plusYears(1).takeIf { it > today } ?: today.plusYears(1)
        return NextOne(minOf(nextYear, LAST_DAY), START_MINUTE)
    }
}

/**
 * The phone's clock and language for the screens and forms of Repairs. It
 * is read again at each whole minute while a screen is there, so that a
 * next one of yesterday turns overdue at midnight, and each time a screen
 * comes to the front: a new language makes the screens anew.
 */
typealias PhoneNow = ScreenClock<PhoneReading>

/** The [PhoneNow] on [clock]. [scope] lives as long as the app. Tests pass their own [zone], [language] and [wait]. */
fun PhoneNow(
    clock: Clock,
    scope: CoroutineScope,
    zone: () -> ZoneId = ZoneId::systemDefault,
    language: () -> Locale = Locale::getDefault,
    wait: suspend (millis: Long) -> Unit = { delay(it) },
): PhoneNow = ScreenClock(scope, { PhoneReading(clock.nowMillis(), zone(), language()) }, clock::millisToNextMinute, wait)
