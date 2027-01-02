package app.shkriuss.feature.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rows of a text. */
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
        val words = "word ".repeat(most)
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

    @Test
    fun aDroppedTextIsEmpty() {
        val pieces = TextPieces("one\ntwo")
        pieces.drop()
        assertEquals("A row that is still drawn asks for what it had", listOf("", ""), List(pieces.count) { pieces[it] })
    }
}
