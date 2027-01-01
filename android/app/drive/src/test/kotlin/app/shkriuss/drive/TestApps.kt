package app.shkriuss.drive

import android.app.Application
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.drive.DriveHost
import app.shkriuss.feature.drive.DriveServices
import app.shkriuss.feature.drive.data.DriveDatabase
import kotlinx.coroutines.flow.map

/** What `DriveApp` gives its activity, on a database in memory and with the keys and the app lock of [app]. */
class TestDrive<T>(app: T) where T : Application, T : SecurityHost {
    val database: DriveDatabase = inMemoryTestDatabaseBuilder<DriveDatabase>(app).addCallback(SecureDelete).build()
    val services: DriveServices =
        DriveServices(app, DriveDatabase.file(app), database, TestClock(), TestIdSource(), app.crypto, app.appLock.gate.map { it == AppGate.OPEN })
}

/** Drive with the app lock on, and locked from the start. */
class LockedDriveApp : LockedAppForTests(DriveServices.APP_NAME), DriveHost {
    override val drive: DriveServices by lazy { TestDrive(this).services }
}

/** Drive with the app lock off. */
class UnlockedDriveApp : UnlockedAppForTests(DriveServices.APP_NAME), DriveHost {
    val test: TestDrive<UnlockedDriveApp> by lazy { TestDrive(this) }

    override val drive: DriveServices
        get() = test.services
}
