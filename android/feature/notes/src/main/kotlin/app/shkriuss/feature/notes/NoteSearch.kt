package app.shkriuss.feature.notes

import java.util.Locale

/**
 * Search, as you type (docs/apps/notes/spec.md, "Search"). A note matches
 * when its title, its text or the name of one of its shown files holds
 * what was typed. Case is ignored: both sides are lower-cased by Unicode's
 * rules, the final sigma too, and a match keeps its place in the text.
 * Nothing else is folded: "e" does not match "é". Marks are text. There is
 * no index, and nothing of a search is stored.
 *
 * A match keeps no list of places: a list of 5,000 rows, each with a
 * match at every character, would not fit the app's memory. The places
 * in bold are worked out for a row on screen ([boldIn]).
 */
object NoteSearch {
    /** How [note], with the names of its shown [fileNames], matches [query], or null if it does not. An empty query matches nothing here. */
    fun match(note: Note, fileNames: List<String>, query: String): SearchMatch? = inNote(note, query) ?: inFileNames(fileNames, query)

    /** How the title or the text of [note] matches [query], or null if neither does. Its line is the whole line, as stored. */
    fun inNote(note: Note, query: String): SearchMatch? {
        if (query.isEmpty()) return null
        val wanted = wanted(query)
        val inTitle = firstPlaceIn(note.title, wanted) >= 0
        val line = matchingLine(note.body, wanted)
        return if (!inTitle && line == null) null else SearchMatch(inTitle, line, fileName = null)
    }

    /**
     * The match of a note whose title and text do not hold [query]: the
     * first of the names of its shown files, [fileNames], that does, or
     * null if none does.
     */
    fun inFileNames(fileNames: List<String>, query: String): SearchMatch? {
        if (query.isEmpty()) return null
        val wanted = wanted(query)
        val file = fileNames.firstOrNull { firstPlaceIn(it, wanted) >= 0 } ?: return null
        return SearchMatch(inTitle = false, line = null, fileName = file)
    }

    /**
     * [query] as a search looks for it: with each line break as a note's
     * text keeps it, so a pasted `\r\n` is a `\n` ([NoteText.body]), and
     * lower-cased. Nothing else changes: a note's text holds no other
     * control character, so a search with one matches no text. Two
     * searches that differ only in case look for the same.
     */
    fun wanted(query: String): String = Lowered(lineBreaksAsText(query)).text

    /** [query] with `\r\n`, `\r` and the line and paragraph separators as `\n`, as [NoteText.body] keeps them. */
    private fun lineBreaksAsText(query: String): String =
        query.replace("\r\n", "\n").replace('\r', '\n').replace('\u2028', '\n').replace('\u2029', '\n')

    /**
     * [line] as a row shows it under the title, in two lines at most: as
     * it is when its first match is near its start, or else from the
     * start of a word a little before that match, with "…" before it, so the match stays in
     * sight. The places of the matches move with the text.
     */
    fun shownLine(line: MatchedLine): MatchedLine {
        val first = line.first
        if (first <= NEAR_START) return line
        var start = first - BEFORE_MATCH
        // From the next word, if one starts in the line before the match, and never in the middle of a character.
        // A pasted search can start with a line break: its match starts at the end of the line, where no word starts.
        val space = line.line.indexOf(' ', start)
        if (space in start until first && space + 1 < line.line.length) start = space + 1
        if (Character.isLowSurrogate(line.line[start])) start++
        val shift = ELLIPSIS.length - start
        return MatchedLine(ELLIPSIS + line.line.substring(start), first + shift, line.runsOn?.plus(shift))
    }

    /**
     * [line], a whole line of a note that matches [query], as a row keeps
     * it: as it shows ([shownLine]), and no more than
     * [NoteLimits.MOST_ROW_TEXT] characters of that, as a text of its own.
     * A row shows two lines, which nearly always hold far fewer. A match
     * that starts in that part and runs on past it is kept as
     * [MatchedLine.runsOn], so it is in bold to the end. The capital sigmas
     * that the whole line lower-cases otherwise than the kept part are kept
     * as [MatchedLine.otherSigmas].
     */
    fun rowLine(line: MatchedLine, query: String): MatchedLine {
        val shown = shownLine(line)
        val kept = NoteText.first(shown.line, NoteLimits.MOST_ROW_TEXT)
        // [shownLine] moves the text by [shift], and puts "…" before a line it cuts.
        val shift = shown.first - line.first
        val keptFrom = if (shift == 0) 0 else ELLIPSIS.length
        // Looked for in the whole of [line], where the kept part ends in it, and then moved with the text.
        val runsOn = when {
            kept.length == shown.line.length -> shown.runsOn
            else -> shown.runsOn ?: matchAcross(line.line, wanted(query), line.first, kept.length - shift)?.plus(shift)
        }
        return MatchedLine(kept, shown.first, runsOn, otherSigmas(line.line, kept, keptFrom, keptFrom - shift))
    }

    /**
     * The places in bold of [line], a line as a row keeps it, for the
     * search [query]: each match from its first on, and the match that
     * runs on past its end, to that end. Each letter is lower-cased as it
     * is in the whole line of the note: with the sigmas of
     * [MatchedLine.otherSigmas].
     */
    fun boldIn(line: MatchedLine, query: String): List<IntRange> {
        val wanted = wanted(query)
        if (wanted.isEmpty()) return emptyList()
        val runsOn = line.runsOn
        val whole = placesIn(Lowered(line.line, line.otherSigmas), wanted, line.first).filter { runsOn == null || it.first < runsOn }
        return if (runsOn == null || runsOn >= line.line.length) whole else whole + listOf(runsOn..line.line.lastIndex)
    }

    /** The places in bold of [text], a title or the name of a file, for the search [query]: every match. */
    fun boldIn(text: String, query: String): List<IntRange> = if (query.isEmpty()) emptyList() else rangesIn(text, wanted(query))

    /** A match that starts this far into a line, or nearer, shows without cutting the line. */
    private const val NEAR_START = 24

    /** How far before its first match a cut line starts, before it moves on to a word. */
    private const val BEFORE_MATCH = 12

    private const val ELLIPSIS = "…"

    /** The one letter whose lower case looks at the letters around it: σ, or ς at the end of a word. */
    private const val CAPITAL_SIGMA = '\u03a3'

    /**
     * Every place where [wanted], lower-cased, stands in [text], from the
     * place [from] on, each as a range of [text]. They do not overlap.
     *
     * Most texts do not hold what was typed. So it first lower-cases
     * [text] once and looks: only a text that holds [wanted] pays for the
     * places ([placesIn]), which cost about ten times as much. A search
     * asks the same cheap question of every line of every note
     * ([firstPlaceIn]).
     */
    fun rangesIn(text: String, wanted: String, from: Int = 0): List<IntRange> {
        if (wanted.isEmpty() || !text.lowercase(Locale.ROOT).contains(wanted)) return emptyList()
        return placesIn(text, wanted, from)
    }

    /** What [rangesIn] gives for a [wanted] that is not empty, worked out for any [text]: the places of every character are kept ([Lowered]). */
    internal fun placesIn(text: String, wanted: String, from: Int = 0): List<IntRange> = placesIn(Lowered(text), wanted, from)

    private fun placesIn(lowered: Lowered, wanted: String, from: Int): List<IntRange> = buildList {
        var at = lowered.text.indexOf(wanted, lowered.loweredIndex(from))
        while (at >= 0) {
            add(lowered.originalIndex(at)..lowered.originalEnd(at + wanted.length - 1) - 1)
            at = lowered.text.indexOf(wanted, at + wanted.length)
        }
    }

    /**
     * Where the first match of [wanted] in [text] starts, or -1 if there is
     * none: the first of [rangesIn], at the price of its cheap question
     * when there is none.
     */
    internal fun firstPlaceIn(text: String, wanted: String): Int {
        if (wanted.isEmpty() || !text.lowercase(Locale.ROOT).contains(wanted)) return -1
        val lowered = Lowered(text)
        val at = lowered.text.indexOf(wanted)
        return if (at < 0) -1 else lowered.originalIndex(at)
    }

    /**
     * The line of [body] where the first match of [wanted] starts, as
     * stored, or null. A search with a line break, pasted, is looked for
     * in the whole text: its match runs on past the end of that line.
     */
    private fun matchingLine(body: String, wanted: String): MatchedLine? {
        if ('\n' in wanted) {
            val at = firstPlaceIn(body, wanted)
            if (at < 0) return null
            val start = body.lastIndexOf('\n', at - 1) + 1
            val end = body.indexOf('\n', at).let { if (it < 0) body.length else it }
            return MatchedLine(body.substring(start, end), at - start, at - start)
        }
        NoteFormatting.forEachLine(body) { _, line ->
            val first = firstPlaceIn(line, wanted)
            if (first >= 0) return MatchedLine(line, first)
        }
        return null
    }

    /**
     * Where the match of [wanted] in [text] that starts before [cut] and
     * ends after it starts, or null if there is none. The matches are
     * looked for from [from], where the first match starts, in the whole
     * of [text], so each letter is lower-cased as it is there.
     */
    private fun matchAcross(text: String, wanted: String, from: Int, cut: Int): Int? {
        val lowered = Lowered(text)
        var at = lowered.text.indexOf(wanted, lowered.loweredIndex(from))
        while (at >= 0) {
            val start = lowered.originalIndex(at)
            if (start >= cut) return null
            if (lowered.originalEnd(at + wanted.length - 1) > cut) return start
            at = lowered.text.indexOf(wanted, at + wanted.length)
        }
        return null
    }

    /**
     * The places in [kept] of the capital sigmas that [whole] lower-cases
     * otherwise than [kept] alone. [kept] holds, from [keptFrom] on, the
     * part of [whole] from [wholeFrom] on. Each code point is lower-cased
     * to as many characters whatever the letters around it, so the two
     * lower-cased texts are compared character by character.
     */
    private fun otherSigmas(whole: String, kept: String, keptFrom: Int, wholeFrom: Int): List<Int> {
        if (CAPITAL_SIGMA !in kept || (keptFrom == 0 && kept.length == whole.length)) return emptyList()
        val alone = Lowered(kept)
        val inWhole = Lowered(whole)
        var at = alone.loweredIndex(keptFrom)
        var there = inWhole.loweredIndex(wholeFrom)
        return buildList {
            while (at < alone.text.length) {
                val place = alone.originalIndex(at)
                if (kept[place] == CAPITAL_SIGMA && alone.text[at] != inWhole.text[there]) add(place)
                at++
                there++
            }
        }
    }

    /**
     * [original] lower-cased by Unicode's rules, as `String.lowercase`
     * does, with the place of each of its characters in [original].
     * Lower-casing a code point can change how many characters it takes,
     * so the places come from each code point lower-cased on its own. The
     * one rule that looks at the letters around, the final sigma, changes
     * a letter but never a length, so the places still fit the whole text
     * lower-cased.
     *
     * The capital sigmas at [otherSigmas] are lower-cased to the other
     * small sigma: as they are in a longer text that [original] is a part of.
     */
    private class Lowered(original: String, otherSigmas: List<Int> = emptyList()) {
        val text: String
        private val starts: IntArray
        private val ends: IntArray

        init {
            val oneByOne = StringBuilder(original.length)
            val from = IntArray(original.length * 3 + 1)
            val to = IntArray(original.length * 3 + 1)
            var index = 0
            while (index < original.length) {
                val size = Character.charCount(original.codePointAt(index))
                val lower = original.substring(index, index + size).lowercase(Locale.ROOT)
                repeat(lower.length) {
                    from[oneByOne.length + it] = index
                    to[oneByOne.length + it] = index + size
                }
                oneByOne.append(lower)
                index += size
            }
            from[oneByOne.length] = original.length
            val whole = original.lowercase(Locale.ROOT)
            val lowered = (if (whole.length == oneByOne.length) whole else oneByOne.toString()).toCharArray()
            for (place in otherSigmas) {
                val at = (0 until lowered.size).first { from[it] == place }
                lowered[at] = if (lowered[at] == SMALL_SIGMA) FINAL_SIGMA else SMALL_SIGMA
            }
            text = String(lowered)
            starts = from
            ends = to
        }

        private companion object {
            const val SMALL_SIGMA = '\u03c3'
            const val FINAL_SIGMA = '\u03c2'
        }

        /** Where the code point that gave the character at [loweredIndex] starts in the original text. */
        fun originalIndex(loweredIndex: Int): Int = starts[loweredIndex]

        /** Where the code point that gave the character at [loweredIndex] ends in the original text, not included. */
        fun originalEnd(loweredIndex: Int): Int = ends[loweredIndex]

        /** Where the character at [originalIndex] of the original text starts in [text]: the first character that came from it or from a later one. */
        fun loweredIndex(originalIndex: Int): Int {
            var index = 0
            while (index < text.length && starts[index] < originalIndex) index++
            return index
        }
    }
}

/**
 * A line of the text that matches a search: [line], where its first
 * match starts, [first], and where a match that runs on past the end of
 * [line] starts, [runsOn], or null. Such a match holds a line break, or
 * goes on past the part of a line that a row keeps ([NoteSearch.rowLine]).
 *
 * [otherSigmas] are the places of the capital sigmas that the whole line
 * lower-cases otherwise than [line] alone: a row keeps part of a line,
 * and a final sigma looks at the letters around it. Nearly always there
 * are none.
 */
data class MatchedLine(val line: String, val first: Int, val runsOn: Int? = null, val otherSigmas: List<Int> = emptyList())

/**
 * How a note matches a search. The row shows [line] under the title when
 * the text matches, or "File: ticket.jpg" for a match in [fileName] only.
 * A match in the title only shows the row as in the list. Each match is in
 * bold ([NoteSearch.boldIn]).
 */
data class SearchMatch(
    /** True if the stored title holds the search. */
    val inTitle: Boolean,
    /** The line of the text where the first match starts, or null. */
    val line: MatchedLine?,
    /** The name of the first file that matches, when neither the title nor the text does. */
    val fileName: String?,
)
