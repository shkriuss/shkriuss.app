package app.shkriuss.feature.calendar.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql

/**
 * One event, once or repeating (table `event` in
 * docs/apps/calendar/spec.md). It stores clock times and the name of a
 * time zone, never a moment (ADR 0055). Its `calendarId` may name a
 * calendar that is deleted or not stored: then it shows in My calendar,
 * and goes back when the calendar comes back. A deleted event keeps its
 * content until it is wiped (ADR 0042). `CalendarRules.isStored` holds the
 * limits of every column, also the rules that join two.
 */
@Entity(
    tableName = EventEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("calendarId"), Index("startDay"), Index("repeat")],
)
data class EventEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its calendar, or `""` for My calendar. */
    val calendarId: String,
    /** The title: 1 to 200 code points, one line, no space at either end. */
    val title: String,
    /** The place: 0 to 200 code points, as the title. */
    val place: String,
    /** The note: 0 to 2,000 code points, with `\n` for its lines. */
    val note: String,
    /** 1 for all day, else 0. */
    val allDay: Int,
    /** The day it starts, in days since 1970-01-01. For a repeat, the first original day. */
    val startDay: Int,
    /** The time it starts, in minutes after midnight, or null when all day. */
    val startMinute: Int?,
    /** The day it ends. All day: its last day. */
    val endDay: Int,
    /** The time it ends, in minutes after midnight, or null when all day. */
    val endMinute: Int?,
    /** The name of its time zone, such as `Asia/Tbilisi`, or `""` when all day. */
    val zone: String,
    /** 0 once, 1 every day, 2 every week, 3 every month, 4 every year. */
    val repeat: Int,
    /** Every n-th day, week, month or year: 1 to 99, or 0 for once. */
    val every: Int,
    /** Every week: a bit for each chosen day, Monday 1 to Sunday 64. Else 0. */
    val weekdays: Int,
    /** The last day on which an occurrence can start, or null for none. */
    val lastDay: Int?,
    /** The first reminder, in minutes before the start, or null. */
    val remind1: Int?,
    /** The second reminder, larger than the first, or null. */
    val remind2: Int?,
    /** The third reminder, larger than the second, or null. */
    val remind3: Int?,
) : Record<EventEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): EventEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "event"
    }
}

/** Reads of the events. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface EventDao : RecordDao<EventEntity> {
    @Query("SELECT * FROM event WHERE id = :id")
    override suspend fun find(id: String): EventEntity?

    @Query("SELECT * FROM event WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<EventEntity>

    /**
     * The events that are not deleted, do not repeat, and touch a day from
     * [first] to [last] in their own days, in no order. No event starts
     * more than 366 days before it ends, so the index on `startDay` finds
     * them.
     */
    @Query(
        "SELECT * FROM event WHERE deletedAt IS NULL AND repeat = 0 AND " +
            "startDay BETWEEN :first - 366 AND :last AND endDay >= :first",
    )
    suspend fun liveOnceBetween(first: Int, last: Int): List<EventEntity>

    /**
     * The events that are not deleted, repeat, and can have an occurrence
     * that touches a day from [first] to [last] in their own days, in no
     * order. No occurrence of a repeat ends more than 31 days after it
     * starts.
     */
    @Query(
        "SELECT * FROM event WHERE deletedAt IS NULL AND repeat != 0 AND startDay <= :last AND " +
            "(lastDay IS NULL OR lastDay >= :first - 31)",
    )
    suspend fun liveRepeatingBetween(first: Int, last: Int): List<EventEntity>

    /**
     * The events that are not deleted, have a reminder, and can still take
     * place on [from] or later, in no order: a reminder is on the first day
     * of its occurrence or before.
     */
    @Query(
        "SELECT * FROM event WHERE deletedAt IS NULL AND remind1 IS NOT NULL AND " +
            "((repeat = 0 AND startDay >= :from) OR (repeat != 0 AND (lastDay IS NULL OR lastDay >= :from)))",
    )
    suspend fun liveRemindingFrom(from: Int): List<EventEntity>

    /** Those of [ids] that are not deleted and have a reminder, in no order. At most 500 at a time. */
    @Query("SELECT * FROM event WHERE deletedAt IS NULL AND remind1 IS NOT NULL AND id IN (:ids)")
    suspend fun liveRemindingOf(ids: List<String>): List<EventEntity>

    /** The events of the calendar [calendarId] that are not deleted: what **Delete** of the calendar deletes too. */
    @Query("SELECT id FROM event WHERE deletedAt IS NULL AND calendarId = :calendarId")
    suspend fun liveIdsOf(calendarId: String): List<String>

    /** How many events are not deleted, for the limit of 20,000. */
    @Query("SELECT COUNT(*) FROM event WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The `id`s of the deleted events that are not in the wiped form yet (docs/apps/calendar/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM event WHERE deletedAt IS NOT NULL AND (calendarId != '' OR title != '' OR place != '' OR note != '' OR " +
            "allDay != 0 OR startDay != 0 OR startMinute IS NOT NULL OR endDay != 0 OR endMinute IS NOT NULL OR zone != '' OR " +
            "repeat != 0 OR every != 0 OR weekdays != 0 OR lastDay IS NOT NULL OR " +
            "remind1 IS NOT NULL OR remind2 IS NOT NULL OR remind3 IS NOT NULL)",
    )
    suspend fun deletedNotWipedIds(): List<String>
}
