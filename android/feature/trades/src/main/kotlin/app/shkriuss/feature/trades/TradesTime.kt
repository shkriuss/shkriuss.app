package app.shkriuss.feature.trades

import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.ScreenClock
import app.shkriuss.core.data.millisToNextMinute
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** The days that a buy or sell can have (docs/apps/trades/spec.md, "Table `fill`"). */
object TradeDays {
    /** 1 January 1970. The date picker starts here. */
    val FIRST: LocalDate = LocalDate.EPOCH

    /** 31 December 2100. */
    val LAST: LocalDate = LocalDate.of(2100, 12, 31)

    /** The values of the column `day`: days since [FIRST]. */
    val STORED: IntRange = 0..Math.toIntExact(LAST.toEpochDay())

    /** The years that Results can show. */
    val YEARS: IntRange = FIRST.year..LAST.year
}

/** The time of a buy or sell from its columns `day` and `minuteOfDay`. */
internal fun timeOf(day: Int, minuteOfDay: Int): LocalDateTime =
    LocalDate.ofEpochDay(day.toLong()).atTime(LocalTime.ofSecondOfDay(minuteOfDay * SECONDS_PER_MINUTE))

/** The column `day` of this time. */
internal val LocalDateTime.storedDay: Int
    get() = Math.toIntExact(toLocalDate().toEpochDay())

/** The column `minuteOfDay` of this time. */
internal val LocalDateTime.storedMinute: Int
    get() = get(ChronoField.MINUTE_OF_DAY)

private const val SECONDS_PER_MINUTE = 60L

/**
 * What the phone's clock showed at one moment, in the time zone of that
 * moment, held to the days Trades keeps: a clock before 1970 or after 2100
 * gives the nearer end of them (docs/apps/trades/spec.md, "The clock or
 * the time zone changes").
 */
data class TradesClock(
    /** The moment, in milliseconds since 1970 UTC. */
    val millis: Long,
    /** The phone's time zone at that moment. */
    val zone: ZoneId,
) {
    private val local: LocalDateTime
        get() = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().truncatedTo(ChronoUnit.MINUTES)

    /** The current minute: when a new buy or sell starts. */
    val minute: LocalDateTime
        get() = today.atTime(local.toLocalTime())

    /** Today, the last day of the date picker. */
    val today: LocalDate
        get() = local.toLocalDate().coerceIn(TradeDays.FIRST, TradeDays.LAST)

    /**
     * True if [time] is later than the current minute: "That time has not
     * come yet." After 2100 every day that Trades keeps has come, to its
     * end. Before 1970 the first day has come as far as the clock shows.
     */
    fun hasNotCome(time: LocalDateTime): Boolean = time > maxOf(local, minute)
}

/**
 * The phone's clock for the screens and forms of Trades, read again at
 * each whole minute while a screen is there. So a shown year that is this
 * year moves on 1 January.
 */
typealias TradesNow = ScreenClock<TradesClock>

/** The [TradesNow] on [clock]. [scope] lives as long as the app. [zone] and [wait] are the time zone and the pause, which tests pass. */
fun TradesNow(
    clock: Clock,
    scope: CoroutineScope,
    zone: () -> ZoneId = ZoneId::systemDefault,
    wait: suspend (millis: Long) -> Unit = { delay(it) },
): TradesNow = ScreenClock(scope, { TradesClock(clock.nowMillis(), zone()) }, clock::millisToNextMinute, wait)
