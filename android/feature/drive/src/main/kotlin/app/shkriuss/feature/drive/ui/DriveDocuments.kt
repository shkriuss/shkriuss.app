package app.shkriuss.feature.drive.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.shkriuss.core.photos.PhotoIntents
import app.shkriuss.core.photos.files.ChosenDocument
import app.shkriuss.core.photos.files.FilePicker
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.DriveLimits

/** The two system screens that files come in and go out through (docs/apps/drive/spec.md, "Files in Drive"). */
internal class DriveDocuments(
    /** **Add files**: Android's "open document" screen, for the folder with this `id`. */
    val addFiles: (folder: String) -> Unit,
    /** **Save a copy** of a file: Android's "create document" screen. */
    val saveCopy: (file: DriveItem) -> Unit,
)

/**
 * Starts [DriveDocuments], each once at a time. Call it once, where it
 * stays while other parts of Drive show, so that the answers do not depend
 * on which screen shows, and come back after the app lock, which keeps this
 * saved state. What is saved names no file: only the `id` of the folder or
 * the file, and its size.
 */
@Composable
internal fun rememberDriveDocuments(models: DriveModels): DriveDocuments {
    val context = LocalContext.current
    var addingTo by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val folder = addingTo
        addingTo = null
        if (folder != null) models.adding.add(FilePicker.filesOf(result.resultCode, result.data, context, DriveLimits.MOST_OF_A_PICK), folder)
    }
    var copyOf by rememberSaveable { mutableStateOf<String?>(null) }
    var copySize by rememberSaveable { mutableLongStateOf(0) }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = copyOf
        copyOf = null
        val document = PhotoIntents.chosenOf(result.resultCode, result.data, context)
        if (id != null && document != null) models.copies.save(id, copySize, ChosenDocument(context.contentResolver, document))
    }
    return DriveDocuments(
        addFiles = { folder ->
            if (addingTo == null) {
                addingTo = folder
                try {
                    picker.launch(FilePicker.intent(listOf(ANY_TYPE)))
                } catch (_: ActivityNotFoundException) {
                    // As if the picker was left.
                    addingTo = null
                }
            }
        },
        saveCopy = { file ->
            if (copyOf == null && models.copies.state.value == null) {
                copyOf = file.id
                copySize = file.size
                try {
                    copy.launch(copyIntent(file))
                } catch (_: ActivityNotFoundException) {
                    copyOf = null
                }
            }
        },
    )
}

/** The "create document" screen, with the name and the type of [file]. */
internal fun copyIntent(file: DriveItem): Intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
    .addCategory(Intent.CATEGORY_OPENABLE)
    .setType(file.mimeType)
    .putExtra(Intent.EXTRA_TITLE, file.name)

private const val ANY_TYPE = "*/*"
