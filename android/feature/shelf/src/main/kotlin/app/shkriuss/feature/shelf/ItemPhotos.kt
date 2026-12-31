package app.shkriuss.feature.shelf

import app.shkriuss.core.photos.FormPhotoRecords
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.NewFile

/** What the photos of the item form ask Shelf: the photos of an item, the bytes of all of them, and the end of new ones. */
internal class ItemPhotos(private val repository: ShelfRepository) : FormPhotoRecords {
    override val mostPhotos: Int = ShelfLimits.MOST_PHOTOS

    override suspend fun photosOf(ownerId: String): List<FileSize>? = repository.findItem(ownerId)?.photos?.sizes()

    override suspend fun bytesWithout(ownerId: String?, removed: Set<String>): Long = repository.photoBytes(removed)

    override suspend fun dropNew(dropped: List<NewFile>) = repository.files.drop(dropped)
}

/** These photos as `core/photos` counts and shows them. */
internal fun List<Photo>.sizes(): List<FileSize> = map { FileSize(it.id, it.size) }
