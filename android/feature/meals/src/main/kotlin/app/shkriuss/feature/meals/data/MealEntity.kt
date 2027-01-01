package app.shkriuss.feature.meals.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql
import app.shkriuss.feature.meals.MealLimits

/**
 * One meal: its kind, its day and time, what you ate and a note (table
 * `meal` in docs/apps/meals/spec.md). Its photos are rows of `photo`.
 * Each Save that adds or removes photos, and each Undo that brings one
 * back while the meal stays, raises [photoChanges] in the same
 * transaction, so the meal's `updatedAt` always moves with its photos. A
 * deleted meal keeps its content until it is wiped (ADR 0042).
 * `MealRules.isStored` holds the limits of every column.
 */
@Entity(
    tableName = MealEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("day")],
)
data class MealEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** 0 breakfast, 1 lunch, 2 dinner, 3 snack. */
    val kind: Int,
    /** What you ate: 0 to 100 code points, one line, no space at either end, no control character. */
    val name: String,
    /** The day, in days since 1970-01-01: 0 to 2,932,896, so 1970-01-01 to 9999-12-31. */
    val day: Int,
    /** The time, in minutes after midnight: 0 to 1439. */
    val minuteOfDay: Int,
    /** The note: 0 to 500 code points, no control character but `\n`, no space or line break at either end. */
    val note: String,
    /** How many times a photo of the meal was added, removed or brought back. After 2,147,483,647 it goes back to 0. */
    val photoChanges: Int,
) : Record<MealEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): MealEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "meal"
    }
}

/** Reads of the meals. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface MealDao : RecordDao<MealEntity> {
    @Query("SELECT * FROM meal WHERE id = :id")
    override suspend fun find(id: String): MealEntity?

    @Query("SELECT * FROM meal WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<MealEntity>

    /** The meals of the day [day] that are not deleted, in no order. */
    @Query("SELECT * FROM meal WHERE deletedAt IS NULL AND day = :day")
    suspend fun shownOn(day: Int): List<MealEntity>

    /** For each day with a meal that is not deleted, how many it has, in no order: the rows of History. */
    @Query("SELECT day, COUNT(*) AS count FROM meal WHERE deletedAt IS NULL GROUP BY day")
    suspend fun shownCountsByDay(): List<DayCount>

    /** How many meals are not deleted, for the limit of 50,000. */
    @Query("SELECT COUNT(*) FROM meal WHERE deletedAt IS NULL")
    suspend fun shownCount(): Int

    /** The `id`s of the deleted meals that are not in the wiped form yet (docs/apps/meals/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM meal WHERE deletedAt IS NOT NULL " +
            "AND (kind != 0 OR name != '' OR day != 0 OR minuteOfDay != 0 OR note != '' OR photoChanges != 0)",
    )
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * The `id`s of the meals, not deleted, with a name or a note outside
     * its limits, which an older version stored. The sweep repairs them.
     */
    @Query(
        "SELECT id FROM meal WHERE deletedAt IS NULL AND (trim(name, " + RecordSql.SPACES + ") != name" +
            " OR name GLOB " + RecordSql.CONTROL_CHARACTER +
            " OR length(name) > ${MealLimits.MOST_NAME}" +
            " OR trim(note, " + RecordSql.SPACES + ") != note" +
            " OR note GLOB " + RecordSql.CONTROL_CHARACTER_IN_LINES + " OR instr(note, char(9)) > 0" +
            " OR length(note) > ${MealLimits.MOST_NOTE})",
    )
    suspend fun idsOutsideLimits(): List<String>
}

/** How many meals, or photos of meals, one day has. */
data class DayCount(
    /** The day, in days since 1970-01-01. */
    val day: Int,
    /** How many. */
    val count: Int,
)
