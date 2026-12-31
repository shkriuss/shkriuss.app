package app.shkriuss.feature.calendar

import android.provider.Settings
import app.shkriuss.core.notify.NotifyState
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.refuseReadsOfShown
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The line about notifications, the question for them, and a tap on one (docs/apps/calendar/spec.md, "Month", point 2, and "The notification", point 3). */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class, qualifiers = "en-rGB")
class RemindersViewModelTest {
    private val phone = ReminderPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val now = CalendarNow(phone.clock, scope, { phone.zone }) { awaitCancellation() }
    private val chosenDay = ChosenDay(now)
    private val snackbars: CalendarSnackbars = CalendarSnackbars(phone.repository, scope, Dispatchers.Unconfined)
    private val models = StartedModels()
    private val sheets = ArrayList<Occurrence>()

    /** What a model let go through. On the phone it would close Calendar. */
    private val failures = CopyOnWriteArrayList<Throwable>()

    private fun model(): RemindersViewModel =
        models.started(RemindersViewModel(phone.reminders, chosenDay, Dispatchers.Unconfined + CoroutineExceptionHandler { _, failure -> failures += failure }))

    @After
    fun close() {
        models.end()
        scope.cancel()
        phone.close()
    }

    @Test
    fun theLineShowsWhyRemindersAreSilentWhileOneIsToCome() {
        val model = model()
        phone.device.allowNotifications(false)
        model.check()
        assertEquals("Nothing is to come", RemindersScreen(), model.state.value)
        val id = phone.addDentist()
        assertEquals(NotifyState.NotAsked, model.state.await { it.silent != null }.silent)

        model.answered()
        assertEquals(NotifyState.Denied, model.state.await { it.silent != NotifyState.NotAsked }.silent)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, model.settingsIntent().action)

        phone.device.allowNotifications(true)
        model.check()
        assertEquals("Notifications can show", null, model.state.await { it.silent == null }.silent)

        phone.device.turnOff(EventReminders.CHANNEL)
        model.check()
        assertEquals(NotifyState.ChannelOff, model.state.await { it.silent != null }.silent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, model.settingsIntent().action)

        phone.delete(id)
        assertEquals(null, model.state.await { it.silent == null }.silent)
    }

    @Test
    fun aSaveThatLeavesAReminderAsksAndNoOtherOne() {
        val model = model()
        phone.device.allowNotifications(false)
        val form = models.started(EventFormViewModel(phone.repository, snackbars, now, Dispatchers.Unconfined, { Locale.UK }, savedWithAReminder = model::ask))
        fun save(target: FormTarget, change: () -> Unit) {
            form.open(target)
            form.state.await { it.form != null }
            change()
            form.save()
            form.state.await { it.form == null }
        }

        save(FormTarget.New(NOV_16)) {
            form.onTitleChange("Lunch")
            form.removeReminder(15)
        }
        assertFalse("It has none", model.state.value.asks)

        save(FormTarget.New(NOV_16)) { form.onTitleChange("Dentist") }
        assertTrue(model.state.await { it.asks }.asks)
        model.closeQuestion()
        assertFalse("Not now", model.state.await { !it.asks }.asks)

        val id = phone.addDentist()
        save(FormTarget.Event(id)) {}
        assertFalse("A Save that wrote nothing", model.state.value.asks)
        save(FormTarget.Event(id)) { form.onTitleChange("Doctor") }
        assertTrue("The next one asks again", model.state.await { it.asks }.asks)

        // The user says no to Android's question.
        model.closeQuestion()
        model.answered()
        save(FormTarget.New(NOV_16)) { form.onTitleChange("Party") }
        model.ask()
        assertFalse("Never again", model.state.value.asks)
    }

    @Test
    fun aTapOpensTheDayAndTheSheetOfItsDateOnceTheAppIsUnlocked() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        now.check()
        val model = model()
        model.unlocked { sheets += it }
        assertEquals("No tap", emptyList<Occurrence>(), sheets)
        model.tapped(id)
        assertEquals("Behind the app lock nothing moves", day("2026-11-18"), chosenDay.current.chosen)
        model.unlocked { sheets += it }
        eventually { sheets.isNotEmpty() }
        assertEquals(EventRef(id, day("2026-11-19")), sheets.single().ref)
        assertEquals(day("2026-11-19"), chosenDay.current.chosen)
        model.unlocked { sheets += it }
        stays { sheets.size == 1 }
    }

    @Test
    fun theDayIsTheOneItHasOnThisPhone() {
        // 00:30 on Friday in Kiritimati is Thursday, 14:30 in Tbilisi.
        val id = phone.add(newEvent("Call", once(timed(day("2026-11-20"), "00:30", "01:00", ZoneId.of("Pacific/Kiritimati"))), reminders = listOf(0)))
        phone.passTo("2026-11-19T14:30")
        val model = model()
        model.tapped(id)
        model.unlocked { sheets += it }
        eventually { sheets.isNotEmpty() }
        assertEquals(day("2026-11-19"), chosenDay.current.chosen)
    }

    @Test
    fun aTapOnWhatIsGoneOrCannotBeReadShowsToday() {
        val id = phone.addStandup()
        phone.passTo("2026-11-18T14:00")
        now.check()
        val model = model()
        phone.delete(id)
        for (tapped in listOf(id, "no-item-has-this-id")) {
            chosenDay.choose(day("2026-12-24"))
            model.tapped(tapped)
            model.unlocked { sheets += it }
            assertEquals(day("2026-11-18"), chosenDay.current.chosen)
        }
        val dentist = phone.addDentist()
        phone.database.refuseReadsOfShown("event")
        chosenDay.choose(day("2026-12-24"))
        model.tapped(dentist)
        model.unlocked { sheets += it }
        stays { chosenDay.current.chosen == day("2026-11-18") && sheets.isEmpty() }
        assertEquals(emptyList<Throwable>(), failures.toList())
    }
}
