package app.shkriuss.feature.meals

import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
import java.time.LocalDate

/** The limits and counts of docs/apps/meals/spec.md, "Limits, defaults and units" and "Data". */
object MealLimits {
    /** **Add a meal** adds no meal while this many are shown. A restore or sync can bring more. */
    const val MOST_MEALS: Int = 50_000

    /** The longest name, in code points. */
    const val MOST_NAME: Int = 100

    /** The longest note, in code points. */
    const val MOST_NOTE: Int = 500

    /** How much of a typed name, and of a typed note, outlives a stop of Meals, in `Char`s: far more than **Save** takes. */
    const val MOST_KEPT_TYPED: Int = 10_000

    /** No photo is added to a meal that holds this many. A restore or sync can bring more. */
    const val MOST_PHOTOS_PER_MEAL: Int = 4

    /** The positions a photo can have among the new photos of its Save. */
    val POSITIONS: IntRange = 0 until MOST_PHOTOS_PER_MEAL

    /** An image to add with more pixels than this is refused: "This photo is too large." */
    const val MOST_PIXELS: Long = 200_000_000L

    /** The longer side of a stored photo, in pixels, at most. */
    const val LONGER_SIDE: Int = 2_048

    /** The quality of the JPEG of a stored photo. */
    const val JPEG_QUALITY: Int = 85

    /** The largest stored photo, in bytes. At 2,048 pixels a JPEG never reaches it. */
    const val MOST_PHOTO_BYTES: Long = 10_000_000L

    /** The bytes of all shown and new photos: 2 GB. A restore or sync can bring more. */
    const val MOST_ALL_PHOTO_BYTES: Long = 2_000_000_000L

    /** The minutes of a day, after midnight. */
    val MINUTES: IntRange = 0..1_439

    /** The time of a new meal on a day that is not today: 12:00. */
    const val NOON: Int = 12 * 60

    /**
     * How many photo records are read at a time where Meals reads all of
     * them: the move of the file keys and a backup. Each holds a key.
     */
    const val PHOTOS_AT_A_TIME: Int = 500

    /**
     * How many meals are read at a time where Meals reads all of them: a
     * backup. Each can hold a name and a note of about 2,400 bytes, and
     * every meal at once is more than the app's memory needs to hold.
     */
    const val MEALS_AT_A_TIME: Int = 500

    /** The lengths a wrapped file key can have. */
    val WRAPPED_KEY_LENGTH: IntRange = 50..1_024

    /** How every wrapped file key starts: `SHK`, version 1, kind 4 (crypto-design.md, kind 4). */
    val WRAPPED_KEY_START: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04)
}

/**
 * The days Meals keeps: from 1 January 1970, day 0, to 31 December 9999,
 * day 2,932,896, as Water's (table `meal`, `day`). Every backup and every
 * other phone refuse a meal on any other day.
 */
object MealDays {
    /** The first day: 1 January 1970. */
    val FIRST: LocalDate = LocalDate.of(1970, 1, 1)

    /** The last day: 31 December 9999. */
    val LAST: LocalDate = LocalDate.of(9999, 12, 31)

    /** The days as stored, in days since 1970-01-01. */
    val RANGE: IntRange = 0..Math.toIntExact(LAST.toEpochDay())

    /** [day] as stored. Throws [IllegalArgumentException] for a day that Meals does not keep. */
    fun of(day: LocalDate): Int {
        require(day in FIRST..LAST) { "Meals keeps the days from 1970 to 9999" }
        return Math.toIntExact(day.toEpochDay())
    }

    /** The stored day [epochDay] as a date. */
    fun dateOf(epochDay: Int): LocalDate = LocalDate.ofEpochDay(epochDay.toLong())
}

/** The four kinds of meal, with the number each is stored as (table `meal`, `kind`). */
enum class MealKind(
    /** The number in `meal.kind`. */
    val code: Int,
) {
    /** **Breakfast**. */
    BREAKFAST(0),

    /** **Lunch**. */
    LUNCH(1),

    /** **Dinner**. */
    DINNER(2),

    /** **Snack**. */
    SNACK(3),
    ;

    /** How a kind is found from its number, and the kind a new meal takes. */
    companion object {
        /** The kind stored as [code], or null for a number that is not one. */
        fun ofCode(code: Int): MealKind? = entries.firstOrNull { it.code == code }

        /**
         * The kind of a new meal that starts at [minuteOfDay]: 05:00 to 10:59
         * breakfast, 11:00 to 15:59 lunch, 18:00 to 22:59 dinner, else snack
         * (docs/apps/meals/spec.md, "Limits, defaults and units").
         */
        fun at(minuteOfDay: Int): MealKind = when (minuteOfDay) {
            in 5 * 60 until 11 * 60 -> BREAKFAST
            in 11 * 60 until 16 * 60 -> LUNCH
            in 18 * 60 until 23 * 60 -> DINNER
            else -> SNACK
        }
    }
}

/** Why a field of the form was refused at Save: the words under it. */
enum class TextProblem {
    /** "A name has at most 100 characters." or "A note has at most 500 characters." */
    TOO_LONG,
}

/**
 * How the name and the note are kept from what is typed or pasted
 * (docs/apps/meals/spec.md, "The meal form", rule 1). In the name, line
 * breaks and control characters become spaces. In the note, `\r\n`, `\r`
 * and Unicode's line and paragraph separators become `\n`, and every
 * other control character goes. Spaces, and in a note line breaks, at
 * both ends go at Save.
 */
object MealText {
    /** [typed] as the name field keeps it: on one line, with no control character. */
    fun name(typed: String): String = buildString(typed.length) {
        var index = 0
        while (index < typed.length) {
            val char = typed[index]
            when {
                char == '\r' && typed.getOrNull(index + 1) == '\n' -> {
                    append(' ')
                    index++
                }
                char.isLineBreak() || char.isControl() -> append(' ')
                else -> append(char)
            }
            index++
        }
    }

    /** The name as it is stored: [name] without the spaces at either end. */
    fun savedName(typed: String): String = name(typed).trim()

    /** [typed] as the note field keeps it: line breaks as `\n`, and no other control character. */
    fun note(typed: String): String = buildString(typed.length) {
        var index = 0
        while (index < typed.length) {
            val char = typed[index]
            when {
                char == '\r' && typed.getOrNull(index + 1) == '\n' -> {
                    append('\n')
                    index++
                }
                char.isLineBreak() -> append('\n')
                char.isControl() -> Unit
                else -> append(char)
            }
            index++
        }
    }

    /** The note as it is stored: [note] without the spaces and line breaks at either end. */
    fun savedNote(typed: String): String = note(typed).trim()

    /** Why the name [typed] is refused at Save, or null if it is not. */
    fun nameProblem(typed: String): TextProblem? = if (length(savedName(typed)) > MealLimits.MOST_NAME) TextProblem.TOO_LONG else null

    /** Why the note [typed] is refused at Save, or null if it is not. */
    fun noteProblem(typed: String): TextProblem? = if (length(savedNote(typed)) > MealLimits.MOST_NOTE) TextProblem.TOO_LONG else null

    /** The number of code points of [text]: what the limits count as characters. */
    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** True for a character that ends a line: `\n`, `\r`, and Unicode's line and paragraph separators. Every other control character goes from a note. */
    private fun Char.isLineBreak(): Boolean = this in LINE_BREAKS

    /** True for a control character of Unicode's general category Cc. */
    private fun Char.isControl(): Boolean = Character.getType(this) == Character.CONTROL.toInt()

    private val LINE_BREAKS = setOf('\n', '\r', '\u2028', '\u2029')
}

/**
 * The limits of every column of the two tables, and the wiped form that
 * joins them (docs/apps/meals/spec.md, "Data", "The wiped form" and
 * "Every stored value has limits"). The repository never writes a row
 * outside them, and a restore refuses one.
 */
object MealRules {
    /**
     * True if the meal [row] can be stored: within the limits. Its wiped
     * form is within them, so a deleted meal is too. Its record fields are
     * not checked here.
     */
    fun isStored(row: MealEntity): Boolean =
        MealKind.ofCode(row.kind) != null &&
            isName(row.name) &&
            row.day in MealDays.RANGE &&
            row.minuteOfDay in MealLimits.MINUTES &&
            isNote(row.note) &&
            row.photoChanges >= 0

    /**
     * True if the photo [row] can be stored. A photo that is not deleted is
     * within the limits; a deleted one is within them or exactly in the
     * wiped form, never partly wiped. Its record fields are not checked
     * here.
     */
    fun isStored(row: PhotoEntity): Boolean {
        if (!isId(row.mealId)) return false
        val withinLimits = row.position in MealLimits.POSITIONS &&
            row.size in 1..MealLimits.MOST_PHOTO_BYTES &&
            isWrappedKey(row.wrappedKey)
        return withinLimits || (row.record.deletedAt != null && isWiped(row))
    }

    /** True if the name [name] is as stored: 0 to 100 code points, one line, no control character, no space at either end. */
    fun isName(name: String): Boolean = MealText.length(name) <= MealLimits.MOST_NAME && name == MealText.savedName(name)

    /** True if the note [note] is as stored: 0 to 500 code points, no control character but `\n`, no space or line break at either end. */
    fun isNote(note: String): Boolean = MealText.length(note) <= MealLimits.MOST_NOTE && note == MealText.savedNote(note)

    /** True if [key] can be a wrapped file key: 50 to 1,024 bytes, starting with `53 48 4B 01 04`. */
    fun isWrappedKey(key: ByteArray): Boolean =
        key.size in MealLimits.WRAPPED_KEY_LENGTH &&
            MealLimits.WRAPPED_KEY_START.indices.all { key[it] == MealLimits.WRAPPED_KEY_START[it] }

    /** True if [id] is 36 characters, lower case, a version 4 UUID, as `IdSource.RandomUuid` makes them. */
    fun isId(id: String): Boolean = UUID_V4.matches(id)

    /** The meal [row] in its wiped form: breakfast on day 0 at 00:00, with no name, no note and no photo changes counted. */
    fun wiped(row: MealEntity): MealEntity = row.copy(kind = 0, name = "", day = 0, minuteOfDay = 0, note = "", photoChanges = 0)

    /** The photo [row] in its wiped form: only the `id` of its meal is kept. */
    fun wiped(row: PhotoEntity): PhotoEntity = row.copy(position = 0, size = 0, wrappedKey = ByteArray(0))

    /** True if the meal [row] is in its wiped form. A meal that is not deleted can hold the same values. */
    fun isWiped(row: MealEntity): Boolean = row == wiped(row)

    /** True if the photo [row] is in its wiped form. A photo that is not deleted never is. */
    fun isWiped(row: PhotoEntity): Boolean = row == wiped(row)

    /** The next value of `photoChanges`: one more, and 0 after 2,147,483,647, so that each change still writes the meal. */
    fun nextPhotoChanges(current: Int): Int = if (current == Int.MAX_VALUE) 0 else current + 1

    private val UUID_V4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
}

/**
 * The length of the stream of a photo of P bytes (crypto-design.md, kind
 * 2): 5 + 40 + P, plus 16 for each segment. There is one segment if P is
 * at most 1,048,520; each further 1,048,560 bytes, or part of them, add
 * one (docs/apps/meals/spec.md, table `photo`, point 2). A stream of
 * another length is cut or damaged.
 */
object StreamLength {
    /** The plaintext of the first segment. */
    private const val FIRST: Long = 1_048_520L

    /** The plaintext of every later segment. */
    private const val LATER: Long = 1_048_560L

    /** The length of the stream of a photo of [size] bytes. */
    fun of(size: Long): Long {
        val segments = if (size <= FIRST) 1L else 1L + (size - FIRST + LATER - 1) / LATER
        return 45L + size + 16L * segments
    }
}
