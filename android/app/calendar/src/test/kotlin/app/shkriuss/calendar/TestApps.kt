package app.shkriuss.calendar

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Looper
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.StoppedSetupAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.calendar.CalendarHost
import app.shkriuss.feature.calendar.CalendarServices
import app.shkriuss.feature.calendar.EventReminders
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/** The name of the app in keys, as `CalendarApp` has it. */
private val CALENDAR: AppName = CalendarServices.APP_NAME

/** The time the tests start at: Monday 16 November 2026 at 09:30, as in the spec's examples. */
val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 11, 16, 9, 30)

/**
 * What the app class of Calendar gives its activity and the receivers of
 * `core/notify`, on a database in memory and with a clock and a time zone
 * the test controls. The reminders start with it, and do their work at
 * once. Their text is hidden when the app lock of [app] says so, as in
 * `CalendarApp`. The database's work runs through [databaseWork], which a
 * test can close.
 */
class TestCalendar(
    app: Application,
    val databaseWork: DatabaseGate = DatabaseGate(),
    /** The database: empty and in memory, unless the test has one in a file. */
    val database: CalendarDatabase = memoryDatabase(app, databaseWork),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseFile = CalendarDatabase.file(app),
    /** Where the services do their work: as in the app, on a gate that a test can close. */
    val work: DatabaseGate = DatabaseGate(),
    /** The Sync app on the phone of the test. Not installed, unless the test says otherwise. */
    val syncApp: FakeSyncApp = FakeSyncApp(),
) {
    /** The phone's time zone. */
    var zone: ZoneId = ZoneId.of("Asia/Tbilisi")

    /** The phone's clock, at [THE_TIME] in Tbilisi until a test moves it. */
    val clock: TestClock = TestClock(THE_TIME.atZone(zone).toInstant().toEpochMilli())

    /** What the app class hands out. */
    val services: CalendarServices = CalendarServices(
        context = app,
        databaseFile = databaseFile,
        database = database,
        clock = clock,
        ids = TestIdSource(),
        open = Intent(app, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        notify = { notify },
        crypto = (app as SecurityHost).crypto,
        work = work,
        zone = { zone },
        syncApp = syncApp,
    )

    /** Sets the phone's clock to [time], in the phone's time zone. */
    fun setClock(time: LocalDateTime) {
        clock.nowMillis = time.atZone(zone).toInstant().toEpochMilli()
    }

    /** The app's one `Notify`. */
    val notify: Notify = Notify(
        context = app,
        channels = listOf(EventReminders.CHANNEL),
        source = services.reminders,
        handler = services.reminders,
        clock = clock,
        hidesText = { (app as SecurityHost).appLock.hidesNotificationText() },
        worker = { it.run() },
        buttons = services.reminders,
        review = services.reminders,
        later = { _, step -> step() },
    ).also { it.start() }

    init {
        // As the start of the app does. What a tapped reminder opens waits for it.
        services.backups.start(CoroutineScope(Dispatchers.Unconfined))
    }
}

/**
 * An empty database in memory. It is open when this returns: Room drops a
 * connection whose first user is cancelled while it opens, as by a quick
 * move to another month, and takes the next one for a database that has its
 * tables already. A file has them. A new database in memory does not.
 */
internal fun memoryDatabase(app: Application, work: DatabaseGate): CalendarDatabase =
    inMemoryTestDatabaseBuilder<CalendarDatabase>(app).setQueryCoroutineContext(work).addCallback(SecureDelete).build()
        .also { runBlocking { it.events().changedSince(0, 1) } }

/** What every app class of the tests has beside its app lock. */
interface CalendarTestApp : CalendarHost, NotifyHost {
    /** The database, the clock, the services and the reminders of the test. */
    val test: TestCalendar

    override val calendar: CalendarServices
        get() = test.services

    override val notify: Notify
        get() = test.notify
}

/** Calendar's app class for the check that every screen is behind the app lock: locked from the start, with what `CalendarApp` gives the activity. */
class LockedCalendarApp : LockedAppForTests(CALENDAR), CalendarTestApp {
    override val test: TestCalendar by lazy { TestCalendar(this) }
}

/** Calendar's app class with the app lock on and open: what notifications hide then. */
class AppLockOnCalendarApp : AppLockOnForTests(CALENDAR), CalendarTestApp {
    override val test: TestCalendar by lazy { TestCalendar(this) }
}

/** Calendar's app class with the app lock off, for the screenshots and the tests of the activity. */
class UnlockedCalendarApp : UnlockedAppForTests(CALENDAR), CalendarTestApp {
    override val test: TestCalendar by lazy { TestCalendar(this) }
}

/** Calendar with no recovery key yet, as right after it was installed. */
class NewCalendarApp : NewAppForTests(CALENDAR), CalendarTestApp {
    override val test: TestCalendar by lazy { TestCalendar(this) }
}

/** Calendar after a setup of the recovery key that stopped half way. */
class StoppedSetupCalendarApp : StoppedSetupAppForTests(CALENDAR), CalendarTestApp {
    override val test: TestCalendar by lazy { TestCalendar(this) }
}

/**
 * Waits until the thread of `core/notify` in a real [CalendarApp] has done
 * all its work, also what it does later. All tests share Robolectric's one
 * notification shade: work that outlives its test would remove a
 * notification of the next one.
 */
internal fun waitForTheRemindersOf(app: CalendarApp) {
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
