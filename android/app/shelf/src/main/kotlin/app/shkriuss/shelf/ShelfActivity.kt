package app.shkriuss.shelf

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
import app.shkriuss.feature.shelf.shelfServices

/**
 * The one activity of Shelf. All of its content is inside [AppLockGate]:
 * while the app is locked, nothing of it is drawn.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It says when Shelf is on the screen: only then are the keys of the photos
 * used. When it leaves the screen, the Undo of the snackbar ends
 * (docs/apps/shelf/spec.md, "Deleting and the wipe", point 3).
 */
class ShelfActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { ShelfPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        shelfServices.onScreen(true)
    }

    override fun onStop() {
        shelfServices.onScreen(false)
        // A turn of the phone also stops the activity, to make it again. Shelf stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) shelfServices.snackbars.endUndo()
        super.onStop()
    }
}

/** Stands in for the screens of Shelf until they are built. They delete it, with its two strings and its screenshots. */
@Composable
internal fun ShelfPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
