package app.shkriuss.feature.meals.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql

/**
 * One photo of a meal (table `photo` in docs/apps/meals/spec.md). Its
 * bytes are its stream, a file of its own named by the record's `id`: a
 * JPEG encrypted with the photo's own key. The row holds that key,
 * wrapped by `core/crypto` (blob kind 4). A photo is added or removed,
 * never edited, so its key and its stream never change. A deleted photo
 * keeps its content until it is wiped (ADR 0042): then its position, size
 * and key are cleared and its stream is removed. `MealRules.isStored`
 * holds the limits of every column.
 *
 * [wrappedKey] is an array, so [equals] and [hashCode] compare its bytes:
 * `RecordWriter` writes nothing for a change that leaves a row equal.
 */
@Entity(
    tableName = PhotoEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("mealId")],
)
data class PhotoEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its meal: 36 characters, lower case, a version 4 UUID. A wipe keeps it. */
    val mealId: String,
    /** Its position among the new photos of its Save, in the order they were made: 0 to 3. */
    val position: Int,
    /** The JPEG's length in bytes, before encryption: 1 to 10,000,000. */
    val size: Long,
    /** Its file key, wrapped: 50 to 1,024 bytes, starting with `53 48 4B 01 04`. */
    val wrappedKey: ByteArray,
) : Record<PhotoEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): PhotoEntity =
        copy(record = record, changeNumber = changeNumber)

    override fun equals(other: Any?): Boolean =
        other is PhotoEntity &&
            record == other.record &&
            changeNumber == other.changeNumber &&
            mealId == other.mealId &&
            position == other.position &&
            size == other.size &&
            wrappedKey.contentEquals(other.wrappedKey)

    override fun hashCode(): Int {
        var hash = record.hashCode()
        hash = 31 * hash + changeNumber.hashCode()
        hash = 31 * hash + mealId.hashCode()
        hash = 31 * hash + position
        hash = 31 * hash + size.hashCode()
        return 31 * hash + wrappedKey.contentHashCode()
    }

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "photo"
    }
}

/** Reads of the photos. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface PhotoDao : RecordDao<PhotoEntity> {
    @Query("SELECT * FROM photo WHERE id = :id")
    override suspend fun find(id: String): PhotoEntity?

    @Query("SELECT * FROM photo WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /**
     * As [changedSince], but only the photos whose meal is stored, deleted
     * or not. A backup lists these: a restore refuses a photo without its
     * meal, and only sync can bring a photo before its meal
     * (docs/apps/meals/spec.md, "Backup contents", point 1).
     */
    @Query("SELECT * FROM photo WHERE mealId IN (SELECT id FROM meal) AND " + RecordSql.CHANGED_SINCE)
    suspend fun changedSinceWithMeal(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /**
     * The `id` and the size of every photo that is not deleted and whose
     * meal is stored, in the order of the change numbers. A backup finds
     * the streams by them, and lists only the records of such photos.
     */
    @Query("SELECT id, size FROM photo WHERE deletedAt IS NULL AND mealId IN (SELECT id FROM meal) ORDER BY changeNumber")
    suspend fun shownSizes(): List<PhotoSize>

    /** The photos that are not deleted of the meals of the day [day] that are not deleted, without their keys, in no order. */
    @Query(
        "SELECT id, mealId, position, size, createdAt FROM photo " +
            "WHERE deletedAt IS NULL AND mealId IN (SELECT id FROM meal WHERE deletedAt IS NULL AND day = :day)",
    )
    suspend fun shownOn(day: Int): List<PhotoRow>

    /** The photos of the meal [mealId] that are not deleted, without their keys, in no order. */
    @Query("SELECT id, mealId, position, size, createdAt FROM photo WHERE deletedAt IS NULL AND mealId = :mealId")
    suspend fun shownRowsOf(mealId: String): List<PhotoRow>

    /** The photos of the meal [mealId] that are not deleted, whole, once. Deleting the meal deletes them. */
    @Query("SELECT * FROM photo WHERE deletedAt IS NULL AND mealId = :mealId")
    suspend fun shownOf(mealId: String): List<PhotoEntity>

    /** For each day, how many shown photos its shown meals have, in no order. A day with none is not in it. */
    @Query(
        "SELECT meal.day AS day, COUNT(*) AS count FROM photo JOIN meal ON meal.id = photo.mealId " +
            "WHERE photo.deletedAt IS NULL AND meal.deletedAt IS NULL GROUP BY meal.day",
    )
    suspend fun shownCountsByDay(): List<DayCount>

    /**
     * The first photo of the first meal of the day [day] that has one: the
     * meals in the order of the day, the photos in photo order
     * (docs/apps/meals/spec.md, "History", point 2). Null when no shown
     * meal of that day has a shown photo.
     */
    @Query(
        "SELECT photo.id AS id, photo.mealId AS mealId, photo.position AS position, photo.size AS size, " +
            "photo.createdAt AS createdAt FROM photo JOIN meal ON meal.id = photo.mealId " +
            "WHERE photo.deletedAt IS NULL AND meal.deletedAt IS NULL AND meal.day = :day " +
            "ORDER BY meal.minuteOfDay, meal.createdAt, meal.id, photo.createdAt, photo.position, photo.id LIMIT 1",
    )
    suspend fun firstOn(day: Int): PhotoRow?

    /**
     * How many photos are shown, and their bytes: not deleted, of a meal
     * that is shown. A photo whose meal sync has not brought yet shows
     * nowhere, and is not counted. The limit of 2 GB counts these, and
     * Settings shows them.
     */
    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(size), 0) AS bytes FROM photo WHERE deletedAt IS NULL AND " + OF_A_SHOWN_MEAL)
    suspend fun shownTotals(): PhotoTotals

    /** The last change number any write of Meals took: it moves with every write. */
    @Query(ChangeCounter.READ_SQL)
    suspend fun lastChangeNumber(): Long

    /**
     * Each photo that is not deleted, of a meal that is deleted and wiped,
     * and whose `updatedAt` is before the meal's, with the meal's
     * `updatedAt`. Each goes with its meal's time (docs/apps/meals/spec.md,
     * "Deleting and the wipe", point 4; ADR 0046). A photo with the meal's
     * time or a later one is not in it.
     */
    @Query(
        "SELECT photo.id AS id, photo.mealId AS mealId, meal.updatedAt AS mealUpdatedAt FROM photo " +
            "JOIN meal ON meal.id = photo.mealId " +
            "WHERE photo.deletedAt IS NULL AND photo.updatedAt < meal.updatedAt AND " + WIPED_MEAL,
    )
    suspend fun olderThanTheirWipedMeal(): List<PhotoOfWipedMeal>

    /** What [olderThanTheirWipedMeal] gives, for the photos of the meal [mealId] only. */
    @Query(
        "SELECT photo.id AS id, photo.mealId AS mealId, meal.updatedAt AS mealUpdatedAt FROM photo " +
            "JOIN meal ON meal.id = photo.mealId " +
            "WHERE photo.mealId = :mealId AND photo.deletedAt IS NULL AND photo.updatedAt < meal.updatedAt AND " + WIPED_MEAL,
    )
    suspend fun olderThanTheirWipedMeal(mealId: String): List<PhotoOfWipedMeal>

    /** The `id`s of the deleted photos that are not in the wiped form yet (spec, "The wiped form"). */
    @Query("SELECT id FROM photo WHERE deletedAt IS NOT NULL AND (position != 0 OR size != 0 OR length(wrappedKey) != 0)")
    suspend fun deletedNotWipedIds(): List<String>

    /** The `id` of every photo that is not wiped: each one names a stream the phone keeps. */
    @Query("SELECT id FROM photo WHERE deletedAt IS NULL OR position != 0 OR size != 0 OR length(wrappedKey) != 0")
    suspend fun unwipedIds(): List<String>

    /**
     * The `id` and the size of every photo that is not wiped, in no order:
     * also one that shows nowhere, as a photo of a deleted meal, whose
     * stream Meals keeps. Sync counts their streams against the 2 GB
     * (docs/apps/meals/spec.md, "Sync", point 4).
     */
    @Query("SELECT id, size FROM photo WHERE deletedAt IS NULL OR position != 0 OR size != 0 OR length(wrappedKey) != 0")
    suspend fun keptSizes(): List<PhotoSize>

    /**
     * Up to [limit] photos that hold a wrapped key, deleted ones that are
     * not wiped too, each with its key and nothing else: those whose `id`
     * comes after [afterId], in the order of their `id`s. The move of the
     * file keys reads them page by page, from "" on.
     */
    @Query("SELECT id, wrappedKey FROM photo WHERE id > :afterId AND length(wrappedKey) > 0 ORDER BY id LIMIT :limit")
    suspend fun keysAfter(afterId: String, limit: Int): List<KeyOfPhoto>
}

/**
 * The condition on the joined `meal` of a meal that is deleted and in the
 * wiped form (spec, "The wiped form"). A deleted meal whose content is
 * that of the wiped form looks the same while its Undo is open: the
 * callers leave out the meals of the Undo that is open.
 */
private const val WIPED_MEAL =
    "meal.deletedAt IS NOT NULL AND meal.kind = 0 AND meal.name = '' AND meal.day = 0 AND meal.minuteOfDay = 0 " +
        "AND meal.note = '' AND meal.photoChanges = 0"

/** The condition on a photo whose meal is stored and not deleted: a shown photo, if it is not deleted itself. */
private const val OF_A_SHOWN_MEAL = "mealId IN (SELECT id FROM meal WHERE deletedAt IS NULL)"

/** One photo as the screens list it: its record, without its key. */
data class PhotoRow(
    /** The record's `id`, which also names its stream. */
    val id: String,
    /** The `id` of its meal. */
    val mealId: String,
    /** Its position among the new photos of its Save. */
    val position: Int,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
    /** When it was added, in milliseconds since 1970 UTC. */
    val createdAt: Long,
)

/** The size of one photo, which gives the length of its stream. */
data class PhotoSize(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
)

/** A photo that goes with its meal's time ([PhotoDao.olderThanTheirWipedMeal]). */
data class PhotoOfWipedMeal(
    /** The photo's `id`. */
    val id: String,
    /** The `id` of its meal. */
    val mealId: String,
    /** The `updatedAt` of its meal, deleted and wiped: the photo's `updatedAt` and `deletedAt` once it goes. */
    val mealUpdatedAt: Long,
)

/** The wrapped key of one photo. */
class KeyOfPhoto(
    /** The record's `id`. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)

/** How many photos are shown, and how many bytes they hold: "310 photos, 160 MB of 2 GB". */
data class PhotoTotals(
    /** The number of photos. */
    val count: Int,
    /** Their bytes, before encryption. */
    val bytes: Long,
)
