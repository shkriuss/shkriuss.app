package app.shkriuss.feature.drive

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity

/** What a record names for the first level, in place of the `id` of a folder. */
const val FIRST_LEVEL: String = ""

/** The limits of Drive (docs/apps/drive/spec.md, "Limits, defaults and units"). A restore can bring more files, folders and levels. */
object DriveLimits {
    /** The largest file, in bytes: 4 GB. */
    const val MOST_BYTES: Long = 4_000_000_000L

    /** The largest text that Drive shows, in bytes: 1 MB. A larger one is only saved as a copy. */
    const val MOST_BYTES_OF_A_TEXT: Long = 1_000_000L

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
}

/** The names of files and folders that are taken (docs/apps/drive/spec.md, "Names that are taken"). What a name may be is in [FileNames]. */
object DriveNames {
    /**
     * [name], or the first free one with a number if [taken] holds its
     * [NameText.keyOf]: "Trip.pdf" becomes "Trip (2).pdf". The number of a
     * folder is at its end. What is too long then is cut before the number.
     */
    fun free(name: String, isFile: Boolean, taken: Set<String>): String {
        if (NameText.keyOf(name) !in taken) return name
        var start = if (isFile) FileNames.endingOf(name) else name.length
        // An ending that leaves no room for anything before it is no ending to keep.
        if (NameText.lengthOf(name.substring(start)) + LONGEST_NUMBER >= FileNames.MOST) start = name.length
        val ending = name.substring(start)
        for (number in 2..Int.MAX_VALUE) {
            val end = " ($number)$ending"
            val numbered = NameText.start(name.substring(0, start), FileNames.MOST - NameText.lengthOf(end)) + end
            if (NameText.keyOf(numbered) !in taken) return numbered
        }
        error("There are not as many items as numbers")
    }

    /** The characters of " (2147483647)". */
    private const val LONGEST_NUMBER = 13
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
        isPlace(row.parentId) && row.parentId != row.record.id && FileNames.allows(row.name) && isTime(row.trashedAt)

    /** True if the content of the file [row] is within the limits. It may name a folder that is not here. */
    fun isAllowed(row: FileEntity): Boolean =
        isPlace(row.folderId) &&
            FileNames.allows(row.name) &&
            FileTypes.allows(row.mimeType) &&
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
