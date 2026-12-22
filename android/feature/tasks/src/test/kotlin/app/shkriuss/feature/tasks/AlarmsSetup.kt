package app.shkriuss.feature.tasks

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.notify.fixtures.ShownNotification
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/** The app class of the tests of Tasks' reminders. It is a [NotifyHost], as `TasksApp` is. */
class NotifyTestApp : Application(), NotifyHost {
    override lateinit var notify: Notify
}

/**
 * Tasks' reminders on Robolectric's Android, as the app class builds
 * them: the services on a database in memory, a clock the test moves, the
 * phone's time zone [zone], which a test can change, and one `Notify`
 * whose worker runs each piece at once. What the notifications show and
 * which alarms wait are read through [device].
 */
internal class AlarmsSetup(var zone: ZoneId = TBILISI) {
    val app = RuntimeEnvironment.getApplication() as NotifyTestApp
    val clock = TestClock()
    val database = memoryDatabase()

    /** One source of ids for every start of the app, so that a new start never makes an id that exists. */
    private val ids = TestIdSource()

    /** The app's keys, on the stand-in for the Keystore. The app has no recovery key until a test gives it one. */
    /** The Sync app on the phone of the test, which counts the pokes it got. */
    val syncApp = CountingSyncApp()

    val keys = SoftwareKeysApp(File(app.filesDir, "shk-keys"), TasksServices.APP_NAME)

    /** What the app lock answers about the text of notifications. */
    var hidesText = false

    /** The screen a tap opens. A test can make it another app's, so that showing a notification fails. */
    var open: Intent = Intent().setComponent(ComponentName(app, "app.shkriuss.feature.tasks.TestScreen"))

    /** Android's alarms and notifications of the app. */
    val device = NotifyTestDevice(app)

    /** The phone-only file of the app's services. A test can make the disk refuse its writes. */
    val disk = RefusingFile(app.getSharedPreferences(TaskBook.FILE, Context.MODE_PRIVATE))

    /** The app, as the services see it: its phone-only file is [disk]. */
    private val context = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            if (name == TaskBook.FILE) disk else super.getSharedPreferences(name, mode)
    }

    var services: TasksServices = newServices()
        private set

    init {
        // The phone's "Use 24-hour format", as in the spec's examples: "09:00".
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        device.allowNotifications(true)
        startTheApp()
    }

    val repository: TasksRepository get() = services.repository
    val alarms: TasksAlarms get() = services.alarms

    /** The app starts, in a new process: new objects on the same database and the same files. */
    fun startTheApp() {
        services = newServices()
        val built = services
        app.notify = Notify(
            app,
            listOf(TasksAlarms.CHANNEL),
            built.alarms,
            built.alarms,
            clock,
            hidesText = { hidesText },
            worker = Executor { it.run() },
            buttons = built.alarms,
            review = built.alarms,
            // The spaced steps of hiding the text of notifications run at once here.
            later = { _, step -> step() },
        )
        app.notify.start()
    }

    private fun newServices() =
        TasksServices(
            context,
            TasksDatabase.file(context),
            database,
            clock,
            ids,
            open,
            notify = { app.notify },
            crypto = keys.crypto,
            zone = { zone },
            work = Dispatchers.Unconfined,
            syncApp = syncApp,
        )

    /** The phone's clock shows [local] in [zone]. */
    fun setClock(local: LocalDateTime) {
        clock.nowMillis = millisOf(local)
    }

    /** The moment of [local] in [zone]. */
    fun millisOf(local: LocalDateTime): Long = local.atZone(zone).toInstant().toEpochMilli()

    /** What the clock shows now. */
    fun reading(): ClockReading = services.time.reading()

    /** Adds a task as the form does, in Inbox, saved at [savedAt]. */
    fun add(title: String, due: Due?, savedAt: LocalDateTime, listId: String = INBOX): Task {
        setClock(savedAt)
        return checkNotNull(runBlocking { repository.addTask(NewTask(title, listId, due)) })
    }

    /** The task [task] as stored now. */
    fun find(task: Task): Task? = runBlocking { repository.findTask(task.id) }

    /** The times of the alarms that wait at Android, soonest first. */
    fun waiting(): List<Long> = device.waitingAlarms()

    /** The notification of [task], if it shows. */
    fun shown(task: Task): ShownNotification? = device.shown(task.id)

    /** Android fires the soonest alarm with the clock at [local], as a broadcast to the receiver of `core/notify`. */
    fun fireAt(local: LocalDateTime) {
        setClock(local)
        device.fireTheAlarm()
    }

    /** The user presses button [index] of the notification of [task] at [local], after the phone's unlock. */
    fun press(task: Task, index: Int, local: LocalDateTime) {
        setClock(local)
        device.press(task.id, index)
    }

    /** What this phone remembers of [task] now, as written. */
    fun entryOf(task: Task): TaskEntry = repository.entries.value[task.id] ?: TaskEntry()
}

/** The index of **Done** among the buttons of a notification. */
internal const val DONE = 0

/** The index of **Snooze 10 min** among the buttons of a notification. */
internal const val SNOOZE = 1

/** A Sync app that passes the check of the suite, gives no answer to `state`, and counts the pokes it got. */
internal class CountingSyncApp : SyncApp {
    /** How many pokes it got. */
    val pokes = AtomicInteger()

    override fun passes(): Boolean = true

    override fun state(): SyncAppAnswer = SyncAppAnswer.NoAnswer

    override fun poke(): Boolean {
        pokes.incrementAndGet()
        return true
    }

    override fun openIntent(): Intent? = null
}

/**
 * A preferences file whose writes the test can make fail, as when the
 * disk is full. While [refuse] is true, a commit changes nothing and
 * returns false. Everything else is the real [file]'s.
 */
internal class RefusingFile(private val file: SharedPreferences) : SharedPreferences by file {
    /** While true, every commit fails and changes nothing. */
    var refuse = false

    override fun edit(): SharedPreferences.Editor = Editor(file.edit())

    /** The real editor of [file], whose commit fails while [refuse] is true. */
    private inner class Editor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor by editor {
        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            editor.putLong(key, value)
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            editor.remove(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            editor.clear()
            return this
        }

        override fun commit(): Boolean = !refuse && editor.commit()

        override fun apply() = error("The phone-only file is written with commit")
    }
}
