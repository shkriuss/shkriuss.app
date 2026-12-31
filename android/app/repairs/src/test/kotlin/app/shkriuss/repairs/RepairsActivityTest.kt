package app.shkriuss.repairs

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.Lifecycle.State.CREATED
import androidx.lifecycle.Lifecycle.State.RESUMED
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryFormViewModel
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.RepairsMessage
import app.shkriuss.feature.repairs.ThingViewModel
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What `RepairsActivity` tells the services when it comes, goes and turns
 * (docs/apps/repairs/spec.md, "Deleting and the wipe", and
 * docs/security/crypto-design.md, "Keys in memory"), and what it takes from
 * an app that starts it: nothing but the entry of a tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsActivityTest {
    private val app = ApplicationProvider.getApplicationContext<UnlockedRepairsApp>()
    private val repairs = app.repairs
    private val language: Locale = Locale.getDefault()

    @After
    fun theLanguageOfTheOtherTests() = Locale.setDefault(language)

    /** An entry whose **Undo** shows. */
    private fun deletedEntry(): Pair<String, RepairsMessage> = runBlocking {
        val id = repairs.repository.newEntryId()
        val oilChange = EntryContent(OTHER, EntryKind.SERVICE, "Oil change", repairs.now.reading.value.today, cost = null, note = "", next = null)
        check(repairs.repository.addEntry(id, oilChange, emptyList(), logged = null))
        val snackbars = repairs.snackbars
        id to checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { repairs.repository.deleteEntry(id)?.let(RepairsMessage::Deleted) })
    }

    private fun titleOf(id: String): String? = runBlocking { repairs.database.entries().find(id)?.title }

    private fun fileKeysUsable(): Boolean = runBlocking { repairs.fileKeysUsable.first() }

    @Test
    fun whenRepairsLeavesTheScreenItsUndoEndsAndTheEntryIsWiped() {
        ActivityScenario.launch(RepairsActivity::class.java).use { scenario ->
            val (id, message) = deletedEntry()
            assertEquals(message to "Oil change", repairs.snackbars.current.value to titleOf(id))
            scenario.moveToState(CREATED)
            assertNull(repairs.snackbars.current.value)
            runBlocking { withTimeout(5_000) { while (titleOf(id) != "") delay(5) } }
        }
    }

    @Test
    fun whenThePhoneIsTurnedTheUndoStays() {
        ActivityScenario.launch(RepairsActivity::class.java).use { scenario ->
            val (id, message) = deletedEntry()
            scenario.recreate()
            // A wipe would come a moment later, on another thread.
            Thread.sleep(250)
            assertEquals(message to "Oil change", repairs.snackbars.current.value to titleOf(id))
        }
    }

    @Test
    fun noFileKeyIsUsedWhileRepairsIsAway() {
        val usable = mutableListOf(fileKeysUsable())
        ActivityScenario.launch(RepairsActivity::class.java).use { scenario ->
            usable += fileKeysUsable()
            scenario.recreate()
            usable += fileKeysUsable()
            scenario.moveToState(CREATED)
            usable += fileKeysUsable()
            scenario.moveToState(RESUMED)
            usable += fileKeysUsable()
        }
        usable += fileKeysUsable()
        assertEquals("before, shown, turned, away, back, closed", listOf(false, true, true, false, true, false), usable)
    }

    @Test
    fun whenItComesBackItReadsTheDayAndTheLanguage() {
        ActivityScenario.launch(RepairsActivity::class.java).use { scenario ->
            val before = repairs.now.reading.value
            scenario.moveToState(CREATED)
            Locale.setDefault(Locale.forLanguageTag("ka-GE"))
            app.test.clock.advanceBy(3 * 86_400_000L)
            scenario.moveToState(RESUMED)
            val after = repairs.now.reading.value
            assertEquals(before.today.plusDays(3) to "ka", after.today to after.language.language)
            assertNotEquals(before.language, after.language)
        }
    }

    /** Repairs, started by another app that sends [extras] along. */
    private fun startedWith(extras: Bundle): ActivityScenario<RepairsActivity> =
        ActivityScenario.launch(Intent(app, RepairsActivity::class.java).putExtras(extras))

    @Test
    fun whatAnotherAppSendsAlongDoesNotCloseRepairs() {
        val ofTheWrongKind = Bundle().apply { listOf("openThing", "entryForm").forEach { putInt(it, 1) } }
        startedWith(ofTheWrongKind).use { scenario -> assertEquals(RESUMED, scenario.state) }
    }

    @Test
    fun whatAnotherAppSendsAlongOpensNoThingAndNoForm() {
        val car = seed { newThing("Car") }
        val asRepairsKeepsThem = Bundle().apply {
            putString("openThing", car)
            putBundle("entryForm", aKeptEntry(car))
        }
        startedWith(asRepairsKeepsThem).use { scenario ->
            scenario.onActivity { activity ->
                val models = ViewModelProvider(activity)
                assertNull("The form", models[EntryFormViewModel::class.java].form.value)
                assertNull("The open thing", models[ThingViewModel::class.java].openId.value)
                assertTrue("No ViewModel gets any of it", activity.defaultViewModelCreationExtras[DEFAULT_ARGS_KEY]?.isEmpty != false)
            }
        }
    }

    /** The form "New entry", filled in, as Repairs itself lets Android keep it. */
    private fun aKeptEntry(thing: String): Bundle {
        val fields = Bundle().apply {
            putString("title", "Not mine")
            putInt("kind", EntryKind.SERVICE.stored)
            putString("thing", thing)
            putLong("day", TODAY.toEpochDay())
            putString("cost", "")
            putString("currency", "GEL")
            putString("note", "")
        }
        return Bundle().apply {
            putBundle("first", fields)
            putBundle("fields", fields)
        }
    }

    /** The test above sends what Repairs would take: with the same values kept by Android, the thing and the form open. */
    @Test
    fun whatAndroidKeptOpensTheThingAndTheForm() {
        val car = seed { newThing("Car") }
        val state = Bundle()
        Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
            val models = ViewModelProvider(first.get())
            models[ThingViewModel::class.java].open(car)
            waitUntil { models[ThingViewModel::class.java].openId.value == car }
            models[EntryFormViewModel::class.java].openNew(car)
            waitUntil { models[EntryFormViewModel::class.java].form.value != null }
            first.saveInstanceState(state)
        }
        Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use { again ->
            val models = ViewModelProvider(again.get())
            assertEquals(car, models[ThingViewModel::class.java].openId.value)
            waitUntil { models[EntryFormViewModel::class.java].form.value?.fields?.thingId == car }
        }
    }

    /** Runs the main thread until [isSo], for five seconds at most. */
    private fun waitUntil(isSo: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!isSo()) {
            check(System.nanoTime() < end) { "It did not come" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }
}
