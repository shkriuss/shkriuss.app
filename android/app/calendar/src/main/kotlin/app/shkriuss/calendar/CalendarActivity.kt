package app.shkriuss.calendar

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.calendar.calendarServices
import app.shkriuss.feature.calendar.ui.CalendarDamagedFile
import app.shkriuss.feature.calendar.ui.CalendarModels
import app.shkriuss.feature.calendar.ui.CalendarScreens

/**
 * The one activity of Calendar (docs/apps/calendar/spec.md, "Screens"). All
 * of its content, with every sheet and dialog, is inside [DataAppGate],
 * inside [ShkTheme]: while the app is locked, nothing of it is drawn.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * A tap on a notification starts it with the `id` of the event, or of its
 * changed date, as the intent's identifier. Month then opens on the day of
 * the reminder, with the event sheet, after the app lock (spec, "The
 * notification", point 3). Only the identifier is read: no text travels.
 * Another app can start the screen the same way. Then the sheet of that
 * event opens, or Month alone if no event has that `id`.
 *
 * When Calendar leaves the screen, the Undo of the snackbar ends (spec,
 * "Deleting and the wipe"), but not when the activity is only made again
 * for a turn of the phone.
 */
class CalendarActivity : ComponentActivity() {
    private lateinit var models: CalendarModels

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = CalendarModels(this, calendarServices)
        tappedEventOf(savedInstanceState)?.let(models.reminders::tapped)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(calendarServices.databaseFile, CalendarDamagedFile) { CalendarScreens(models, versionName) }
            }
        }
    }

    /**
     * The `id` that the tapped notification names, or null. Only on a new
     * start: when the phone is turned, the screen is as the user left it.
     * Not when Calendar is opened again from Recents: the tap that started
     * it is old by then, and Android passes its intent again, with
     * `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`.
     */
    private fun tappedEventOf(savedInstanceState: Bundle?): String? {
        if (savedInstanceState != null) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.identifier
    }

    override fun onStart() {
        super.onStart()
        // Today and the time zone are right at once, and the line about notifications shows their state now.
        models.check()
    }

    override fun onStop() {
        // Turning the phone, or another change of the window, stops the activity too, but Calendar stays on the screen.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}
