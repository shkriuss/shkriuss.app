package app.shkriuss.feature.drive

import app.shkriuss.feature.drive.data.FileHead
import app.shkriuss.feature.drive.data.FilesOfFolder
import app.shkriuss.feature.drive.data.FolderHead

/** What the open folder shows, or the first level (docs/apps/drive/spec.md, "Files"). */
class OpenFolder(
    /** The folders from the first level down to this one, with it. Empty for the first level. */
    val path: List<FolderHead>,
    /** The shown folders in it, in no order. */
    val folders: List<FolderInside>,
    /** The shown files in it, in no order. */
    val files: List<FileHead>,
)

/** One folder of an [OpenFolder]. */
class FolderInside(
    /** The folder. */
    val folder: FolderHead,
    /** How many shown items are in it, not counting what is in its folders: "12 items". */
    val items: Int,
)

/** A file that shows, for its own view. */
class ShownFile(
    /** The file. */
    val file: FileHead,
    /** The `id` of the folder it shows in, or [FIRST_LEVEL]. */
    val place: String,
)

/** Files and their bytes: "14 files, 1.2 GB". */
data class FileTotals(
    /** How many files. */
    val count: Int = 0,
    /** Their bytes, before encryption. */
    val bytes: Long = 0,
) {
    /** Both together. */
    operator fun plus(other: FileTotals): FileTotals = FileTotals(count + other.count, bytes + other.bytes)
}

/** The lines of Settings (docs/apps/drive/spec.md, "Settings"). */
data class DriveTotals(
    /** The shown files. */
    val shown: FileTotals = FileTotals(),
    /** The files in the trash. */
    val trash: FileTotals = FileTotals(),
)

/** One row of the trash: an item that was moved there itself (docs/apps/drive/spec.md, "Trash"). */
data class TrashedItem(
    /** The `id` of the item. */
    val id: String,
    /** Its name. */
    val name: String,
    /** When it was moved to the trash. */
    val trashedAt: Long,
    /** The type of a file, or null for a folder. */
    val mimeType: String?,
    /** The file, or every file in the folder, on every level: what erasing it erases. */
    val files: FileTotals,
)

/** Every item that is not deleted, for a search and for the details of one. */
class EveryItem(
    /** Every folder, with those in the trash. */
    val folders: Folders,
    private val files: List<FileHead>,
) {
    /** The shown files. */
    val shownFiles: Sequence<FileHead>
        get() = files.asSequence().filter { it.trashedAt == null && folders.isShown(folders.placeIn(it.folderId)) }

    /** The shown file [id], or null if there is none. */
    fun shownFile(id: String): FileHead? = files.firstOrNull { it.id == id }?.takeIf { it.trashedAt == null && folders.isShown(folders.placeIn(it.folderId)) }

    /** The shown folders. */
    val shownFolders: Sequence<FolderInside>
        get() {
            val filesIn = shownFiles.groupingBy { folders.placeIn(it.folderId) }.eachCount()
            return folders.all.asSequence().filter { folders.isShown(it.id) }
                .map { FolderInside(it, folders.shownInside(it.id).size + (filesIn[it.id] ?: 0)) }
        }

    /** The shown files in the folder [id] and in all its folders, for its details: "14 files, 1.2 GB". */
    fun shownIn(id: String): FileTotals {
        val inside = folders.withAllIn(id).mapTo(HashSet()) { it.id }
        return shownFiles.filter { folders.placeIn(it.folderId) in inside }.fold(FileTotals()) { sum, file -> sum + FileTotals(1, file.size) }
    }
}

/** How the files of a Drive are spread over its [folders], from [totals]. It holds no name of a file. */
internal class FileCounts(private val folders: Folders, private val totals: List<FilesOfFolder>) {
    private val byPlace = totals.groupBy { folders.placeIn(it.folderId) }

    /** The files that show in the folder [id] itself. */
    fun shownIn(id: String): Int = byPlace[id].orEmpty().filterNot { it.areTrashed }.sumOf { it.count }

    /** Every file in the folder [id] and in those in it, also one that was moved to the trash itself. */
    fun allIn(id: String): FileTotals = folders.withAllIn(id).flatMap { byPlace[it.id].orEmpty() }.sum()

    /** The lines of Settings. */
    fun driveTotals(): DriveTotals {
        val (shown, trash) = totals.partition { !it.areTrashed && folders.isShown(folders.placeIn(it.folderId)) }
        return DriveTotals(shown.sum(), trash.sum())
    }

    private fun List<FilesOfFolder>.sum() = fold(FileTotals()) { sum, files -> sum + FileTotals(files.count, files.bytes) }
}
