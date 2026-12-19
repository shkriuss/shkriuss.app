package app.shkriuss.feature.meals

import app.shkriuss.core.data.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A day and a time of a meal: the day, and the minutes after midnight. */
data class DayTime(
    /** The day. */
    val day: LocalDate,
    /** The minutes after midnight: 0 to 1439. */
    val minuteOfDay: Int,
) : Comparable<DayTime> {
    override fun compareTo(other: DayTime): Int = compareValuesBy(this, other, { it.day }, { it.minuteOfDay })
}

/**
 * What the phone's clock showed at one moment: the moment, and the time
 * zone of that moment. Every rule of Meals that needs today or the
 * current minute reads one, so that it never mixes two readings of the
 * clock.
 */
data class MealsClock(
    /** The moment, in milliseconds since 1970 UTC. */
    val millis: Long,
    /** The phone's time zone at that moment. */
    val zone: ZoneId,
) {
    private val local: LocalDateTime
        get() = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)

    /**
     * Today: the phone's date, or the nearer end of the days Meals keeps,
     * 1 January 1970 or 31 December 9999, when the clock is set outside
     * them (docs/apps/meals/spec.md, "The clock or the time zone
     * changes").
     */
    val today: LocalDate
        get() = local.toLocalDate().coerceIn(MealDays.FIRST, MealDays.LAST)

    /** The current minute, in minutes after midnight on the phone's clock. */
    val minuteOfDay: Int
        get() = local.let { it.hour * 60 + it.minute }

    /** Today at the current minute: the start of a new meal on Today, and the latest a meal may have ("The meal form", rule 2). */
    val now: DayTime
        get() = DayTime(today, minuteOfDay)

    /**
     * The day and time a new meal starts at from the screen of [day]
     * (docs/apps/meals/spec.md, "A day", point 2): the current minute on
     * today; 12:00 on an earlier day; and today at the current minute on
     * a later day, which only a clock set back can show. Null [day] is
     * Today.
     */
    fun newMealStart(day: LocalDate?): DayTime = when {
        day == null || day >= today -> now
        else -> DayTime(day, MealLimits.NOON)
    }

    /** True if [dayTime] is later than the current minute: "That time has not come yet." */
    fun isLater(dayTime: DayTime): Boolean = dayTime > now
}

/**
 * The phone's clock for the screens of Meals: the one place that every
 * screen takes today's date from, so that no two screens disagree about
 * which day is today, and Today moves to the new day at midnight
 * (docs/apps/meals/spec.md, "Today", point 5).
 *
 * While a ViewModel observes [reading], it reads the clock at each whole
 * minute, so also at midnight, and when Meals comes to the front
 * ([check]). Android tells no screen that the clock or the time zone was
 * changed, so a change shows within one minute. With no observer it waits
 * for nothing. [scope] lives as long as the app. [zone] and [wait] are the
 * time zone and the pause, which tests pass.
 */
class MealsToday(
    private val clock: Clock,
    scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    private val current = MutableStateFlow(read())

    /** What the clock showed when it was read last. */
    val reading: StateFlow<MealsClock> = current.asStateFlow()

    init {
        scope.launch {
            current.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { observed ->
                while (observed) {
                    check()
                    wait(millisToNextMinute())
                }
            }
        }
    }

    /** Reads the clock now. The screens call it each time Meals comes to the front, and the rules call it before an action. */
    fun check(): MealsClock = read().also { current.value = it }

    private fun read(): MealsClock = MealsClock(clock.nowMillis(), zone())

    /** How long until the next whole minute, at least one second. */
    private fun millisToNextMinute(): Long =
        (MILLIS_PER_MINUTE - Math.floorMod(clock.nowMillis(), MILLIS_PER_MINUTE)).coerceAtLeast(MIN_WAIT_MILLIS)

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
        const val MIN_WAIT_MILLIS = 1_000L
    }
}
