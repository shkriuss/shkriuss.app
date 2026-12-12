package app.shkriuss.budget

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
import app.shkriuss.feature.budget.budgetServices

/**
 * The one activity of Budget (docs/apps/budget/spec.md, "As in Water,
 * Tasks and Notes", navigation). All of its content is inside
 * [AppLockGate], inside [ShkTheme]: while the app is locked, nothing of
 * it is drawn. `EveryScreenIsBehindTheAppLockTest` checks it. Each time
 * Budget comes to the front it reads the clock, so today and this month
 * are right at once; when it leaves the screen, the Undo of the snackbar
 * ends (spec, "Deleting and the wipe", point 3), but not when it is only
 * made again for a turn of the phone.
 */
class BudgetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { BudgetPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        budgetServices.now.check()
    }

    override fun onStop() {
        // Turning the phone, or another change of the window, stops the activity too, but Budget stays on the
        // screen: the Undo of a snackbar stays.
        if (!isChangingConfigurations) budgetServices.snackbars.endUndo()
        super.onStop()
    }
}

/**
 * Stands in for Budget's screens, Month with one category open, Entries
 * and Settings, until they are built. They replace it, and delete it with
 * its two strings and its screenshots.
 */
@Composable
internal fun BudgetPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
