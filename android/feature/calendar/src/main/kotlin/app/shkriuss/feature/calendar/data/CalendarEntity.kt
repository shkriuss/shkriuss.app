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
 * One calendar that the user made (table `calendar` in
 * docs/apps/calendar/spec.md). My calendar is no record. A deleted
 * calendar keeps its content until it is wiped (ADR 0042).
 * `CalendarRules.isStored` holds the limits of every column.
 */
@Entity(
    tableName = CalendarEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class CalendarEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The name: 1 to 60 code points, one line, no space at either end. */
    val name: String,
    /** The colour of its marks, 0 to 7 (`CalendarColour`). */
    val colour: Int,
    /** 1 if its events show in Month and Upcoming, 0 if not. */
    val shown: Int,
) : Record<CalendarEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): CalendarEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "calendar"
    }
}

/** Reads of the calendars. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface CalendarDao : RecordDao<CalendarEntity> {
    @Query("SELECT * FROM calendar WHERE id = :id")
    override suspend fun find(id: String): CalendarEntity?

    @Query("SELECT * FROM calendar WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<CalendarEntity>

    /** The calendars that are not deleted, in no order. There are few. */
    @Query("SELECT * FROM calendar WHERE deletedAt IS NULL")
    suspend fun live(): List<CalendarEntity>

    /** How many calendars are not deleted, for the limit of 20. */
    @Query("SELECT COUNT(*) FROM calendar WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The `id`s of the deleted calendars that are not in the wiped form yet (docs/apps/calendar/spec.md, "The wiped form"). */
    @Query("SELECT id FROM calendar WHERE deletedAt IS NOT NULL AND (name != '' OR colour != 0 OR shown != 0)")
    suspend fun deletedNotWipedIds(): List<String>
}
