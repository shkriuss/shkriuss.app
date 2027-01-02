package app.shkriuss.feature.drive

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.shkriuss.core.photos.files.FilesOnPhone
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

/**
 * What stays on this phone only, in one preferences file with no name of a
 * file in it (docs/apps/drive/spec.md, "On this phone only"). An order that
 * cannot be read counts as missing.
 */
class DriveOnPhone(private val file: SharedPreferences) {
    /** What it says of the adding of files, of the originals and of the trash. */
    val files: FilesOnPhone = FilesOnPhone(file)

    private val orderNow = MutableStateFlow(ListOrder.entries.getOrNull(number(ORDER) ?: 0) ?: ListOrder.NAME)

    /** The order of the lists: by name, until the user chooses another. */
    val order: StateFlow<ListOrder> = orderNow.asStateFlow()

    /** The user chose [order]. If it cannot be stored, it holds until Drive stops. */
    fun keepOrder(order: ListOrder) {
        orderNow.value = order
        file.edit { putInt(ORDER, order.ordinal) }
    }

    private fun number(key: String): Int? = try {
        if (key in file) file.getInt(key, 0) else null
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
    }
}
