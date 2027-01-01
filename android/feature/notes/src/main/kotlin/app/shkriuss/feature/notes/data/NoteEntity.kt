package app.shkriuss.feature.notes.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql
import app.shkriuss.feature.notes.NoteLimits

/**
 * One note: a title and a text with its marks (table `note` in
 * docs/apps/notes/spec.md). Its files are rows of `attachment`. Adding,
 * removing or bringing back one of its files raises [fileChanges] in the
 * same transaction, so the note's `updatedAt` always moves with its
 * files. A deleted note keeps its content until it is wiped (ADR 0042).
 * `NoteRules.isStored` holds the limits of every column.
 */
@Entity(
    tableName = NoteEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("updatedAt")],
)
data class NoteEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The title: 0 to 200 code points, one line, no space at either end, no control character. */
    val title: String,
    /** The text, with its marks: 0 to 100,000 code points, no control character but `\n` and tab. */
    val body: String,
    /** True if the note is pinned. Stored as 1 or 0. */
    val pinned: Boolean,
    /** How many times a file of the note was added, removed or brought back. After 2,147,483,647 it goes back to 0. */
    val fileChanges: Int,
) : Record<NoteEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): NoteEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "note"
    }
}

/** Reads of the notes. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface NoteDao : RecordDao<NoteEntity> {
    @Query("SELECT * FROM note WHERE id = :id")
    override suspend fun find(id: String): NoteEntity?

    @Query("SELECT * FROM note WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<NoteEntity>

    /** As [changedSince], but only the `id` and the change number of each: sync lists many at once, and a text is long. */
    @Query("SELECT id, changeNumber FROM note WHERE " + RecordSql.CHANGED_SINCE)
    suspend fun changedMarksSince(afterChangeNumber: Long, limit: Int): List<NoteMark>

    /** Fails while one of the two tables of Notes cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM note) OR EXISTS(SELECT 1 FROM attachment)")
    suspend fun tryTables(): Boolean

    /**
     * The `id` and the change number of every note that is not deleted.
     * The list sees in them which notes there are and which changed. It
     * reads no title and no text here: every text at once is more than the
     * app's memory holds.
     */
    @Query("SELECT id, changeNumber FROM note WHERE deletedAt IS NULL")
    suspend fun shownMarks(): List<NoteMark>

    /** The notes among [ids] that are not deleted, whole. The list asks for a small group at a time, an open note for itself. */
    @Query("SELECT * FROM note WHERE id IN (:ids) AND deletedAt IS NULL")
    suspend fun shownByIds(ids: List<String>): List<NoteEntity>

    /** How many notes are not deleted, for the limit of 5,000. */
    @Query("SELECT COUNT(*) FROM note WHERE deletedAt IS NULL")
    suspend fun shownCount(): Int

    /** The `id`s of the deleted notes that are not in the wiped form yet (docs/apps/notes/spec.md, "The wiped form"). */
    @Query("SELECT id FROM note WHERE deletedAt IS NOT NULL AND (title != '' OR body != '' OR pinned != 0 OR fileChanges != 0)")
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * The `id`s of the notes, deleted ones included, with a time outside
     * the times a record can hold, and of the others with a title outside
     * its limits. An older version stored them. The sweep repairs them.
     */
    @Query(
        "SELECT id FROM note WHERE " + RecordSql.TIMES_OUTSIDE_LIMITS +
            " OR (deletedAt IS NULL AND (trim(title, " + RecordSql.SPACES + ") != title" +
            " OR title GLOB " + RecordSql.CONTROL_CHARACTER +
            " OR length(title) > ${NoteLimits.MOST_TITLE}))",
    )
    suspend fun idsOutsideLimits(): List<String>

    /**
     * The `id`s of the notes, not deleted, with a text outside its limits,
     * which an older version stored. It reads every text to its end, so
     * the sweep asks for them before its transaction.
     */
    @Query(
        "SELECT id FROM note WHERE deletedAt IS NULL AND (body GLOB " + RecordSql.CONTROL_CHARACTER_IN_LINES +
            " OR length(body) > ${NoteLimits.MOST_BODY})",
    )
    suspend fun idsWithTextOutsideLimits(): List<String>
}

/** What the list reads of every shown note at once: which note it is, and a number that moves when the note changes. */
data class NoteMark(
    /** The record's `id`. */
    val id: String,
    /** The change number of the stored record. */
    val changeNumber: Long,
)
