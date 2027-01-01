package app.shkriuss.core.testing

import android.database.sqlite.SQLiteDatabase
import kotlin.random.Random

/**
 * Texts as an app's older versions stored them (ADR 0061), for the tests
 * of the repair: Android's SQLite changes a text that starts with one of
 * two characters, and those versions gave it the text as it was.
 */
object OlderTexts {
    /**
     * What a person can type or paste that SQLite on its own changes as it
     * stores it: [many] texts that start with U+FEFF or U+FFFE, and one
     * whose line break comes after a NUL, where SQLite's `GLOB` stops.
     */
    fun typed(many: Int): List<String> {
        val random = Random(61)
        return List(many) {
            val rest = List(random.nextInt(1, 6)) { PARTS.random(random) }.joinToString("")
            STARTS.random(random) + rest.repeat(if (it % 10 == 0) 60 else 1)
        } + "\uFFFE\u0000chair\u0A00chair"
    }

    /** What Android's SQLite stores for each of [texts] when nobody takes care of them. */
    fun stored(texts: List<String>): List<String> = SQLiteDatabase.create(null).use { database ->
        texts.map { text ->
            database.rawQuery("SELECT ?", arrayOf(text)).use { row ->
                row.moveToFirst()
                row.getString(0)
            }
        }
    }

    /** [text] written out in SQL, so that SQLite stores just that text. */
    fun sql(text: String): String = text.codePoints().toArray().joinToString(", ", "char(", ")")

    private val STARTS = listOf("\uFEFF", "\uFEFF", "\uFFFE")

    /** With its bytes swapped, the Devanagari sign becomes a tab, the Gurmukhi one a line break, and Ā a control character. */
    private val PARTS = listOf(" ", "\u00A0", "\u2003", "\u3000", "\uFEFF", "\uFFFE", "chair", "a", "😀", "\u0900", "\u0A00", "\u0100", "\u0020\u0020")
}
