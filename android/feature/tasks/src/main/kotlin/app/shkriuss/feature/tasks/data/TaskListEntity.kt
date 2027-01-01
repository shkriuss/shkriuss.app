package app.shkriuss.feature.tasks.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql
import app.shkriuss.feature.tasks.TaskLimits

/**
 * One list that the user made: a name (table `task_list` in
 * docs/apps/tasks/spec.md). Inbox is no row here: it is fixed, so two
 * phones never make two of it. A deleted list keeps its name, as every
 * record keeps its content.
 */
@Entity(
    tableName = TaskListEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class TaskListEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The name: 1 to 60 code points, one line, no space at either end. */
    val name: String,
) : Record<TaskListEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): TaskListEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "task_list"
    }
}

/** Reads of the lists. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface TaskListDao : RecordDao<TaskListEntity> {
    @Query("SELECT * FROM task_list WHERE id = :id")
    override suspend fun find(id: String): TaskListEntity?

    @Query("SELECT * FROM task_list WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<TaskListEntity>

    /** The lists that are not deleted. The screens put them in their order. */
    @Query("SELECT * FROM task_list WHERE deletedAt IS NULL")
    suspend fun live(): List<TaskListEntity>

    /** How many lists are not deleted, for the limit of 100. */
    @Query("SELECT COUNT(*) FROM task_list WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /**
     * The lists that are not deleted and whose own ID is not a version 4
     * UUID, which Tasks 1.0.0 could take from a backup. A start gives
     * each a copy with a new ID (`TasksRepository.copyRecordsWithOtherIds`),
     * in the order of their change numbers.
     */
    @Query("SELECT * FROM task_list WHERE " + TasksSql.LIVE_WITH_OTHER_ID + " ORDER BY changeNumber")
    suspend fun liveWithOtherIds(): List<TaskListEntity>

    /** Every stored list, deleted ones included, for a backup. */
    @Query("SELECT * FROM task_list ORDER BY changeNumber")
    suspend fun all(): List<TaskListEntity>

    /**
     * The IDs of the lists, deleted ones included, with a time outside the
     * times a record can hold, or a name outside its limits, which an
     * older version stored. The repository repairs them at start.
     */
    @Query(
        "SELECT id FROM task_list WHERE " + RecordSql.TIMES_OUTSIDE_LIMITS +
            " OR name = '' OR trim(name, " + RecordSql.SPACES + ") != name" +
            " OR name GLOB " + RecordSql.CONTROL_CHARACTER +
            " OR instr(name, char(0)) > 0" +
            " OR length(name) > ${TaskLimits.MOST_NAME_CODE_POINTS}",
    )
    suspend fun idsOutsideLimits(): List<String>
}
