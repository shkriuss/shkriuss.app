package app.shkriuss.feature.repairs

import app.shkriuss.core.photos.FormPhotoRecords
import app.shkriuss.core.photos.PhotosInForm
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.NewFile

/** What the photos of the entry form ask Repairs: the photos of an entry, the bytes of all of them, and the end of new ones. */
internal class EntryPhotos(private val repository: RepairsRepository) : FormPhotoRecords {
    override val mostPhotos: Int = RepairsLimits.MOST_PHOTOS

    override suspend fun photosOf(ownerId: String): List<FileSize>? = repository.findEntry(ownerId)?.photos?.map { it.asFile }

    override suspend fun bytesWithout(ownerId: String?, removed: Set<String>): Long = repository.photoBytes(removed)

    override suspend fun dropNew(dropped: List<NewFile>) = repository.files.drop(dropped)
}

/** This photo as `core/photos` knows it. */
internal val Photo.asFile: FileSize
    get() = FileSize(id, size)

/** True if a form that closes with these loses a change: a photo added or removed, or one that is on the way. */
internal val PhotosInForm.losesByClosing: Boolean
    get() = isChanged || isAdding
