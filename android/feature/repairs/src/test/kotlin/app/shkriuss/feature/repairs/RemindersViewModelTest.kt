package app.shkriuss.feature.repairs

import android.provider.Settings
import app.shkriuss.core.notify.NotifyState
import app.shkriuss.core.testing.StartedModels
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The line about notifications, the question for them, and a tap on one (docs/apps/repairs/spec.md, "Things" and "The notification"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class RemindersViewModelTest {
    private val phone = RemindersPhone()
    private val repairs = phone.repairs
    private val models = StartedModels()

    /** What a tap opened, in order. */
    private val opened = mutableListOf<String>()
    private val model = models.started(
        RemindersViewModel(phone.reminders, repairs.repository, { opened += "thing $it" }, { opened += "entry $it" }, EmptyCoroutineContext),
    )

    @After
    fun close() {
        models.end()
        phone.close()
    }

    private fun addWithNext(thing: String = OTHER) = repairs.add(content(thing, next = FRIDAY_AT_NINE))

    /** What Android's settings say while Repairs is away. */
    private fun allow(allowed: Boolean) {
        phone.device.allowNotifications(allowed)
        model.check()
    }

    @Test
    fun theLineShowsOnlyWhileANextOneIsStillToRemindAndNotificationsCannotShow() {
        allow(false)
        assertNull("Nothing to come", model.silence.value)
        val id = addWithNext()
        assertEquals(NotifyState.NotAsked, model.silence.waitFor { it != null })
        phone.passTo("2027-12-24T09:00")
        model.silence.waitFor { it == null }
        repairs.change(id, EntryChanges(next = To(NextOne(FRIDAY_AT_NINE.day.plusDays(1), 540))))
        model.silence.waitFor { it == NotifyState.NotAsked }
        allow(true)
        model.silence.waitFor { it == null }
        phone.device.turnOff(RepairsReminders.CHANNEL)
        assertNull("Not before Repairs comes back", model.silence.value)
        model.check()
        assertEquals(NotifyState.ChannelOff, model.silence.waitFor { it != null })
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, model.settingsIntent().action)
    }

    @Test
    fun repairsAsksUntilAndroidDid() {
        allow(false)
        assertEquals(false, model.isAsking.value)
        model.ask()
        assertTrue(model.isAsking.value)
        // "Not now".
        model.closeQuestion()
        assertEquals(false, model.isAsking.value)
        model.ask()
        assertTrue("Again after the next Save", model.isAsking.value)
        // "Continue", and then the user says no.
        model.closeQuestion()
        model.answered()
        model.ask()
        assertEquals("Android asks once", false, model.isAsking.value)
        addWithNext()
        assertEquals(NotifyState.Denied, model.silence.waitFor { it != null })
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, model.settingsIntent().action)
    }

    @Test
    fun whoeverAllowsNotificationsIsNotAsked() {
        allow(true)
        model.ask()
        assertEquals(false, model.isAsking.value)
    }

    @Test
    fun aTapOpensTheThingAndTheFormOnceTheAppLockIsOpen() {
        val car = repairs.addThing("Car")
        val id = addWithNext(car)
        model.tapped(id)
        staysSo { opened.isEmpty() }
        model.unlocked()
        waitUntil { opened.size == 2 }
        assertEquals(listOf("thing $car", "entry $id"), opened)
        model.unlocked()
        staysSo { opened.size == 2 }
    }

    @Test
    fun aTapOnAnEntryOfOtherOpensOther() {
        val car = repairs.addThing("Car")
        val ids = listOf(addWithNext(), addWithNext(car), addWithNext("0b1c2d3e-0000-4000-8000-000000000009"))
        runBlocking { repairs.repository.deleteThing(car, counted = emptySet()) }
        ids.forEachIndexed { index, id ->
            model.tapped(id)
            model.unlocked()
            waitUntil { opened.size == 2 * (index + 1) }
        }
        assertEquals(ids.flatMap { listOf("thing ", "entry $it") }, opened)
    }

    /** Its form opens, with no next one and no **Log it**. */
    @Test
    fun aTapOnAnEntryThatWasLoggedMeanwhileOpensItsForm() {
        val id = addWithNext()
        repairs.add(logged = LoggedEntry(id, FRIDAY_AT_NINE))
        model.tapped(id)
        model.unlocked()
        waitUntil { opened == listOf("thing ", "entry $id") }
    }

    @Test
    fun aTapOnAnEntryThatIsGoneOrCannotBeReadOpensNothing() {
        val id = addWithNext()
        runBlocking { repairs.repository.deleteEntry(id) }
        val unread = addWithNext()
        listOf(id, "nothing-has-this").forEach {
            model.tapped(it)
            model.unlocked()
        }
        repairs.hide("entry")
        model.tapped(unread)
        model.unlocked()
        staysSo { opened.isEmpty() }
    }
}
