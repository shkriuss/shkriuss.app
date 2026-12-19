package app.shkriuss.meals

import android.app.Application
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.meals.MealsHost
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.SecureDelete
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.flow.map

/** The name of the app in keys, as `MealsApp` has it. */
private val MEALS: AppName = MealsServices.APP_NAME

/** The time the tests start at: Wednesday 16 December 2026 at 13:05, as in the spec's examples. */
val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 12, 16, 13, 5)

/**
 * What Meals' screens get from the app class, on a database in memory,
 * with a clock the test controls in UTC, and the keys of the app class
 * [app].
 */
class TestMeals(
    app: Application,
    val clock: TestClock = TestClock(THE_TIME.toInstant(ZoneOffset.UTC).toEpochMilli()),
    val database: MealsDatabase = inMemoryTestDatabaseBuilder<MealsDatabase>(app).addCallback(SecureDelete).build(),
    val ids: TestIdSource = TestIdSource(),
) {
    private val host = app as SecurityHost

    /** What the app class hands to the screens. */
    val services: MealsServices = MealsServices(
        app,
        database,
        clock,
        ids,
        host.crypto,
        gateOpen = host.appLock.gate.map { it == AppGate.OPEN },
        zone = { ZoneOffset.UTC },
    )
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

/** Meals' app class with the app lock off, for screenshots and tests of the screens. */
class UnlockedMealsApp : UnlockedAppForTests(MEALS), MealsTestApp {
    override val test: TestMeals by lazy { TestMeals(this) }
}
