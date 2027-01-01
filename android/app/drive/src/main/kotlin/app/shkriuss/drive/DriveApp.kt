package app.shkriuss.drive

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.drive.DriveHost
import app.shkriuss.feature.drive.DriveServices
import app.shkriuss.feature.drive.data.DriveDatabase
import kotlinx.coroutines.flow.map

/**
 * The app class of Drive. It builds the one [ShkCrypto], [AppLockWatcher]
 * and [DriveServices] of the app, and hands them to the screens, which
 * Android creates itself (docs/architecture/security-screens.md, "What an
 * app does").
 */
class DriveApp : Application(), SecurityHost, DriveHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, DriveServices.APP_NAME).also { it.start() } }

    // Drive shows no notifications: the app lock has no text to hide, and its screen leaves out that setting.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val drive: DriveServices by lazy {
        val file = DriveDatabase.file(this)
        val gateOpen = appLock.gate.map { it == AppGate.OPEN }
        DriveServices(this, file, DriveDatabase.open(file), Clock.System, IdSource.RandomUuid, crypto, gateOpen)
    }

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        drive.start()
    }
}
