package app.shkriuss.core.photos.files

import android.content.SharedPreferences
import androidx.core.content.edit
import app.shkriuss.core.data.RecordTimes

/** When an app last looked at its trash, and from when it may erase by age, in milliseconds since 1970 UTC. */
data class TrashTimes(
    /** The last look. */
    val seen: Long,
    /** Before this nothing is erased by age. */
    val from: Long,
)

/**
 * What an app of large files keeps on this phone only about the adding of
 * files and its trash, in the preferences [file] of the app ("On this phone
 * only" in docs/apps/drive/spec.md and docs/apps/photos/spec.md). No name of
 * a file is in it. A value that cannot be read or is outside its limits
 * counts as missing. [keepTrash] and [keepAdding] write to the storage at
 * once and say whether that worked: call them off the main thread.
 *
 * The app may keep more in the same file, under other names.
 */
class FilesOnPhone(private val file: SharedPreferences) {
    /** The times of the trash, or null if one of them is missing: then nothing is erased by age for a day. */
    fun trash(): TrashTimes? {
        val seen = time(TRASH_SEEN) ?: return null
        return time(TRASH_FROM)?.let { TrashTimes(seen, it) }
    }

    /** Stores [times]. False if the phone refused it: then nothing may be erased by age. */
    fun keepTrash(times: TrashTimes): Boolean = file.edit().commitNow {
        putLong(TRASH_SEEN, times.seen)
        putLong(TRASH_FROM, times.from)
    }

    /** True once the dialog about the originals was shown. */
    fun originalsWereShown(): Boolean = number(ORIGINALS) == 1

    /** The dialog about the originals was shown. If this cannot be stored, it shows once more. */
    fun keepOriginalsShown() {
        file.edit { putInt(ORIGINALS, 1) }
    }

    /** True once the user said no to Android's permission for places ([PlacesInPictures]). */
    fun placesWereRefused(): Boolean = number(PLACES_REFUSED) == 1

    /** The user said no to it. If this cannot be stored, the app asks once more. */
    fun keepPlacesRefused() {
        file.edit { putInt(PLACES_REFUSED, 1) }
    }

    /** How many files the app was asked to add and has not told the end of. */
    fun adding(): Int = number(ADDING)?.takeIf { it in 0..MOST_ADDING } ?: 0

    /** Stores [adding]. False if the phone refused it: then no file may be added. */
    fun keepAdding(files: Int): Boolean = file.edit().commitNow { putInt(ADDING, files.coerceIn(0, MOST_ADDING)) }

    /** Writes at once, and gives the answer of the disk, which the KTX `edit { }` keeps to itself. */
    private fun SharedPreferences.Editor.commitNow(put: SharedPreferences.Editor.() -> Unit): Boolean {
        put()
        return commit()
    }

    private fun number(key: String): Int? = try {
        if (key in file) file.getInt(key, 0) else null
    } catch (_: ClassCastException) {
        null
    }

    private fun time(key: String): Long? = try {
        if (key in file) file.getLong(key, 0).takeIf(RecordTimes::allows) else null
    } catch (_: ClassCastException) {
        null
    }

    private companion object {
        const val TRASH_SEEN = "trashSeen"
        const val TRASH_FROM = "trashFrom"
        const val ORIGINALS = "originals"
        const val PLACES_REFUSED = "placesRefused"
        const val ADDING = "adding"
        const val MOST_ADDING = 1_000_000
    }
}
