package app.shkriuss.feature.photos.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.shkriuss.core.photos.files.FilePicker
import app.shkriuss.feature.photos.PhotosLimits

/**
 * Opens Android's "open document" screen for pictures and videos
 * (docs/apps/photos/spec.md, "Adding photos and videos", point 1), once at a
 * time, and adds what it gives. Call it once, where it stays while other
 * parts of Photos show, so that the answer does not depend on which screen
 * shows, and comes back after the app lock, which keeps this saved state.
 */
@Composable
internal fun rememberPhotosPicker(models: PhotosModels): () -> Unit {
    val context = LocalContext.current
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (isOpen) models.adding.add(FilePicker.filesOf(result.resultCode, result.data, context, PhotosLimits.MOST_OF_A_PICK))
        isOpen = false
    }
    return {
        if (!isOpen) {
            isOpen = true
            try {
                picker.launch(FilePicker.intent(PHOTOS_AND_VIDEOS))
            } catch (_: ActivityNotFoundException) {
                // As if the picker was left.
                isOpen = false
            }
        }
    }
}

private val PHOTOS_AND_VIDEOS = listOf("image/*", "video/*")
