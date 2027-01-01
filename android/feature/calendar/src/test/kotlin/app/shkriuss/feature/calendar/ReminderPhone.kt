package app.shkriuss.feature.calendar

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The app class of the tests of the reminders, through which the receivers of `core/notify` find the [Notify] of the last [ReminderPhone.start]. */
internal class RemindersTestApp : Application(), NotifyHost {
    override lateinit var notify: Notify
}

/**
 * A phone in Tbilisi with Calendar on it, in British English with the
 * 24-hour clock: Android's alarms and notifications, a database in memory,
 * and a clock that starts on Monday 16 November 2026 at 09:30 and moves
 * only when the test says so. Each [start] is a new start of Calendar.
 */
internal class ReminderPhone {
    val app: RemindersTestApp = ApplicationProvider.getApplicationContext()
    val device: NotifyTestDevice = NotifyTestDevice(app)
    val clock: TestClock = clockAt()
    var zone: ZoneId = TBILISI
    var hidesText: Boolean = false

    /** Runs once, right before the next notification shows. */
    var beforeTheNextOneShows: (() -> Unit)? = null

    /** Runs once, right after the reminders looked at the clock the next time. */
    var afterTheNextLookAtTheClock: (() -> Unit)? = null
    val database: CalendarDatabase = memoryDatabase()
    private val ids = TestIdSource()

    /** Work for the thread of `core/notify`, while it is busy with something else. Null while it does everything at once. */
    private var queue: ArrayDeque<Runnable>? = null
    private val seen = HashSet<Pair<String, Long>>()

    lateinit var reminders: EventReminders
        private set
    lateinit var repository: CalendarRepository
        private set

    /** Another way to write, whose writes nothing follows: as if Calendar stopped right after the transaction. */
    val unfollowed: CalendarRepository = CalendarRepository(database, clock, ids, checkpoint = { true })

    init {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        device.allowNotifications(true)
        start()
    }

    /** Calendar starts. With [memory] from [onDisk] in a new process. With [open] that names no screen, no reminder can show. */
    fun start(memory: ReminderMemory = ReminderMemory.of(app), open: Intent = Intent().setComponent(ComponentName(app, "app.shkriuss.calendar.CalendarActivity"))) {
        reminders = EventReminders(app, ReminderReads(database), memory, ::look, open) { app.notify }
        repository = CalendarRepository(database, clock, ids, checkpoint = { true }, reminders = reminders)
        app.notify = Notify(
            context = app,
            channels = listOf(EventReminders.CHANNEL),
            source = reminders,
            handler = reminders,
            clock = clock,
            hidesText = {
                beforeTheNextOneShows?.also { beforeTheNextOneShows = null }?.invoke()
                hidesText
            },
            worker = { work -> queue?.addLast(work) ?: work.run() },
            buttons = reminders,
            review = reminders,
            later = { _, step -> step() },
        )
        app.notify.start()
    }

    private fun look(): CalendarClock = CalendarClock(clock.nowMillis(), zone).also {
        afterTheNextLookAtTheClock?.also { afterTheNextLookAtTheClock = null }?.invoke()
    }

    /** What the thread of `core/notify` would do during [block] comes after it. */
    fun <T> whileTheWorkerIsBusy(block: () -> T): T {
        val waiting = ArrayDeque<Runnable>().also { queue = it }
        return block().also {
            queue = null
            waiting.forEach { it.run() }
        }
    }

    /** What the thread of `core/notify` would do during [block] never happens: Calendar stops in it. */
    fun <T> whichStopsCalendar(block: () -> T): T {
        queue = ArrayDeque()
        return block().also { queue = null }
    }

    fun millis(time: String): Long = millisOf(LocalDateTime.parse(time), zone)

    /** Sets the clock to [time], such as `2026-11-16T13:45`. No alarm fires. */
    fun setClock(time: String) {
        clock.nowMillis = millis(time)
    }

    /** Lets the time pass until [time]. Android fires each alarm at its moment. Gives what showed then: "Mon 16 Nov 13:45 Standup: 14:00". */
    fun passTo(time: String): List<String> {
        val end = millis(time)
        val shows = ArrayList<String>()
        while (true) {
            val next = device.waitingAlarms().firstOrNull()?.takeIf { it <= end } ?: break
            clock.nowMillis = maxOf(clock.nowMillis, next)
            device.fireTheAlarm()
            shows += newOnScreen()
        }
        clock.nowMillis = end
        return shows
    }

    /** What is on screen that this has not given yet, with the time of the clock. */
    fun newOnScreen(): List<String> = itemIds().mapNotNull { id -> device.shown(id)?.takeIf { seen.add(id to it.atMillis) } }.map { "${at(clock.nowMillis)} ${it.title}: ${it.text}" }

    /** The times of the alarms that wait, on the clock of the phone. */
    fun alarms(): List<String> = device.waitingAlarms().map(::at)

    private fun at(millis: Long): String = WRITTEN.format(Instant.ofEpochMilli(millis).atZone(zone))

    private fun itemIds(): List<String> = runBlocking { database.events().every().map { it.record.id } + database.occurrences().every().map { it.record.id } }

    /** What the phone-only file holds. */
    fun remembered(): Map<String, Remembered> = ReminderMemory.of(app).all()

    /** Adds [event] and gives its `id`. */
    fun add(event: NewEvent, with: CalendarRepository = repository): String = runBlocking {
        val before = database.events().every().map { it.record.id }.toSet()
        check(with.addEvent(event) is Saved.Added)
        database.events().every().map { it.record.id }.single { it !in before }
    }

    /** "Standup" of the spec: every 2 weeks on Mon and Thu at 14:00, 1 day and 15 minutes before. */
    fun addStandup(with: CalendarRepository = repository, reminders: List<Int> = listOf(15, 1_440)): String =
        add(newEvent("Standup", STANDUP, place = "Room 2", reminders = reminders), with)

    /** "Dentist": once, on Monday 16 November from 14:00 to 15:00, 15 minutes before. */
    fun addDentist(with: CalendarRepository = repository, reminders: List<Int> = listOf(15)): String =
        add(newEvent("Dentist", once(timed(NOV_16, "14:00", "15:00")), reminders = reminders), with)

    fun change(id: String, edit: EventEdit, with: CalendarRepository = repository) = runBlocking { check(with.changeEvent(id, edit) == Saved.Stored) }

    /** Changes one date alone, and gives the `id` of its record. */
    fun changeDate(id: String, day: String, edit: EventEdit, with: CalendarRepository = repository): String = runBlocking {
        check(with.changeDate(id, day(day), edit) == Saved.Stored)
        database.occurrences().every().single { it.originalDay == StoredDays.of(day(day)) }.record.id
    }

    fun delete(id: String, with: CalendarRepository = repository): Undo = runBlocking { checkNotNull(with.deleteEvent(id)) }

    fun deleteDate(id: String, day: String, with: CalendarRepository = repository): Undo = runBlocking { (with.deleteDate(id, day(day)) as DateDelete.Deleted).undo }

    fun undo(undo: Undo, with: CalendarRepository = repository) = runBlocking { check(with.undo(undo)) }

    /** A restore that takes the events whose `id`s [write] gives, once it has written them. */
    fun restore(write: () -> List<String>) = runBlocking {
        reminders.followingARestore { write().associateWith { checkNotNull(repository.findEvent(it)).timingKey } }
    }

    /** The day that a tap on the notification of [id] opens, or null if it is gone. */
    fun tapOpens(id: String): LocalDate? = runBlocking { withTimeout(LONGEST_MILLIS) { reminders.occurrenceOf(id) } }?.originalDay

    fun close() = database.close()

    private companion object {
        val WRITTEN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)
    }
}
