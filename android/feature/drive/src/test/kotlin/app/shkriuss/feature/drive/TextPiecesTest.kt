package app.shkriuss.feature.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The rows of a text. */
@RunWith(RobolectricTestRunner::class)
class TextPiecesTest {
    private fun piecesOf(text: String): List<String> = TextPieces(text).let { pieces -> List(pieces.count) { pieces[it] } }

    private val most = TextPieces.MOST_OF_A_PIECE

    @Test
    fun eachLineIsAPiece() {
        assertEquals(listOf("one", "", "two", "three", "four", "", "five "), piecesOf("one\n\ntwo\r\nthree\rfour\r\r\nfive "))
        assertEquals("The end of the last line starts no other one", listOf("one", "two"), piecesOf("one\ntwo\n"))
        assertEquals(listOf(""), piecesOf("\n"))
        assertEquals(emptyList<String>(), piecesOf(""))
    }

    @Test
    fun aLongLineIsCutBehindASpace() {
        // The most is no multiple of its length.
        val words = "words ".repeat(most)
        val pieces = piecesOf(words)
        assertTrue(pieces.all { it.length <= most && it.endsWith(" ") })
        assertEquals("Nothing is lost", words, pieces.joinToString(""))
    }

    @Test
    fun aLineWithoutSpacesIsCutButNeverWithinACharacter() {
        val line = "a" + "\uD83D\uDE00".repeat(most)
        val pieces = piecesOf(line)
        assertEquals(3, pieces.size)
        assertTrue(pieces.all { it.length <= most && !it.first().isLowSurrogate() && !it.last().isHighSurrogate() })
        assertEquals(line, pieces.joinToString(""))
    }

    @Test
    fun aLineOfJustTheMostIsNotCut() {
        val line = "a".repeat(most)
        for (end in listOf("\n", "\r\n", "\r")) assertEquals(listOf(line, "b"), piecesOf(line + end + "b"))
        assertEquals(listOf(line), piecesOf(line))
        assertEquals(listOf(line, "a"), piecesOf(line + "a"))
    }

    /** As a table that is pasted from a spreadsheet. Android's own tab can be a pixel wide. */
    @Test
    fun aTabIsFourSpaces() {
        assertEquals(listOf("Year    Price", "    2026    12", "    "), piecesOf("Year\tPrice\n\t2026\t12\n\t"))
    }

    @Test
    fun eachLineGoesInTheDirectionOfItsFirstLetter() {
        val text = "one\n12.50 (שלום) two\r\n\n- مرحبا 15\r\"name\": \"שלום\"\n12:30\n"
        val pieces = TextPieces(text)
        assertEquals(listOf(false, true, false, true, false, false), List(pieces.count, pieces::isRightToLeft))
    }

    /** Else a part that begins with an English name or a number would turn around in the middle of the line. */
    @Test
    fun aPartOfALongLineGoesAsItsLineBegan() {
        val pieces = TextPieces("one\n" + "שלום ".repeat(300) + "a".repeat(2_000) + "\n" + "two ".repeat(300) + "שלום ".repeat(300))
        assertEquals("a", pieces[3].take(1))
        assertEquals("ש", pieces[pieces.count - 1].take(1))
        val isRightToLeft = List(pieces.count, pieces::isRightToLeft)
        assertEquals(listOf(false, true, true, true, true), isRightToLeft.take(5))
        assertEquals(listOf(false, false, false), isRightToLeft.takeLast(3))
    }

    @Test
    fun aDroppedTextIsEmpty() {
        val pieces = TextPieces("שלום\ntwo")
        pieces.drop()
        assertFalse(pieces.isRightToLeft(0))
        assertEquals("A row that is still drawn asks for what it had", listOf("", ""), List(pieces.count) { pieces[it] })
    }
}
