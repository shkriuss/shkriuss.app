package app.shkriuss.repairs

import android.app.Application
import android.content.Intent
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.repairs.RepairsHost
import app.shkriuss.feature.repairs.RepairsReminders
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map

/**
 * The app class of Repairs. It holds the one [ShkCrypto], the one
 * [AppLockWatcher], the one [RepairsServices] and the one [Notify]. Android
 * creates the screens, the camera provider and the receivers of the alarms
 * itself, so each finds what it needs here
 * (docs/architecture/security-screens.md, "What an app does", and
 * docs/architecture/notifications.md, "What an app does").
 */
class RepairsApp : Application(), SecurityHost, RepairsHost, CameraHost, NotifyHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, RepairsServices.APP_NAME).also { it.start() } }

    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = { notify.hideShownText() }) }

    override val repairs: RepairsServices by lazy {
        // One file for both: a damaged database then goes aside with its photos.
        val databaseFile = RepairsDatabase.file(this)
        RepairsServices(
            context = this,
            databaseFile = databaseFile,
            database = RepairsDatabase.open(databaseFile),
            clock = Clock.System,
            ids = IdSource.RandomUuid,
            crypto = crypto,
            gateIsOpen = appLock.gate.map { it == AppGate.OPEN },
            // A tap closes every screen of Repairs that is open, and starts it anew behind the app lock.
            open = Intent(this, RepairsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            notify = { notify },
        )
    }

    override val notify: Notify by lazy {
        Notify(
            context = this,
            channels = listOf(RepairsReminders.CHANNEL),
            source = repairs.reminders,
            handler = repairs.reminders,
            clock = Clock.System,
            hidesText = appLock::hidesNotificationText,
            buttons = repairs.reminders,
            review = repairs.reminders,
        )
    }

    override val camera: PhotoCamera
        get() = repairs.camera

    /** What the start does off the main thread. No screen waits for it, only the tests do. */
    internal lateinit var starting: Job
        private set

    override fun onCreate() {
        super.onCreate()
        // First, so that the gate of every screen knows the lock (AppLockGate).
        appLock.start()
        starting = repairs.start()
        // It sets every alarm again, and looks at the notifications on the screen.
        notify.start()
    }
}
