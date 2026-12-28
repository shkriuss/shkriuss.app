package app.shkriuss.repairs

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.feature.repairs.RepairsHost
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.flow.map

/**
 * The app class of Repairs. It holds the one [ShkCrypto], the one
 * [AppLockWatcher] and the one [RepairsServices]. Android creates the
 * screens and the camera provider itself, so each finds what it needs here
 * (docs/architecture/security-screens.md, "What an app does").
 */
class RepairsApp : Application(), SecurityHost, RepairsHost, CameraHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, RepairsServices.APP_NAME).also { it.start() } }

    // Repairs shows no notification yet, so the app lock has no text to hide.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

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
        )
    }

    override val camera: PhotoCamera
        get() = repairs.camera

    override fun onCreate() {
        super.onCreate()
        // First, so that the gate of every screen knows the lock (AppLockGate).
        appLock.start()
        repairs.start()
    }
}
