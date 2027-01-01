package app.shkriuss.core.photos.files

import app.shkriuss.core.data.RecordTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The names and types that an app stores of picked files ("Adding files", points 4 to 6, and "Naming" in docs/apps/drive/spec.md). */
class FileNamesTest {
    @Test
    fun aNameIsStoredOnOneLineWithoutSpacesAtItsEnds() {
        assertEquals("a b  c", NameText.toStore("\u00A0 a\r\nb\n\tc\u3000"))
        assertEquals("a b c d", NameText.toStore("a\u0000b\u2028c\u0085d\u007F"))
        assertEquals("The spaces stay while it is typed", " a  b ", NameText.oneLine("\na\t b "))
        // What is no space to Android 15, and what is one to Android 17 only, is none here.
        assertEquals("\u200Ba\u180E", NameText.toStore("\u200Ba\u180E"))
        assertEquals("", NameText.toStore("\u2000\u200A \u202F\u205F\u1680"))
    }

    @Test
    fun aCharacterIsACodePoint() {
        assertEquals(3, NameText.lengthOf("🚲a🚲"))
        assertEquals("🚲a", NameText.start("🚲a🚲", 2))
        assertEquals("🚲a🚲", NameText.start("🚲a🚲", 3))
    }

    @Test
    fun twoNamesAreTheSameWithoutTheirCapitals() {
        assertEquals(NameText.keyOf("TRIP Ä.PDF"), NameText.keyOf("trip ä.pdf"))
        assertFalse(NameText.keyOf("e") == NameText.keyOf("é"))
    }

    @Test
    fun whatIsNoNameIsSaid() {
        assertEquals(FileNameProblem.EMPTY, FileNames.problemOf(" \n "))
        assertEquals(FileNameProblem.SLASH, FileNames.problemOf("a/b"))
        assertEquals(FileNameProblem.DOTS, FileNames.problemOf(" . "))
        assertEquals(FileNameProblem.DOTS, FileNames.problemOf(".."))
        // 255 characters, of two chars each.
        assertNull(FileNames.problemOf("🚲".repeat(255)))
        assertEquals(FileNameProblem.TOO_LONG, FileNames.problemOf("🚲".repeat(256)))
        listOf("...", ".hidden", "a\\b", "x", " spaces go ").forEach { assertNull(it, FileNames.problemOf(it)) }
    }

    @Test
    fun aStoredNameIsExactlyOneThatTheAppWrites() {
        listOf("ticket.jpg", "a b", "🚲".repeat(255), "...").forEach { assertTrue(it, FileNames.allows(it)) }
        listOf("", " a", "a ", "a\nb", "a/b", ".", "..", "a".repeat(256), "a\u0000").forEach { assertFalse(it, FileNames.allows(it)) }
    }

    @Test
    fun theProvidersNameBecomesOneThatCanBeStored() {
        fun nameOf(said: String?) = FileNames.ofPicked(said, otherwise = "File").also { assertTrue(it, FileNames.allows(it)) }
        assertEquals("ticket.jpg", nameOf("ticket.jpg"))
        assertEquals(".._a_b c.pdf", nameOf(" ../a/b\nc.pdf "))
        listOf(null, "", "  ", ".", " .. ", "\n").forEach { assertEquals("File", nameOf(it)) }
        assertEquals("_", nameOf("/"))
        assertEquals("🚲".repeat(255), nameOf("🚲".repeat(300)))
        // Cut first, and the space that is then at the end goes.
        assertEquals("a".repeat(254), nameOf("a".repeat(254) + " b.pdf"))
    }

    @Test
    fun theEndingStartsAtTheLastDot() {
        val endings = mapOf("a.pdf" to ".pdf", "archive.tar.gz" to ".gz", ".hidden" to "", "notes" to "", "a." to ".", "" to "")
        assertEquals(endings, endings.mapValues { (name, _) -> name.substring(FileNames.endingOf(name)) })
    }

    @Test
    fun theTypeComesFromTheProviderAndElseFromTheEnding() {
        val known = mapOf("pdf" to "application/pdf", "odd" to "not a type", "heic" to "Image/HEIC")
        fun typeOf(said: String?, name: String) = FileTypes.ofPicked(said, name, known::get).also { assertTrue(it, FileTypes.allows(it)) }
        assertEquals("image/jpeg", typeOf("Image/JPEG", "ticket.pdf"))
        assertEquals("a/" + "b".repeat(125), typeOf("a/" + "b".repeat(125), "ticket.pdf"))
        listOf(null, "", "application/octet-stream", "pdf", "a/b/c", "image/*", "text/plain; charset=utf-8", "a/" + "b".repeat(126)).forEach {
            assertEquals("$it", "application/pdf", typeOf(it, "ticket.PDF"))
        }
        assertEquals("image/heic", typeOf(null, "a.heic"))
        listOf("ticket", "ticket.", ".pdf", "ticket.none", "ticket.odd").forEach { assertEquals(it, FileTypes.ANY, typeOf(null, it)) }
        listOf("", "a/", "/b", "A/b", "image/png ").forEach { assertFalse(it, FileTypes.allows(it)) }
    }

    @Test
    fun aTimeThatNoRecordHoldsIsNone() {
        val times = mapOf(1L to 1L, RecordTimes.LAST_MILLIS to RecordTimes.LAST_MILLIS, 0L to null, -1L to null, RecordTimes.LAST_MILLIS + 1 to null)
        assertEquals(times, times.mapValues { PickedFacts(modifiedAt = it.key).changedAt })
        assertNull(PickedFacts().changedAt)
    }
}
