package app.shkriuss.feature.calendar

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the app class starts: the sweep of every start
 * (docs/apps/calendar/spec.md, "Deleting and the wipe", points 4 and 6),
 * and how the writes and the reminders belong together.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class CalendarServicesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val databaseFile = CalendarDatabase.file(ApplicationProvider.getApplicationContext())
    private val database = CalendarDatabase.open(databaseFile)
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val app: RemindersTestApp = ApplicationProvider.getApplicationContext()
    private val keystore = SoftwareKeysApp(File(app.filesDir, "shk-keys"), CalendarServices.APP_NAME)
    private val syncApp = FakeSyncApp()
    private val services = CalendarServices(
        app,
        databaseFile,
        database,
        clock,
        ids,
        Intent().setComponent(ComponentName(app, "app.shkriuss.calendar.CalendarActivity")),
        notify = { app.notify },
        keystore.crypto,
        Dispatchers.Unconfined,
        zone = { TBILISI },
        syncApp = syncApp,
    )

    /** The repository of an earlier run of Calendar, which stopped before its Undo ended. */
    private val earlier = CalendarRepository(database, clock, ids, checkpoint = { true })

    @Before
    fun startNotify() {
        val reminders = services.reminders
        app.notify = Notify(app, listOf(EventReminders.CHANNEL), reminders, reminders, clock, hidesText = { false }, worker = { it.run() }, buttons = reminders)
    }

    @After
    fun close() {
        // The work of a start ends first, or it finds the database closed.
        val running = services.scope.coroutineContext.job
        runBlocking { withTimeout(LONGEST_MILLIS) { running.cancelAndJoin() } }
        database.close()
    }

    private fun add(title: String): String = runBlocking {
        val before = database.events().every().map { it.record.id }
        earlier.addEvent(newEvent(title, STANDUP))
        database.events().every().map { it.record.id }.single { it !in before }
    }

    private fun titleOf(id: String): String? = runBlocking { database.events().find(id)?.title }

    @Test
    fun aStartWipesWhatAStopLeftDeletedAndWhatLost() {
        val standup = add("Standup")
        runBlocking {
            earlier.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
            val changed = database.occurrences().every().single()
            database.put(changed.copy(record = changed.record.copy(id = "00000000-0000-4000-8000-0000000000ff", updatedAt = 5), title = "Lost"))
        }
        val dentist = add("Dentist")
        runBlocking { earlier.deleteEvent(dentist) }

        services.start()

        eventually { titleOf(dentist) == "" }
        eventually { runBlocking { database.occurrences().every() }.map { it.title }.toSet() == setOf("Changed", "") }
        assertEquals("Standup", titleOf(standup))
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val id = add("Standup")
        runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = id) { services.repository.deleteEvent(id)?.let(CalendarMessage::Deleted) } }
        services.start()
        stays { titleOf(id) == "Standup" }
        services.snackbars.endUndo()
        eventually { titleOf(id) == "" }
    }

    @Test
    fun aSaveSetsTheAlarmOfItsEvent() {
        runBlocking { services.repository.addEvent(newEvent("Birthday", once(allDay(NOV_16)), reminders = listOf(-600))) }
        assertEquals("At 10:00 in the zone of the phone", listOf(millisOf(NOV_16.atTime(10, 0))), NotifyTestDevice(app).waitingAlarms())
        assertEquals(1, ReminderMemory.of(app).all().size)
    }

    /** Checks that [write] pokes the Sync app [times] times. A poke comes from another thread, so one that this test sends after it has to come last. */
    private fun assertPokes(what: String, times: Int, write: suspend () -> Unit) {
        val before = syncApp.pokes.get()
        runBlocking {
            write()
            eventually { syncApp.pokes.get() >= before + times }
            val last = if (services.sync.now(withLine = false)?.isOn == true) 1 else 0
            services.sync.poke().join()
            assertEquals(what, times, syncApp.pokes.get() - before - last)
        }
    }

    @Test
    fun eachWriteOfCalendarsOwnPokesTheSyncAppWhileSyncIsOn() {
        val repository = services.repository
        val snackbars = services.snackbars
        keystore.crypto.setup.storeDerivedKeys(keystore.crypto.setup.createRecoveryKey())
        assertPokes("Sync is off", 0) { repository.addEvent(newEvent("Standup", STANDUP)) }
        assertPokes("Turned on", 1) { services.sync.setOn(true) }

        val id = runBlocking { database.events().every() }.single().record.id
        assertPokes("A save", 1) { repository.changeEvent(id, EventEdit(wasAllDay = false, title = "New", reminders = listOf(15))) }
        assertPokes("A save of nothing", 0) { repository.changeEvent(id, EventEdit(wasAllDay = false, title = "New")) }
        assertPokes("A tick of Show", 1) { repository.flipShown(ShownGroup.MINE) }
        var work = ""
        assertPokes("A new calendar", 1) { work = checkNotNull(repository.addCalendar("Work", CalendarColour.TEAL)).id }
        assertPokes("Its new name", 1) { repository.changeCalendar(work, name = "Job") }
        assertPokes("A changed date", 1) { repository.changeDate(id, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed")) }
        assertPokes("A delete", 1) { snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEvent(id)?.let(CalendarMessage::Deleted) } }
        assertPokes("Its Undo", 1) { snackbars.undo() }
        assertPokes("Another delete", 1) { snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEvent(id)?.let(CalendarMessage::Deleted) } }
        assertPokes("The wipe at the end of an Undo: now the deletion can go", 1) { snackbars.endUndo() }
        assertPokes("A delete whose Undo never ends, as when Calendar stops", 1) { repository.deleteCalendar(work, emptySet()) }
        assertPokes("A start that wipes it", 1) { services.start() }
        assertPokes("A start with nothing to sweep", 0) { services.start() }
    }

    @Test
    fun aSnoozeAndAReminderPokeNothing() {
        val repository = services.repository
        assertPokes("Turned on", 1) { services.sync.setOn(true) }
        val device = NotifyTestDevice(app).apply { allowNotifications(true) }
        assertPokes("A new event", 1) { repository.addEvent(newEvent("Dentist", once(timed(NOV_16, "14:00", "15:00")), reminders = listOf(15))) }
        val id = runBlocking { database.events().every() }.single().record.id
        clock.nowMillis = millisOf(NOV_16.atTime(13, 45))
        assertPokes("A reminder", 0) { device.fireTheAlarm() }
        assertEquals(1, device.shownCount())
        assertPokes("A press of Snooze", 0) { device.press(id, 0) }
        assertEquals("The snooze runs", listOf(millisOf(NOV_16.atTime(13, 55))), device.waitingAlarms())
    }

    /** What the page of another phone leaves to do here, with the parts put together as the app has them. */
    @Test
    fun aPageOfAnotherPhoneIsFollowedByTheRemindersAndByTheSweepOfWhatLost() {
        val server = TestServer(temporary)
        server.giveKeysTo(keystore.crypto)
        val other = SyncingPhone(server, 1, clock)
        assertPokes("Turned on", 1) { services.sync.setOn(true) }
        val standup = runBlocking { other.addStandup() }
        fromTheOther(server, other)
        assertPokes("What sync took pokes nothing", 0) { fromTheOther(server, other) }
        assertPokes("A changed date", 1) { services.repository.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Here")) }
        clock.advanceBy(60_000)
        runBlocking { other.repository.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "There", reminders = listOf(30))) }

        assertPokes("What lost is deleted here, and that goes", 1) { fromTheOther(server, other) }

        assertEquals(setOf("", "There"), runBlocking { database.occurrences().every() }.map { it.title }.toSet())
        assertEquals(
            "The event, and of the changed date only the record that counts",
            listOf(millisOf(NOV_16.atTime(13, 45)), millisOf(day("2026-11-19").atTime(13, 30))),
            NotifyTestDevice(app).waitingAlarms(),
        )
        other.close()
    }

    @Test
    fun aPageLeavesADateThatLostWhileTheUndoOfThatDateIsOpen() {
        val server = TestServer(temporary)
        server.giveKeysTo(keystore.crypto)
        val other = SyncingPhone(server, 1, clock)
        runBlocking { services.sync.setOn(true) }
        val standup = runBlocking { other.addStandup() }
        fromTheOther(server, other)
        clock.advanceBy(60_000)
        runBlocking { other.renameDate(standup, "2026-11-19", "There") }
        clock.advanceBy(60_000)
        // Deleted here later, so the change that now comes loses, but after Undo it is the only one.
        runBlocking {
            services.snackbars.offer(services.snackbars.leaveCount(), deleting = standup) {
                CalendarMessage.Deleted((services.repository.deleteDate(standup, day("2026-11-19")) as DateDelete.Deleted).undo)
            }
        }
        fromTheOther(server, other)
        fun there() = runBlocking { database.occurrences().every() }.filter { !it.record.isDeleted && it.cancelled == 0 }.map { it.title }
        assertEquals(listOf("There"), there())
        services.snackbars.undo()
        eventually { runBlocking { database.occurrences().every() }.count { it.record.isDeleted } == 1 }
        assertEquals(listOf("There"), there())
        other.close()
    }

    @Test
    fun aPageThatWipesLeavesNothingInTheFiles() {
        val server = TestServer(temporary)
        server.giveKeysTo(keystore.crypto)
        val other = SyncingPhone(server, 1, clock)
        runBlocking { services.sync.setOn(true) }
        val id = runBlocking { other.add(newEvent("Dentist", STANDUP)) }
        fromTheOther(server, other)
        fun inTheFiles() = listOf("", "-wal").any { "Dentist" in File(app.getDatabasePath(databaseFile.name).path + it).readText(Charsets.ISO_8859_1) }
        assertTrue(inTheFiles())
        clock.advanceBy(60_000)
        runBlocking { other.deleteForGood(id) }
        fromTheOther(server, other)
        assertEquals("", titleOf(id))
        assertFalse("The words of a deleted event are still in a file", inTheFiles())
        other.close()
    }

    /** Sends what [other] wrote to [server], and gives this phone the page through the courier, as the Sync app does. */
    private fun fromTheOther(server: TestServer, other: SyncingPhone) {
        runBlocking { other.sync.sync() }
        val status = checkNotNull(courier(server, Courier.STATUS)?.getByteArray(Courier.BYTES))
        check(status.isNotEmpty())
        val page = temporary.newFile().apply { writeBytes(server.fetch(cursor, most = 100)) }
        val answer = courier(server, Courier.IMPORT) { putParcelable(Courier.PAGE, ParcelFileDescriptor.open(page, ParcelFileDescriptor.MODE_READ_ONLY)) }
        assertEquals(Courier.RESULT_TAKEN, answer?.getString(Courier.RESULT))
        cursor = checkNotNull(answer).getLong(Courier.CURSOR)
    }

    /** How far this phone has fetched. */
    private var cursor = 0L

    private fun courier(server: TestServer, method: String, more: Bundle.() -> Unit = {}): Bundle? = services.courier.answer(
        method,
        Bundle().apply {
            putInt(Courier.VERSION_KEY, Courier.VERSION)
            putByteArray(Courier.SERVER_ID, server.id.toBytes())
            putByteArray(Courier.EPOCH, server.epoch.toBytes())
            putByteArray(Courier.DEVICE_ID, ByteArray(16) { 1 })
            putInt(Courier.KEY_ID, keystore.crypto.records.keyIds().current.value)
            more()
        },
    )

    @Test
    fun theChosenDayIsTodayInTheZoneOfThePhone() {
        assertEquals(MonthDays(NOV_16, NOV_16), services.chosenDay.current)
        assertEquals("calendar", CalendarServices.APP_NAME.toString())
    }

    @Test
    fun aScreenOfAnotherAppHasNoCalendar() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.calendarServices }
    }
}
