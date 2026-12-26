package app.shkriuss.core.data

/**
 * The four fields every stored record has (ADR 0004, ADR 0027,
 * docs/architecture/data.md). An entity embeds them with `@Embedded`, so
 * its table has the columns `id`, `createdAt`, `updatedAt` and `deletedAt`.
 * They travel with the record: into a backup, and later through sync.
 *
 * Only [RecordWriter] sets them. Times are in milliseconds since
 * 1970-01-01T00:00:00Z, from a [Clock].
 */
data class RecordFields(
    /** A random UUID from an [IdSource]. Never changes. */
    val id: String,
    /** When the record was created. Never changes. */
    val createdAt: Long,
    /** When the record last changed, deletion included. Only moves forward. */
    val updatedAt: Long,
    /** When the record was deleted, or null while it is not. */
    val deletedAt: Long?,
)

/** True once the record is deleted. A deleted record stays stored, marked. */
val RecordFields.isDeleted: Boolean
    get() = deletedAt != null

/**
 * The form of a record's `id`: 36 characters, lower case, a version 4
 * UUID, as [IdSource.RandomUuid] makes them (docs/architecture/data.md,
 * "Record fields"). No write of [RecordWriter] checks it. So an app checks
 * the ID of each record that comes from a backup or from sync, and each ID
 * by which one of its records names another.
 */
object RecordIds {
    private val FORM = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

    /** True if [id] has the form of a record's ID. */
    fun allows(id: String): Boolean = FORM.matches(id)
}

/**
 * The limits of the three times of a record: `createdAt`, `updatedAt` and
 * `deletedAt` are from 0 to [LAST_MILLIS] (docs/architecture/data.md,
 * "The record fields"). The limit keeps a time from a backup away from
 * the edge of a 64-bit number, where "one millisecond later" does not
 * exist.
 */
object RecordTimes {
    /** The last time a record can hold: 9999-12-31T23:59:59.999Z. */
    const val LAST_MILLIS: Long = 253_402_300_799_999L

    /** True if [millis] is a time a record can hold. */
    fun allows(millis: Long): Boolean = millis in 0..LAST_MILLIS
}

/**
 * True if `createdAt`, `updatedAt` and `deletedAt` are all times a record
 * can hold ([RecordTimes]). An app checks the records of a backup with it
 * before it takes them.
 */
val RecordFields.timesAreWithinLimits: Boolean
    get() = RecordTimes.allows(createdAt) && RecordTimes.allows(updatedAt) && (deletedAt == null || RecordTimes.allows(deletedAt))

/**
 * A stored record: a Room entity that embeds [RecordFields] and has a
 * [changeNumber].
 *
 * An entity implements it like this:
 * ```
 * @Entity(
 *     tableName = "note",
 *     primaryKeys = ["id"],
 *     indices = [Index("changeNumber", unique = true)],
 * )
 * data class NoteEntity(
 *     @Embedded override val record: RecordFields,
 *     override val changeNumber: Long,
 *     val title: String,
 * ) : Record<NoteEntity> {
 *     override fun withRecord(record: RecordFields, changeNumber: Long) =
 *         copy(record = record, changeNumber = changeNumber)
 * }
 * ```
 * The database lists [ChangeCounter] among its entities too.
 */
interface Record<T : Record<T>> {
    /** The ID and the timestamps. */
    val record: RecordFields

    /**
     * The record's place in the order of changes of its database, from
     * [ChangeCounter]. [RecordWriter] gives every write a new, higher one.
     * It is local: never part of a backup or of what sync sends. A record
     * restored from a backup, or received by sync, gets a new one when it
     * is written.
     */
    val changeNumber: Long

    /** A copy of this record with other [RecordFields] and change number, used by [RecordWriter]. */
    fun withRecord(record: RecordFields, changeNumber: Long): T
}
