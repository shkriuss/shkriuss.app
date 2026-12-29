package app.shkriuss.feature.repairs

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.photos.StoredPhoto
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity

/**
 * How many things, entries and photos Repairs takes
 * (docs/apps/repairs/spec.md, "Limits, defaults and units"). Sync, a
 * restore and **Undo** can bring more: a count stops only what adds one.
 */
object RepairsLimits {
    /** The most shown things. */
    const val MOST_THINGS: Int = 200

    /** The most shown entries. */
    const val MOST_ENTRIES: Int = 20_000

    /** The most photos of one entry. */
    const val MOST_PHOTOS: Int = 8

    /** The most bytes of all photos: 2 GB. */
    const val MOST_PHOTO_BYTES: Long = 2_000_000_000L
}

/**
 * The limits of every column of the three tables, and the wiped form of
 * each (docs/apps/repairs/spec.md, "Data"). The repository writes no value
 * outside them, and a restore or sync takes none ([mayBeTaken]).
 */
object RepairsRules {
    /** The largest cost, in minor units. The smallest is 1: a repair that cost nothing has no cost. */
    const val MOST_COST_MINOR: Long = 999_999_999_999L

    /** The days that an entry and a next one can have: 1970-01-01 to 9999-12-31, in days since the first. */
    val DAYS: IntRange = 0..2_932_896

    /** The times of a next one, in minutes after midnight. */
    val MINUTES: IntRange = 0..1_439

    private val WRAPPED_KEY_BYTES = 50..1_024

    /** The start of each wrapped file key: `SHK`, version 1, kind 4 (docs/security/crypto-design.md). */
    private val WRAPPED_KEY_START = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04)

    /** True if a thing may hold what [row] holds. */
    fun isWithinLimits(row: ThingEntity): Boolean = TextLimits.THING_NAME.allows(row.name)

    /** True if an entry may hold what [row] holds. That its thing is there is no rule: sync can bring the entry first. */
    fun isWithinLimits(row: EntryEntity): Boolean =
        (row.thingId == OTHER || RecordIds.allows(row.thingId)) &&
            EntryKind.entries.any { it.stored == row.kind } &&
            TextLimits.TITLE.allows(row.title) &&
            row.day in DAYS &&
            isCost(row.costMinor, row.currency) &&
            TextLimits.NOTE.allows(row.note) &&
            row.photoChanges >= 0 &&
            isNextOne(row.nextDay, row.nextMinute)

    /** True if a photo may hold what [row] holds. That its entry is there is no rule, as above. */
    fun isWithinLimits(row: PhotoEntity): Boolean =
        RecordIds.allows(row.entryId) &&
            row.position in 0 until RepairsLimits.MOST_PHOTOS &&
            row.size in 1..StoredPhoto.MOST_BYTES &&
            row.wrappedKey.size in WRAPPED_KEY_BYTES &&
            row.wrappedKey.copyOf(WRAPPED_KEY_START.size).contentEquals(WRAPPED_KEY_START)

    /** A cost has a currency of the table, and no cost has none. */
    private fun isCost(minor: Long?, currency: String): Boolean =
        if (minor == null) currency.isEmpty() else minor in 1..MOST_COST_MINOR && Currencies.isCode(currency)

    /** A next one has a day and a time, or neither. */
    private fun isNextOne(day: Int?, minute: Int?): Boolean =
        if (day == null || minute == null) day == null && minute == null else day in DAYS && minute in MINUTES

    /** [row] in the wiped form. */
    fun wiped(row: ThingEntity): ThingEntity = row.copy(name = "")

    /** [row] in the wiped form. */
    fun wiped(row: EntryEntity): EntryEntity = row.copy(
        thingId = OTHER,
        kind = 0,
        title = "",
        day = 0,
        costMinor = null,
        currency = "",
        note = "",
        photoChanges = 0,
        nextDay = null,
        nextMinute = null,
    )

    /** [row] in the wiped form, in which it still names its entry. */
    fun wiped(row: PhotoEntity): PhotoEntity = row.copy(position = 0, size = 0, wrappedKey = ByteArray(0))

    /**
     * True if a restore or sync may take [row]: it is within the limits, or
     * it is deleted and wiped to the last column. One that is partly wiped
     * is refused ("The wiped form", point 1). The record fields are not
     * looked at here.
     */
    fun mayBeTaken(row: ThingEntity): Boolean = isWithinLimits(row) || (row.record.isDeleted && row == wiped(row))

    /** As for a thing. */
    fun mayBeTaken(row: EntryEntity): Boolean = isWithinLimits(row) || (row.record.isDeleted && row == wiped(row))

    /** As for a thing. A wiped photo still names an entry. */
    fun mayBeTaken(row: PhotoEntity): Boolean =
        isWithinLimits(row) || (row.record.isDeleted && row == wiped(row) && RecordIds.allows(row.entryId))
}
