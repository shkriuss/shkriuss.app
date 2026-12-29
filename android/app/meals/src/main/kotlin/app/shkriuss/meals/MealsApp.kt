package app.shkriuss.meals

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.meals.MealsHost
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.data.MealsDatabase
import kotlinx.coroutines.flow.map

/**
 * The app class of Meals. It builds the one [ShkCrypto], the one
 * [AppLockWatcher] and the one [MealsServices] of the app, and hands them
 * to the screens, which Android creates itself
 * (docs/architecture/security-screens.md, "What an app does").
 * [MealsServices] builds the app's `Backups` with the backup keys of
 * [crypto], and [onCreate] starts it (docs/architecture/backup-format.md,
 * "Staging"). When it starts, Meals removes the capture files, wipes what
 * is still deleted and removes the streams that no photo needs
 * (docs/apps/meals/spec.md, "Deleting and the wipe", point 4). The
 * camera provider of `core/photos` reaches the capture files through
 * [camera], and the courier provider of `core/sync-client` reaches Meals'
 * answers to the Sync app through [courier].
 */
class MealsApp : Application(), SecurityHost, MealsHost, CameraHost, CourierHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, MealsServices.APP_NAME).also { it.start() } }

    // Meals shows no notifications: there is no text the app lock must hide, and its screen offers no choice about it.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val meals: MealsServices by lazy {
        val file = MealsDatabase.file(this)
        MealsServices(
            this,
            file,
            MealsDatabase.open(file),
            Clock.System,
            IdSource.RandomUuid,
            crypto,
            gateOpen = appLock.gate.map { it == AppGate.OPEN },
        )
    }

    override val camera: PhotoCamera get() = meals.camera

    override val courier: CourierAnswers get() = meals.courier

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        meals.start()
    }
}
