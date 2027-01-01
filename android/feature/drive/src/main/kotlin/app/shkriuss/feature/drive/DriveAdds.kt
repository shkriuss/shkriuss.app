package app.shkriuss.feature.drive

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
 * What Drive answers about the files that it adds (docs/apps/drive/spec.md,
 * "Adding files"): the folder that was open when they were picked, or the
 * [FIRST_LEVEL], and a [PickedRecord] for each.
 */
class DriveAdds(
    private val repository: DriveRepository,
    /** The name of a file that has none, in the language of the phone: "File". */
    private val noName: () -> String,
    /** The type that Android's own list has for the ending of a name, without its dot. */
    private val typeOfEnding: (ending: String) -> String?,
) : FilesToAdd<String, PickedRecord> {
    override fun recordOf(facts: PickedFacts, place: String): PickedRecord {
        val name = FileNames.ofPicked(facts.name, noName())
        return PickedRecord(place, name, FileTypes.ofPicked(facts.mimeType, name, typeOfEnding), facts.changedAt)
    }

    override fun nameOf(record: PickedRecord): String = record.name

    override suspend fun problemOf(record: PickedRecord): AddProblem? = AddProblem.TOO_MANY.takeIf { repository.isFull() }

    /** Drive keeps every file, whatever is in it. */
    override suspend fun look(record: PickedRecord, content: NewContent, stop: CancellationSignal): Looked<PickedRecord> = Looked.Add(record)

    override suspend fun write(file: NewFile, record: PickedRecord): Boolean = repository.addFile(file, record)

    override suspend fun drop(file: NewFile): Unit = repository.files.drop(file)

    override suspend fun flush(): Boolean = repository.flush()
}
