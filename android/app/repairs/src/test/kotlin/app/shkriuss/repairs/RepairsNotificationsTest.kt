package app.shkriuss.repairs

import android.Manifest
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsReminders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The reminder of a next one from the screens to the notification and back
 * (docs/apps/repairs/spec.md, "The notification", "Things", point 2, and
 * "As in the other apps"): a tap opens the thing with the form over it,
 * the line says why the reminders are silent, and the question comes
 * before Android's own. What a notification says is in
 * [WhoSeesAReminderTest], and which alarm is set in feature/repairs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsNotificationsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val device = NotifyTestDevice(app)
    private var scenario: ActivityScenario<RepairsActivity>? = null

    @Before
    fun withNotificationsAllowed() {
        use24HourClock()
        device.allowNotifications(true)
    }

    @After
    fun closeTheScreen() {
        scenario?.close()
    }

    /** Starts Repairs with [intent], as the launcher or a tap does, and waits until it shows [ready]. */
    private fun start(ready: String, intent: Intent = Intent(app, RepairsActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
        compose.waitForText(ready)
    }

    /** What a tap on the notification of the entry [id] starts. */
    private fun tapOn(id: String): Intent = Intent(app, RepairsActivity::class.java).setIdentifier(id)

    /** The oil change of the car, with a next one tomorrow at 09:00. */
    private fun oilChange(): String = seed { newEntry(newThing("Car"), next = TOMORROW) }

    private fun nothingShows(text: Int) =
        assertTrue("${words(text)} shows", compose.onAllNodes(hasText(words(text))).fetchSemanticsNodes().isEmpty())

    private fun theFormOfTheOilChangeShowsOver(thing: String) {
        compose.waitFor(heading(R.string.repairs_edit_entry))
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change"))
        compose.waitFor(rowMatcher("$THING, $thing"))
        compose.waitFor(hasText(thing) and isHeading())
        compose.onNode(hasText(words(R.string.repairs_things)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertIsSelected()
    }

    // A tap on a notification.

    @Test
    fun aTapOnTheReminderOpensTheThingWithTheFormOverItWhereLogItIs() {
        val id = oilChange()
        testApp.test.clock.nowMillis = device.waitingAlarms().single()
        device.fireTheAlarm()
        val tap = checkNotNull(checkNotNull(device.shown(id)) { "No reminder shows" }.tap)
        assertEquals(RepairsActivity::class.java.name, tap.component?.className)

        start(ready = words(R.string.repairs_edit_entry), intent = tap)

        theFormOfTheOilChangeShowsOver("Car")
        compose.waitFor(hasText(words(R.string.repairs_log_it)))
    }

    @Test
    fun aTapForAnEntryOfOtherOpensOther() {
        val id = seed { newEntry(next = TOMORROW) }
        start(ready = words(R.string.repairs_edit_entry), intent = tapOn(id))
        theFormOfTheOilChangeShowsOver("Other")
    }

    @Test
    fun aTapForAnEntryThatIsGoneOpensThings() {
        val id = oilChange()
        seed { deleteEntry(id) }

        start(ready = "Car", intent = tapOn(id))

        compose.waitForTheWork()
        compose.onNode(rowMatcher("Car, no entries")).assertExists()
        nothingShows(R.string.repairs_edit_entry)
    }

    @Test
    fun afterATapTurningThePhoneLeavesTheScreenAsTheUserLeftIt() {
        start(ready = words(R.string.repairs_edit_entry), intent = tapOn(oilChange()))
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_edit_entry))

        checkNotNull(scenario).recreate()

        compose.waitFor(rowMatcher("Oil change, "))
        compose.waitForTheWork()
        nothingShows(R.string.repairs_edit_entry)
    }

    /** The tap started the task, so Android passes its intent again when the user opens Repairs from Recents. */
    @Test
    fun openingRepairsAgainFromRecentsDoesNotOpenTheFormOfAnOldTap() {
        start(ready = "Car", intent = tapOn(oilChange()).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))

        compose.waitForTheWork()
        compose.onNode(rowMatcher("Car, 1 entry")).assertExists()
        nothingShows(R.string.repairs_edit_entry)
    }

    // The line and the question.

    @Test
    fun beforeAndroidAskedThingsAndNextSaySoAndAllowExplainsFirst() {
        device.allowNotifications(false)
        oilChange()
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_line_not_asked))
        val line = compose.onNode(hasText(words(R.string.repairs_line_not_asked))).fetchSemanticsNode().boundsInRoot
        val row = compose.onNode(rowMatcher("Car, ")).fetchSemanticsNode().boundsInRoot
        assertTrue("the line is over the things", row.top >= line.bottom)
        compose.destination(R.string.repairs_next)
        compose.waitFor(hasText(words(R.string.repairs_next)) and isHeading())
        compose.waitForText(words(R.string.repairs_line_not_asked))

        compose.tap(R.string.repairs_allow)
        compose.waitForText(words(R.string.repairs_question_title))
        compose.waitForText(words(R.string.repairs_question_text))
        compose.tap(R.string.repairs_not_now)

        compose.waitForGone(hasText(words(R.string.repairs_question_text)))
        compose.waitForText(words(R.string.repairs_line_not_asked))
        checkNotNull(scenario).onActivity { assertNull("Android was not asked", shadowOf(it).lastRequestedPermission) }
    }

    /** A next one whose moment has passed reminds of nothing any more, and an entry without one never did. */
    @Test
    fun withNoReminderToComeThereIsNoLine() {
        device.allowNotifications(false)
        seed {
            val car = newThing("Car")
            newEntry(car, title = "Tyres")
            newEntry(car, next = NextOne(TODAY, 9 * 60))
        }
        start(ready = "Car")
        compose.waitForTheWork()
        nothingShows(R.string.repairs_line_not_asked)
    }

    @Test
    fun aSaveWithANextOneExplainsAndContinueStartsAndroidsQuestion() {
        device.allowNotifications(false)
        saveANewEntry(withNext = true)

        compose.waitForText(words(R.string.repairs_question_text))
        compose.tap(R.string.repairs_continue)

        checkNotNull(scenario).onActivity { activity ->
            val asked = checkNotNull(shadowOf(activity).lastRequestedPermission) { "Android's question was not asked" }
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
        }
        // Robolectric shows no question: the request comes back without a yes, as a no does. The list of the things has the line.
        checkNotNull(scenario).onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForText(words(R.string.repairs_line_denied))
        compose.waitForText(words(R.string.repairs_open_settings))
    }

    @Test
    fun aSaveWithoutANextOneAsksNothing() {
        device.allowNotifications(false)
        saveANewEntry(withNext = false)
        compose.waitForTheWork()
        nothingShows(R.string.repairs_question_text)
    }

    @Test
    fun aSaveWhileNotificationsShowAsksNothing() {
        saveANewEntry(withNext = true)
        compose.waitForTheWork()
        nothingShows(R.string.repairs_question_text)
    }

    @Test
    fun afterANoOpenSettingsOpensAndroidsNotificationPageForRepairs() {
        device.allowNotifications(false)
        testApp.notify.permissionAnswered()
        oilChange()
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_line_denied))

        compose.tap(R.string.repairs_open_settings)

        val opened = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun withTheChannelOffTheLineSaysSoAndOpenSettingsOpensTheChannel() {
        // The start of the app makes the channel.
        testApp.notify.start()
        oilChange()
        device.turnOff(RepairsReminders.CHANNEL)
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_line_channel_off))

        compose.tap(R.string.repairs_open_settings)

        val opened = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(RepairsReminders.CHANNEL.id, opened.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    /** The user allowed the notifications in Android's settings, and comes back. */
    @Test
    fun backFromAndroidsSettingsTheLineIsGone() {
        device.allowNotifications(false)
        testApp.notify.permissionAnswered()
        oilChange()
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_line_denied))

        checkNotNull(scenario).moveToState(Lifecycle.State.CREATED)
        device.allowNotifications(true)
        checkNotNull(scenario).moveToState(Lifecycle.State.RESUMED)

        compose.waitForGone(hasText(words(R.string.repairs_line_denied)))
    }

    /** Adds an oil change to the car, and waits until it is stored and in the list. */
    private fun saveANewEntry(withNext: Boolean) {
        seed { newThing("Car") }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        if (withNext) {
            compose.tap(R.string.repairs_add_next_one)
            compose.waitFor(hasContentDescription(words(R.string.repairs_remove_next_one)))
        }
        compose.tap(R.string.repairs_save)
        compose.waitFor(rowMatcher("Oil change, "))
    }

    private companion object {
        val TOMORROW = NextOne(TODAY.plusDays(1), 9 * 60)

        /** How TalkBack names the row of the thing in the form: "Thing, Car". */
        val THING: String get() = words(R.string.repairs_thing)
    }
}
