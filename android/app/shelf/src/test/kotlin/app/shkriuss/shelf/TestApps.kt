package app.shkriuss.shelf

import android.app.Application
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.shelf.ShelfHost
import app.shkriuss.feature.shelf.ShelfServices
import app.shkriuss.feature.shelf.data.ShelfDatabase
import kotlinx.coroutines.flow.map

/** What `ShelfApp` gives its activity, on a database in memory and with the keys and the app lock of [app]. */
class TestShelf<T>(app: T) where T : Application, T : SecurityHost {
    val database: ShelfDatabase = inMemoryTestDatabaseBuilder<ShelfDatabase>(app).addCallback(SecureDelete).build()
    val services: ShelfServices =
        ShelfServices(app, ShelfDatabase.file(app), database, TestClock(), TestIdSource(), app.crypto, app.appLock.gate.map { it == AppGate.OPEN })
}

/** Shelf with the app lock on, and locked from the start. */
class LockedShelfApp : LockedAppForTests(ShelfServices.APP_NAME), ShelfHost, CameraHost {
    override val shelf: ShelfServices by lazy { TestShelf(this).services }

    override val camera: PhotoCamera
        get() = shelf.camera
}

/** Shelf with the app lock off. */
class UnlockedShelfApp : UnlockedAppForTests(ShelfServices.APP_NAME), ShelfHost, CameraHost {
    val test: TestShelf<UnlockedShelfApp> by lazy { TestShelf(this) }

    override val shelf: ShelfServices
        get() = test.services

    override val camera: PhotoCamera
        get() = shelf.camera
}
