package app.shkriuss.feature.drive

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity
import java.util.Locale

/** What a record names for the first level, in place of the `id` of a folder. */
const val FIRST_LEVEL: String = ""

/** The limits of Drive (docs/apps/drive/spec.md, "Limits, defaults and units"). A restore can bring more files, folders and levels. */
object DriveLimits {
    /** The largest file, in bytes: 4 GB. */
    const val MOST_BYTES: Long = 4_000_000_000L

    /** The bytes of the phone that Drive leaves free: 500 MB. */
    const val KEEP_FREE_BYTES: Long = 500_000_000L

    /** The most files, with those in the trash. */
    const val MOST_FILES: Int = 50_000

    /** The most folders, with those in the trash. */
    const val MOST_FOLDERS: Int = 5_000

    /** How deep folders go. One on the first level is level 1. */
    const val MOST_LEVELS: Int = 20

    /** The most files of one pick. */
    const val MOST_OF_A_PICK: Int = 1_000

    /** The most characters of a name, in code points. */
    const val MOST_NAME: Int = 255

    /** How long an item stays in the trash: 30 days, of 24 hours each. */
    const val TRASH_MILLIS: Long = 30L * 24 * 60 * 60 * 1_000
}

/** Why a name is refused at Save: the words under the field (docs/apps/drive/spec.md, "Naming"). */
enum class NameProblem {
    /** "Enter a name." */
    EMPTY,

    /** "Use at most 255 characters." */
    TOO_LONG,

    /** "A name cannot hold “/”." */
    SLASH,

    /** "Choose another name.": it is `.` or `..`. */
    DOTS,
}

/**
 * The names of files and folders (docs/apps/drive/spec.md, "Naming" and
 * "Names that are taken"). What counts as a space is a list of its own
 * here: Android's own answer is not the same in each of its versions, and
 * a name that one phone stores must be one that every other restores.
 */
object DriveNames {
    /** [typed] on one line: each line break and each control character is a space. */
    fun oneLine(typed: String): String = typed.replace(BREAK_OR_CONTROL, " ")

    /** [typed] as it is stored: on one line, without the spaces at both ends. */
    fun toStore(typed: String): String = oneLine(typed).trim { it in SPACES }

    /** Why [typed] cannot be stored, or null if it can. */
    fun problemOf(typed: String): NameProblem? {
        val name = toStore(typed)
        return when {
            name.isEmpty() -> NameProblem.EMPTY
            '/' in name -> NameProblem.SLASH
            name.characters > DriveLimits.MOST_NAME -> NameProblem.TOO_LONG
            name == "." || name == ".." -> NameProblem.DOTS
            else -> null
        }
    }

    /** True if [name] is within the limits of its column. */
    fun allows(name: String): Boolean = toStore(name) == name && problemOf(name) == null

    /** The name of a picked file, from what its storage app [said], or [otherwise] if that gives none ("Adding files", point 4). */
    fun ofPicked(said: String?, otherwise: String): String {
        val name = toStore(oneLine(said.orEmpty()).replace('/', '_').first(DriveLimits.MOST_NAME))
        return if (name.isEmpty() || name == "." || name == "..") otherwise else name
    }

    /** What two names have in common that are the same: they are equal after lower-casing by Unicode's rules. */
    fun keyOf(name: String): String = name.lowercase(Locale.ROOT)

    /**
     * Where the ending of the file name [name] starts, with its dot, or its
     * length if it has none. A name that starts with its only dot has none.
     */
    fun endingOf(name: String): Int = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length

    /**
     * [name], or the first free one with a number if [taken] holds its
     * [keyOf]: "Trip.pdf" becomes "Trip (2).pdf". The number of a folder is
     * at its end. What is too long then is cut before the number.
     */
    fun free(name: String, isFile: Boolean, taken: Set<String>): String {
        if (keyOf(name) !in taken) return name
        var start = if (isFile) endingOf(name) else name.length
        // An ending that leaves no room for anything before it is no ending to keep.
        if (name.substring(start).characters + LONGEST_NUMBER >= DriveLimits.MOST_NAME) start = name.length
        val ending = name.substring(start)
        for (number in 2..Int.MAX_VALUE) {
            val end = " ($number)$ending"
            val numbered = name.substring(0, start).first(DriveLimits.MOST_NAME - end.characters) + end
            if (keyOf(numbered) !in taken) return numbered
        }
        error("There are not as many items as numbers")
    }

    /** The length in code points, which is what a user sees as characters. */
    private val String.characters: Int get() = codePointCount(0, length)

    /** The first [count] code points: no emoji is cut in half. */
    private fun String.first(count: Int): String = if (characters <= count) this else substring(0, offsetByCodePoints(0, count))

    /** `\r\n` is one line break. The last two are Unicode's own line breaks. */
    private val BREAK_OR_CONTROL = Regex("\\r\\n|[\\p{Cc}\\u2028\\u2029]")

    /** Unicode's space separators. */
    private val SPACES = (listOf('\u0020', '\u00A0', '\u1680', '\u202F', '\u205F', '\u3000') + ('\u2000'..'\u200A')).toSet()

    /** The characters of " (2147483647)". */
    private const val LONGEST_NUMBER = 13
}

/** The type of a file, such as `application/pdf` (docs/apps/drive/spec.md, "Adding files", point 5). */
object DriveTypes {
    /** The type of a file of which nothing better is known. */
    const val ANY: String = "application/octet-stream"

    /** True if [type] is within the limits of its column. */
    fun allows(type: String): Boolean = type.length in LENGTHS && TYPE.matches(type)

    /**
     * The type of a picked file: what its storage app [said], or if that is
     * no type or says nothing, the one that [ofEnding] has for the ending of
     * its [name], without the dot.
     */
    fun ofPicked(said: String?, name: String, ofEnding: (String) -> String?): String {
        said?.lowercase(Locale.ROOT)?.takeIf { allows(it) && it != ANY }?.let { return it }
        val ending = name.substring(DriveNames.endingOf(name)).removePrefix(".").lowercase(Locale.ROOT)
        return ending.ifEmpty { null }?.let(ofEnding)?.lowercase(Locale.ROOT)?.takeIf(::allows) ?: ANY
    }

    private val LENGTHS = 3..127
    private val TYPE = Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")
}

/** What a file is, by its type: how it shows, and its icon (docs/apps/drive/spec.md, "A file"). */
enum class FileKind {
    PICTURE,
    VIDEO,
    SOUND,
    TEXT,
    PDF,

    /** Anything else: Drive shows its icon and offers **Save a copy**. */
    OTHER,
    ;

    /** Which kind a type is. */
    companion object {
        /** The kind of a file of the type [mimeType]. */
        fun of(mimeType: String): FileKind = when {
            mimeType.startsWith("image/") -> PICTURE
            mimeType.startsWith("video/") -> VIDEO
            mimeType.startsWith("audio/") -> SOUND
            mimeType.startsWith("text/") || mimeType == "application/json" || mimeType == "application/xml" -> TEXT
            mimeType == "application/pdf" -> PDF
            else -> OTHER
        }
    }
}

/**
 * The limits of every column of the two tables, and the wiped form of each
 * (docs/apps/drive/spec.md, "Data"). The repository never writes a value
 * outside them, and a restore takes none.
 */
object DriveRules {
    /** The lengths of a wrapped file key, in bytes. */
    private val WRAPPED_KEY_BYTES = 50..1_024

    /** How every wrapped file key starts: `SHK`, version 1, kind 4 (docs/security/crypto-design.md, "Kind 4"). */
    private val WRAPPED_KEY_START = listOf<Byte>(0x53, 0x48, 0x4B, 0x01, 0x04)

    /** True if the content of the folder [row] is within the limits. It may name a folder that is not here, but not itself. */
    fun isAllowed(row: FolderEntity): Boolean =
        isPlace(row.parentId) && row.parentId != row.record.id && DriveNames.allows(row.name) && isTime(row.trashedAt)

    /** True if the content of the file [row] is within the limits. It may name a folder that is not here. */
    fun isAllowed(row: FileEntity): Boolean =
        isPlace(row.folderId) &&
            DriveNames.allows(row.name) &&
            DriveTypes.allows(row.mimeType) &&
            row.size in 0..DriveLimits.MOST_BYTES &&
            isTime(row.modifiedAt) &&
            isTime(row.trashedAt) &&
            row.wrappedKey.size in WRAPPED_KEY_BYTES &&
            row.wrappedKey.take(WRAPPED_KEY_START.size) == WRAPPED_KEY_START

    /** The folder [row] with its content in the wiped form. */
    fun wiped(row: FolderEntity): FolderEntity = row.copy(parentId = FIRST_LEVEL, name = "", trashedAt = null)

    /** The file [row] with its content in the wiped form. */
    fun wiped(row: FileEntity): FileEntity =
        row.copy(folderId = FIRST_LEVEL, name = "", mimeType = "", size = 0, modifiedAt = null, trashedAt = null, wrappedKey = ByteArray(0))

    /**
     * True if a restore may take the folder [row]: it is not deleted and
     * within the limits, or deleted and exactly in the wiped form ("The
     * wiped form"). Its record fields are not checked here.
     */
    fun mayBeTaken(row: FolderEntity): Boolean = if (row.record.isDeleted) row == wiped(row) else isAllowed(row)

    /** As for a folder. */
    fun mayBeTaken(row: FileEntity): Boolean = if (row.record.isDeleted) row == wiped(row) else isAllowed(row)

    private fun isPlace(id: String): Boolean = id == FIRST_LEVEL || RecordIds.allows(id)

    private fun isTime(millis: Long?): Boolean = millis == null || RecordTimes.allows(millis)
}
