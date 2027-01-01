package app.shkriuss.feature.drive

import android.database.SQLException
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update

/** Whether a file opens now, and whether its menu offers **Save a copy** (docs/apps/drive/spec.md, "Files that cannot be opened"). */
data class FileStateNow(
    /** Why it does not open, or that it does. */
    val state: FileState,
    /** True for a file that opens, and for one that was found damaged only while it was read: what is before the damage can still be saved. */
    val canCopy: Boolean,
)

/**
 * The state of each file that shows. It is looked up when a row shows, and
 * again after a stream came to the phone, after a read found damage, and
 * each time Drive comes to the screen ([lookAgain]): the keys may have
 * changed meanwhile.
 */
class FileStates(private val reader: StreamReader) {
    private val looks = MutableStateFlow(0L)

    /** The files that a read found damaged while Drive runs. Their streams have the right length. */
    private val foundDamaged = MutableStateFlow(emptySet<String>())

    /** The state of the file [id] of [size] bytes, and each later one. The first one waits until the keys may be used. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(id: String, size: Long): Flow<FileStateNow> =
        combine(reader.streamsMovedIn, looks, foundDamaged) { moved, look, found -> Triple(moved, look, id in found) }.distinctUntilChanged()
            .mapLatest { (_, _, wasFound) ->
                try {
                    val state = reader.stateOf(id, size)
                    FileStateNow(state, canCopy = state == FileState.READY || (state == FileState.DAMAGED && wasFound))
                } catch (_: SQLException) {
                    // The list itself says that the database cannot be read.
                    null
                }
            }
            .filterNotNull().distinctUntilChanged()

    /** The keys or the streams may have changed: every state that shows is looked up again. */
    fun lookAgain() = looks.update { it + 1 }

    /** A read of the file [id] met damage. */
    fun foundDamaged(id: String) = foundDamaged.update { it + id }
}
