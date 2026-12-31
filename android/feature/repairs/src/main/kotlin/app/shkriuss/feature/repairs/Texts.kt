package app.shkriuss.feature.repairs

/** Why a text was refused at Save: the words under its field. */
enum class TextProblem {
    /** "Enter a name." or "Enter what was done." */
    MISSING,

    /** "A name has at most 60 characters.", "Use at most 100 characters." or "A note has at most 2,000 characters." */
    TOO_LONG,
}

/**
 * What a text of Repairs may hold, and how it gets there from what is typed
 * or pasted (docs/apps/repairs/spec.md, "The thing dialog", point 1, and
 * "The entry form", rule 1). There are three: [THING_NAME], [TITLE] and
 * [NOTE]. A character is a Unicode code point.
 */
class TextLimits private constructor(
    /** The most characters. */
    val most: Int,
    private val isNeeded: Boolean,
    private val hasLines: Boolean,
) {
    /**
     * [typed] as the field keeps it. On one line, each line break and each
     * control character becomes a space. In a text with lines, each kind of
     * line break becomes `\n`, and every other control character goes.
     */
    fun inField(typed: String): String {
        val text = StringBuilder(typed.length)
        var previous = ' '
        for (char in typed) {
            when {
                // `\r\n` is one line break.
                char == '\n' && previous == '\r' -> Unit
                char in LINE_BREAKS -> text.append(if (hasLines) '\n' else ' ')
                !char.isISOControl() -> text.append(char)
                !hasLines -> text.append(' ')
            }
            previous = char
        }
        return text.toString()
    }

    /** [typed] as Save stores it: [inField] without the spaces and line breaks at both ends. */
    fun toStore(typed: String): String = inField(typed).trim()

    /** Why Save refuses [typed], or null if it takes it. */
    fun problemOf(typed: String): TextProblem? {
        val stored = toStore(typed)
        return when {
            isNeeded && stored.isEmpty() -> TextProblem.MISSING
            stored.codePointCount(0, stored.length) > most -> TextProblem.TOO_LONG
            else -> null
        }
    }

    /** True if a record may hold [text]: Save would store it just as it is. */
    fun allows(text: String): Boolean = text == toStore(text) && problemOf(text) == null

    /** The three texts. */
    companion object {
        /** The name of a thing. */
        val THING_NAME: TextLimits = TextLimits(most = 60, isNeeded = true, hasLines = false)

        /** What was done: the title of an entry. */
        val TITLE: TextLimits = TextLimits(most = 100, isNeeded = true, hasLines = false)

        /** The note of an entry, on as many lines as it needs. */
        val NOTE: TextLimits = TextLimits(most = 2_000, isNeeded = false, hasLines = true)

        /** The last two are Unicode's line separator and paragraph separator. */
        private const val LINE_BREAKS = "\n\r\u2028\u2029"
    }
}
