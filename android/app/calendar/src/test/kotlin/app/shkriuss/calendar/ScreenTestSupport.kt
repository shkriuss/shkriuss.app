package app.shkriuss.calendar

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.CalendarRepository
import app.shkriuss.feature.calendar.EventRepeat
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.NewEvent
import app.shkriuss.feature.calendar.OwnCalendar
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RepeatKind
import app.shkriuss.feature.calendar.Saved
import app.shkriuss.feature.calendar.ShownGroup
import app.shkriuss.feature.calendar.Span
import app.shkriuss.feature.calendar.Times
import app.shkriuss.feature.calendar.Timing
import app.shkriuss.feature.calendar.ui.CalendarFormat
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoField
import java.util.Locale
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: CalendarTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as CalendarTestApp

/** Writes what a test starts with, as the user would have. */
fun <T> seed(write: suspend CalendarRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** The day of [THE_TIME]: Monday 16 November 2026. */
val TODAY: LocalDate = THE_TIME.toLocalDate()

/** What the screens write, in the test's language and with the 24-hour clock. */
val format: CalendarFormat
    get() = CalendarFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.getDefault(), is24Hour = true)

/** From [start] to [end], such as `14:00`, on the clock of [zone], on [day] and until [endDay]. */
fun timed(day: LocalDate, start: String, end: String, endDay: LocalDate = day, zone: String = "Asia/Tbilisi"): Span =
    Span(day, endDay, Times(minuteOf(start), minuteOf(end), zone))

private fun minuteOf(time: String): Int = LocalTime.parse(time).get(ChronoField.MINUTE_OF_DAY)

/** All day, from [day] to [endDay]. */
fun allDay(day: LocalDate, endDay: LocalDate = day): Span = Span(day, endDay, times = null)

/** "Standup" of the specification: every 2 weeks on Mon and Thu, 14:00 to 15:00, from today. */
val STANDUP: Timing = Timing(timed(TODAY, "14:00", "15:00"), EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)))

/** Adds a calendar as its dialog would have. */
suspend fun CalendarRepository.newCalendar(name: String, colour: CalendarColour = CalendarColour.BLUE): OwnCalendar = checkNotNull(addCalendar(name, colour))

/** Adds an event as the form would have, in [calendar] or My calendar, and gives its `id`. */
suspend fun CalendarRepository.newEvent(
    title: String,
    timing: Timing,
    calendar: OwnCalendar? = null,
    place: String = "",
    note: String = "",
    reminders: List<Int> = emptyList(),
): String {
    val before = eventIds()
    check(addEvent(NewEvent(calendar?.id ?: MY_CALENDAR, title, place, note, timing, reminders)) is Saved.Added)
    return (eventIds() - before).single()
}

/** Adds an event that does not repeat. */
suspend fun CalendarRepository.newEvent(title: String, span: Span, calendar: OwnCalendar? = null, place: String = ""): String =
    newEvent(title, Timing(span, repeat = null), calendar, place)

/** Adds "Standup" and lets [device] show the reminder of Thursday's, which comes on Wednesday at 14:00. Gives its `id`. */
fun standupOnScreen(device: NotifyTestDevice): String {
    val id = seed { newEvent("Standup", STANDUP, reminders = listOf(1_440)) }
    testApp.test.setClock(THE_TIME.withHour(14).withMinute(0).plusDays(2))
    device.fireTheAlarm()
    checkNotNull(device.shown(id)) { "No reminder shows" }
    return id
}

private suspend fun eventIds(): Set<String> = testApp.test.database.events().changedSince(0, Int.MAX_VALUE).mapTo(HashSet()) { it.record.id }

/** The titles of the events that are not deleted, as the database holds them now. */
fun storedTitles(): List<String> = runBlocking { testApp.test.database.events().changedSince(0, Int.MAX_VALUE) }.filter { it.record.deletedAt == null }.map { it.title }

/** The names of the calendars that are not deleted, as the database holds them now. */
fun storedCalendars(): List<String> = runBlocking { testApp.test.database.calendars().changedSince(0, Int.MAX_VALUE) }.filter { it.record.deletedAt == null }.map { it.name }

/** Leaves the holidays and the feasts out of Month and Upcoming, as their ticks in Settings do. */
fun hideTheHolidays() = seed {
    flipShown(ShownGroup.HOLIDAYS)
    flipShown(ShownGroup.FEASTS)
}

/** Every write to the table [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        it.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/**
 * Every read of the table [table] fails from now on, as when the database
 * cannot be read, and the screens read it again: its column `deletedAt` has
 * another name, and a write of each row tells Room the table changed. The
 * table needs a row.
 */
fun refuseReadsOf(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("ALTER TABLE $table RENAME COLUMN deletedAt TO gone")
        it.executeSQL("UPDATE $table SET id = id")
    }
}

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/** The button of the navigation that shows the words of string [label]. */
fun destination(label: Int): SemanticsMatcher = hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading()

/** Taps the destination [label] in the navigation. */
fun ComposeTestRule.goTo(label: Int) = tap(destination(label))

/** The phone's "Use 24-hour format", as in the examples of the specification: "14:00". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A window from 840dp: the Pixel Tablet. */
const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"

/** A window too narrow for seven days of 48dp, as on a phone with split screen or a large display size. */
const val NARROW = "w320dp-h640dp-normal-notlong-notround-port-420dpi"

/**
 * Opens Settings, and waits until it shows all of its sections. The
 * calendars come once the database was read, and Backup, Sync and Security
 * once the keys and the state of sync were, on threads Compose does not wait
 * for.
 */
fun ComposeTestRule.openSettings() {
    goTo(R.string.calendar_settings)
    waitForText(words(R.string.calendar_orthodox_feasts))
    waitForTheKeys()
}

/** Waits until Settings shows Backup, Sync and Security, which come together once the keys and the state of sync were read. */
fun ComposeTestRule.waitForTheKeys() {
    waitFor(rowMatcher("${words(SecurityR.string.sec_settings_app_lock)}, "))
    waitForText(words(SyncR.string.appsync_switch))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** Opens Licences from Settings. */
fun ComposeTestRule.openLicences() {
    openSettings()
    tap(DesignR.string.shk_licences)
    waitForText(words(DesignR.string.shk_licences_intro, "Calendar"))
}
