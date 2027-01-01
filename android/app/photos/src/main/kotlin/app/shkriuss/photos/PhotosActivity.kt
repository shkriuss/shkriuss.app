package app.shkriuss.photos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.AppLockGate
import app.shkriuss.feature.photos.photosServices

/**
 * The one activity of Photos. All of its content is inside [AppLockGate]:
 * while the app is locked, nothing of it is drawn.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It says when Photos is on the screen: only then are the keys of the photos
 * used, and the next picked photo is added. When it leaves the screen, the
 * Undo of the snackbar ends, as in every app. It takes nothing from the
 * app that starts it.
 */
class PhotosActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { PhotosPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        photosServices.onScreen(true)
    }

    override fun onStop() {
        photosServices.onScreen(false)
        // A turn of the phone also stops the activity, to make it again. Photos stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) photosServices.snackbars.endUndo()
        super.onStop()
    }
}

/** Stands in for the screens of Photos until they are built. They delete it, with its two strings and its screenshots. */
@Composable
internal fun PhotosPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
