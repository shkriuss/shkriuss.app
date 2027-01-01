package app.shkriuss.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** How a text that an older version stored outside its limits comes back within them (ADR 0061). */
class RepairedTextTest {
    @Test
    fun aTextLosesWhatItsColumnDoesNotHold() {
        assertEquals("chair", RepairedText.of(" chair", MOST, String::trim))
        assertEquals("a b", RepairedText.of("a\nb", MOST) { it.replace('\n', ' ') })
        assertEquals("", RepairedText.of("  ", MOST, String::trim))
    }

    @Test
    fun aTextThatIsTooLongKeepsItsFirstCodePointsAndIsCleanedAgain() {
        assertEquals("1234567890", RepairedText.of("12345678901", MOST, String::trim))
        assertEquals("no space is left at the cut", "123456789", RepairedText.of("123456789 1", MOST, String::trim))
        assertEquals("no emoji is cut in half", "😀".repeat(MOST), RepairedText.of("😀".repeat(MOST + 1), MOST, String::trim))
    }

    @Test
    fun aNameIsNeverEmpty() {
        assertEquals("?", RepairedText.ofName("", MOST, String::trim))
        assertEquals("?", RepairedText.ofName("\u2003", MOST, String::trim))
        assertEquals("chair", RepairedText.ofName(" chair", MOST, String::trim))
    }

    private companion object {
        const val MOST = 10
    }
}
