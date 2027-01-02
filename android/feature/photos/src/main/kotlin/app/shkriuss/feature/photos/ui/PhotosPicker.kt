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
 * **Add photos and videos** (docs/apps/photos/spec.md, "Adding photos and
 * videos", point 1): opens Android's "open document" screen for pictures
 * and videos, once at a time, and adds what it gives, also to the album
 * that is open at the press, whose `id` it gets. Before the first time the
 * dialog about the originals shows.
 *
 * Call it once, where it stays while other parts of Photos show, so that
 * the answer does not depend on which screen shows, and comes back after
 * the app lock, which keeps this saved state.
 */
@Composable
internal fun rememberAddPhotos(models: PhotosModels): (albumId: String?) -> Unit {
    val context = LocalContext.current
    var isOpen by rememberSaveable { mutableStateOf(false) }
    var tellsOfOriginals by rememberSaveable { mutableStateOf(false) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (isOpen) models.adding.add(FilePicker.filesOf(result.resultCode, result.data, context, PhotosLimits.MOST_OF_A_PICK), album)
        isOpen = false
    }
    val pick = {
        isOpen = true
        try {
            picker.launch(FilePicker.intent(PHOTOS_AND_VIDEOS))
        } catch (_: ActivityNotFoundException) {
            // As if the picker was left.
            isOpen = false
        }
    }
    if (tellsOfOriginals) {
        OriginalsDialog(
            onContinue = {
                models.adding.toldOfOriginals()
                pick()
            },
            onClose = { tellsOfOriginals = false },
        )
    }
    return { albumId ->
        if (!isOpen) {
            album = albumId
            if (models.adding.mustTellOfOriginals()) tellsOfOriginals = true else pick()
        }
    }
}

private val PHOTOS_AND_VIDEOS = listOf("image/*", "video/*")
