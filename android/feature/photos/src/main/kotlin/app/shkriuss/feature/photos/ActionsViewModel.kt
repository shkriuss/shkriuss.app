package app.shkriuss.feature.photos

import android.database.SQLException
import androidx.lifecycle.ViewModel
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The ViewModel of what can be done with photos, wherever they show. The writes run in [writes], which lives as long as the app. */
class ActionsViewModel(
    private val repository: PhotosRepository,
    private val snackbars: PhotosSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    /** **Move to trash** of the photos [ids]. The snackbar offers **Undo**. */
    fun moveToTrash(ids: Set<String>) {
        // Read at the press: if Photos leaves the screen before the move is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        writes.launch(work) {
            try {
                snackbars.offer(leaves, deleting = null) { repository.moveToTrash(ids)?.let(PhotosMessage::Trashed) }
            } catch (_: SQLException) {
                snackbars.show(PhotosMessage.NotChanged)
            }
        }
    }
}
