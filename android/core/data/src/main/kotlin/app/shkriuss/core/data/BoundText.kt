package app.shkriuss.core.data

/**
 * The byte order mark of UTF-16. In any other place of a text it is an
 * invisible character. Text copied from a file can begin with one.
 */
private const val BYTE_ORDER_MARK = '\uFEFF'

/** What [BYTE_ORDER_MARK] reads as when the two bytes of each character are swapped. It is no character. */
private const val SWAPPED_MARK = '\uFFFE'

/**
 * [text] as it is given to SQLite, so that SQLite stores the text that the
 * app checked (docs/architecture/data.md, "The database"). Android gives
 * SQLite a text as UTF-16, and SQLite stores two kinds of text in another
 * form than it got:
 *
 * - It drops a [BYTE_ORDER_MARK] at the start, and after a [SWAPPED_MARK]
 *   there it reads every other character with its bytes swapped. With one
 *   more [BYTE_ORDER_MARK] in front, it drops that one and keeps the rest.
 * - It makes half an emoji and the character after it into one. Each half
 *   becomes a "?" here, as it always did in a backup and in sync, which
 *   hold a text as UTF-8.
 */
internal fun boundText(text: String): String {
    val whole = if (holdsAHalf(text)) text.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8) else text
    return if (whole.startsWith(BYTE_ORDER_MARK) || whole.startsWith(SWAPPED_MARK)) BYTE_ORDER_MARK + whole else whole
}

/** True if [text] holds the first half of an emoji without the second, or the second without the first. */
private fun holdsAHalf(text: String): Boolean {
    var index = 0
    while (index < text.length) {
        val char = text[index++]
        if (!char.isSurrogate()) continue
        if (char.isLowSurrogate() || index == text.length || !text[index].isLowSurrogate()) return true
        index++
    }
    return false
}
