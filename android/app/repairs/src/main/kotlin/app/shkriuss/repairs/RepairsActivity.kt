package app.shkriuss.repairs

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
import app.shkriuss.feature.repairs.repairsServices

/**
 * The one activity of Repairs. All that it draws is inside [AppLockGate],
 * so nothing of it shows while the app is locked
 * (`EveryScreenIsBehindTheAppLockTest`).
 *
 * It tells `RepairsServices` when Repairs is on the screen: the keys of the
 * photos are used only then. An **Undo** ends when Repairs leaves the
 * screen, and what was deleted is wiped (docs/apps/repairs/spec.md,
 * "Deleting and the wipe").
 */
class RepairsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { RepairsPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repairsServices.onScreen(true)
    }

    override fun onStop() {
        repairsServices.onScreen(false)
        // Android also stops the activity to make it anew, as when the phone is turned. Repairs stays on the screen then.
        if (!isChangingConfigurations) repairsServices.snackbars.endUndo()
        super.onStop()
    }
}

/** What shows until the screens of Repairs are built. They delete it, with its two strings and its screenshots. */
@Composable
internal fun RepairsPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
