package app.shkriuss.repairs

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Looper
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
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
import app.shkriuss.feature.repairs.MovedNextOnes
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.NextOneWrites
import app.shkriuss.feature.repairs.RepairsHost
import app.shkriuss.feature.repairs.RepairsReminders
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.io.FileInputStream
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import org.robolectric.Shadows.shadowOf

/** The day the tests start on: Thursday 24 December 2026, as in the specification's examples. */
val TODAY: LocalDate = LocalDate.of(2026, 12, 24)

/**
 * What `RepairsApp` holds besides its app lock, made as it makes them, but on
 * a database in memory and on [clock]. The thread of the alarms does its work
 * at once.
 */
class RepairsForTests<T>(
    app: T,
    /** What the database does goes through this. A test can close it, and can wait for it. */
    val databaseWork: DatabaseGate = DatabaseGate(),
    /** The same for what the services do, such as a photo that is decoded. */
    val work: DatabaseGate = DatabaseGate(),
    /** The records. */
    val database: RepairsDatabase = inMemoryTestDatabaseBuilder<RepairsDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseWithFiles = RepairsDatabase.file(app),
) where T : Application, T : SecurityHost {
    /** The phone's clock: noon in UTC on [TODAY]. It stands still until a test moves it. */
    val clock: TestClock = TestClock(TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())

    /** True while the storage fails each photo that is read to show it. */
    @Volatile var photosCannotBeRead: Boolean = false

    /** Everything of Repairs. */
    val services: RepairsServices = RepairsServices(
        context = app,
        databaseFile = databaseFile,
        database = database,
        clock = clock,
        ids = TestIdSource(),
        crypto = app.crypto,
        gateIsOpen = app.appLock.gate.map { it == AppGate.OPEN },
        open = Intent(app, RepairsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        notify = { notify },
        work = work,
        zone = { ZoneOffset.UTC },
        openStream = { file -> if (photosCannotBeRead) throw IOException("The storage of the test fails") else FileInputStream(file) },
    )

    /** The alarms and the notifications. */
    val notify: Notify = services.reminders.let { reminders ->
        Notify(
            context = app,
            channels = listOf(RepairsReminders.CHANNEL),
            source = reminders,
            handler = reminders,
            clock = clock,
            hidesText = app.appLock::hidesNotificationText,
            worker = { it.run() },
            buttons = reminders,
            review = reminders,
            later = { _, step -> step() },
        )
    }

    init {
        // As the start of the app does. What a tapped reminder opens waits for it.
        services.backups.start(CoroutineScope(Dispatchers.Unconfined))
    }
}

/** An app class of the tests: Android finds the parts of Repairs through it. */
interface RepairsTestApp : RepairsHost, CameraHost, NotifyHost {
    /** What the parts are taken from. */
    val test: RepairsForTests<*>

    override val repairs: RepairsServices
        get() = test.services

    override val camera: PhotoCamera
        get() = repairs.camera

    override val notify: Notify
        get() = test.notify
}

/** Repairs with the app lock off. */
class UnlockedRepairsApp : UnlockedAppForTests(RepairsServices.APP_NAME), RepairsTestApp {
    override val test: RepairsForTests<UnlockedRepairsApp> by lazy { RepairsForTests(this) }
}

/** Repairs with the app lock on. It starts locked. */
class LockedRepairsApp : LockedAppForTests(RepairsServices.APP_NAME), RepairsTestApp {
    override val test: RepairsForTests<LockedRepairsApp> by lazy { RepairsForTests(this) }
}

/** Repairs with the app lock on, and unlocked. */
class AppLockOnRepairsApp : AppLockOnForTests(RepairsServices.APP_NAME), RepairsTestApp {
    override val test: RepairsForTests<AppLockOnRepairsApp> by lazy { RepairsForTests(this) }
}

/** Repairs with no recovery key yet, as right after it was installed. */
class NewRepairsApp : NewAppForTests(RepairsServices.APP_NAME), RepairsTestApp {
    override val test: RepairsForTests<NewRepairsApp> by lazy { RepairsForTests(this) }
}

/** Repairs after a setup of the recovery key that stopped half way. */
class StoppedSetupRepairsApp : StoppedSetupAppForTests(RepairsServices.APP_NAME), RepairsTestApp {
    override val test: RepairsForTests<StoppedSetupRepairsApp> by lazy { RepairsForTests(this) }
}

/**
 * Waits until the thread of `core/notify` in a real [RepairsApp] has done
 * all its work, also what it does later. All tests share Robolectric's one
 * notification shade: work that outlives its test would remove a
 * notification of the next one.
 */
internal fun waitForTheRemindersOf(app: Application) {
    var isDone = false
    val end = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            isDone = true
        }
    }
    // The last receiver of an ordered broadcast comes after the one of core/notify, which waits for that thread.
    app.sendOrderedBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED).setPackage(app.packageName), null, end, null, 0, null, null)
    repeat(3_000) {
        shadowOf(Looper.getMainLooper()).idle()
        if (isDone) return
        Thread.sleep(10)
    }
    error("The thread of the reminders is still at work")
}

/** For writes that no reminder follows, as when Repairs stops right after them. */
internal object NoReminders : NextOneWrites {
    override suspend fun <T> following(began: Long, comingBack: suspend () -> Map<String, NextOne>, write: suspend (MovedNextOnes) -> T): T =
        write(mutableMapOf())
}
