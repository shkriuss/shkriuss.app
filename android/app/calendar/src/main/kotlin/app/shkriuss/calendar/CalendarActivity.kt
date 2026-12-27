package app.shkriuss.calendar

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
import app.shkriuss.feature.calendar.calendarServices

/**
 * The one activity of Calendar. All of its content is inside
 * [AppLockGate], inside [ShkTheme]: while the app is locked, nothing of it
 * is drawn. `EveryScreenIsBehindTheAppLockTest` checks it. Each time
 * Calendar comes to the front it reads the clock, so today and the time
 * zone are right at once. When it leaves the screen, the Undo of the
 * snackbar ends (docs/apps/calendar/spec.md, "Deleting and the wipe"), but
 * not when it is only made again for a turn of the phone.
 */
class CalendarActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { CalendarPlaceholder() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        calendarServices.now.check()
    }

    override fun onStop() {
        // Turning the phone, or another change of the window, stops the activity too, but Calendar stays on the
        // screen: the Undo of a snackbar stays.
        if (!isChangingConfigurations) calendarServices.snackbars.endUndo()
        super.onStop()
    }
}

/**
 * Stands in for Calendar's screens, Month, Upcoming, Settings, the event
 * sheet and the event form, until they are built. They replace it, and
 * delete it with its two strings and its screenshots.
 */
@Composable
internal fun CalendarPlaceholder() {
    ShkScreen(scrollable = true, topBar = { ShkTopBar(title = stringResource(R.string.placeholder_title)) }) {
        ShkText(stringResource(R.string.placeholder_line))
    }
}
