package app.shkriuss.feature.water

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.notify.fixtures.ShownNotification
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.water.data.WaterDatabase
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import org.robolectric.RuntimeEnvironment

/** The app class of the tests of Water's reminders. It is a [NotifyHost], as `WaterApp` is. */
class RemindersTestApp : Application(), NotifyHost {
    override lateinit var notify: Notify
}

/**
 * Water's reminders on Robolectric's Android, as the app class builds
 * them: the services on a database in memory, the clock of [clock] in
 * UTC, and one `Notify` whose worker runs each piece at once. What the
 * reminders show and which alarms wait are read through [device].
 */
internal class RemindersSetup(val clock: TestClock) {
    val app = RuntimeEnvironment.getApplication() as RemindersTestApp
    val database = memoryDatabase()

    /** The phone's time zone. A test moves it, as a trip does. */
    var zone: ZoneId = UTC

    /**
     * True makes the next read of [zone] fail, once. The alarm handler
     * reads it first after its first write, so this makes the handler
     * fail inside, and the reads after it work again.
     */
    var nextZoneReadFails = false

    /** True while no record can be saved, as when the phone has no room. A save then fails before it writes. */
    var savingFails = false

    /** One source of ids for every start of the app, so that a new start never makes an id that exists. */
    private val ids = object : IdSource {
        private val real = TestIdSource()

        override fun newId(): String {
            check(!savingFails) { "The record cannot be written" }
            return real.newId()
        }
    }

    /** The app's keys, on the stand-in for the Keystore. The app has no recovery key until a test gives it one. */
    val keys = SoftwareKeysApp(File(app.filesDir, "shk-keys"), WaterServices.APP_NAME)

    /** The Sync app on this phone. It is not installed until a test says so. */
    val syncApp = FakeSyncApp()

    /** What the app lock answers about the text of notifications. */
    var hidesText = false

    /** The screen a tap opens: Today. */
    val open: Intent = Intent().setComponent(ComponentName(app, "app.shkriuss.feature.water.TodayScreen"))

    /** Android's alarms and notifications of the app. */
    val device = NotifyTestDevice(app)

    var services: WaterServices = newServices()
        private set

    init {
        device.allowNotifications(true)
        startTheApp()
    }

    val repository: WaterRepository get() = services.repository
    val reminders: WaterReminders get() = services.reminders
    val time: WaterTime get() = services.time

    /** The app starts, in a new process: new objects on the same database and the same files. */
    fun startTheApp() {
        services = newServices()
        val built = services
        app.notify = Notify(
            app,
            listOf(WaterReminders.CHANNEL),
            built.reminders,
            built.reminders,
            clock,
            hidesText = { hidesText },
            worker = Executor { it.run() },
            buttons = built.reminders,
            review = built.reminders,
            // The spaced steps of hiding the text of notifications run at once here.
            later = { _, step -> step() },
        )
        app.notify.start()
    }

    private fun newServices() = WaterServices(
        app,
        WaterDatabase.file(app),
        database,
        clock,
        ids,
        open,
        notify = { app.notify },
        crypto = keys.crypto,
        zone = ::readZone,
        work = Dispatchers.Unconfined,
        syncApp = syncApp,
    )

    private fun readZone(): ZoneId {
        if (nextZoneReadFails) {
            nextZoneReadFails = false
            error("The time zone cannot be read")
        }
        return zone
    }

    /** The moment of [time] in [zone]. */
    fun millisOf(time: LocalDateTime): Long = this.time.millisOf(time)

    /** The times of the alarms that wait at Android. Water has one at most. */
    fun waiting(): List<Long> = device.waitingAlarms()

    /** Water's reminder, if it shows. */
    fun reminder(): ShownNotification? = device.shown(WaterReminders.KEY)
}
