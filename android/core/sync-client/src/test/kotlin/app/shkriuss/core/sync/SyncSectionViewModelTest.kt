package app.shkriuss.core.sync

import android.content.Intent
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestClock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The section "Sync" of a data app's Settings (docs/apps/water/spec.md,
 * "Settings screen" and "Sync"): nothing until the first read, the switch
 * shows a tap at once and what is stored once it is written, the line's
 * times are on the phone's clock, and **Open Sync** opens only an app that
 * passes.
 */
@RunWith(RobolectricTestRunner::class)
class SyncSectionViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(millisOf(at(14, 5)))
    private val app = FakeSyncApp(passes = true)
    private val lists by lazy { SectionApp(temporary.newFolder(), clock) }
    private val database get() = lists.database

    @After
    fun close() = lists.close()

    private fun model(syncWork: CoroutineContext = Dispatchers.Unconfined): Pair<SyncSectionViewModel, SyncClient> {
        val sync = DataAppSync(lists.client, app, CoroutineScope(Dispatchers.Unconfined), syncWork, clock, zone = { ZoneOffset.UTC })
        return SyncSectionViewModel(sync, Dispatchers.Unconfined) to lists.client
    }

    private fun millisOf(time: LocalDateTime) = time.toInstant(ZoneOffset.UTC).toEpochMilli()

    /** [THE_DAY] at [hour]:[minute], in UTC, the phone's zone here. */
    private fun at(hour: Int, minute: Int): LocalDateTime = THE_DAY.atTime(LocalTime.of(hour, minute))

    @Test
    fun nothingShowsUntilTheFirstReadAndThenTheSwitchIsOff() {
        val (model, _) = model()
        assertFalse(model.state.value.loaded)
        model.refresh()
        val read = model.state.await { it.loaded }
        assertFalse(read.isOn)
        assertNull("no line while sync is off", read.line)
        assertTrue(read.canOpenSync)
    }

    @Test
    fun theKeysThereTurnSyncOnAndTheLineSaysWhenTheAppLastSynced() = runBlocking {
        val (model, client) = model()
        val synced = millisOf(at(9, 10).minusDays(1))
        app.answer = SyncAppAnswer.Answered(SyncAppState(true, synced, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        model.keysAreThere()
        val on = model.state.await { it.loaded && it.isOn && it.line != null }
        assertTrue(client.isOn())
        assertEquals(SyncLine.Synced(synced), on.line)
        assertEquals(at(9, 10).minusDays(1), on.lineTime)
        assertEquals(THE_DAY, on.today)
        assertEquals("turning on pokes the Sync app", 1, app.pokes.get())

        model.turnOff()
        val off = model.state.await { it.loaded && !it.isOn }
        assertFalse(client.isOn())
        assertNull(off.line)
    }

    @Test
    fun theEndOfTheDaysWaitIsOnThePhonesClock() {
        val (model, _) = model()
        val until = millisOf(THE_DAY.plusDays(1).atStartOfDay())
        app.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.DAY_LIMIT, until, filesWaitForUnmetered = false))
        model.keysAreThere()
        val on = model.state.await { it.loaded && it.line is SyncLine.DayLimit }
        assertEquals(THE_DAY.plusDays(1).atStartOfDay(), on.lineTime)
    }

    @Test
    fun aReadThatATapOvertakesDoesNotTurnTheSwitchBack() {
        // Sync's reads and writes on a thread of their own, so the test can hold them.
        val (model, _) = model(syncWork = Dispatchers.IO)
        app.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        val readHeld = CountDownLatch(1)
        val letReadGo = CountDownLatch(1)
        app.beforePasses = {
            app.beforePasses = {}
            readHeld.countDown()
            letReadGo.await(5, TimeUnit.SECONDS)
        }
        val writeHeld = CountDownLatch(1)
        val letWriteGo = CountDownLatch(1)
        app.beforePoke = {
            writeHeld.countDown()
            letWriteGo.await(5, TimeUnit.SECONDS)
        }

        // The app comes to the front: a read starts, and finds sync off. The user taps the switch while it goes.
        model.refresh()
        assertTrue(readHeld.await(5, TimeUnit.SECONDS))
        model.keysAreThere()
        assertTrue(model.state.value.isOn)
        letReadGo.countDown()

        // The read ended, and the tap's write is held now: the switch still shows the tap.
        assertTrue(writeHeld.await(5, TimeUnit.SECONDS))
        assertTrue("the read that the tap overtook turned the switch back", model.state.value.isOn)
        letWriteGo.countDown()
        val read = model.state.await { it.loaded && it.isOn && it.line != null }
        assertEquals(SyncLine.NotSynced, read.line)
    }

    @Test
    fun aTapIsWrittenEvenWhenTheScreenIsLeftAtOnce() {
        val (model, client) = model(syncWork = Dispatchers.IO)
        runBlocking { client.setOn(true) }
        val readHeld = CountDownLatch(1)
        val letReadGo = CountDownLatch(1)
        app.beforePasses = {
            app.beforePasses = {}
            readHeld.countDown()
            letReadGo.await(5, TimeUnit.SECONDS)
        }

        // The app comes to the front: a read starts. The user turns sync off and leaves Settings while it goes.
        model.refresh()
        assertTrue(readHeld.await(5, TimeUnit.SECONDS))
        model.turnOff()
        // What Android does to the ViewModel when the screen is left for good.
        model.viewModelScope.cancel()
        letReadGo.countDown()

        assertTrue("the tap was not written", waitUntil { !runBlocking { client.isOn() } })
    }

    @Test
    fun aFullDiskCannotStopTheFirstReadOfTheSection() {
        val (model, _) = model()
        // Before sync was first used, sync_state has no row, and nothing can be written to it now.
        runBlocking {
            database.useWriterConnection {
                it.executeSQL("CREATE TRIGGER refuse BEFORE INSERT ON sync_state BEGIN SELECT RAISE(ABORT, 'full'); END")
            }
        }
        model.refresh()
        val read = model.state.await { it.loaded }
        assertFalse(read.isOn)
        assertNull(read.line)
    }

    @Test
    fun aFirstReadThatFailsLetsTheSectionsBesideItShowAndALaterOneShowsSync() {
        val (model, _) = model()
        stateOfSyncIsAway()
        model.refresh()
        val failed = model.state.await { it.loaded }
        assertTrue("read, so Backup and Security show", failed.unreadable)

        stateOfSyncIsBack()
        model.refresh()
        val read = model.state.await { it.loaded && !it.unreadable }
        assertFalse(read.isOn)
    }

    /** True once [done] is, within 5 seconds. */
    private fun waitUntil(done: () -> Boolean): Boolean {
        repeat(50) {
            if (done()) return true
            Thread.sleep(100)
        }
        return done()
    }

    @Test
    fun theSectionShowsBeforeTheSyncAppAnswersAndTheLineAfter() {
        val (model, client) = model(syncWork = Dispatchers.IO)
        runBlocking { client.setOn(true) }
        app.answer = SyncAppAnswer.NoAnswer
        val asked = CountDownLatch(1)
        val letAnswer = CountDownLatch(1)
        app.beforeState = {
            asked.countDown()
            letAnswer.await(5, TimeUnit.SECONDS)
        }

        model.refresh()
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        // The Sync app has not answered yet: the switch shows what is stored, with no line.
        val waiting = model.state.await { it.loaded }
        assertTrue(waiting.isOn)
        assertNull(waiting.line)
        letAnswer.countDown()
        assertEquals(SyncLine.SyncNotRunning, model.state.await { it.line != null }.line)
    }

    @Test
    fun aWriteThatTheDatabaseRefusesLeavesTheSwitchAsStored() {
        val (model, client) = model()
        model.refresh()
        model.state.await { it.loaded }
        // A full disk: the state of sync cannot be written.
        runBlocking { database.useWriterConnection { it.executeSQL("CREATE TRIGGER refuse BEFORE UPDATE ON sync_state BEGIN SELECT RAISE(ABORT, 'full'); END") } }
        model.keysAreThere()
        val read = model.state.await { it.loaded && !it.isOn }
        assertFalse(runBlocking { client.isOn() })
        assertNull(read.line)
        assertEquals("nothing was turned on, so nothing was poked", 0, app.pokes.get())
    }

    @Test
    fun aRefusedTapIsTakenBackAlsoWhenTheReadAfterItFails() {
        val (model, client) = model()
        runBlocking { client.setOn(true) }
        model.refresh()
        model.state.await { it.loaded && it.isOn }
        stateOfSyncIsAway()

        model.turnOff()

        assertTrue("sync goes on, so the switch says so", waitUntil { model.state.value.isOn })
        stateOfSyncIsBack()
        assertTrue(runBlocking { client.isOn() })
    }

    @Test
    fun aTapThatWasTakenIsWhatALaterRefusedOneGoesBackTo() {
        val (model, client) = model()
        model.refresh()
        assertFalse(model.state.await { it.loaded }.isOn)
        // The database takes the first tap and fails from then on: no read says that sync is on now.
        app.beforePoke = { stateOfSyncIsAway() }
        model.keysAreThere()
        assertTrue(waitUntil { app.pokes.get() == 1 })
        app.beforePoke = {}

        model.turnOff()

        assertTrue("the first tap was stored, the second was not", waitUntil { model.state.value.isOn })
        stateOfSyncIsBack()
        assertTrue(runBlocking { client.isOn() })
    }

    /** The state of sync can be neither read nor written, as in a database that fails. */
    private fun stateOfSyncIsAway() = runBlocking {
        database.useWriterConnection { it.executeSQL("ALTER TABLE sync_state RENAME TO sync_state_away") }
    }

    private fun stateOfSyncIsBack() = runBlocking {
        database.useWriterConnection { it.executeSQL("ALTER TABLE sync_state_away RENAME TO sync_state") }
    }

    @Test
    fun openSyncOpensOnlyWhatPassesWhenTapped() {
        val (model, _) = model()
        val opened = mutableListOf<Intent>()
        model.openSync { opened += it }
        assertEquals(listOf(app.opens), opened)
        app.passes = false
        model.openSync { opened += it }
        assertEquals("nothing opens once it fails", 1, opened.size)
    }

    private companion object {
        val THE_DAY: LocalDate = LocalDate.of(2026, 11, 13)
    }
}
