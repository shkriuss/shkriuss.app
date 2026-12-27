package app.shkriuss.calendar

import android.app.Application
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.calendar.CalendarHost
import app.shkriuss.feature.calendar.CalendarServices
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The name of the app in keys, as `CalendarApp` has it. */
private val CALENDAR: AppName = CalendarServices.APP_NAME

/** The time the tests start at: Monday 16 November 2026 at 09:30, as in the spec's examples. */
val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 11, 16, 9, 30)

/** What the app class of Calendar gives its activity, on a database in memory and with a clock the test controls. */
class TestCalendar(app: Application) {
    /** The phone's clock and time zone: [THE_TIME] in UTC, until a test moves them. */
    val clock: TestClock = TestClock(THE_TIME.toInstant(ZoneOffset.UTC).toEpochMilli())

    /** The database, empty. */
    val database: CalendarDatabase = inMemoryTestDatabaseBuilder<CalendarDatabase>(app).addCallback(SecureDelete).build()

    /** What the app class hands out. */
    val services: CalendarServices = CalendarServices(CalendarDatabase.file(app), database, clock, TestIdSource(), zone = { ZoneOffset.UTC })
}

/** Calendar's app class for the check that every screen is behind the app lock: locked from the start, with what `CalendarApp` gives the activity. */
class LockedCalendarApp : LockedAppForTests(CALENDAR), CalendarHost {
    override val calendar: CalendarServices by lazy { TestCalendar(this).services }
}

/** Calendar's app class with the app lock off, for the screenshots and the tests of the activity. */
class UnlockedCalendarApp : UnlockedAppForTests(CALENDAR), CalendarHost {
    /** The database, the clock and the services of the test. */
    val test: TestCalendar by lazy { TestCalendar(this) }

    override val calendar: CalendarServices
        get() = test.services
}
