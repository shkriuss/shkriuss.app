package app.shkriuss.feature.shelf.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.feature.shelf.ItemRow
import app.shkriuss.feature.shelf.PlaceProblem
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.SaveProblem
import app.shkriuss.feature.shelf.ShelfLimits
import app.shkriuss.feature.shelf.ShelfText
import app.shkriuss.feature.shelf.TextProblem
import app.shkriuss.feature.shelf.data.PhotoTotals
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * Every line, count and size that Shelf's screens show, and the words
 * TalkBack reads for them (docs/apps/shelf/spec.md, "Screens", "Limits,
 * defaults and units" and "TalkBack"). Counts are in the phone's number
 * format, "1,200 pieces". Sizes are in steps of 1,000, as Android shows
 * them: "2.4 MB", one decimal under 10.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class ShelfFormat(private val resources: Resources, private val locale: Locale) {
    private val numbers = NumberFormat.getIntegerInstance(locale)

    /** [count] in the phone's format: "10,000". */
    fun number(count: Int): String = numbers.format(count.toLong())

    // The rows.

    /** Under the name of an item in **Items**: "Storage room · Box 3, top shelf · 3 pieces". With no place it starts with "No place". */
    fun itemLine(row: ItemRow): String =
        joined(R.string.shelf_line_parts, listOf(placeOf(row)) + partsOf(row, R.string.shelf_in_the_note))

    /** An item of **Items** as TalkBack reads it: "Folding chair, Storage room, Box 3, top shelf, 2 pieces". */
    fun itemSpoken(row: ItemRow): String = spoken(listOf(row.name, placeOf(row)) + partsOf(row, R.string.shelf_in_the_note_spoken))

    /** Under the name of an item of an open place, which the line leaves out: "Box 3, top shelf · 3 pieces". Null if that leaves nothing. */
    fun itemLineInPlace(row: ItemRow): String? =
        partsOf(row, R.string.shelf_in_the_note).takeIf { it.isNotEmpty() }?.let { joined(R.string.shelf_line_parts, it) }

    /** An item of an open place as TalkBack reads it: "Folding chair, Box 3, top shelf, 2 pieces". */
    fun itemSpokenInPlace(row: ItemRow): String = spoken(listOf(row.name) + partsOf(row, R.string.shelf_in_the_note_spoken))

    private fun placeOf(row: ItemRow): String = row.place ?: text(R.string.shelf_no_place)

    /** What follows the place: the spot, how many there are, from 2, and [inTheNote] if only the note matches a search. */
    private fun partsOf(row: ItemRow, @StringRes inTheNote: Int): List<String> = buildList {
        if (row.spot.isNotEmpty()) add(row.spot)
        if (row.pieces > 1) add(counted(R.plurals.shelf_pieces, row.pieces))
        if (row.isFoundInNote) add(text(inTheNote))
    }

    /** How many items a place has: "12 items", "1 item" or "No items". */
    fun itemCount(items: Int): String = if (items == 0) text(R.string.shelf_no_items) else counted(R.plurals.shelf_item_count, items)

    /** The row of a place as TalkBack reads it: "Storage room, 12 items". */
    fun placeSpoken(name: String, items: Int): String = spoken(listOf(name, itemCount(items)))

    /** The question of **Delete place**: "Delete the place Storage room?" */
    fun deleteQuestion(name: String): String = text(R.string.shelf_delete_question, name)

    /** Under the question: "Its 12 items stay, under No place." or "It has no items." */
    fun deleteText(items: Int): String =
        if (items == 0) text(R.string.shelf_delete_no_items) else counted(R.plurals.shelf_delete_items_stay, items)

    // The words of what is refused.

    /** The words under the field of [field]: "A name has at most 100 characters." */
    fun textProblem(field: ShelfText, problem: TextProblem): String = when (problem) {
        TextProblem.EMPTY -> text(R.string.shelf_enter_name)
        TextProblem.TOO_LONG -> counted(
            when (field) {
                ShelfText.PLACE_NAME, ShelfText.ITEM_NAME -> R.plurals.shelf_name_too_long
                ShelfText.SPOT -> R.plurals.shelf_spot_too_long
                ShelfText.NOTE -> R.plurals.shelf_note_too_long
            },
            field.most,
        )
    }

    /** Under **How many**: "Enter a number from 1 to 9,999." */
    fun wrongNumber(): String = text(R.string.shelf_wrong_number, number(ShelfLimits.PIECES.first), number(ShelfLimits.PIECES.last))

    /** Above the buttons of the item form, after a Save that wrote nothing. */
    fun saveProblem(problem: SaveProblem): String = when (problem) {
        SaveProblem.NOT_SAVED -> text(R.string.shelf_item_not_saved)
        SaveProblem.TOO_MANY_ITEMS -> tooManyItems()
    }

    /** "Shelf keeps 10,000 items. Delete some to add more." */
    fun tooManyItems(): String = counted(R.plurals.shelf_too_many_items, ShelfLimits.MOST_ITEMS)

    /** Under the field of the place dialog. */
    fun placeProblem(problem: PlaceProblem): String = when (problem) {
        PlaceProblem.EMPTY -> textProblem(ShelfText.PLACE_NAME, TextProblem.EMPTY)
        PlaceProblem.TOO_LONG -> textProblem(ShelfText.PLACE_NAME, TextProblem.TOO_LONG)
        PlaceProblem.TOO_MANY -> counted(R.plurals.shelf_too_many_places, ShelfLimits.MOST_PLACES)
        PlaceProblem.NOT_SAVED -> text(R.string.shelf_place_not_saved)
    }

    // Photos.

    /** "Photo 2 of 3": the photo at [index] among [count]. */
    fun photoOf(index: Int, count: Int): String = text(R.string.shelf_photo_of, number(index + 1), number(count))

    /** The button **Remove** of the photo at [index], as TalkBack reads it: "Remove photo 1". */
    fun removePhoto(index: Int): String = text(R.string.shelf_remove_photo, number(index + 1))

    /** The line of the section **Photos** of Settings: "310 photos, 160 MB of 2 GB", or "No photos". */
    fun photosLine(totals: PhotoTotals): String {
        if (totals.count == 0) return text(R.string.shelf_no_photos)
        val count = counted(R.plurals.shelf_photo_count, totals.count)
        return text(R.string.shelf_photos_line, count, size(totals.bytes), size(ShelfLimits.MOST_ALL_PHOTO_BYTES))
    }

    /** "An item holds at most 4 photos. 2 photos were not added." */
    fun noPlaceLeft(notAdded: Int): String = text(
        R.string.shelf_two_sentences,
        counted(R.plurals.shelf_item_holds, ShelfLimits.MOST_PHOTOS),
        counted(R.plurals.shelf_photos_not_added, notAdded),
    )

    /** "Shelf keeps 2 GB of photos. Delete some to add more." */
    fun allFull(): String = text(R.string.shelf_all_full, size(ShelfLimits.MOST_ALL_PHOTO_BYTES))

    /** A size in bytes, as Android shows sizes, in steps of 1,000: "2.4 MB", "160 MB", "2 GB", "512 B". */
    fun size(bytes: Long): String {
        var value = bytes.coerceAtLeast(0).toDouble()
        var unit = SizeUnit.entries.first()
        // The largest unit that keeps the value, as it shows, under 1,000.
        while (unit != SizeUnit.entries.last() && rounded(value) >= STEP) {
            value /= STEP
            unit = SizeUnit.entries[unit.ordinal + 1]
        }
        return text(unit.shown, sizeNumber(rounded(value)))
    }

    /** [value] rounded as it shows: one decimal under 10, whole numbers from 10. */
    private fun rounded(value: Double): Double =
        value.toBigDecimal().setScale(if (value < ONE_DECIMAL_BELOW) 1 else 0, RoundingMode.HALF_UP).toDouble()

    private fun sizeNumber(value: Double): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = if (value < ONE_DECIMAL_BELOW) 1 else 0 }.format(value)

    /** The units of a size, in steps of 1,000, with the words that show. */
    private enum class SizeUnit(@param:StringRes val shown: Int) {
        BYTES(R.string.shelf_size_b),
        KILOBYTES(R.string.shelf_size_kb),
        MEGABYTES(R.string.shelf_size_mb),
        GIGABYTES(R.string.shelf_size_gb),
    }

    /** [parts] as TalkBack reads them, one after the other. */
    fun spoken(parts: List<String>): String = joined(R.string.shelf_spoken_parts, parts)

    private fun joined(@StringRes joint: Int, parts: List<String>): String = parts.reduce { line, next -> text(joint, line, next) }

    /** The words of [plural] for [count], which stands in them in the phone's format. */
    private fun counted(@PluralsRes plural: Int, count: Int): String = resources.getQuantityString(plural, count, number(count))

    private fun text(@StringRes words: Int, vararg parts: String): String = resources.getString(words, *parts)

    private companion object {
        const val STEP = 1_000.0
        const val ONE_DECIMAL_BELOW = 10.0
    }
}

/** The [ShelfFormat] of the phone's language, made again when it changes. */
@Composable
internal fun rememberShelfFormat(): ShelfFormat {
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    return remember(resources, configuration) { ShelfFormat(resources, configuration.locales[0]) }
}
