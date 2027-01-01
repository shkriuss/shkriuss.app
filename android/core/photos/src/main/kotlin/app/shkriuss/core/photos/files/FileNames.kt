package app.shkriuss.core.photos.files

import app.shkriuss.core.data.RecordTimes
import java.util.Locale

/**
 * The text of a name that an app of large files stores: of a file, a folder
 * or an album. What counts as a space is a list of its own here: Android's
 * own answer is not the same in each of its versions, and a name that one
 * phone stores must be one that every other restores.
 */
object NameText {
    /** [typed] on one line: each line break and each control character is a space. */
    fun oneLine(typed: String): String = typed.replace(BREAK_OR_CONTROL, " ")

    /** [typed] as it is stored: on one line, without the spaces at both ends. */
    fun toStore(typed: String): String = oneLine(typed).trim { it in SPACES }

    /** What two names have in common that are the same: they are equal after lower-casing by Unicode's rules. */
    fun keyOf(name: String): String = name.lowercase(Locale.ROOT)

    /** The length of [name] in code points, which is what a user sees as characters. */
    fun lengthOf(name: String): Int = name.codePointCount(0, name.length)

    /** The first [count] code points of [name]: no emoji is cut in half. */
    fun start(name: String, count: Int): String = if (lengthOf(name) <= count) name else name.substring(0, name.offsetByCodePoints(0, count))

    /** `\r\n` is one line break. The last two are Unicode's own line breaks. */
    private val BREAK_OR_CONTROL = Regex("\\r\\n|[\\p{Cc}\\u2028\\u2029]")

    /** Unicode's space separators. */
    private val SPACES = (listOf('\u0020', '\u00A0', '\u1680', '\u202F', '\u205F', '\u3000') + ('\u2000'..'\u200A')).toSet()
}

/** Why a name of a file is refused ([FileNames.problemOf]). The app gives the words. */
enum class FileNameProblem {
    /** Nothing is left of it but spaces. */
    EMPTY,

    /** It has more than [FileNames.MOST] characters. */
    TOO_LONG,

    /** It holds "/", which no storage app can write. */
    SLASH,

    /** It is `.` or `..`, which stand for folders. */
    DOTS,
}

/** The names of files that an app of large files stores ("Adding files" and "Naming" in docs/apps/drive/spec.md). */
object FileNames {
    /** The most characters of a name, in code points. */
    const val MOST: Int = 255

    /** Why [typed] cannot be stored, or null if it can. */
    fun problemOf(typed: String): FileNameProblem? {
        val name = NameText.toStore(typed)
        return when {
            name.isEmpty() -> FileNameProblem.EMPTY
            '/' in name -> FileNameProblem.SLASH
            NameText.lengthOf(name) > MOST -> FileNameProblem.TOO_LONG
            name == "." || name == ".." -> FileNameProblem.DOTS
            else -> null
        }
    }

    /** True if [name] is one that the app stores: also of a record that a restore brings. */
    fun allows(name: String): Boolean = NameText.toStore(name) == name && problemOf(name) == null

    /** The name of a picked file, from what its provider [said], or [otherwise] if that gives none. */
    fun ofPicked(said: String?, otherwise: String): String {
        val name = NameText.toStore(NameText.start(NameText.oneLine(said.orEmpty()).replace('/', '_'), MOST))
        return if (name.isEmpty() || name == "." || name == "..") otherwise else name
    }

    /**
     * Where the ending of the file name [name] starts, with its dot, or its
     * length if it has none. A name that starts with its only dot has none.
     */
    fun endingOf(name: String): Int = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
}

/** The type of a file, such as `application/pdf`, that an app of large files stores ("Adding files", point 5, in docs/apps/drive/spec.md). */
object FileTypes {
    /** The type of a file of which nothing better is known. */
    const val ANY: String = "application/octet-stream"

    /** True if [type] is one that the app stores: also of a record that a restore brings. */
    fun allows(type: String): Boolean = type.length in LENGTHS && TYPE.matches(type)

    /**
     * The type of a picked file: what its provider [said], or if that is no
     * type or says nothing, the one that [ofEnding] has for the ending of
     * its [name], without the dot. Android's own list, `MimeTypeMap`, is in
     * lower case.
     */
    fun ofPicked(said: String?, name: String, ofEnding: (ending: String) -> String?): String {
        said?.lowercase(Locale.ROOT)?.takeIf { allows(it) && it != ANY }?.let { return it }
        val ending = name.substring(FileNames.endingOf(name)).removePrefix(".").lowercase(Locale.ROOT)
        return ending.ifEmpty { null }?.let(ofEnding)?.lowercase(Locale.ROOT)?.takeIf(::allows) ?: ANY
    }

    private val LENGTHS = 3..127
    private val TYPE = Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")
}

/** When the original last changed, in milliseconds since 1970 UTC, if its provider gave a time that a record can hold. 0 is what many providers say when they do not know. */
val PickedFacts.changedAt: Long? get() = modifiedAt?.takeIf { it > 0 && RecordTimes.allows(it) }
