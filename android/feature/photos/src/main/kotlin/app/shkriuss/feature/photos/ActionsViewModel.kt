package app.shkriuss.feature.photos

import android.database.SQLException
import androidx.lifecycle.ViewModel
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/** "Delete the album “Trips”?" */
data class AlbumToDelete(
    /** Its `id`. */
    val id: String,
    /** Its name. */
    val name: String,
    /** How many photos it showed when the question came. They stay. */
    val photos: Int,
)

/**
 * The ViewModel of what can be done with photos and albums, wherever they
 * show: the dialog of an album's name, the sheet of **Add to album**, and
 * the actions that need no question or only one. The writes run in
 * [writes], which lives as long as the app.
 */
class ActionsViewModel(
    private val repository: PhotosRepository,
    private val snackbars: PhotosSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    /** "New album" and "Rename". */
    val names: AlbumNameDialog = AlbumNameDialog(
        repository,
        writes,
        work,
        onMade = { albumId, photos -> toAlbum.add(albumId, photos) },
        onGone = { snackbars.show(PhotosMessage.NotChanged) },
    )

    /** The sheet of **Add to album**. */
    val toAlbum: AddToAlbum = AddToAlbum(repository, snackbars, writes, work, newAlbum = names::openNew)

    private val question = MutableStateFlow<AlbumToDelete?>(null)

    /** The question of **Delete album**, or null while it is not open. */
    val deleting: StateFlow<AlbumToDelete?> = question.asStateFlow()

    /** **Move to trash** of the photos [ids]. The snackbar offers **Undo**. */
    fun moveToTrash(ids: Set<String>) = offerUndo { repository.moveToTrash(ids)?.let(PhotosMessage::Trashed) }

    /** **Remove from album** of the photos [ids], in the album [albumId]. The snackbar offers **Undo**. */
    fun removeFromAlbum(albumId: String, ids: Set<String>) = offerUndo { repository.removeFromAlbum(albumId, ids)?.let(PhotosMessage::Removed) }

    private fun offerUndo(write: suspend () -> PhotosMessage?) {
        // Read at the press: if Photos leaves the screen before the write is done, its Undo is over.
        val leaves = snackbars.leaveCount()
        orSayNotChanged { snackbars.offer(leaves, deleting = null, write) }
    }

    private fun orSayNotChanged(write: suspend () -> Unit) {
        writes.launch(work) {
            try {
                write()
            } catch (_: SQLException) {
                snackbars.show(PhotosMessage.NotChanged)
            }
        }
    }

    /** **Delete album** of the open [album]: the question comes first. */
    fun askDelete(album: AlbumScreen) {
        question.value = AlbumToDelete(album.id, album.name, album.shown.photos.count)
    }

    /** **Cancel** in the question. */
    fun keepAlbum() {
        question.value = null
    }

    /** **Delete** in the question, which closes at the first press. The album closes once it is gone. */
    fun deleteAlbum() {
        val album = question.getAndUpdate { null } ?: return
        orSayNotChanged { repository.deleteAlbum(album.id) }
    }
}
