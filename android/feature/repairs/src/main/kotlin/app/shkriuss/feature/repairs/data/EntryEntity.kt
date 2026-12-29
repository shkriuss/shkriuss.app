package app.shkriuss.feature.repairs.data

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
 * One repair or service (table `entry` in docs/apps/repairs/spec.md). Its
 * photos are [PhotoEntity] records that name it. A deleted entry keeps its
 * content until it is wiped (ADR 0042). `RepairsRules` holds the limits of
 * every column, also of those that belong together: [costMinor] with
 * [currency], and [nextDay] with [nextMinute].
 */
@Entity(
    tableName = EntryEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("thingId"), Index("nextDay")],
)
data class EntryEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /**
     * The `id` of its thing, or empty for none. The thing may be deleted or
     * not stored: then the entry shows in Other, and this stays as it is, so
     * that the entry goes back if the thing comes back.
     */
    val thingId: String,
    /** 0 for a repair, 1 for a service. */
    val kind: Int,
    /** What was done: 1 to 100 code points on one line. */
    val title: String,
    /** The day, in days since 1970-01-01. */
    val day: Int,
    /** The cost in minor units of [currency], or null for none. Never 0. */
    val costMinor: Long?,
    /** The ISO 4217 code of the cost, or empty with no cost. */
    val currency: String,
    /** The note: 0 to 2,000 code points. */
    val note: String,
    /** How many times a photo of it was added, removed or brought back, so that its `updatedAt` moves with them. */
    val photoChanges: Int,
    /** The day of the next one, in days since 1970-01-01, or null for none. */
    val nextDay: Int?,
    /** The time of the next one, in minutes after midnight, or null for none. */
    val nextMinute: Int?,
) : Record<EntryEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): EntryEntity = copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "entry"
    }
}

/** What a list shows of an entry. The note, which can be long, stays in the database. */
data class EntryHead(
    /** The `id` of the entry. */
    val id: String,
    /** When it was made, in milliseconds since 1970 UTC. */
    val createdAt: Long,
    /** The `id` of its thing as it is stored, or empty. */
    val thingId: String,
    /** 0 for a repair, 1 for a service. */
    val kind: Int,
    /** What was done. */
    val title: String,
    /** The day, in days since 1970-01-01. */
    val day: Int,
    /** The cost in minor units, or null. */
    val costMinor: Long?,
    /** The code of the cost, or empty. */
    val currency: String,
    /** The day of the next one, or null. */
    val nextDay: Int?,
    /** The time of the next one, or null. */
    val nextMinute: Int?,
)

/** When one shown entry reminds. */
data class ReminderTime(
    /** The `id` of the entry. */
    val id: String,
    /** The day of its next one. */
    val nextDay: Int,
    /** The time of its next one. */
    val nextMinute: Int,
)

/** What the reminder of one shown entry says, and when. */
data class RemindingEntry(
    /** What was done. */
    val title: String,
    /** The name of its thing, or null if it shows in Other. */
    val thing: String?,
    /** The day of its next one. */
    val nextDay: Int,
    /** The time of its next one. */
    val nextMinute: Int,
)

/** How many shown entries name one thing. */
data class ThingCount(
    /** The `id` of the thing as the entries name it, or empty for none. */
    val thingId: String,
    /** How many shown entries name it. */
    val count: Int,
)

private const val HEAD = "SELECT id, createdAt, thingId, kind, title, day, costMinor, currency, nextDay, nextMinute FROM entry WHERE deletedAt IS NULL "

/** The latest day first, then the entry made last (docs/apps/repairs/spec.md, "A thing", point 3). */
private const val LATEST_FIRST = " ORDER BY day DESC, createdAt DESC, id"

/** True of an entry that names no thing, or one that is deleted or not stored: the group Other. No thing has an empty `id`. */
internal const val IS_IN_OTHER = "thingId NOT IN (SELECT id FROM thing WHERE deletedAt IS NULL)"

/** Reads of the entries. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface EntryDao : RecordDao<EntryEntity> {
    @Query("SELECT * FROM entry WHERE id = :id")
    override suspend fun find(id: String): EntryEntity?

    @Query("SELECT * FROM entry WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<EntryEntity>

    /** The shown entries that name the thing [thingId], the latest first. */
    @Query(HEAD + "AND thingId = :thingId" + LATEST_FIRST)
    suspend fun shownOf(thingId: String): List<EntryHead>

    /** The shown entries of the group Other, the latest first. */
    @Query(HEAD + "AND " + IS_IN_OTHER + LATEST_FIRST)
    suspend fun shownOfOther(): List<EntryHead>

    /** The shown entries with a next one, the soonest first (docs/apps/repairs/spec.md, "Next", point 2). */
    @Query(HEAD + "AND nextDay IS NOT NULL ORDER BY nextDay, nextMinute, createdAt, id")
    suspend fun shownWithNext(): List<EntryHead>

    /** Each shown entry with a next one, in no order: without its words, which no alarm needs. */
    @Query("SELECT id, nextDay, nextMinute FROM entry WHERE deletedAt IS NULL AND nextDay IS NOT NULL")
    suspend fun reminderTimes(): List<ReminderTime>

    /** The entry [id] with the name of its thing, or null if it is deleted, not stored or without a next one. */
    @Query(
        "SELECT entry.title, thing.name AS thing, entry.nextDay, entry.nextMinute " +
            "FROM entry LEFT JOIN thing ON thing.id = entry.thingId AND thing.deletedAt IS NULL " +
            "WHERE entry.id = :id AND entry.deletedAt IS NULL AND entry.nextDay IS NOT NULL",
    )
    suspend fun reminding(id: String): RemindingEntry?

    /** For each thing that a shown entry names, how many do. */
    @Query("SELECT thingId, COUNT(*) AS count FROM entry WHERE deletedAt IS NULL GROUP BY thingId")
    suspend fun shownCounts(): List<ThingCount>

    /** How many entries are shown, for the limit of 20,000. */
    @Query("SELECT COUNT(*) FROM entry WHERE deletedAt IS NULL")
    suspend fun shownCount(): Int

    /** The currency of the shown entry with a cost that was made last, or null (docs/apps/repairs/spec.md, "Money", point 3). */
    @Query("SELECT currency FROM entry WHERE deletedAt IS NULL AND costMinor IS NOT NULL ORDER BY createdAt DESC, id DESC LIMIT 1")
    suspend fun lastCurrency(): String?

    /** The currency of each shown entry with a cost, once each. */
    @Query("SELECT DISTINCT currency FROM entry WHERE deletedAt IS NULL AND costMinor IS NOT NULL")
    suspend fun shownCurrencies(): List<String>

    /** The `id` of each deleted entry that is not in the wiped form (docs/apps/repairs/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM entry WHERE deletedAt IS NOT NULL AND (title != '' OR thingId != '' OR kind != 0 OR day != 0 OR " +
            "costMinor IS NOT NULL OR currency != '' OR note != '' OR photoChanges != 0 OR nextDay IS NOT NULL OR nextMinute IS NOT NULL)",
    )
    suspend fun deletedWithContent(): List<String>

    /** Fails while one of the three tables of Repairs cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM thing) OR EXISTS(SELECT 1 FROM entry) OR EXISTS(SELECT 1 FROM photo)")
    suspend fun tryTables(): Boolean
}
