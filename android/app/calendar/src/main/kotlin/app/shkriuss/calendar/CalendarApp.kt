package app.shkriuss.calendar

import android.app.Application
import android.content.Intent
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.calendar.CalendarHost
import app.shkriuss.feature.calendar.CalendarServices
import app.shkriuss.feature.calendar.EventReminders
import app.shkriuss.feature.calendar.data.CalendarDatabase

/**
 * The app class of Calendar. It builds the one [ShkCrypto], the one
 * [AppLockWatcher], the one [CalendarServices] and the one [Notify] of the
 * app, and hands them to the screens and the receivers, which Android
 * creates itself (docs/architecture/security-screens.md, "What an app
 * does", and docs/architecture/notifications.md, "What an app does"). When
 * it starts, Calendar sweeps: it wipes what is still deleted
 * (docs/apps/calendar/spec.md, "Deleting and the wipe", point 4), and sets
 * its alarms again. The courier provider of `core/sync-client` reaches
 * Calendar's answers to the Sync app through [courier].
 */
class CalendarApp : Application(), SecurityHost, CalendarHost, NotifyHost, CourierHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, CalendarServices.APP_NAME).also { it.start() } }

    // Once the app lock hides the text, the reminders on screen lose it too.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = { notify.hideShownText() }) }

    override val calendar: CalendarServices by lazy {
        val file = CalendarDatabase.file(this)
        // A tap closes whatever was open in Calendar, also a form, and starts it anew, behind the app lock.
        val open = Intent(this, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        CalendarServices(this, file, CalendarDatabase.open(file), Clock.System, IdSource.RandomUuid, open, notify = { notify }, crypto)
    }

    override val courier: CourierAnswers get() = calendar.courier

    override val notify: Notify by lazy {
        val reminders = calendar.reminders
        Notify(
            context = this,
            channels = listOf(EventReminders.CHANNEL),
            source = reminders,
            handler = reminders,
            clock = Clock.System,
            hidesText = appLock::hidesNotificationText,
            buttons = reminders,
            review = reminders,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        calendar.start()
        // Android forgets the alarms when it stops an app for good, so each start sets them again.
        notify.start()
    }
}
