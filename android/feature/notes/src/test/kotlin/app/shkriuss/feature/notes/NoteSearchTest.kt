package app.shkriuss.feature.notes

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search, the order of the list and what a row shows (docs/apps/notes/spec.md, "Notes" and "Search"). */
class NoteSearchTest {
    private fun note(
        title: String = "Trip",
        body: String = "",
        pinned: Boolean = false,
        lastChange: Long = 1_000,
        createdAt: Long = 1_000,
        id: String = "a",
    ) = Note(id, title, body, pinned, createdAt, lastChange, 1)

    @Test
    fun caseIsIgnoredAndNothingElseIsFolded() {
        val trip = note(title = "Trip to TBILISI")

        assertEquals(true, NoteSearch.match(trip, emptyList(), "tbilisi")?.inTitle)
        assertEquals(listOf(8..14), NoteSearch.boldIn(trip.title, "tbilisi"))
        assertEquals(listOf(0..3), NoteSearch.boldIn(trip.title, "TRIP"))
        assertNull("e does not match é", NoteSearch.match(note(title = "Café"), emptyList(), "cafe"))
        assertEquals(listOf(0..3), NoteSearch.boldIn("Café", "CAFÉ"))
        assertEquals("Marks are text", listOf(2..3), NoteSearch.boldIn("a ** b", "**"))
        assertEquals("A search that differs only in case looks for the same", NoteSearch.wanted("trip"), NoteSearch.wanted("TrIp"))
    }

    @Test
    fun aMatchInTheTextShowsTheFirstLineThatMatchesAsStored() {
        val match = checkNotNull(NoteSearch.match(note(body = "# Trip\n- [ ] Pay the **rent**\n- [ ] rent again"), emptyList(), "rent"))

        assertEquals(MatchedLine("- [ ] Pay the **rent**", 16), match.line)
        assertEquals(listOf(16..19), NoteSearch.boldIn(checkNotNull(match.line), "rent"))
        assertEquals(false, match.inTitle)
        assertNull(match.fileName)
    }

    @Test
    fun aMatchInAFileNameOnlyNamesTheFile() {
        val match = NoteSearch.match(note(title = "Trip"), listOf("passport.pdf", "ticket.jpg"), "TICKET")

        assertEquals("ticket.jpg", match?.fileName)
        assertEquals("The match in the name is in bold", listOf(0..5), NoteSearch.boldIn("ticket.jpg", "TICKET"))
        assertNull(match?.line)
        assertNull("A title that matches shows the row as in the list", NoteSearch.match(note(title = "ticket"), listOf("ticket.jpg"), "ticket")?.fileName)
    }

    @Test
    fun aMatchFarIntoALongLineShowsFromTheNextWordALittleBeforeIt() {
        val line = "Bread, milk and eggs for the week, and something for dinner on Friday when the guests come"
        val match = checkNotNull(NoteSearch.match(note(body = line), emptyList(), "guests")?.line)

        val shown = NoteSearch.shownLine(match)

        assertEquals("…when the guests come", shown.line)
        assertEquals("guests", shown.line.substring(NoteSearch.boldIn(shown, "guests").single()))
    }

    @Test
    fun aMatchNearTheStartShowsTheLineAsItIs() {
        val match = checkNotNull(NoteSearch.match(note(body = "Bread, milk and eggs"), emptyList(), "milk")?.line)

        assertEquals(match, NoteSearch.shownLine(match))
    }

    @Test
    fun aNoteThatDoesNotMatchIsLeftOutAndEveryMatchInALineIsFound() {
        assertNull(NoteSearch.match(note(title = "Trip", body = "Passport"), listOf("ticket.jpg"), "rent"))
        assertEquals(listOf(0..1, 3..4), NoteSearch.rangesIn("ab ab", "ab"))
    }

    @Test
    fun aMatchKeepsItsPlaceWhenLowerCasingChangesTheLength() {
        // U+0130, a capital I with a dot, is one character; its lower case by Unicode's rules is two, "i" and a dot above.
        val text = "\u0130stanbul trip"

        assertEquals(listOf(9..12), NoteSearch.rangesIn(text, "trip"))
        assertEquals(true, NoteSearch.match(note(title = text), emptyList(), "\u0130STANBUL")?.inTitle)
        assertEquals(listOf(0..7), NoteSearch.boldIn(text, "\u0130STANBUL"))
        assertEquals("A match inside the two characters of one takes the whole of it", listOf(0..0), NoteSearch.rangesIn("\u0130", "i"))
        // A match that starts at the dot above, the second of the two, takes U+0130 and the letter after it.
        val dotted = checkNotNull(NoteSearch.match(note(body = "\u0130x"), emptyList(), "\u0307x")?.line)
        assertEquals(listOf(0..1), NoteSearch.boldIn(dotted, "\u0307x"))
    }

    @Test
    fun theFinalSigmaIsLowerCasedByUnicodesRules() {
        // "ΟΣ" lower-cased by Unicode's rules is "ος", with the final sigma, not "οσ".
        val greek = note(title = "\u039f\u03a3 \u03a4\u0391")

        assertEquals(true, NoteSearch.match(greek, emptyList(), "\u03bf\u03c2")?.inTitle)
        assertEquals(listOf(0..1), NoteSearch.boldIn(greek.title, "\u03bf\u03c2"))
        assertEquals(listOf(0..1), NoteSearch.boldIn(greek.title, "\u039f\u03a3"))
        assertEquals(listOf(0..4), NoteSearch.boldIn(greek.title, "\u03bf\u03c2 \u03c4\u03b1"))
        // In a line of the text too, the letter before the sigma counts where its bold is worked out.
        val line = checkNotNull(NoteSearch.match(note(body = "A\u03a3"), emptyList(), "\u03c2")?.line)
        assertEquals(listOf(1..1), NoteSearch.boldIn(line, "\u03c2"))
        // And where a match that runs on past the 1,000 kept characters is looked for.
        val long = "\u03c2 " + "b".repeat(999)
        val kept = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = "A\u03a3 " + "b".repeat(1_000)), emptyList(), long)?.line), long)
        assertEquals(listOf(1..999), NoteSearch.boldIn(kept, long))
        // A row that shows a line from a little before its match can leave out the letter before the sigma: the match is in bold all the same.
        val marks = "A" + "\u0301".repeat(30) + "\u03a3"
        val cut = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = marks), emptyList(), "\u03c2")?.line), "\u03c2")
        assertEquals("…" + "\u0301".repeat(12) + "\u03a3", cut.line)
        assertEquals(listOf(13..13), NoteSearch.boldIn(cut, "\u03c2"))
        // And a match from that sigma that runs on past the 1,000 kept characters is kept as one.
        val cutLong = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = "$marks " + "b".repeat(1_000)), emptyList(), long)?.line), long)
        assertEquals(13, cutLong.runsOn)
        assertEquals(listOf(13..999), NoteSearch.boldIn(cutLong, long))
        // At the end of the 1,000 kept characters too. The accents stand over one letter, so the sigma there shows; the "A" after it, which the row leaves out, makes it no final sigma.
        val atTheEnd = "\u03c3" + "\u0301".repeat(998) + "\u03a3A"
        val ending = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = atTheEnd), emptyList(), "\u03c3")?.line), "\u03c3")
        assertEquals(listOf(0..0, 999..999), NoteSearch.boldIn(ending, "\u03c3"))
    }

    @Test
    fun theListIsByLastChangeNewestFirstWithPinnedNotesInASectionOfTheirOwn() {
        val older = note(id = "b", lastChange = 1_000)
        val newer = note(id = "c", lastChange = 2_000)
        val pinned = note(id = "d", lastChange = 500, pinned = true)
        val tieFirst = note(id = "e", lastChange = 1_000, createdAt = 100)
        val tieLast = note(id = "f", lastChange = 1_000, createdAt = 100)

        val sections = NoteOrder.sections(listOf(older, tieLast, pinned, newer, tieFirst))

        assertEquals(listOf(pinned), sections.pinned)
        assertEquals(listOf(newer, tieFirst, tieLast, older), sections.others)
        assertEquals(true, sections.hasHeadings)
        assertEquals(false, NoteOrder.sections(listOf(older)).hasHeadings)
    }

    @Test
    fun theFilesOfANoteAreOldestFirst() {
        val first = NoteFile("b", "n", "a.jpg", "image/jpeg", 1, createdAt = 1_000)
        val second = NoteFile("a", "n", "b.jpg", "image/jpeg", 1, createdAt = 2_000)
        val tie = NoteFile("c", "n", "c.jpg", "image/jpeg", 1, createdAt = 1_000)

        assertEquals(listOf(first, tie, second), listOf(second, tie, first).sortedWith(NoteOrder.FILES))
    }

    @Test
    fun aRowShowsTheTitleOrTheFirstLineOfTheTextAndTheTextWithoutMarks() {
        assertEquals("Trip", NoteRow.title(note(title = "Trip", body = "# Kutaisi")))
        assertEquals("With no title, the first line without its marks", "Kutaisi", NoteRow.title(note(title = "", body = "# **Kutaisi**\nPassport")))
        assertEquals("With neither, the screen shows Empty note", "", NoteRow.title(note(title = "", body = "")))
        assertEquals("Empty lines and lines with only a mark are passed over", "Passport", NoteRow.title(note(title = "", body = "\n  \n- [ ] \n# \n- [ ] Passport\nKeys")))
        assertEquals("Only line marks and spaces: Empty note", "", NoteRow.title(note(title = "", body = "\n- [ ] \n# ")))
        assertEquals("Kutaisi Passport", NoteRow.preview(note(body = "# Kutaisi\n- [ ] Passport")))
    }

    @Test
    fun aRowKeepsTheFirstThousandCharactersOfTheTextAndNeverHalfACharacter() {
        val words = "word ".repeat(20_000)
        assertEquals(100_000, words.length)
        assertEquals(words.take(1_000), NoteRow.preview(note(body = words)))
        assertEquals("With no title, the first line is the title: its first 1,000 characters", "a".repeat(1_000), NoteRow.title(note(title = "", body = "a".repeat(100_000))))
        // 1,001 characters that take two places each: the row keeps 1,000 whole ones.
        assertEquals("😀".repeat(1_000), NoteRow.preview(note(body = "😀".repeat(1_001))))
        assertEquals("A short text is kept whole", "Passport", NoteRow.preview(note(body = "Passport")))
        assertEquals("A title of the note's own is kept whole", "t".repeat(200), NoteRow.title(note(title = "t".repeat(200), body = words)))
    }

    @Test
    fun theLineOfAMatchIsKeptAsTheRowShowsItAndNoLongerThanAThousandCharacters() {
        val line = "a".repeat(50_000) + " rent " + "b".repeat(49_994)
        val match = checkNotNull(NoteSearch.match(note(body = line), emptyList(), "rent"))

        val kept = NoteSearch.rowLine(checkNotNull(match.line), "rent")

        assertEquals(1_000, NoteText.length(kept.line))
        assertEquals("It starts just before the match", "…rent b", kept.line.take(7))
        assertEquals("The match is where its place says", "rent", kept.line.substring(NoteSearch.boldIn(kept, "rent").single()))
        val both = "rent " + "c".repeat(2_000) + " rent"
        val first = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = both), emptyList(), "rent")?.line), "rent")
        assertEquals("A match past the part that is kept is not marked", listOf(0..3), NoteSearch.boldIn(first, "rent"))
        val short = MatchedLine("Pay the rent", 8)
        assertEquals("A short line stays as it is", short, NoteSearch.rowLine(short, "rent"))
    }

    @Test
    fun aMatchThatRunsOnPastTheThousandKeptCharactersIsInBoldToTheirEnd() {
        val letters = "a".repeat(1_001)
        fun keptFor(body: String, query: String) = NoteSearch.rowLine(checkNotNull(NoteSearch.match(note(body = body), emptyList(), query)?.line), query)

        val whole = keptFor(letters, letters)
        assertEquals("a".repeat(1_000), whole.line)
        assertEquals("The whole text pasted: all that is kept is in bold", listOf(0..999), NoteSearch.boldIn(whole, letters))
        // The second "rent" starts at 998 and ends at 1,001: two of its letters are kept.
        val second = keptFor("rent " + "c".repeat(992) + " rent", "RENT")
        assertEquals(listOf(0..3, 998..999), NoteSearch.boldIn(second, "RENT"))
        // Lower-casing makes each U+0130 two characters: the places are still those of the line.
        val turkish = keptFor("\u0130stanbul " + "a".repeat(989) + "\u0130stanbul", "\u0130stanbul")
        assertEquals(listOf(0..7, 998..999), NoteSearch.boldIn(turkish, "\u0130stanbul"))
        val ending = keptFor("rent " + "c".repeat(990) + " rent", "rent")
        assertEquals("A match that ends where the kept part ends is whole", listOf(0..3, 996..999), NoteSearch.boldIn(ending, "rent"))
        assertNull(ending.runsOn)
    }

    @Test
    fun aPastedSearchOfTwoLinesFindsTheTextThatHoldsThemAndShowsTheLineWhereItStarts() {
        val trip = note(title = "Trip", body = "# Plan\nPay the alpha\nbeta and gamma")

        val line = checkNotNull(NoteSearch.match(trip, emptyList(), "ALPHA\nBeta")?.line)

        assertEquals(MatchedLine("Pay the alpha", 8, 8), line)
        assertEquals("In bold from the match to the end of its line", listOf(8..12), NoteSearch.boldIn(line, "ALPHA\nBeta"))
        for (pasted in listOf("ALPHA\r\nBeta", "ALPHA\rBeta", "ALPHA\u2028Beta", "ALPHA\u2029Beta")) {
            assertEquals("A line break counts as the text keeps it", line, NoteSearch.match(trip, emptyList(), pasted)?.line)
            assertEquals(listOf(8..12), NoteSearch.boldIn(line, pasted))
        }
        assertNull("Each line must hold its part", NoteSearch.match(trip, emptyList(), "alpha\ngamma"))
        assertNull("Only a line break counts as a text keeps it: no text holds another control character", NoteSearch.match(note(body = "abcd"), emptyList(), "ab\u0000cd"))
        assertNull("A title has one line", NoteSearch.match(note(title = "Trip", body = "Trip"), emptyList(), "trip\ntrip"))
        val far = checkNotNull(NoteSearch.match(note(body = "x".repeat(40) + " the alpha\nbeta"), emptyList(), "alpha\nbeta")?.line)
        val shown = NoteSearch.rowLine(far, "alpha\nbeta")
        assertEquals("…the alpha", shown.line)
        assertEquals("It moves with the text", listOf(5..9), NoteSearch.boldIn(shown, "alpha\nbeta"))
        val atTheEnd = checkNotNull(NoteSearch.match(note(body = "Plan\nPay"), emptyList(), "\npay")?.line)
        assertEquals("A search that starts with a line break starts at the end of a line", MatchedLine("Plan", 4, 4), atTheEnd)
        assertEquals(emptyList<IntRange>(), NoteSearch.boldIn(atTheEnd, "\npay"))
        // After a long line that ends in a space, the row starts inside the line, not past its end.
        val spaced = checkNotNull(NoteSearch.match(note(body = "Ask about the reimbursement \nPay the rent"), emptyList(), "\nPay the rent")?.line)
        assertEquals(MatchedLine("Ask about the reimbursement ", 28, 28), spaced)
        val spacedRow = NoteSearch.rowLine(spaced, "\nPay the rent")
        assertEquals(MatchedLine("…imbursement ", 13, 13), spacedRow)
        assertEquals(emptyList<IntRange>(), NoteSearch.boldIn(spacedRow, "\nPay the rent"))
    }

    @Test
    fun aMatchInTheTitleOrTheTextComesBeforeOneInAFileName() {
        val trip = note(title = "Trip", body = "Buy a ticket")
        assertNull(NoteSearch.inNote(trip, "pdf"))
        assertEquals("map.pdf", NoteSearch.inFileNames(listOf("ticket.jpg", "map.pdf"), "PDF")?.fileName)
        assertNull("An empty search matches no file", NoteSearch.inFileNames(listOf("map.pdf"), ""))
        assertEquals(NoteSearch.inNote(trip, "ticket"), NoteSearch.match(trip, listOf("ticket.jpg"), "ticket"))
        assertEquals(NoteSearch.inFileNames(listOf("map.pdf"), "map"), NoteSearch.match(trip, listOf("map.pdf"), "map"))
    }

    /**
     * A search first asks the cheap question, whether the text lower-cased
     * once holds what was typed, and works out the places only then
     * ([NoteSearch.placesIn], and the first of them, [NoteSearch.firstPlaceIn]).
     * The question must never leave a match out.
     */
    private fun assertTheSameWithAndWithoutTheCheapQuestion(text: String, typed: String): Int {
        val wanted = typed.lowercase(Locale.ROOT)
        val places = NoteSearch.placesIn(text, wanted)
        assertEquals("\"$typed\" in \"$text\"", places, NoteSearch.rangesIn(text, wanted))
        assertEquals("The first of \"$typed\" in \"$text\"", places.firstOrNull()?.first ?: -1, NoteSearch.firstPlaceIn(text, wanted))
        return places.size
    }

    @Test
    fun theCheapQuestionOfASearchLeavesNoMatchOut() {
        val texts = listOf(
            "", "Trip", "TRIP trip TrIp", "Café CAFÉ", "İstanbul İ", "i̇", "ΟΣ ΤΑ ΟΣ", "Σ", "aΣ", "Σa",
            "😀 Trip 😀", "ǅ ǆ Ǆ", "STRASSE straße", "a\nb", "  spaces  ", "**bold** *italic*",
        )
        val typed = listOf("trip", "TRIP", "é", "É", "i", "i̇", "̇", "ς", "σ", "ος", "ΟΣ", "😀", "ǆ", "ss", "ß", " ", "**", "\n", "a\nb")

        val found = texts.sumOf { text -> typed.sumOf { assertTheSameWithAndWithoutTheCheapQuestion(text, it) } }

        assertTrue("Matches were found: $found", found > 30)
    }

    @Test
    fun theCheapQuestionOfASearchLeavesNoMatchOutOfTenThousandMadeUpTexts() {
        val random = Random(20261126)
        val pieces = listOf("a", "B", "é", "É", "İ", "i", "̇", "Σ", "σ", "ς", "Ο", " ", "\n", "😀", "ǅ", "ß", "*", "-")
        var found = 0

        repeat(10_000) {
            val text = buildString { repeat(random.nextInt(12)) { append(pieces[random.nextInt(pieces.size)]) } }
            val typed = buildString { repeat(1 + random.nextInt(3)) { append(pieces[random.nextInt(pieces.size)]) } }
            if (assertTheSameWithAndWithoutTheCheapQuestion(text, typed) > 0) found++
        }

        assertTrue("Texts that match and texts that do not were both tried: $found matched", found in 500..9_000)
    }

    @Test
    fun theCheapQuestionOfASearchLeavesOutNoCharacterOfUnicode() {
        var found = 0
        for (codePoint in 0..Character.MAX_CODE_POINT) {
            if (codePoint in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code) continue
            val character = String(Character.toChars(codePoint))
            // Between letters, at the end of a word and after a Greek capital: the final sigma looks at the letters around it.
            found += assertTheSameWithAndWithoutTheCheapQuestion("a${character}a $character Α$character", character)
        }

        assertTrue("Every character was found where it stands: $found places", found >= 3 * (Character.MAX_CODE_POINT - 2_048))
    }
}
