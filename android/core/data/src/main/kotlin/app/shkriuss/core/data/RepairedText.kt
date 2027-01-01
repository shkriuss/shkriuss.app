package app.shkriuss.core.data

/**
 * How a text that an older version stored outside its limits comes back
 * within them (ADR 0061). Before [boundText], SQLite dropped an invisible
 * character at the start of a text after the app had checked it. So a text
 * could be stored with a space at its start, or empty.
 */
object RepairedText {
    /** What a name that is left empty becomes, where a name cannot be empty. It needs no translation. */
    const val FOR_AN_EMPTY_NAME: String = "?"

    /**
     * [stored] as its column can hold it: as [clean] keeps a typed text,
     * and at most its first [most] code points.
     */
    fun of(stored: String, most: Int, clean: (String) -> String): String {
        val cleaned = clean(stored)
        if (cleaned.codePointCount(0, cleaned.length) <= most) return cleaned
        return clean(cleaned.substring(0, cleaned.offsetByCodePoints(0, most)))
    }

    /** [of] for a name, which cannot be empty. */
    fun ofName(stored: String, most: Int, clean: (String) -> String): String = of(stored, most, clean).ifEmpty { FOR_AN_EMPTY_NAME }
}
