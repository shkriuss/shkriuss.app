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
 * One occurrence of a repeating event that was changed or cancelled on its
 * own (table `occurrence` in docs/apps/calendar/spec.md). It names its
 * event and its original day, the day on which the repeat starts it. A
 * changed one has a title, times, place, note and reminders of its own, a
 * cancelled one none.
 *
 * Two phones can each make a record for the same occurrence. The one with
 * the later `updatedAt` counts, then the one with the larger `id`
 * (`OccurrenceDao`, `CalendarRules.theOneThatCounts`). Records arrive in
 * any order, so its event may be deleted or not stored.
 */
@Entity(
    tableName = OccurrenceEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("eventId"), Index("startDay")],
)
data class OccurrenceEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its event. */
    val eventId: String,
    /** The day on which the repeat starts it, in days since 1970-01-01. */
    val originalDay: Int,
    /** 0 changed, 1 cancelled. */
    val cancelled: Int,
    /** As in [EventEntity], or `""` when cancelled. */
    val title: String,
    /** As in [EventEntity], or `""` when cancelled. */
    val place: String,
    /** As in [EventEntity], or `""` when cancelled. */
    val note: String,
    /** As in [EventEntity], or 0 when cancelled. */
    val allDay: Int,
    /** As in [EventEntity], or 0 when cancelled. */
    val startDay: Int,
    /** As in [EventEntity], or null when cancelled. */
    val startMinute: Int?,
    /** As in [EventEntity], or 0 when cancelled. */
    val endDay: Int,
    /** As in [EventEntity], or null when cancelled. */
    val endMinute: Int?,
    /** As in [EventEntity], or `""` when cancelled. */
    val zone: String,
    /** As in [EventEntity], or null when cancelled. */
    val remind1: Int?,
    /** As in [EventEntity], or null when cancelled. */
    val remind2: Int?,
    /** As in [EventEntity], or null when cancelled. */
    val remind3: Int?,
) : Record<OccurrenceEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): OccurrenceEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "occurrence"
    }
}

/** A changed occurrence, with what the screens need of its event. */
data class ChangedOccurrenceRow(
    /** The occurrence. */
    @Embedded val occurrence: OccurrenceEntity,
    /** The `calendarId` of its event, or null if the event is deleted or not stored. */
    val eventCalendarId: String?,
)

/** An original day of an event that has a record of its own, so the event itself does not show on it. */
data class DayOfItsOwn(
    /** The `id` of the event. */
    val eventId: String,
    /** The original day. */
    val originalDay: Int,
)

/** Reads of the occurrence records. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface OccurrenceDao : RecordDao<OccurrenceEntity> {
    @Query("SELECT * FROM occurrence WHERE id = :id")
    override suspend fun find(id: String): OccurrenceEntity?

    @Query("SELECT * FROM occurrence WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<OccurrenceEntity>

    /**
     * The changed occurrences that are not deleted, count
     * ([OccurrenceEntity]), and touch a day from [first] to [last] in their
     * own days, each with the calendar of its event, in no order.
     */
    @Query(
        "SELECT o.*, (SELECT e.calendarId FROM event e WHERE e.id = o.eventId AND e.deletedAt IS NULL) AS eventCalendarId " +
            "FROM occurrence o WHERE o.deletedAt IS NULL AND o.cancelled = 0 AND " +
            "o.startDay BETWEEN :first - 366 AND :last AND o.endDay >= :first AND NOT $ANOTHER_COUNTS",
    )
    suspend fun changedBetween(first: Int, last: Int): List<ChangedOccurrenceRow>

    /** The changed occurrences that are not deleted, count, have a reminder, and start on [from] or later, in no order. */
    @Query(
        "SELECT o.* FROM occurrence o WHERE o.deletedAt IS NULL AND o.cancelled = 0 AND o.remind1 IS NOT NULL AND " +
            "o.startDay >= :from AND NOT $ANOTHER_COUNTS",
    )
    suspend fun changedRemindingFrom(from: Int): List<OccurrenceEntity>

    /** Those of [ids] that are changed occurrences which are not deleted, count and have a reminder, in no order. At most 500 at a time. */
    @Query(
        "SELECT o.* FROM occurrence o WHERE o.deletedAt IS NULL AND o.cancelled = 0 AND o.remind1 IS NOT NULL AND " +
            "o.id IN (:ids) AND NOT $ANOTHER_COUNTS",
    )
    suspend fun changedRemindingOf(ids: List<String>): List<OccurrenceEntity>

    /** The original days from [first] to [last] that have a record which is not deleted, changed or cancelled, each once. */
    @Query("SELECT DISTINCT eventId, originalDay FROM occurrence WHERE deletedAt IS NULL AND originalDay BETWEEN :first AND :last")
    suspend fun daysOfTheirOwn(first: Int, last: Int): List<DayOfItsOwn>

    /** The records of the event [eventId] that are not deleted, in no order. */
    @Query("SELECT * FROM occurrence WHERE deletedAt IS NULL AND eventId = :eventId")
    suspend fun liveOf(eventId: String): List<OccurrenceEntity>

    /** The records of one occurrence, deleted ones that are not wiped too, in no order. */
    @Query("SELECT * FROM occurrence WHERE eventId = :eventId AND originalDay = :originalDay")
    suspend fun allOf(eventId: String, originalDay: Int): List<OccurrenceEntity>

    /**
     * The changed occurrences that are not deleted and lost: another record
     * of the same occurrence counts and has a later `updatedAt`
     * (docs/apps/calendar/spec.md, "Deleting and the wipe", point 6).
     */
    @Query(
        "SELECT o.* FROM occurrence o WHERE o.deletedAt IS NULL AND o.cancelled = 0 AND EXISTS (SELECT 1 FROM occurrence n WHERE " +
            "n.eventId = o.eventId AND n.originalDay = o.originalDay AND n.deletedAt IS NULL AND n.updatedAt > o.updatedAt)",
    )
    suspend fun lost(): List<OccurrenceEntity>

    /** How many records that are not deleted belong to an event that is not deleted, for the limit of 20,000. */
    @Query(
        "SELECT COUNT(*) FROM occurrence o WHERE o.deletedAt IS NULL AND " +
            "EXISTS (SELECT 1 FROM event e WHERE e.id = o.eventId AND e.deletedAt IS NULL)",
    )
    suspend fun liveCountOfLiveEvents(): Int

    /** The `id`s of the deleted records that are not in the wiped form yet (docs/apps/calendar/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM occurrence WHERE deletedAt IS NOT NULL AND (eventId != '' OR originalDay != 0 OR cancelled != 0 OR title != '' OR " +
            "place != '' OR note != '' OR allDay != 0 OR startDay != 0 OR startMinute IS NOT NULL OR endDay != 0 OR " +
            "endMinute IS NOT NULL OR zone != '' OR remind1 IS NOT NULL OR remind2 IS NOT NULL OR remind3 IS NOT NULL)",
    )
    suspend fun deletedNotWipedIds(): List<String>

    private companion object {
        /** True if another record of the occurrence `o` counts in place of it: the later `updatedAt`, then the larger `id`. */
        const val ANOTHER_COUNTS =
            "EXISTS (SELECT 1 FROM occurrence n WHERE n.eventId = o.eventId AND n.originalDay = o.originalDay AND " +
                "n.deletedAt IS NULL AND (n.updatedAt > o.updatedAt OR (n.updatedAt = o.updatedAt AND n.id > o.id)))"
    }
}
