package app.shkriuss.feature.photos

import android.os.CancellationSignal
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.FilesToAdd
import app.shkriuss.core.photos.files.Looked
import app.shkriuss.core.photos.files.NewContent
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.changedAt

/**
 * What Photos answers about the files that it adds (docs/apps/photos/spec.md,
 * "Adding photos and videos"): the `id` of the album that was open when they
 * were picked, or null, and a [PickedPhoto] for each.
 */
class PhotosAdds(
    private val repository: PhotosRepository,
    private val copies: ExactCopies,
    private val times: PhotoTimes,
    /** The name of a photo that has none, in the language of the phone: "Photo". */
    private val noName: () -> String,
    /** The type that Android's own list has for the ending of a name, without its dot. */
    private val typeOfEnding: (ending: String) -> String?,
    /** Makes the thumbnail of a photo that is added. */
    private val makeThumbnail: suspend (NewFile, PickedPhoto) -> Unit,
) : FilesToAdd<String?, PickedPhoto> {
    override fun recordOf(facts: PickedFacts, place: String?): PickedPhoto {
        val name = FileNames.ofPicked(facts.name, noName())
        return PickedPhoto(place, name, FileTypes.ofPicked(facts.mimeType, name, typeOfEnding), times.without(facts.changedAt))
    }

    override fun nameOf(record: PickedPhoto): String = record.name

    override suspend fun problemOf(record: PickedPhoto): AddProblem? = when {
        !PhotosRules.isPhotoOrVideo(record.mimeType) -> AddProblem.WRONG_TYPE
        repository.isFull() -> AddProblem.TOO_MANY
        else -> null
    }

    /** Finds the time first: it says of most pictures that they are no copy of another one with the same size. */
    override suspend fun look(record: PickedPhoto, content: NewContent, stop: CancellationSignal): Looked<PickedPhoto> {
        if (content.size == 0L) return Looked.Refuse(AddProblem.EMPTY)
        return content.open().use { photo ->
            val inPhoto = times.inPhoto(photo, record.mimeType, stop)
            if (copies.takeOneInstead(photo, inPhoto, record.albumId, stop)) {
                Looked.HereAlready
            } else {
                Looked.Add(inPhoto?.let(record::takenAt) ?: record)
            }
        }
    }

    override suspend fun write(file: NewFile, record: PickedPhoto): Boolean = repository.addPhoto(file, record)

    override suspend fun added(file: NewFile, record: PickedPhoto): Unit = makeThumbnail(file, record)

    override suspend fun drop(file: NewFile): Unit = repository.files.drop(file)

    override suspend fun flush(): Boolean = repository.flush()
}
