package app.shkriuss.feature.repairs

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** The app class of the tests with reminders. The receivers of `core/notify` find the [Notify] of the last [RemindersPhone.start] here. */
internal class RemindersTestApp : Application(), NotifyHost {
    override lateinit var notify: Notify
}

/** The one next one of the examples in the specification: "Fri 24 Dec 2027 at 09:00". */
internal val FRIDAY_AT_NINE = NEXT_YEAR

/**
 * The preferences file of the reminders on a disk that a test can fill up.
 * As in Android, what the disk refuses counts in memory until [restart].
 */
internal class ReminderDisk(private val memory: SharedPreferences) : SharedPreferences by memory {
    /** True while the disk takes no write. */
    @Volatile
    var isFull = false

    /** True while the disk takes each write and reports a failure all the same. */
    @Volatile
    var reportsFailure = false

    private var disk: Map<String, *> = memory.all

    /** What the disk holds. */
    val lines: Map<String, *> get() = disk

    /** Repairs stops. What counts next is what the disk holds, or [lines]. */
    fun restart(lines: Map<String, *> = disk) {
        disk = lines
        val editor = memory.edit().clear()
        lines.forEach { (key, value) -> if (value is Long) editor.putLong(key, value) else editor.putString(key, value.toString()) }
        check(editor.commit())
    }

    override fun edit(): SharedPreferences.Editor = Editor(memory.edit())

    private inner class Editor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor by editor {
        override fun clear() = apply { editor.clear() }

        override fun putLong(key: String?, value: Long) = apply { editor.putLong(key, value) }

        override fun commit(): Boolean {
            check(editor.commit())
            if (!isFull) disk = memory.all
            return !isFull && !reportsFailure
        }

        override fun apply() = error("It would not be on the disk yet")
    }
}

/**
 * A phone in London with Repairs on it, in British English and with the
 * 24-hour clock. It is Monday 20 December 2027, 12:00, until a test moves
 * the [clock]. The thread of `core/notify` does its work at once.
 */
internal class RemindersPhone {
    val app: RemindersTestApp = ApplicationProvider.getApplicationContext()
    val device = NotifyTestDevice(app)
    val clock = TestClock()

    @Volatile
    var zone: ZoneId = ZoneId.of("Europe/London")
    val disk = ReminderDisk(app.getSharedPreferences(ReminderFile.NAME, Context.MODE_PRIVATE))

    /** Runs in the moment in which a notification shows. */
    var asItShows: () -> Unit = {}

    /** How often the reminders looked at the clock. */
    val looks = AtomicInteger()

    /** What a tap opens. With an intent that names no screen, no reminder can show. */
    var open: Intent = Intent().setComponent(ComponentName(app, "app.shkriuss.repairs.RepairsActivity"))
    private val database: RepairsDatabase = TestRepairs.memoryDatabase()
    private val ids = TestIdSource()

    lateinit var reminders: RepairsReminders
        private set

    /** The records, whose writes the reminders follow. */
    lateinit var repairs: TestRepairs
        private set

    /** The same records without reminders: what it writes is written as if Repairs stopped right after the transaction. */
    val unfollowed = TestRepairs(database, ids, clock)

    init {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        device.allowNotifications(true)
        clock.nowMillis = millis("2027-12-20T12:00")
        start()
    }

    fun millis(time: String): Long = LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli()

    /** Repairs starts in a new process, with what is on the disk. */
    fun start() {
        disk.restart()
        startWith(disk)
    }

    private fun startWith(file: SharedPreferences) {
        val look = { PhoneReading(clock.nowMillis(), zone, Locale.UK).also { looks.incrementAndGet() } }
        reminders = RepairsReminders(app, database.entries(), ReminderFile(file), look, open) { app.notify }
        repairs = TestRepairs(database, ids, clock, reminders)
        app.notify = Notify(
            context = app,
            channels = listOf(RepairsReminders.CHANNEL),
            source = reminders,
            handler = reminders,
            clock = clock,
            hidesText = {
                asItShows()
                false
            },
            worker = { it.run() },
            buttons = reminders,
            review = reminders,
            later = { _, step -> step() },
        )
        app.notify.start()
    }

    /** The clock goes on to [time], and each alarm fires at its moment, or now if that is over. How many did. */
    fun passTo(time: String): Int {
        val end = millis(time)
        var fired = 0
        while (true) {
            val next = device.waitingAlarms().firstOrNull()?.takeIf { it <= end } ?: break
            clock.nowMillis = maxOf(clock.nowMillis, next)
            device.fireTheAlarm()
            check(++fired < 100) { "An alarm comes again and again" }
        }
        clock.nowMillis = end
        return fired
    }

    /** The phone was off until [time]: no alarm fired. Then it starts, and Repairs with it. */
    fun offUntil(time: String) {
        device.forgetTheAlarms()
        clock.nowMillis = millis(time)
        start()
        passTo(time)
    }

    /** The times of the alarms that wait, as the clock of the phone will show them. */
    fun alarms(): List<String> = device.waitingAlarms().map { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }

    /** The text of the notification of the entry [id], or null if none shows. */
    fun textOf(id: String): String? = device.shown(id)?.text

    /** **Remind me tomorrow** on the notification of the entry [id]. */
    fun putOff(id: String) = device.press(id, 0)

    fun close() = repairs.close()
}
