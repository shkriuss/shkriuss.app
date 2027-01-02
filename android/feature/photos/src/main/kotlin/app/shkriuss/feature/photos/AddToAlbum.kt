package app.shkriuss.feature.photos

import android.database.SQLException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/** The photos that wait for an album ([AddToAlbum]). */
class ChosenPhotos(
    /** Their `id`s. */
    val ids: Set<String>,
    /** What follows once they are in it: the choosing ends. It runs on any thread. */
    internal val onAdded: () -> Unit,
)

/**
 * **Add to album**: the bottom sheet, over whatever shows, and what follows
 * a tap in it (docs/apps/photos/spec.md, "Albums", point 6). The sheet
 * closes at the first tap, so one press counts at a time. The write runs in
 * [writes], which lives as long as the app. [newAlbum] opens the dialog of
 * a name.
 */
class AddToAlbum internal constructor(
    private val repository: PhotosRepository,
    private val snackbars: PhotosSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val newAlbum: (ChosenPhotos) -> Unit,
) {
    private val sheet = MutableStateFlow<ChosenPhotos?>(null)

    /** The photos that the open sheet is about, or null while it is not open. */
    val state: StateFlow<ChosenPhotos?> = sheet.asStateFlow()

    /** **Add to album** of the photos [ids]. [onAdded] runs once they are in an album, on any thread: a choosing stays if they could not be added. */
    fun open(ids: Set<String>, onAdded: () -> Unit) {
        if (ids.isNotEmpty()) sheet.compareAndSet(null, ChosenPhotos(ids, onAdded))
    }

    /** A tap on the album [albumId]. */
    fun addTo(albumId: String) {
        val photos = sheet.getAndUpdate { null } ?: return
        writes.launch(work) { add(albumId, photos) }
    }

    /** **New album**: the photos go into it once it has its name. */
    fun addToNew() {
        sheet.getAndUpdate { null }?.let(newAlbum)
    }

    /** Back, a tap outside, or the sheet was swiped away. */
    fun close() {
        sheet.value = null
    }

    /** Puts [photos] into the album [albumId], and says so. */
    internal suspend fun add(albumId: String, photos: ChosenPhotos) {
        val added = try {
            repository.addToAlbum(albumId, photos.ids)
        } catch (_: SQLException) {
            null
        }
        if (added == null) return snackbars.show(PhotosMessage.NotChanged)
        photos.onAdded()
        // None are left if all of them went to the trash in that moment.
        if (added.added + added.wereThere > 0) snackbars.show(PhotosMessage.InAlbum(added))
    }
}
