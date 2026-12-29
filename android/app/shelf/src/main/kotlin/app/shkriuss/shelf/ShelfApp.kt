package app.shkriuss.shelf

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.shelf.ShelfHost
import app.shkriuss.feature.shelf.ShelfServices
import app.shkriuss.feature.shelf.data.ShelfDatabase
import kotlinx.coroutines.flow.map

/**
 * The app class of Shelf. It builds the one [ShkCrypto], [AppLockWatcher]
 * and [ShelfServices] of the app, and hands them to the screens, which
 * Android creates itself (docs/architecture/security-screens.md, "What an
 * app does"). The camera provider of `core/photos` reaches the capture files
 * through [camera].
 */
class ShelfApp : Application(), SecurityHost, ShelfHost, CameraHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, ShelfServices.APP_NAME).also { it.start() } }

    // Shelf shows no notifications: the app lock has no text to hide, and its screen leaves out that setting.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val shelf: ShelfServices by lazy {
        val file = ShelfDatabase.file(this)
        val gateOpen = appLock.gate.map { it == AppGate.OPEN }
        ShelfServices(this, file, ShelfDatabase.open(file), Clock.System, IdSource.RandomUuid, crypto, gateOpen)
    }

    override val camera: PhotoCamera
        get() = shelf.camera

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        shelf.start()
    }
}
