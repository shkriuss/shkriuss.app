package app.shkriuss.feature.shelf

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity

/** The limits of docs/apps/shelf/spec.md, "Data" and "Limits, defaults and units", but those of a text ([ShelfText]). */
object ShelfLimits {
    /** No new item is added while this many are shown. A restore, sync or Undo can bring more. */
    const val MOST_ITEMS: Int = 10_000

    /** No new place is made while this many are shown. A restore, sync or Undo can bring more. */
    const val MOST_PLACES: Int = 500

    /** No photo is added to an item that shows this many. A restore, sync or Undo can bring more. */
    const val MOST_PHOTOS: Int = 4

    /** The largest stored photo, in bytes. */
    const val MOST_PHOTO_BYTES: Long = 10_000_000L

    /** The most bytes of all shown and new photos: 2 GB. A restore, sync or Undo can bring more. */
    const val MOST_ALL_PHOTO_BYTES: Long = 2_000_000_000L

    /** How many pieces of an item there can be. */
    val PIECES: IntRange = 1..9_999
}

/** Why a text is refused at Save: the words under its field. */
enum class TextProblem {
    /** "Enter a name." A spot and a note may be empty. */
    EMPTY,

    /** "A name has at most 100 characters.", and the same for the others with their own numbers. */
    TOO_LONG,
}

/** The texts of a place and of an item, and what each may hold (docs/apps/shelf/spec.md, "The place dialog" and "The item form", rule 1). */
enum class ShelfText(
    /** The most characters, in code points. */
    private val most: Int,
    /** True for a text of one line, in which line breaks and control characters become spaces. */
    private val isOneLine: Boolean,
    /** True for a name, which may not be empty. */
    private val isName: Boolean,
) {
    /** The name of a place. */
    PLACE_NAME(60, isOneLine = true, isName = true),

    /** What an item is. */
    ITEM_NAME(100, isOneLine = true, isName = true),

    /** Where in its place an item is. */
    SPOT(100, isOneLine = true, isName = false),

    /** The note of an item, on as many lines as it needs. */
    NOTE(1_000, isOneLine = false, isName = false),
    ;

    /** [typed] as its field keeps it. */
    fun inField(typed: String): String =
        if (isOneLine) oneLine(typed) else typed.replace(CARRIAGE_RETURN, "\n").filter { it == '\n' || !it.isISOControl() }

    /** [typed] as it is stored: without the spaces and line breaks at both ends. */
    fun toStore(typed: String): String = inField(typed).trim()

    /** Why [typed] cannot be stored, or null if it can. */
    fun problemOf(typed: String): TextProblem? {
        val text = toStore(typed)
        return when {
            isName && text.isEmpty() -> TextProblem.EMPTY
            text.codePointCount(0, text.length) > most -> TextProblem.TOO_LONG
            else -> null
        }
    }

    /** True if [text] is within the limits of its column. */
    fun allows(text: String): Boolean = toStore(text) == text && problemOf(text) == null

    /** What the fields of one line share. */
    companion object {
        /** [typed] on one line: each line break and each control character is a space. */
        fun oneLine(typed: String): String = typed.replace(BREAK_OR_CONTROL, " ")

        /** `\r\n` is one line break. The last two are Unicode's own line breaks. */
        private val BREAK_OR_CONTROL = Regex("\\r\\n|[\\p{Cc}\\u2028\\u2029]")
        private val CARRIAGE_RETURN = Regex("\\r\\n?")
    }
}

/** The field **How many** (docs/apps/shelf/spec.md, "The item form", rule 2). */
object Pieces {
    /**
     * The number that [typed] says, or null for anything but a whole number
     * from 1 to 9,999 in the digits 0 to 9: "Enter a number from 1 to
     * 9,999." Spaces at both ends and zeros in front count for nothing.
     */
    fun of(typed: String): Int? {
        val digits = typed.trim()
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
        // Zeros alone leave nothing, and a number too large for an `Int` gives null.
        return digits.trimStart('0').toIntOrNull()?.takeIf { it in ShelfLimits.PIECES }
    }
}

/**
 * The limits of every column of the three tables, and the wiped form of
 * each table (docs/apps/shelf/spec.md, "Data"). The repository never
 * writes a value outside them, and a restore or sync takes none.
 */
object ShelfRules {
    /** The lengths of a wrapped file key, in bytes. */
    private val WRAPPED_KEY_BYTES = 50..1_024

    /** How every wrapped file key starts: `SHK`, version 1, kind 4 (docs/security/crypto-design.md, "Kind 4"). */
    private val WRAPPED_KEY_START = listOf<Byte>(0x53, 0x48, 0x4B, 0x01, 0x04)

    /** True if the content of the place [row] is within the limits. */
    fun isAllowed(row: PlaceEntity): Boolean = ShelfText.PLACE_NAME.allows(row.name)

    /** True if the content of the item [row] is within the limits. It may name a place that is not here. */
    fun isAllowed(row: ItemEntity): Boolean =
        ShelfText.ITEM_NAME.allows(row.name) &&
            (row.placeId == NO_PLACE || RecordIds.allows(row.placeId)) &&
            ShelfText.SPOT.allows(row.spot) &&
            row.pieces in ShelfLimits.PIECES &&
            ShelfText.NOTE.allows(row.note) &&
            row.photoChanges >= 0

    /** True if the content of the photo [row] is within the limits. Nothing here needs its item, since sync can bring it first. */
    fun isAllowed(row: PhotoEntity): Boolean =
        RecordIds.allows(row.itemId) &&
            row.position in 0 until ShelfLimits.MOST_PHOTOS &&
            row.size in 1..ShelfLimits.MOST_PHOTO_BYTES &&
            row.wrappedKey.size in WRAPPED_KEY_BYTES &&
            row.wrappedKey.take(WRAPPED_KEY_START.size) == WRAPPED_KEY_START

    /** The place [row] with its content in the wiped form. */
    fun wiped(row: PlaceEntity): PlaceEntity = row.copy(name = "")

    /** The item [row] with its content in the wiped form. */
    fun wiped(row: ItemEntity): ItemEntity = row.copy(name = "", placeId = NO_PLACE, spot = "", pieces = 0, note = "", photoChanges = 0)

    /** The photo [row] with its content in the wiped form, in which it still names its item. */
    fun wiped(row: PhotoEntity): PhotoEntity = row.copy(position = 0, size = 0, wrappedKey = ByteArray(0))

    /**
     * True if a restore or sync may take the place [row]: its content is
     * within the limits, or it is deleted and exactly in the wiped form
     * ("The wiped form", points 1 and 2). Its record fields are not checked
     * here.
     */
    fun mayBeTaken(row: PlaceEntity): Boolean = isAllowed(row) || (row.record.isDeleted && row == wiped(row))

    /** As for a place. */
    fun mayBeTaken(row: ItemEntity): Boolean = isAllowed(row) || (row.record.isDeleted && row == wiped(row))

    /** As for a place. A wiped photo still names an item. */
    fun mayBeTaken(row: PhotoEntity): Boolean =
        isAllowed(row) || (row.record.isDeleted && row == wiped(row) && RecordIds.allows(row.itemId))
}
