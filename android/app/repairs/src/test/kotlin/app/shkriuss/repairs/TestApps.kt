package app.shkriuss.repairs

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
import app.shkriuss.feature.repairs.RepairsHost
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.flow.map

/** The services of Repairs as `RepairsApp` makes them, but on a database in memory, and on [clock]. */
private fun <T> T.testServices(clock: TestClock): RepairsServices where T : Application, T : SecurityHost = RepairsServices(
    context = this,
    databaseFile = RepairsDatabase.file(this),
    database = inMemoryTestDatabaseBuilder<RepairsDatabase>(this).addCallback(SecureDelete).build(),
    clock = clock,
    ids = TestIdSource(),
    crypto = crypto,
    gateIsOpen = appLock.gate.map { it == AppGate.OPEN },
)

/** Repairs with the app lock off. */
class UnlockedRepairsApp : UnlockedAppForTests(RepairsServices.APP_NAME), RepairsHost, CameraHost {
    /** The clock of [repairs]. It stands still until a test moves it. */
    val clock: TestClock = TestClock()

    override val repairs: RepairsServices by lazy { testServices(clock) }

    override val camera: PhotoCamera
        get() = repairs.camera
}

/** Repairs with the app lock on. It starts locked. */
class LockedRepairsApp : LockedAppForTests(RepairsServices.APP_NAME), RepairsHost, CameraHost {
    override val repairs: RepairsServices by lazy { testServices(TestClock()) }

    override val camera: PhotoCamera
        get() = repairs.camera
}
