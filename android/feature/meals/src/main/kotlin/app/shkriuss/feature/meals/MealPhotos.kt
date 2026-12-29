package app.shkriuss.feature.meals

import app.shkriuss.core.photos.FormPhotoRecords
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.NewFile

/** What the photos of the meal form ask Meals: the photos of a meal, the bytes of all of them, and the end of new ones. */
internal class MealPhotos(private val repository: MealsRepository) : FormPhotoRecords {
    override val mostPhotos: Int = MealLimits.MOST_PHOTOS_PER_MEAL

    /** Never null: the form of a meal that is deleted closes by itself, and drops its new photos then. */
    override suspend fun photosOf(ownerId: String): List<FileSize> = repository.shownPhotosOf(ownerId).map { FileSize(it.id, it.size) }

    override suspend fun bytesWithout(ownerId: String?, removed: Set<String>): Long {
        val removedBytes = ownerId?.let { id -> photosOf(id).filter { it.id in removed }.sumOf { it.size } } ?: 0
        return repository.shownBytes() - removedBytes
    }

    override suspend fun dropNew(dropped: List<NewFile>) = repository.dropNewPhotos(dropped)
}
