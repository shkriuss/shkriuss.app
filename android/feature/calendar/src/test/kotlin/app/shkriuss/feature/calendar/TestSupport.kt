package app.shkriuss.feature.calendar

import android.content.Context
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The context of the Robolectric app. */
internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

internal val TBILISI: ZoneId = ZoneId.of("Asia/Tbilisi")
internal val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")

/** The time of the spec's examples: Monday 16 November 2026, at 09:30, in Tbilisi. */
internal val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 11, 16, 9, 30)

/** Monday 16 November 2026. */
internal val NOV_16: LocalDate = THE_TIME.toLocalDate()

/** The day written as `2026-11-16`. */
internal fun day(text: String): LocalDate = LocalDate.parse(text)

/** The clock time written as `14:00`. */
internal fun time(text: String): LocalTime = LocalTime.parse(text)

/** [time] in [zone], in milliseconds since 1970. */
internal fun millisOf(time: LocalDateTime, zone: ZoneId = TBILISI): Long = time.atZone(zone).toInstant().toEpochMilli()

/** A clock at [time] in Tbilisi. */
internal fun clockAt(time: LocalDateTime = THE_TIME): TestClock = TestClock(millisOf(time))

/** What the phone's clock shows at [time] in [zone]. */
internal fun reading(time: LocalDateTime = THE_TIME, zone: ZoneId = TBILISI): CalendarClock = CalendarClock(millisOf(time, zone), zone)

/** From [start] to [end] on the clock of [zone], from [startDay] to [endDay]. */
internal fun timed(startDay: LocalDate, start: String, end: String, zone: ZoneId = TBILISI, endDay: LocalDate = startDay): Span =
    Span(startDay, endDay, Times(time(start).minuteOfDay, time(end).minuteOfDay, zone.id))

/** All day, from [startDay] to [endDay]. */
internal fun allDay(startDay: LocalDate, endDay: LocalDate = startDay): Span = Span(startDay, endDay, times = null)

internal fun once(span: Span): Timing = Timing(span, repeat = null)

/** "Standup" of the spec: every 2 weeks on Mon and Thu, 14:00 to 15:00, from Mon 16 Nov 2026. */
internal val STANDUP: Timing =
    Timing(timed(NOV_16, "14:00", "15:00"), EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)))

/** An event of a form, in My calendar and with no reminder unless the test says so. */
internal fun newEvent(
    title: String,
    timing: Timing,
    calendarId: String = MY_CALENDAR,
    place: String = "",
    note: String = "",
    reminders: List<Int> = emptyList(),
): NewEvent = NewEvent(calendarId, title, place, note, timing, reminders)

/**
 * A Calendar database in memory, on the system SQLite driver, with
 * `secure_delete` on. Close it at the end of the test.
 *
 * It is open when this returns. Room drops a connection whose first user
 * is cancelled while it opens, as by a quick move to another month, and
 * takes the next one for a database that has its tables already. A file
 * has them. A new database in memory does not.
 */
internal fun memoryDatabase(): CalendarDatabase = inMemoryTestDatabaseBuilder<CalendarDatabase>(context).addCallback(SecureDelete).build()
    .also { runBlocking { it.settings().tryTables() } }

/** Every record of the table, deleted ones too. A test holds few. */
internal suspend fun <T : Record<T>> RecordDao<T>.every(): List<T> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** The fields of a record made at the time of the test, for the rules that no database is needed for. */
internal fun fields(id: String, updatedAt: Long = 1_000, deletedAt: Long? = null): RecordFields = RecordFields(id, createdAt = 1_000, updatedAt = updatedAt, deletedAt = deletedAt)

/** Makes every write to [table] fail from now on, as when the disk is full: a trigger aborts each insert and update, and the transaction rolls back. */
internal fun CalendarDatabase.refuseWritesTo(table: String) = sql(
    "CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
    "CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
)

/** Lets SQLite write to [table] again. */
internal fun CalendarDatabase.acceptWritesTo(table: String) = sql("DROP TRIGGER refuse_insert_$table", "DROP TRIGGER refuse_update_$table")

/** Runs [statements], one after the other, in the database that a test holds. */
internal fun CalendarDatabase.sql(vararg statements: String) = runBlocking {
    useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/** Stores [row] as another phone's page of sync or a restore would, with its own times, under the next change number. */
internal fun CalendarDatabase.put(row: OccurrenceEntity): OccurrenceEntity = runBlocking {
    row.copy(changeNumber = nextNumber()).also { occurrences().rawInsert(it) }
}

/** Stores [row], as [put] does with an occurrence. */
internal fun CalendarDatabase.put(row: EventEntity): EventEntity = runBlocking { row.copy(changeNumber = nextNumber()).also { events().rawInsert(it) } }

/** Stores [row], as [put] does with an occurrence. */
internal fun CalendarDatabase.put(row: CalendarEntity): CalendarEntity = runBlocking { row.copy(changeNumber = nextNumber()).also { calendars().rawInsert(it) } }

private suspend fun CalendarDatabase.nextNumber(): Long = useWriterConnection { connection ->
    connection.executeSQL("INSERT INTO change_counter (id, lastNumber) VALUES (1, 1) ON CONFLICT (id) DO UPDATE SET lastNumber = lastNumber + 1")
    connection.usePrepared("SELECT lastNumber FROM change_counter") { statement ->
        check(statement.step())
        statement.getLong(0)
    }
}

/** Waits up to five seconds for a state that [condition] accepts, and returns it. */
internal fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking { withTimeout(5_000) { first(condition) } }

/** Checks for half a second that [condition] stays true: for what must not happen, such as a write that runs on another thread. */
internal fun stays(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 500
    while (System.currentTimeMillis() < end) {
        check(condition()) { "Changed while it had to stay as it was" }
        Thread.sleep(5)
    }
}

/** Waits up to five seconds until [condition] is true: for a write that runs on another thread. */
internal fun eventually(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 5_000
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "Did not happen within five seconds" }
        Thread.sleep(5)
    }
}

/** An event as the rules see it, with [id] as its `id`. */
internal fun item(id: String, timing: Timing, calendarId: String = MY_CALENDAR, createdAt: Long = 0): Item =
    Item(id, id, changedDay = null, calendarId, title = id, place = "", note = "", timing, reminders = emptyList(), createdAt)

/** The occurrence of the event [eventId] on [originalDay], changed on its own to [span]. */
internal fun changedItem(id: String, eventId: String, originalDay: LocalDate, span: Span, calendarId: String = MY_CALENDAR): Item =
    item(id, once(span), calendarId).copy(eventId = eventId, changedDay = originalDay)

/** What the database would give for these events and changed occurrences, and for the cancelled days in [cancelled]. */
internal fun recordsOf(
    events: List<Item>,
    changed: List<Item> = emptyList(),
    cancelled: Map<String, Set<LocalDate>> = emptyMap(),
    calendars: List<OwnCalendar> = emptyList(),
    groups: ShownGroups = ShownGroups(holidays = false, feasts = false),
): CalendarRecords {
    val ownDays = changed.groupBy({ it.eventId }, { checkNotNull(it.changedDay) }).mapValues { it.value.toSet() }
    return CalendarRecords(CalendarList(calendars, groups), events, changed, (ownDays.keys + cancelled.keys).associateWith { ownDays[it].orEmpty() + cancelled[it].orEmpty() })
}

private val EVENT_COLUMNS = listOf(
    "calendarId", "title", "place", "note", "allDay", "startDay", "startMinute", "endDay", "endMinute", "zone",
    "repeat", "every", "weekdays", "lastDay", "remind1", "remind2", "remind3",
)
private val OCCURRENCE_COLUMNS = listOf(
    "eventId", "originalDay", "cancelled", "title", "place", "note", "allDay", "startDay", "startMinute", "endDay", "endMinute", "zone",
    "remind1", "remind2", "remind3",
)

/** Copies the row [id] of [table], `event` or `occurrence`, [count] times, each with an ID and a change number of its own. An occurrence also gets an original day of its own. */
internal fun CalendarDatabase.fill(table: String, id: String, count: Int) {
    val columns = (if (table == EventEntity.TABLE) EVENT_COLUMNS else OCCURRENCE_COLUMNS).joinToString()
    sql(
        "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $count) " +
            "INSERT INTO $table (id, createdAt, updatedAt, deletedAt, changeNumber, $columns) " +
            "SELECT printf('%08x-0000-4000-9000-000000000000', i), 1, 1, NULL, 100000 + i, ${columns.replace("originalDay", "originalDay + i")} FROM $table, n WHERE id = '$id'",
        "UPDATE change_counter SET lastNumber = 200000",
    )
}
