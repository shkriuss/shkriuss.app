package app.shkriuss.feature.drive

import android.content.Context
import android.content.SharedPreferences
import app.shkriuss.core.data.RecordTimes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The order of the lists (docs/apps/drive/spec.md, "Files", point 2). */
enum class ListOrder {
    /** **Name**. */
    NAME,

    /** **Newest first**. */
    NEWEST,
}

/** When Drive last looked at the trash, and from when it may erase by age, in milliseconds since 1970 UTC. */
data class TrashTimes(
    /** The last look. */
    val seen: Long,
    /** Before this nothing is erased by age. */
    val from: Long,
)

/**
 * What stays on this phone only, in one preferences file with no name of a
 * file in it (docs/apps/drive/spec.md, "On this phone only"). A value that
 * cannot be read or is outside its limits counts as missing. [keepTrash]
 * and [keepAdding] write to the storage at once and say whether that
 * worked: call them off the main thread.
 */
class DriveOnPhone(private val file: SharedPreferences) {
    private val orderNow = MutableStateFlow(ListOrder.entries.getOrNull(number(ORDER) ?: 0) ?: ListOrder.NAME)

    /** The order of the lists: by name, until the user chooses another. */
    val order: StateFlow<ListOrder> = orderNow.asStateFlow()

    /** The user chose [order]. If it cannot be stored, it holds until Drive stops. */
    fun keepOrder(order: ListOrder) {
        orderNow.value = order
        file.edit().putInt(ORDER, order.ordinal).apply()
    }

    /** The times of the trash, or null if one of them is missing: then nothing is erased by age for a day. */
    fun trash(): TrashTimes? {
        val seen = time(TRASH_SEEN) ?: return null
        return time(TRASH_FROM)?.let { TrashTimes(seen, it) }
    }

    /** Stores [times]. False if the phone refused it: then nothing may be erased by age. */
    fun keepTrash(times: TrashTimes): Boolean = file.edit().putLong(TRASH_SEEN, times.seen).putLong(TRASH_FROM, times.from).commit()

    /** True once the dialog about the originals was shown. */
    fun originalsWereShown(): Boolean = number(ORIGINALS) == 1

    /** The dialog about the originals was shown. If this cannot be stored, it shows once more. */
    fun keepOriginalsShown() {
        file.edit().putInt(ORIGINALS, 1).apply()
    }

    /** How many files Drive was asked to add and has not told the end of. */
    fun adding(): Int = number(ADDING)?.takeIf { it in 0..MOST_ADDING } ?: 0

    /** Stores [adding]. False if the phone refused it: then no file may be added. */
    fun keepAdding(files: Int): Boolean = file.edit().putInt(ADDING, files.coerceIn(0, MOST_ADDING)).commit()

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

    /** How the app gets it. */
    companion object {
        /** Opens the file of the app. */
        fun of(context: Context): DriveOnPhone = DriveOnPhone(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

        /** The name of the file, in the private storage of the app. */
        const val FILE: String = "app.shkriuss.drive"

        private const val ORDER = "order"
        private const val TRASH_SEEN = "trashSeen"
        private const val TRASH_FROM = "trashFrom"
        private const val ORIGINALS = "originals"
        private const val ADDING = "adding"
        private const val MOST_ADDING = 1_000_000
    }
}
