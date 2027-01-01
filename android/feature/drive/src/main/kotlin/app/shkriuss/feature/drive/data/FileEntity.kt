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
 * One file (table `file` in docs/apps/drive/spec.md). Its content is a
 * stream beside the database, named by the record's `id` and encrypted with
 * the file's own key. This row holds that key, wrapped by `core/crypto`
 * (blob kind 4). The content, its size, its type and the time of the
 * original never change. A deleted file is always wiped (ADR 0042).
 * `DriveRules` holds the limits of every column.
 */
@Entity(
    tableName = FileEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("folderId"), Index("trashedAt")],
)
data class FileEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its folder, or empty for the first level. A folder that is deleted or not stored counts as none. */
    val folderId: String,
    /** Its name with its ending, as the name of a folder. */
    val name: String,
    /** Its type, such as `application/pdf`. */
    val mimeType: String,
    /** Its length in bytes, before encryption: 0 to 4,000,000,000. The length of its stream follows from it. */
    val size: Long,
    /** When the original last changed, in milliseconds since 1970 UTC, or null if the picker did not say. */
    val modifiedAt: Long?,
    /** When it was moved to the trash itself, in milliseconds since 1970 UTC, or null. */
    val trashedAt: Long?,
    /** Its file key, wrapped: 50 to 1,024 bytes. */
    val wrappedKey: ByteArray,
) : Record<FileEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): FileEntity =
        copy(record = record, changeNumber = changeNumber)

    /** By the bytes of the key: `RecordWriter` writes nothing for a change that leaves a row equal. */
    override fun equals(other: Any?): Boolean = other is FileEntity && plain() == other.plain() && wrappedKey.contentEquals(other.wrappedKey)

    override fun hashCode(): Int = 31 * plain().hashCode() + wrappedKey.contentHashCode()

    /** Everything but the key. */
    private fun plain(): List<Any?> = listOf(record, changeNumber, folderId, name, mimeType, size, modifiedAt, trashedAt)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "file"
    }
}

/** A file that is not deleted, in the trash or not, without its key. */
data class FileHead(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC. */
    val createdAt: Long,
    /** The `id` of the folder that it names, or empty. */
    val folderId: String,
    /** Its name with its ending. */
    val name: String,
    /** Its type. */
    val mimeType: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
    /** When the original last changed, or null. */
    val modifiedAt: Long?,
    /** When it was moved to the trash itself, or null. */
    val trashedAt: Long?,
)

/** The files that name one folder, all those moved to the trash themselves or all the others. */
data class FilesOfFolder(
    /** The `id` of the folder as the files name it, or empty. */
    val folderId: String,
    /** True for those that were moved to the trash themselves. */
    val areTrashed: Boolean,
    /** How many they are. */
    val count: Int,
    /** Their bytes, before encryption. */
    val bytes: Long,
)

/** The size of one file. */
data class SizeOfFile(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
)

/** The wrapped key of one file. */
class KeyOfFile(
    /** The record's `id`. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)

/** The columns of a [FileHead]. */
private const val HEAD = "SELECT id, createdAt, folderId, name, mimeType, size, modifiedAt, trashedAt FROM file WHERE deletedAt IS NULL "

/** Reads of the files. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface FileDao : RecordDao<FileEntity> {
    @Query("SELECT * FROM file WHERE id = :id")
    override suspend fun find(id: String): FileEntity?

    @Query("SELECT * FROM file WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<FileEntity>

    /** The file [id], or null if it is deleted or not stored. */
    @Query(HEAD + "AND id = :id")
    suspend fun head(id: String): FileHead?

    /** Every file, with those in the trash, in no order. */
    @Query(HEAD)
    suspend fun heads(): List<FileHead>

    /** The files that name the folder [folderId], with those that were moved to the trash themselves, in no order. */
    @Query(HEAD + "AND folderId = :folderId")
    suspend fun headsIn(folderId: String): List<FileHead>

    /** The files of the first level: those that name no folder, or one that is deleted or not stored. */
    @Query(HEAD + "AND folderId NOT IN (SELECT id FROM folder WHERE deletedAt IS NULL)")
    suspend fun headsOnFirstLevel(): List<FileHead>

    /** The names of the files that name the folder [folderId] and were not moved to the trash themselves. */
    @Query("SELECT name FROM file WHERE deletedAt IS NULL AND trashedAt IS NULL AND folderId = :folderId")
    suspend fun namesIn(folderId: String): List<String>

    /** As [namesIn], for the first level. */
    @Query(
        "SELECT name FROM file WHERE deletedAt IS NULL AND trashedAt IS NULL AND " +
            "folderId NOT IN (SELECT id FROM folder WHERE deletedAt IS NULL)",
    )
    suspend fun namesOnFirstLevel(): List<String>

    /** The size of each file that names the folder [folderId], with those that were moved to the trash themselves. */
    @Query("SELECT id, size FROM file WHERE deletedAt IS NULL AND folderId = :folderId")
    suspend fun sizesIn(folderId: String): List<SizeOfFile>

    /** The files that were moved to the trash themselves, in no order. */
    @Query(HEAD + "AND trashedAt IS NOT NULL")
    suspend fun trashedHeads(): List<FileHead>

    /** How many files name each folder, and their bytes. */
    @Query(
        "SELECT folderId, trashedAt IS NOT NULL AS areTrashed, COUNT(*) AS count, SUM(size) AS bytes FROM file " +
            "WHERE deletedAt IS NULL GROUP BY folderId, trashedAt IS NOT NULL",
    )
    suspend fun totalsByFolder(): List<FilesOfFolder>

    /** How many files there are, with those in the trash, for the limit of 50,000. */
    @Query("SELECT COUNT(*) FROM file WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The size of every file, with those in the trash: what a backup holds. */
    @Query("SELECT id, size FROM file WHERE deletedAt IS NULL")
    suspend fun sizes(): List<SizeOfFile>

    /** The `id` of every file whose record is not in the wiped form: their streams stay. */
    @Query("SELECT id FROM file WHERE length(wrappedKey) != 0")
    suspend fun unwipedIds(): List<String>

    /** Up to [limit] files with a key, whose `id` comes after [afterId], in the order of their `id`s: for the move of the file keys. */
    @Query("SELECT id, wrappedKey FROM file WHERE length(wrappedKey) != 0 AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun keysAfter(afterId: String, limit: Int): List<KeyOfFile>
}
