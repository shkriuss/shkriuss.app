package app.shkriuss.repairs

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.ChannelImportance
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.notify.fixtures.SeenChannel
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.RepairsRepository
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The reminders in the app class that ships, on its own database, threads
 * and clock: that it connects each part to `core/notify`. A forgotten part
 * would show nowhere else. When a reminder comes and what it says is
 * tested in `feature/repairs`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RepairsApp::class, qualifiers = "en-rGB")
class RemindersOfRepairsAppTest {
    private val app: RepairsApp = ApplicationProvider.getApplicationContext()
    private val device = NotifyTestDevice(app).also { it.allowNotifications(true) }
    private val zoneBefore: TimeZone = TimeZone.getDefault()

    /** What Repairs remembers on this phone (docs/apps/repairs/spec.md, "On this phone only"). */
    private val file = app.getSharedPreferences("app.shkriuss.repairs", Context.MODE_PRIVATE)

    @After
    fun close() {
        waitForTheRemindersOf(app)
        runBlocking { app.starting.join() }
        TimeZone.setDefault(zoneBefore)
        app.repairs.database.close()
    }

    /**
     * The threads of the app get there within ten seconds. Meanwhile each
     * alarm fires whose moment is over, as Android does it: one that was
     * set twice also fires twice.
     */
    private fun comes(what: String, isThere: () -> Boolean) {
        repeat(1_000) {
            if (isThere()) return
            if (device.waitingAlarms().any { it <= System.currentTimeMillis() }) device.fireTheAlarm()
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        error("It never came: $what")
    }

    /**
     * A reminder of the oil change, one hour late. Nobody waits for the
     * clock: the next one is in an hour, and then the phone flies two hours
     * to the east. Gives the `id` of the entry once it shows and Repairs has
     * written that it does.
     */
    private fun remind(): String {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val next = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES).plusHours(1)
        val nextOne = NextOne(next.toLocalDate(), next.hour * 60 + next.minute)
        val id = runBlocking {
            val content = EntryContent("", EntryKind.SERVICE, "Oil change", next.toLocalDate(), cost = null, note = "", next = nextOne)
            app.repairs.repository.newEntryId().also { check(app.repairs.repository.addEntry(it, content)) }
        }
        comes("the alarm") { device.waitingAlarms() == listOf(next.toInstant(ZoneOffset.UTC).toEpochMilli()) }
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+2"))
        device.send(Intent.ACTION_TIMEZONE_CHANGED)
        comes("the notification") { device.shown(id) != null }
        comes("the end of the alarm") { file.getLong("mark.$id", 0) >= nextOne.day.toEpochDay() * 1_440 + nextOne.minute }
        return id
    }

    /** A folder is where the keys of the app lock are kept in a file, so nobody can tell whether it is on. */
    private fun makeTheAppLockUncertain() = check(File(app.noBackupFilesDir, "shk-keys/file-key").mkdirs())

    @Test
    fun anAlarmShowsTheReminderAndItsButtonPutsItOff() {
        val id = remind()
        val shown = checkNotNull(device.shown(id))
        assertEquals("Oil change", shown.title)
        assertTrue(shown.text, shown.text.orEmpty().startsWith("Missed: "))
        device.press(id, 0)
        comes("the end of the notification") { device.shown(id) == null }
        comes("the alarm of tomorrow") { (device.waitingAlarms().singleOrNull() ?: 0) > System.currentTimeMillis() }
    }

    /** Android and other apps can read an intent. */
    @Test
    fun aTapOpensRepairsAnewWithNothingButTheId() {
        val id = remind()
        val tap = checkNotNull(device.shown(id)?.tap)
        assertEquals(id, tap.identifier)
        assertEquals(listOf(RepairsActivity::class.java.name, app.packageName), listOf(tap.component?.className, tap.component?.packageName))
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, tap.flags)
        assertEquals(listOf(null, null, null, null), listOf(tap.extras, tap.data, tap.action, tap.clipData))
    }

    @Test
    fun aStartTellsAndroidTheChannelAndLooksAtWhatShows() {
        assertEquals(
            SeenChannel("Next repairs and services", "Shows when the next repair or service of a thing is due.", ChannelImportance.Normal),
            device.channel("next"),
        )
        val id = remind()
        // Repairs stops right after a delete, before the notification goes.
        runBlocking {
            val repository = RepairsRepository(app.repairs.database, Clock.System, IdSource.RandomUuid, app.repairs.repository.files.store, NoReminders, this)
            checkNotNull(repository.deleteEntry(id))
        }
        app.notify.start()
        comes("the end of the notification") { device.shown(id) == null }
    }

    @Test
    fun aReminderOnTheScreenLosesItsWordsOnceTheAppLockMayBeOn() {
        val id = remind()
        makeTheAppLockUncertain()
        ActivityScenario.launch(RepairsActivity::class.java).use {
            comes("the hidden text") { device.shown(id)?.title == "Next repairs and services" }
        }
    }

    @Test
    fun aNewReminderHasNoWordsWhileTheAppLockMayBeOn() {
        makeTheAppLockUncertain()
        val shown = checkNotNull(device.shown(remind()))
        assertEquals("Next repairs and services" to app.getString(NotifyR.string.notify_text_hidden), shown.title to shown.text)
    }
}
