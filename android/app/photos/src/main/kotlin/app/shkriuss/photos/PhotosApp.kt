package app.shkriuss.photos

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.photos.PhotosHost
import app.shkriuss.feature.photos.PhotosServices
import app.shkriuss.feature.photos.data.PhotosDatabase
import kotlinx.coroutines.flow.map

/**
 * The app class of Photos. It builds the one [ShkCrypto], [AppLockWatcher]
 * and [PhotosServices] of the app, and hands them to the screens, which
 * Android creates itself (docs/architecture/security-screens.md, "What an
 * app does").
 */
class PhotosApp : Application(), SecurityHost, PhotosHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, PhotosServices.APP_NAME).also { it.start() } }

    // Photos shows no notifications: the app lock has no text to hide, and its screen leaves out that setting.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val photos: PhotosServices by lazy {
        val file = PhotosDatabase.file(this)
        val gateOpen = appLock.gate.map { it == AppGate.OPEN }
        PhotosServices(this, file, PhotosDatabase.open(file), Clock.System, IdSource.RandomUuid, crypto, gateOpen)
    }

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        photos.start()
    }
}
