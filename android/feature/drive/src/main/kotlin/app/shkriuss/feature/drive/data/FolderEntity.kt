package app.shkriuss.feature.drive.data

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
 * One folder (table `folder` in docs/apps/drive/spec.md). What is in it
 * names it, and it holds nothing of them. A deleted folder is always wiped
 * (ADR 0042). `DriveRules` holds the limits of every column.
 */
@Entity(
    tableName = FolderEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("parentId"), Index("trashedAt")],
)
data class FolderEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /**
     * The `id` of the folder it is in, or empty for the first level. That
     * folder may be deleted, not stored, or in this one: `Folders` says
     * where it shows then.
     */
    val parentId: String,
    /** Its name: 1 to 255 code points, one line, no `/`, no space at either end. */
    val name: String,
    /** When it was moved to the trash itself, in milliseconds since 1970 UTC, or null. */
    val trashedAt: Long?,
) : Record<FolderEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): FolderEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "folder"
    }
}

/** A folder that is not deleted, in the trash or not. */
data class FolderHead(
    /** The `id` of the folder. */
    val id: String,
    /** When it was made, in milliseconds since 1970 UTC. */
    val createdAt: Long,
    /** The `id` of the folder that it names, or empty. */
    val parentId: String,
    /** Its name. */
    val name: String,
    /** When it was moved to the trash itself, or null. */
    val trashedAt: Long?,
)

/** Reads of the folders. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface FolderDao : RecordDao<FolderEntity> {
    @Query("SELECT * FROM folder WHERE id = :id")
    override suspend fun find(id: String): FolderEntity?

    @Query("SELECT * FROM folder WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<FolderEntity>

    /** Every folder that is not deleted, with those in the trash, in no order. */
    @Query("SELECT id, createdAt, parentId, name, trashedAt FROM folder WHERE deletedAt IS NULL")
    suspend fun live(): List<FolderHead>

    /** How many folders are not deleted, with those in the trash, for the limit of 5,000. */
    @Query("SELECT COUNT(*) FROM folder WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** Fails while one of the two tables of Drive cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM folder) OR EXISTS(SELECT 1 FROM file)")
    suspend fun tryTables(): Boolean
}
