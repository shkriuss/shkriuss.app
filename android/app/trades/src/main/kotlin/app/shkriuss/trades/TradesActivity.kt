package app.shkriuss.trades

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
import app.shkriuss.feature.trades.tradesServices

/**
 * The one activity of Trades. All of its content is inside [AppLockGate]:
 * while the app is locked, nothing of it is drawn.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * Each time Trades comes to the front it reads the clock and the phone's
 * region again. When it leaves the screen, the Undo of the snackbar ends
 * (docs/apps/trades/spec.md, "Deleting and the wipe", point 4).
 */
class TradesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { TradesPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        tradesServices.now.check()
        tradesServices.repository.checkRegion()
    }

    override fun onStop() {
        // A turn of the phone also stops the activity, to make it again. Trades stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) tradesServices.snackbars.endUndo()
        super.onStop()
    }
}

/** Stands in for the screens of Trades until they are built. They delete it, with its two strings and its screenshots. */
@Composable
internal fun TradesPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
