package app.shkriuss.repairs

import androidx.lifecycle.Lifecycle.State.CREATED
import androidx.lifecycle.Lifecycle.State.RESUMED
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.RepairsMessage
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What `RepairsActivity` tells the services when it comes, goes and turns
 * (docs/apps/repairs/spec.md, "Deleting and the wipe", and
 * docs/security/crypto-design.md, "Keys in memory").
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
}
