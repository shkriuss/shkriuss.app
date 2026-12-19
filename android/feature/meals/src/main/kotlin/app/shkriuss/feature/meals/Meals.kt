package app.shkriuss.feature.meals

import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoRow
import java.time.LocalDate

/** One meal as the screens show it: a shown meal, not deleted (docs/apps/meals/spec.md, "Words used on this page"). */
data class Meal(
    /** The record's `id`. */
    val id: String,
    /** Breakfast, lunch, dinner or snack. */
    val kind: MealKind,
    /** What you ate, as stored. It may be empty. */
    val name: String,
    /** The day, as the clock showed it or as it was set. */
    val day: LocalDate,
    /** The time, in minutes after midnight. */
    val minuteOfDay: Int,
    /** The note, as stored. */
    val note: String,
    /** When it was made, in milliseconds since 1970 UTC: the order of two meals at the same time. */
    val createdAt: Long,
    /** The change number of the stored record, so that a press acts only on what it showed. */
    val changeNumber: Long,
)

/** One shown photo of a meal: its record, without its key. The key stays in the repository. */
data class Photo(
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

/** One meal of a day as its row shows it: the meal and its shown photos, in photo order. */
data class MealRow(
    /** The meal. */
    val meal: Meal,
    /** Its shown photos, in photo order. The row shows the first. */
    val photos: List<Photo>,
)

/** One row of History: a day that has a shown meal (docs/apps/meals/spec.md, "History", point 2). */
data class DaySummary(
    /** The day. */
    val day: LocalDate,
    /** How many shown meals it has: at least 1. */
    val meals: Int,
    /** How many shown photos its meals have. */
    val photos: Int,
)

/** The meal of the stored row [row], which must be within the limits. */
internal fun mealOf(row: MealEntity): Meal = Meal(
    id = row.record.id,
    kind = checkNotNull(MealKind.ofCode(row.kind)) { "A meal outside its limits" },
    name = row.name,
    day = MealDays.dateOf(row.day),
    minuteOfDay = row.minuteOfDay,
    note = row.note,
    createdAt = row.record.createdAt,
    changeNumber = row.changeNumber,
)

/** The photo of the stored row [row]. */
internal fun photoOf(row: PhotoRow): Photo = Photo(row.id, row.mealId, row.position, row.size, row.createdAt)

/** The orders of docs/apps/meals/spec.md: a day's meals and the photos of a meal. */
object MealOrder {
    /** The meals of a day, in the order of the day: by time, earliest first. Ties: `createdAt`, then `id` ("Today", point 1). */
    val MEALS: Comparator<Meal> = compareBy<Meal> { it.minuteOfDay }.thenBy { it.createdAt }.thenBy { it.id }

    /** Photo order: by `createdAt`, then `position`, then `id` (table `photo`, point 3). */
    val PHOTOS: Comparator<Photo> = compareBy<Photo> { it.createdAt }.thenBy { it.position }.thenBy { it.id }
}
