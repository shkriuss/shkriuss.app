package app.shkriuss.shelf

import android.app.Application
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.CameraHost
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.StoppedSetupAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.shelf.ShelfHost
import app.shkriuss.feature.shelf.ShelfServices
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.FileInputStream
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.map

/**
 * What `ShelfApp` gives its activity, on a database in memory and with the
 * keys and the app lock of [app]. What the database and the services do
 * goes through [databaseWork] and [work], which a test can close and wait
 * for.
 */
class TestShelf(
    app: Application,
    val databaseWork: DatabaseGate = DatabaseGate(),
    val work: DatabaseGate = DatabaseGate(),
    val database: ShelfDatabase = inMemoryTestDatabaseBuilder<ShelfDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseWithFiles = ShelfDatabase.file(app),
) {
    /** Noon on Wednesday 16 December 2026, for the day on which a damaged file was put aside, and the time and the name of a backup. Nothing else that shows needs the time. */
    val clock: TestClock = TestClock(LocalDate.of(2026, 12, 16).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())

    /** True while the storage fails each photo that is read to show it. */
    @Volatile var photosCannotBeRead: Boolean = false

    private val host = app as SecurityHost

    val services: ShelfServices = ShelfServices(
        app,
        databaseFile,
        database,
        clock,
        TestIdSource(),
        host.crypto,
        gateOpen = host.appLock.gate.map { it == AppGate.OPEN },
        work = work,
        zone = { ZoneOffset.UTC },
        openStream = { file -> if (photosCannotBeRead) throw IOException("The storage of the test fails") else FileInputStream(file) },
    )
}

/** The app class of every test of the screens. */
interface ShelfTestApp : ShelfHost, CameraHost {
    /** The database, the clock and the services of the test. */
    val test: TestShelf

    override val shelf: ShelfServices
        get() = test.services

    override val camera: PhotoCamera
        get() = shelf.camera
}

/** Shelf with the app lock on, and locked from the start. */
class LockedShelfApp : LockedAppForTests(ShelfServices.APP_NAME), ShelfTestApp {
    override val test: TestShelf by lazy { TestShelf(this) }
}

/** Shelf with the app lock on and the app open, so that a test can open a sheet or a dialog and lock the app then. */
class AppLockOnShelfApp : AppLockOnForTests(ShelfServices.APP_NAME), ShelfTestApp {
    override val test: TestShelf by lazy { TestShelf(this) }
}

/** Shelf with the app lock off, for the screenshots and the tests of the screens. */
class UnlockedShelfApp : UnlockedAppForTests(ShelfServices.APP_NAME), ShelfTestApp {
    override val test: TestShelf by lazy { TestShelf(this) }
}

/** Shelf with no recovery key yet, as right after it was installed. */
class NewShelfApp : NewAppForTests(ShelfServices.APP_NAME), ShelfTestApp {
    override val test: TestShelf by lazy { TestShelf(this) }
}

/** Shelf after a setup of the recovery key that stopped half way. */
class StoppedSetupShelfApp : StoppedSetupAppForTests(ShelfServices.APP_NAME), ShelfTestApp {
    override val test: TestShelf by lazy { TestShelf(this) }
}
