package app.shkriuss.feature.drive

import android.text.TextDirectionHeuristics

/**
 * A text in the pieces that its list shows, one in each row: a line, or a
 * part of a long one. A row that holds a whole file of one line would be
 * higher than Android can draw.
 */
class TextPieces(text: String) {
    /** Where each piece starts, and the end of the text. */
    private val starts: IntArray = startsOf(text)

    @Volatile
    private var text: String? = text

    /** How many pieces the text has. An empty one has none. */
    val count: Int = starts.size - 1

    /**
     * The piece [index], without the end of its line. A tab is four spaces:
     * Android draws one so narrow that "12" and "30" beside it read as 1230.
     */
    operator fun get(index: Int): String =
        text?.substring(starts[index], starts[index + 1])?.trimEnd('\n', '\r')?.replace("\t", TAB).orEmpty()

    /**
     * Whether the piece [index] reads from right to left, as its line does
     * from its first letter on: a file can be in another language than the
     * phone, and each of its lines in another one than the next.
     */
    fun isRightToLeft(index: Int): Boolean {
        val text = text ?: return false
        // A later part of a long line goes as its line began.
        var first = index
        while (first > 0 && !text[starts[first] - 1].endsALine()) first--
        return TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, starts[first], starts[first + 1] - starts[first])
    }

    /** Lets go of the text, also where a screen that Android stopped still holds this. Each piece is empty from then on. */
    fun drop() {
        text = null
    }

    internal companion object {
        /** The most characters of one piece. */
        const val MOST_OF_A_PIECE = 1_000
        private const val TAB = "    "

        private fun Char.endsALine(): Boolean = this == '\n' || this == '\r'

        private fun startsOf(text: String): IntArray {
            var count = 0
            var at = 0
            while (at < text.length) {
                at = endOf(text, at)
                count++
            }
            val starts = IntArray(count + 1)
            for (piece in 1..count) starts[piece] = endOf(text, starts[piece - 1])
            return starts
        }

        /** Where the piece that starts at [start] ends, behind the end of its line. */
        private fun endOf(text: String, start: Int): Int {
            for (at in start until text.length) {
                when {
                    text[at] == '\n' -> return at + 1
                    text[at] == '\r' -> return if (text.getOrNull(at + 1) == '\n') at + 2 else at + 1
                    at - start == MOST_OF_A_PIECE -> return cut(text, start, at)
                }
            }
            return text.length
        }

        /** Where a long line is cut, at [end] at the latest: behind a space if it has one, and never within a character. */
        private fun cut(text: String, start: Int, end: Int): Int {
            val space = (end - 1 downTo start).firstOrNull { text[it].isWhitespace() }
            return when {
                space != null -> space + 1
                text[end].isLowSurrogate() -> end - 1
                else -> end
            }
        }
    }
}
