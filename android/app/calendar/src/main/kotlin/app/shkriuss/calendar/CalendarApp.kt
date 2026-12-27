package app.shkriuss.calendar

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.calendar.CalendarHost
import app.shkriuss.feature.calendar.CalendarServices
import app.shkriuss.feature.calendar.data.CalendarDatabase

/**
 * The app class of Calendar. It builds the one [ShkCrypto], the one
 * [AppLockWatcher] and the one [CalendarServices] of the app, and hands
 * them to the screens, which Android creates itself
 * (docs/architecture/security-screens.md, "What an app does"). When it
 * starts, Calendar sweeps: it wipes what is still deleted
 * (docs/apps/calendar/spec.md, "Deleting and the wipe", point 4).
 */
class CalendarApp : Application(), SecurityHost, CalendarHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, CalendarServices.APP_NAME).also { it.start() } }

    // Calendar shows no notifications yet: there is no text the app lock must hide, and its screen offers no choice
    // about it. The reminders bring both (docs/apps/calendar/spec.md, "The notification").
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val calendar: CalendarServices by lazy {
        val file = CalendarDatabase.file(this)
        CalendarServices(file, CalendarDatabase.open(file), Clock.System, IdSource.RandomUuid)
    }

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        calendar.start()
    }
}
