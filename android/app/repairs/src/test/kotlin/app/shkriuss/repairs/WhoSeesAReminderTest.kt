package app.shkriuss.repairs

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.money.Money
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.notify.fixtures.ShownNotification
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.NextOne
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What a reminder tells whoever holds the phone, with the app lock on,
 * locked and off, and which screen a tap opens (docs/apps/repairs/spec.md,
 * "The notification"). The keys and the app lock are real ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class WhoSeesAReminderTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val repairs = (app as RepairsTestApp).test
    private val device = NotifyTestDevice(app).also { it.allowNotifications(true) }
    private val id = runBlocking { repairs.services.repository.newEntryId() }

    @After
    fun close() = repairs.services.database.close()

    /** An oil change of the car with a cost and a note. Its next one is tomorrow at 09:00, and that moment comes. */
    private fun remind(): ShownNotification {
        val repository = repairs.services.repository
        val today = Instant.ofEpochMilli(repairs.clock.nowMillis).atZone(ZoneId.systemDefault()).toLocalDate()
        runBlocking {
            val car = checkNotNull(repository.addThing("Car"))
            val content = EntryContent(car, EntryKind.SERVICE, "Oil change", today, Money(18_000, "GEL"), "Rustam, 5W-30", NextOne(today.plusDays(1), 9 * 60))
            check(repository.addEntry(id, content))
        }
        repairs.clock.nowMillis = device.waitingAlarms().single()
        device.fireTheAlarm()
        return checkNotNull(device.shown(id)) { "No reminder shows" }
    }

    /** The title is the name of the channel, which every phone with Repairs has. */
    private fun checkThatItSaysNothing(shown: ShownNotification) {
        assertEquals("Next repairs and services" to app.getString(NotifyR.string.notify_text_hidden), shown.title to shown.text)
        assertEquals("No button", emptyList<String>(), shown.buttons)
    }

    @Test
    @Config(application = UnlockedRepairsApp::class)
    fun withTheAppLockOffItNamesTheThingAndWhatIsDue() {
        val shown = remind()
        assertEquals("Oil change" to "Car · Due today", shown.title to shown.text)
        assertEquals(listOf("Remind me tomorrow"), shown.buttons)
        assertTrue("While the phone is locked, Android asks for its lock first", shown.buttonsNeedUnlock)
    }

    @Test
    @Config(application = AppLockOnRepairsApp::class)
    fun withTheAppLockOnItSaysNothingOfTheEntry() = checkThatItSaysNothing(remind())

    @Test
    @Config(application = LockedRepairsApp::class)
    fun whileRepairsIsLockedItComesAndSaysNothingOfTheEntry() = checkThatItSaysNothing(remind())

    /** Android and other apps can read an intent. */
    @Test
    @Config(application = LockedRepairsApp::class)
    fun aTapOpensRepairsAnewWithNothingButTheId() {
        val tap = checkNotNull(remind().tap)
        assertEquals(id, tap.identifier)
        assertEquals(listOf(RepairsActivity::class.java.name, app.packageName), listOf(tap.component?.className, tap.component?.packageName))
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, tap.flags)
        assertEquals(listOf(null, null, null, null), listOf(tap.extras, tap.data, tap.action, tap.clipData))
        assertFalse(tap.hasExtra(Intent.EXTRA_TEXT))
    }
}
