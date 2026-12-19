package app.shkriuss.meals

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
import app.shkriuss.feature.meals.mealsServices

/**
 * The one activity of Meals. All of its content is inside [AppLockGate],
 * inside [ShkTheme]: while the app is locked, nothing of it is drawn.
 * `EveryScreenIsBehindTheAppLockTest` checks it. Each time Meals comes to
 * the front it reads the clock, so today is right at once, and photos may
 * be made from then on; when it leaves the screen, no new photo key is
 * made and the Undo of the snackbar ends (docs/apps/meals/spec.md,
 * "Deleting and the wipe", as in Notes), but not when it is only made
 * again for a turn of the phone.
 */
class MealsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { MealsPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mealsServices.onScreen(true)
        mealsServices.today.check()
    }

    override fun onStop() {
        mealsServices.onScreen(false)
        // Turning the phone, or another change of the window, stops the activity too, but Meals stays on the screen:
        // the Undo of a snackbar stays.
        if (!isChangingConfigurations) mealsServices.snackbars.endUndo()
        super.onStop()
    }
}

/**
 * Stands in for Meals' screens, Today, History, a day, the meal form and
 * Settings, until they are built. They replace it, and delete it with its
 * two strings and its screenshots.
 */
@Composable
internal fun MealsPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
