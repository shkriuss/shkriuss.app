package app.shkriuss.drive

import android.app.Application
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.drive.DriveHost
import app.shkriuss.feature.drive.DriveServices
import app.shkriuss.feature.drive.data.DriveDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.map

/**
 * What `DriveApp` gives its activity, on a database in memory and with the
 * keys and the app lock of [app]. What the database and the services do
 * goes through [databaseWork] and [work], which a test can close and wait
 * for.
 */
class TestDrive(
    app: Application,
    val databaseWork: DatabaseGate = DatabaseGate(),
    val work: DatabaseGate = DatabaseGate(),
    val database: DriveDatabase = inMemoryTestDatabaseBuilder<DriveDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseWithFiles = DriveDatabase.file(app),
) {
    /** Noon on Wednesday 16 December 2026, for the days of the rows and the days left in the trash. */
    val clock: TestClock = TestClock(LocalDate.of(2026, 12, 16).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())

    /** The free bytes of the phone. */
    @Volatile var free: Long = 48_200_000_000

    /** Opens the stream of a file. A test can let it fail. */
    @Volatile var openStream: (File) -> InputStream = ::FileInputStream

    private val host = app as SecurityHost

    val services: DriveServices = DriveServices(
        app,
        databaseFile,
        database,
        clock,
        TestIdSource(),
        host.crypto,
        gateOpen = host.appLock.gate.map { it == AppGate.OPEN },
        work = work,
        openStream = { openStream(it) },
        freeBytes = { free },
        zone = { ZoneOffset.UTC },
    )
}

/** The app class of every test of the screens. */
interface DriveTestApp : DriveHost {
    /** The database, the clock and the services of the test. */
    val test: TestDrive

    override val drive: DriveServices
        get() = test.services
}

/** Drive with the app lock on, and locked from the start. */
class LockedDriveApp : LockedAppForTests(DriveServices.APP_NAME), DriveTestApp {
    override val test: TestDrive by lazy { TestDrive(this) }
}

/** Drive with the app lock on and the app open, so that a test can open a sheet or a dialog and lock the app then. */
class AppLockOnDriveApp : AppLockOnForTests(DriveServices.APP_NAME), DriveTestApp {
    override val test: TestDrive by lazy { TestDrive(this) }
}

/** Drive with the app lock off, for the screenshots and the tests of the screens. */
class UnlockedDriveApp : UnlockedAppForTests(DriveServices.APP_NAME), DriveTestApp {
    override val test: TestDrive by lazy { TestDrive(this) }
}
