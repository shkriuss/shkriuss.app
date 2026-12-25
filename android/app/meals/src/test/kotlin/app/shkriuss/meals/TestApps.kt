package app.shkriuss.meals

import android.app.Application
import android.content.Intent
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.StoppedSetupAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.meals.MealsHost
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.SecureDelete
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map

/** The name of the app in keys, as `MealsApp` has it. */
private val MEALS: AppName = MealsServices.APP_NAME

/** The time the tests start at: Wednesday 16 December 2026 at 13:05, as in the spec's examples. */
val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 12, 16, 13, 5)

/**
 * What Meals' screens get from the app class, on a database in memory,
 * with a clock the test controls in UTC, and the keys of the app class
 * [app]. The database's work runs through [databaseWork], which a test
 * can close, and the services' work, such as the decode of a photo,
 * through [work], which a test can wait for.
 */
class TestMeals(
    app: Application,
    val clock: TestClock = TestClock(THE_TIME.toInstant(ZoneOffset.UTC).toEpochMilli()),
    val databaseWork: DatabaseGate = DatabaseGate(),
    val database: MealsDatabase = inMemoryTestDatabaseBuilder<MealsDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    val ids: TestIdSource = TestIdSource(),
    val work: CountedWork = CountedWork(),
    /** The Sync app on the phone of the test. Not installed, unless the test says otherwise. */
    val syncApp: FakeSyncApp = FakeSyncApp(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseFile = MealsDatabase.file(app),
) {
    private val host = app as SecurityHost

    /** True while the storage fails each photo that is read to show it. */
    @Volatile var photosCannotBeRead: Boolean = false

    /** What the app class hands to the screens. */
    val services: MealsServices = MealsServices(
        app,
        databaseFile,
        database,
        clock,
        ids,
        host.crypto,
        gateOpen = host.appLock.gate.map { it == AppGate.OPEN },
        work = work,
        zone = { ZoneOffset.UTC },
        syncApp = syncApp,
        openStream = { file -> if (photosCannotBeRead) throw IOException("The storage of the test fails") else FileInputStream(file) },
    )
}

/** A Sync app that a test controls: whether it passes the check, what it answers to `state`, and the pokes it got. */
class FakeSyncApp(
    @Volatile var passes: Boolean = false,
    @Volatile var answer: SyncAppAnswer = SyncAppAnswer.NotInstalled,
) : SyncApp {
    /** How many pokes it got. */
    val pokes = AtomicInteger()

    override fun passes(): Boolean = passes

    override fun state(): SyncAppAnswer = answer

    override fun poke(): Boolean {
        pokes.incrementAndGet()
        return passes
    }

    override fun openIntent(): Intent? = if (passes) Intent("open.sync") else null
}

/** The app class of every test of the screens. */
interface MealsTestApp : MealsHost {
    /** The database, the clock and the services of the test. */
    val test: TestMeals

    override val meals: MealsServices
        get() = test.services
}

/**
 * Meals' app class for the check that every screen is behind the app
 * lock: locked from the start, with what `MealsApp` hands to the screens.
 */
class LockedMealsApp : LockedAppForTests(MEALS), MealsTestApp {
    override val test: TestMeals by lazy { TestMeals(this) }
}

/**
 * Meals' app class for the check that every sheet, dialog and the photo
 * view are behind the app lock: the app lock is on and the app is open,
 * so a test can open one, then lock the app.
 */
class AppLockOnMealsApp : AppLockOnForTests(MEALS), MealsTestApp {
    override val test: TestMeals by lazy { TestMeals(this) }
}

/** Meals' app class with the app lock off, for screenshots and tests of the screens. */
class UnlockedMealsApp : UnlockedAppForTests(MEALS), MealsTestApp {
    private var started: TestMeals? = null

    override val test: TestMeals
        get() = started ?: TestMeals(this).also { started = it }

    /**
     * The same app on a phone with no meals and no photos: new objects
     * on an empty database, with the same keys, clock and source of IDs.
     * As a second phone that has entered the same recovery words, before a
     * restore.
     */
    fun startOnAPhoneWithNoData() {
        val before = test
        File(noBackupFilesDir, MealsServices.PHOTOS_FOLDER).deleteRecursively()
        started = TestMeals(this, before.clock, ids = before.ids, syncApp = before.syncApp)
    }
}

/**
 * Meals' app class with no recovery key yet, as right after Meals was
 * installed, for what Settings shows before the recovery key is first
 * needed (Water's spec, "The recovery key when first needed").
 */
class NewMealsApp : NewAppForTests(MEALS), MealsTestApp {
    override val test: TestMeals by lazy { TestMeals(this) }
}

/** Meals' app class after a setup of the recovery key that stopped half way. */
class StoppedSetupMealsApp : StoppedSetupAppForTests(MEALS), MealsTestApp {
    override val test: TestMeals by lazy { TestMeals(this) }
}

/**
 * Where the services do their work in a test: on `Dispatchers.IO`, as in
 * the app, counting the tasks that have not ended. Compose's test waits
 * for none of them, so a screenshot of a photo waits until [isIdle], when
 * every photo the screen asked for is decoded.
 */
class CountedWork : CoroutineDispatcher() {
    private val running = AtomicInteger(0)

    /** True while no task of the services runs or waits to run. */
    val isIdle: Boolean
        get() = running.get() == 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        running.incrementAndGet()
        try {
            Dispatchers.IO.dispatch(context) {
                try {
                    block.run()
                } finally {
                    running.decrementAndGet()
                }
            }
        } catch (failure: Throwable) {
            running.decrementAndGet()
            throw failure
        }
    }
}
