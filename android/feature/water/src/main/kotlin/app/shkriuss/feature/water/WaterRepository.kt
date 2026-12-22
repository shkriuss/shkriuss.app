package app.shkriuss.feature.water

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.water.data.DayTotal
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import app.shkriuss.feature.water.data.WaterDatabase
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** One drink, as the screens show it. */
data class Drink(
    /** The record's ID. */
    val id: String,
    /** The day of the drink. It never changes. */
    val day: LocalDate,
    /** The time, in minutes after midnight. */
    val minuteOfDay: Int,
    /** The amount, in millilitres. */
    val amountMl: Int,
)

/** What one day holds: its total, its goal, and the time of its latest drink. */
data class DayFacts(
    /** The total of the day's drinks that are not deleted, in millilitres. */
    val totalMl: Int,
    /** The goal of the day, in millilitres. */
    val goalMl: Int,
    /** The latest time among the day's drinks, in minutes after midnight, or null with no drink. */
    val latestDrinkMinute: Int?,
) {
    /** True once the total reaches the goal. */
    val goalMet: Boolean
        get() = totalMl >= goalMl
}

/** What a write of [WaterRepository] changed, so that the reminders can follow it. */
enum class WaterChange {
    /** A new drink was logged, on any day. It answers a reminder that is showing. */
    DRINK_ADDED,

    /** A drink was changed, deleted or brought back. */
    DRINK_CHANGED,

    /** The daily goal changed. */
    GOAL,

    /** A setting changed. */
    SETTINGS,

    /**
     * A backup was restored. Its records come in past the repository, so
     * any of the above may have changed. A restored drink was not logged
     * now, so it does not answer a reminder by itself.
     */
    RESTORED,

    /**
     * Records that an older version stored outside their limits were
     * repaired at start ([WaterRepository.repairRecordsOutsideLimits]).
     * The day of a drink, the first day of a goal, or the settings in use
     * may have changed. No drink was logged now.
     */
    REPAIRED,
}

/**
 * The drinks, the goals and the settings of Water. Every write goes
 * through one `RecordWriter` per table, so it is stamped, gets a change
 * number and never removes a row (docs/architecture/data.md). Every read
 * that shows records leaves deleted ones out.
 *
 * After every write that changed something, it calls [onChange], so that
 * the reminders follow: Water's `WaterReminders` removes a reminder that
 * is answered and calls `notify.sync()` (docs/apps/water/spec.md, "How
 * Water uses core/notify", point 4).
 */
class WaterRepository(
    private val database: WaterDatabase,
    clock: Clock,
    ids: IdSource,
    private val onChange: suspend (WaterChange) -> Unit = {},
) {
    private val intake = database.intake()
    private val goals = database.goals()
    private val settings = database.settings()
    private val drinkWriter = RecordWriter(database, intake, clock, ids)
    private val goalWriter = RecordWriter(database, goals, clock, ids)
    private val settingsWriter = RecordWriter(database, settings, clock, ids)

    /** The drinks of [day], newest first, and again after each write ([reads]). */
    fun drinksOf(day: LocalDate): Flow<Result<List<Drink>>> = reads { intake.ofDay(day.asWaterDay()).map(::drinkOf) }

    /** The total of every day that has a drink, and again after each write ([reads]). Days without one are not in it. */
    fun dayTotals(): Flow<Result<List<DayTotal>>> = reads { intake.totals() }

    /** The goals that are not deleted, ready to give the goal of any day, and again after each write ([reads]). */
    fun goals(): Flow<Result<GoalRules.Timeline>> = reads { GoalRules.Timeline(goals.live()) }

    /** The settings in use: those of the newest settings record, or the defaults. They come again when they change ([reads]). */
    fun settings(): Flow<Result<WaterSettings>> = reads { settingsNow() }.distinctUntilChanged()

    /** The failure of Room to start to watch the tables, once it happened: Water then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, read again after each write of Water, of any of
     * the three tables. A read that fails gives its failure and is tried
     * again until it works ([readEach]). While a table cannot be read at
     * all, the reads start again too ([startedAgain]).
     *
     * It follows every table, also those that [read] does not need: so
     * Room starts to watch them all with the first screen, and a day that
     * opens later cannot fail at that start.
     */
    private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(IntakeEntity.TABLE, GoalEntity.TABLE, SettingsEntity.TABLE)
            .readEach { read() }
            .startedAgain(cannotWatch) { intake.tryTables() }

    /** The total, the goal and the latest drink of [day], read once. For the rule of the next reminder. */
    suspend fun factsOf(day: LocalDate): DayFacts {
        val number = day.asWaterDay()
        return DayFacts(
            totalMl = intake.totalOf(number),
            goalMl = GoalRules.goalOf(number, goals.live()),
            latestDrinkMinute = intake.latestMinuteOf(number),
        )
    }

    /** Logs a drink of [amountMl] on [day] at [minuteOfDay]. */
    suspend fun addDrink(day: LocalDate, minuteOfDay: Int, amountMl: Int): Drink {
        requireDrink(minuteOfDay, amountMl)
        val stored = drinkWriter.create { fields, number ->
            IntakeEntity(fields, number, amountMl = amountMl, day = day.asWaterDay(), minuteOfDay = minuteOfDay)
        }
        onChange(WaterChange.DRINK_ADDED)
        return drinkOf(stored)
    }

    /**
     * Changes the time and the amount of the drink with [id]. Its day never
     * changes. Nothing is written if both are as they were. Null if there is
     * no such drink, or it is deleted.
     */
    suspend fun changeDrink(id: String, minuteOfDay: Int, amountMl: Int): Drink? {
        requireDrink(minuteOfDay, amountMl)
        return drinkWriter.update(id) { it.copy(minuteOfDay = minuteOfDay, amountMl = amountMl) }
            ?.also { onChange(WaterChange.DRINK_CHANGED) }
            ?.let(::drinkOf)
    }

    /** Marks the drink with [id] as deleted. The row stays. Null if there is none to delete. */
    suspend fun deleteDrink(id: String): Drink? =
        drinkWriter.markDeleted(id)?.also { onChange(WaterChange.DRINK_CHANGED) }?.let(::drinkOf)

    /** Brings back the deleted drink with [id], as Undo does. Null if there is none to bring back. */
    suspend fun bringBackDrink(id: String): Drink? =
        drinkWriter.restore(id)?.also { onChange(WaterChange.DRINK_CHANGED) }?.let(::drinkOf)

    /**
     * Sets the daily goal to [amountMl] from [today] on. Past days keep
     * theirs ([GoalRules.change]).
     */
    suspend fun setGoal(today: LocalDate, amountMl: Int) {
        require(amountMl in Amounts.GOAL_ML) { "A goal is from 500 to 10,000 ml" }
        val day = today.asWaterDay()
        val changed = database.withWriteTransaction {
            when (val change = GoalRules.change(day, amountMl, goals.live())) {
                GoalChange.NoChange -> false
                is GoalChange.Update -> goalWriter.update(change.id) { it.copy(amountMl = amountMl) } != null
                GoalChange.Create -> {
                    goalWriter.create { fields, number -> GoalEntity(fields, number, amountMl = amountMl, fromDay = day) }
                    true
                }
            }
        }
        if (changed) onChange(WaterChange.GOAL)
    }

    /**
     * Changes the settings in use with [change], and returns them. The first
     * change creates the settings record, with the defaults and that change.
     * Every later change updates the record in use. Water never deletes one
     * (spec, "The settings in use").
     */
    suspend fun changeSettings(change: (WaterSettings) -> WaterSettings): WaterSettings {
        val (before, next) = database.withWriteTransaction {
            val record = SettingsRules.inUse(settings.live())
            val current = SettingsRules.settingsOf(record)
            val next = change(current)
            require(SettingsRules.isValid(next)) { "A setting is outside its limits" }
            when {
                next == current -> Unit
                record == null -> settingsWriter.create { fields, number ->
                    SettingsRules.recordWith(SettingsEntity(fields, number, 0, 0, 0, 0, false, 0, 0, 0), next)
                }
                else -> settingsWriter.update(record.record.id) { SettingsRules.recordWith(it, next) }
            }
            current to next
        }
        if (next != before) onChange(WaterChange.SETTINGS)
        return next
    }

    /** The settings in use, read once. */
    suspend fun settingsNow(): WaterSettings = SettingsRules.settingsOf(SettingsRules.inUse(settings.live()))

    /**
     * Repairs the records whose times or days are outside the limits,
     * stored while the phone's clock was before 1970 or past the year 9999
     * (ADR 0049; spec, "The database", point 6). A time before 1970 becomes
     * 0, and a time past the year 9999 becomes now (`RecordWriter.repair`).
     * The day of a drink and the first day of a goal move to the nearest
     * day in [WATER_DAYS], and their times stay if they are within the
     * limits. Every backup and every other phone refuse such a record.
     * Each repaired record gets a new change number, so sync sends it.
     * Water runs this at every start.
     *
     * Each record is repaired in its own write. Throws the database's
     * `SQLException` if one is refused: the records repaired before it stay
     * so, and the next start repairs the rest. Returns how many records it
     * repaired.
     */
    suspend fun repairRecordsOutsideLimits(): Int {
        val first = WATER_DAYS.first
        val last = WATER_DAYS.last
        var repaired = 0
        for (id in intake.idsOutsideLimits(first, last)) {
            if (drinkWriter.repair(id) { it.copy(day = it.day.coerceIn(WATER_DAYS)) } != null) repaired++
        }
        for (id in goals.idsOutsideLimits(first, last)) {
            if (goalWriter.repair(id) { it.copy(fromDay = it.fromDay.coerceIn(WATER_DAYS)) } != null) repaired++
        }
        for (id in settings.idsOutsideLimits()) {
            if (settingsWriter.repair(id) != null) repaired++
        }
        if (repaired > 0) onChange(WaterChange.REPAIRED)
        return repaired
    }

    private fun requireDrink(minuteOfDay: Int, amountMl: Int) {
        require(amountMl in Amounts.DRINK_ML) { "A drink is from 1 to 3,000 ml" }
        require(minuteOfDay in 0..SettingsRules.LAST_MINUTE) { "A time is a minute of the day" }
    }

    private fun drinkOf(row: IntakeEntity) = Drink(row.record.id, waterDayDate(row.day), row.minuteOfDay, row.amountMl)
}
