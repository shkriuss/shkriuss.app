package app.shkriuss.core.data

import android.database.SQLException
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The one snackbar of an app that wipes, and the end of its Undo
 * (docs/architecture/data.md, "What an app that wipes needs"). The rules
 * are those of Notes, Budget and Meals, and so are the tests.
 *
 * The app here keeps its notes in a map, and each coroutine runs at once,
 * inside the call that starts or resumes it ([AtOnce]). So a test sees at
 * once what follows a step, and nothing else follows later. Where a write must wait, the test holds it with a
 * gate. The apps' own tests run the same rules on real databases, and so
 * does [WipedAfterUndoTest].
 */
@RunWith(RobolectricTestRunner::class)
class UndoSnackbarsTest {
    private val scope = CoroutineScope(SupervisorJob() + AtOnce)
    private val app = NotesInAMap()
    private val snackbars = UndoSnackbars(app, scope, AtOnce)

    @After
    fun close() = scope.cancel()

    private fun delete(vararg ids: String): Message =
        checkNotNull(runBlocking { snackbars.offer(snackbars.leaveCount(), ids.first()) { app.delete(*ids) } })

    /** Holds the turn, as the sweep of a start does, until the answer is completed. */
    private fun holdTheTurn(): CompletableDeferred<Unit> {
        val release = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { release.await() } }
        return release
    }

    // An Undo shows, ends and wipes.

    @Test
    fun anActionWithUndoShowsItsSnackbarAndKeepsTheContentWhileItShows() {
        val message = delete("bread", "milk")

        assertEquals(message, snackbars.current.value)
        assertEquals(message, snackbars.showing.value?.message)
        assertEquals(setOf("bread", "milk"), snackbars.openUndoIds)
        assertEquals(emptyList<String>(), app.did)
        assertEquals(State.DELETED, app.stateOf("bread"))
    }

    @Test
    fun whenTheSnackbarGoesByItselfItsRecordsAreWipedAndThenTheAppGoesOn() {
        val message = delete("bread", "milk")

        snackbars.gone(message)

        assertNull(snackbars.current.value)
        assertNull(snackbars.showing.value)
        assertEquals(listOf("wipe bread milk", "after bread milk"), app.did)
        assertEquals(listOf(State.WIPED, State.WIPED), listOf("bread", "milk").map(app::stateOf))
        assertEquals(emptySet<String>(), snackbars.openUndoIds)
    }

    @Test
    fun theTimeOfAnotherSnackbarSaysNothingAboutThisOne() {
        val message = delete("bread")

        snackbars.gone(Message.Added)

        assertEquals(message, snackbars.current.value)
        assertEquals(State.DELETED, app.stateOf("bread"))
    }

    @Test
    fun anotherSnackbarInItsPlaceEndsTheUndo() {
        delete("bread")
        val second = delete("milk")
        assertEquals(second, snackbars.current.value)
        assertEquals(listOf(State.WIPED, State.DELETED), listOf("bread", "milk").map(app::stateOf))

        snackbars.show(Message.Added)

        assertEquals(Message.Added, snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("milk"))
    }

    @Test
    fun leavingTheScreenEndsTheUndoAndASnackbarWithoutUndoStays() {
        delete("bread")
        snackbars.endUndo()
        assertNull(snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))

        snackbars.show(Message.Added)
        snackbars.endUndo()
        assertEquals(Message.Added, snackbars.current.value)
    }

    @Test
    fun anActionThatWritesNothingShowsNothingAndOneThatIsRefusedLeavesTheTurnFree() {
        val message = delete("bread")

        assertNull(runBlocking { snackbars.offer(snackbars.leaveCount(), "bread") { app.delete("bread") } })
        assertThrows(SQLException::class.java) {
            runBlocking { snackbars.offer(snackbars.leaveCount(), "milk") { throw SQLException("The disk is full") } }
        }

        assertEquals("The open Undo stays", message, snackbars.current.value)
        assertFalse(snackbars.undoMayBringBack("milk"))
        assertEquals(setOf("bread"), runBlocking { snackbars.inTurn { it } })
    }

    @Test
    fun theSameWordsShownAgainAreAShowingOfTheirOwn() {
        snackbars.show(Message.Added)
        val first = checkNotNull(snackbars.showing.value)
        snackbars.show(Message.Added)
        val second = checkNotNull(snackbars.showing.value)

        assertEquals(first.message, second.message)
        assertNotEquals(first.number, second.number)
    }

    // The press.

    @Test
    fun undoBringsTheRecordsBackOnceAndTheSnackbarGoesAtTheFirstPress() {
        val message = delete("bread")

        snackbars.undo(message)
        snackbars.undo(message)
        snackbars.undo()

        assertNull(snackbars.current.value)
        assertEquals("The wipe passes over what came back", listOf("undo bread", "wipe bread", "after bread"), app.did)
        assertEquals(State.KEPT, app.stateOf("bread"))
        assertEquals(emptySet<String>(), snackbars.openUndoIds)
    }

    @Test
    fun aPressInASnackbarWithoutUndoCountsForNothing() {
        snackbars.show(Message.Added)

        snackbars.undo()

        assertEquals(Message.Added, snackbars.current.value)
        assertEquals(emptyList<String>(), app.did)
    }

    @Test
    fun aPressThatArrivesAfterAnotherSnackbarTookItsPlaceCountsForNothing() {
        val pressed = delete("bread")
        val later = delete("milk")

        snackbars.undo(pressed)

        assertEquals("The later Undo is another one", later, snackbars.current.value)
        assertEquals(listOf(State.WIPED, State.DELETED), listOf("bread", "milk").map(app::stateOf))
    }

    @Test
    fun aPressedUndoCountsAlsoWhenTheAppLeavesBeforeItsWriteHasItsTurn() {
        val message = delete("bread")
        val release = holdTheTurn()

        snackbars.undo(message)
        assertNull("The snackbar goes at the press", snackbars.current.value)
        snackbars.endUndo()
        assertEquals("Its write waits", emptyList<String>(), app.did)
        release.complete(Unit)

        assertEquals(State.KEPT, app.stateOf("bread"))
    }

    @Test
    fun aPressedUndoCountsAlsoWhenAnotherSnackbarShowsBeforeItsWriteHasItsTurn() {
        val first = delete("bread")
        val release = CompletableDeferred<Unit>()
        // The delete of the milk holds the turn while it writes, and then shows its own snackbar.
        val second = scope.async { snackbars.offer(snackbars.leaveCount(), "milk") { release.await().let { app.delete("milk") } } }

        snackbars.undo(first)
        release.complete(Unit)

        assertEquals(runBlocking { second.await() }, snackbars.current.value)
        assertEquals(listOf(State.KEPT, State.DELETED), listOf("bread", "milk").map(app::stateOf))
    }

    // A press that the database refuses.

    @Test
    fun aRefusedUndoStaysOpenInTheSnackbarThatSaysSoAndWipesNothing() {
        val message = delete("bread") as Message.Deleted
        app.refusesUndo = true

        snackbars.undo(message)

        assertEquals(Message.CouldNotUndo(message.undo), snackbars.current.value)
        assertEquals("The Undo has not ended", emptyList<String>(), app.did)
        assertEquals(setOf("bread"), snackbars.openUndoIds)

        app.refusesUndo = false
        snackbars.undo()

        assertNull(snackbars.current.value)
        assertEquals(State.KEPT, app.stateOf("bread"))
    }

    @Test
    fun aRefusedUndoEndsWhenItsSnackbarGoes() {
        delete("bread")
        app.refusesUndo = true
        snackbars.undo()

        snackbars.gone(checkNotNull(snackbars.current.value))

        assertNull(snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))
    }

    @Test
    fun aLeaveWhileARefusedUndoIsWrittenEndsTheUndo() {
        delete("bread")
        app.refusesUndo = true
        val release = holdTheTurn()
        val write = CompletableDeferred<Unit>()
        app.beforeWipe = { write.await() }

        snackbars.undo()
        snackbars.endUndo()
        release.complete(Unit)

        assertEquals("No snackbar with Undo shows after the leave", Message.CouldNotChange, snackbars.current.value)
        assertEquals("Its wipe has not run", setOf("bread"), snackbars.openUndoIds)
        write.complete(Unit)
        assertEquals(State.WIPED, app.stateOf("bread"))
        assertEquals(emptySet<String>(), snackbars.openUndoIds)
    }

    @Test
    fun aRefusedUndoTakesThePlaceOfASnackbarThatCameMeanwhileAndEndsItsUndo() {
        delete("bread")
        app.refusesUndo = true
        val release = holdTheTurn()
        snackbars.undo()
        snackbars.show(checkNotNull(app.delete("milk")))

        release.complete(Unit)

        assertTrue(snackbars.current.value is Message.CouldNotUndo)
        assertEquals(setOf("bread"), snackbars.openUndoIds)
        assertEquals(listOf(State.DELETED, State.WIPED), listOf("bread", "milk").map(app::stateOf))
    }

    // A leave between the press of a delete and its snackbar.

    @Test
    fun aLeaveWhileADeleteWaitsForItsTurnEndsItsUndo() {
        val release = holdTheTurn()
        val write = CompletableDeferred<Unit>()
        app.beforeWipe = { write.await() }
        val deleted = scope.async { snackbars.offer(snackbars.leaveCount(), "bread") { app.delete("bread") } }

        snackbars.endUndo()
        release.complete(Unit)

        assertTrue(runBlocking { deleted.await() } is Message.Deleted)
        assertNull(snackbars.current.value)
        assertEquals("Its wipe has not run", setOf("bread"), snackbars.openUndoIds)
        write.complete(Unit)
        assertEquals(listOf("wipe bread", "after bread"), app.did)
    }

    @Test
    fun aLeaveWhileTheDeleteWritesEndsItsUndoAndAMessageWithoutUndoStillShows() {
        runBlocking { snackbars.offer(snackbars.leaveCount(), "bread") { snackbars.endUndo().let { app.delete("bread") } } }
        assertNull(snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))

        runBlocking { snackbars.offer(snackbars.leaveCount(), null) { snackbars.endUndo().let { Message.Added } } }
        assertEquals(Message.Added, snackbars.current.value)
    }

    // The turns.

    /** What `UndoTurns` promises to the sweep, also to the one before a backup, and to the move of the file keys. */
    @Test
    fun whileATurnRunsNoUndoIsMadeAndNoPressedOneIsWritten() {
        val message = delete("bread")
        val release = holdTheTurn()

        snackbars.undo(message)
        scope.launch { snackbars.offer(snackbars.leaveCount(), "milk") { app.delete("milk") } }

        assertEquals(listOf(State.DELETED, State.KEPT), listOf("bread", "milk").map(app::stateOf))
        release.complete(Unit)
        assertEquals(listOf(State.KEPT, State.DELETED), listOf("bread", "milk").map(app::stateOf))
    }

    @Test
    fun aSweepLeavesTheRecordsOfTheOpenUndoAndOfAPressedOneThatWaitsForItsTurn() {
        app.delete("milk")
        delete("bread")
        runBlocking { snackbars.sweep(app::sweep) }
        assertEquals(listOf(State.DELETED, State.WIPED), listOf("bread", "milk").map(app::stateOf))

        val release = holdTheTurn()
        // The sweep waits for the turn before the press does, so it runs after the snackbar went and before the write.
        scope.launch { snackbars.sweep(app::sweep) }
        snackbars.undo()
        release.complete(Unit)

        assertEquals(State.KEPT, app.stateOf("bread"))
    }

    @Test
    fun aSweepThatWaitsForItsTurnBehindADeleteLeavesTheRecordOfThatDelete() {
        val release = CompletableDeferred<Unit>()
        scope.launch { snackbars.offer(snackbars.leaveCount(), "milk") { release.await().let { app.delete("milk") } } }
        // The sweep asks for its turn before the milk is deleted, and runs after the snackbar of the milk shows.
        scope.launch { snackbars.sweep(app::sweep) }
        release.complete(Unit)

        assertEquals("The sweep ran", listOf("sweep"), app.did)
        assertEquals(State.DELETED, app.stateOf("milk"))
        snackbars.undo()
        assertEquals(State.KEPT, app.stateOf("milk"))
    }

    @Test
    fun aDeleteWhileASweepWorksWaitsForTheEndOfItsTurn() {
        app.delete("bread")
        val write = CompletableDeferred<Unit>()
        scope.launch { snackbars.sweep { openUndo -> write.await().let { app.sweep(openUndo) } } }
        scope.launch { snackbars.offer(snackbars.leaveCount(), "milk") { app.delete("milk") } }
        write.complete(Unit)

        // The sweep did not know the milk. Had it been deleted by then, the sweep would have wiped it under its Undo.
        assertEquals(listOf(State.WIPED, State.DELETED), listOf("bread", "milk").map(app::stateOf))
        snackbars.undo()
        assertEquals(State.KEPT, app.stateOf("milk"))
    }

    @Test
    fun anUndoThatEndedCountsAsOpenUntilItsWipeIsWrittenAndNoLonger() {
        val message = delete("bread")
        val write = CompletableDeferred<Unit>()
        val checkpoint = CompletableDeferred<Unit>()
        app.beforeWipe = { write.await() }
        app.afterWipe = { checkpoint.await() }

        snackbars.gone(message)
        assertEquals("The wipe has not run", setOf("bread"), snackbars.openUndoIds)
        assertTrue(snackbars.undoMayBringBack("bread"))

        write.complete(Unit)
        assertEquals("It is written, and its checkpoint still runs", emptySet<String>(), snackbars.openUndoIds)
        assertFalse(snackbars.undoMayBringBack("bread"))
        assertEquals("The app goes on after all of the wipe", listOf("wipe bread"), app.did)

        checkpoint.complete(Unit)
        assertEquals(listOf("wipe bread", "after bread"), app.did)
    }

    // What sync asks.

    @Test
    fun whileADeletionIsWrittenOnlyItsOwnRecordMayComeBack() {
        val message = runBlocking {
            snackbars.offer(snackbars.leaveCount(), "bread") {
                assertTrue("Its snackbar does not show yet", snackbars.undoMayBringBack("bread"))
                assertFalse(snackbars.undoMayBringBack("milk"))
                app.delete("bread")
            }
        }
        assertTrue("Then its snackbar keeps it", snackbars.undoMayBringBack("bread"))

        snackbars.undo(message)

        assertFalse("It is back: nothing waits for an Undo", snackbars.undoMayBringBack("bread"))
    }

    @Test
    fun aRecordMayComeBackOnlyUntilTheOfferThatDeletesNothingEnds() {
        runBlocking { snackbars.offer(snackbars.leaveCount(), "bread") { assertTrue(snackbars.undoMayBringBack("bread")).let { null } } }

        assertFalse(snackbars.undoMayBringBack("bread"))
    }

    /** Sync looks without a turn, on a thread of its own, also in the moment when an Undo moves from one snackbar to the next. */
    @Test
    fun anUndoThatIsRefusedAgainAndAgainNeverLooksOver() {
        delete("bread")
        app.refusesUndo = true
        var stop = false
        var looks = 0
        var over = 0
        val sync = thread {
            while (!synchronized(app) { stop }) {
                looks++
                if (!snackbars.undoMayBringBack("bread")) over++
            }
        }

        repeat(20_000) { snackbars.undo() }
        synchronized(app) { stop = true }
        sync.join()

        assertTrue("It looked", looks > 0)
        assertEquals("Of $looks looks", 0, over)
    }

    // A wipe or a sweep that the database refuses.

    @Test
    fun aRefusedWipeShowsNothingAndItsUndoIsOver() {
        val message = delete("bread")
        app.refusesWipe = true

        snackbars.gone(message)

        assertNull(snackbars.current.value)
        assertEquals("It waits deleted", State.DELETED, app.stateOf("bread"))
        assertEquals(emptySet<String>(), snackbars.openUndoIds)
        assertEquals("The app goes on all the same", listOf("after bread"), app.did)
    }

    @Test
    fun aRefusedWipeIsTriedAgainWhenEachNextUndoEndsIfTheAppSaysSo() {
        app.wipesAgain = true
        app.refusesWipe = true
        snackbars.gone(delete("bread"))
        snackbars.gone(delete("milk"))
        assertEquals(listOf(State.DELETED, State.DELETED), listOf("bread", "milk").map(app::stateOf))

        app.refusesWipe = false
        val third = delete("eggs")
        assertEquals("Not before an Undo ends", State.DELETED, app.stateOf("bread"))
        snackbars.gone(third)

        assertEquals(listOf(State.WIPED, State.WIPED, State.WIPED), listOf("bread", "milk", "eggs").map(app::stateOf))
        app.did.clear()
        snackbars.gone(delete("tea"))
        assertEquals("Each is wiped once", listOf("wipe tea", "after tea"), app.did)
    }

    @Test
    fun aRefusedWipeWaitsForTheNextStartIfTheAppSaysSo() {
        app.refusesWipe = true
        snackbars.gone(delete("bread"))

        app.refusesWipe = false
        snackbars.gone(delete("milk"))

        assertEquals(listOf(State.DELETED, State.WIPED), listOf("bread", "milk").map(app::stateOf))
        runBlocking { snackbars.sweep(app::sweep) }
        assertEquals(State.WIPED, app.stateOf("bread"))
    }

    @Test
    fun aRefusedSweepRunsAgainWhenTheNextUndoEndsIfTheAppSaysSo() {
        app.delete("bread")
        app.wipesAgain = true
        app.refusesSweep = true
        runBlocking { snackbars.sweep(app::sweep) }
        app.refusesSweep = false
        assertEquals(State.DELETED, app.stateOf("bread"))

        snackbars.gone(delete("milk"))
        assertEquals(listOf("wipe milk", "sweep", "after milk"), app.did)
        assertEquals(State.WIPED, app.stateOf("bread"))

        app.did.clear()
        snackbars.gone(delete("eggs"))
        assertEquals("It ran, so it does not run again", listOf("wipe eggs", "after eggs"), app.did)
    }

    /** The sweep takes a turn of its own, so it can run only once the turn of the pressed Undo is over. */
    @Test
    fun aRefusedSweepRunsAgainAlsoWhenTheNextUndoIsPressed() {
        app.delete("bread")
        app.wipesAgain = true
        app.refusesSweep = true
        runBlocking { snackbars.sweep(app::sweep) }
        app.refusesSweep = false
        delete("milk")

        snackbars.undo()

        assertEquals(listOf("undo milk", "wipe milk", "sweep", "after milk"), app.did)
        assertEquals(listOf(State.WIPED, State.KEPT), listOf("bread", "milk").map(app::stateOf))
    }

    @Test
    fun aRefusedSweepWaitsForTheNextStartIfTheAppSaysSo() {
        app.delete("bread")
        app.refusesSweep = true
        runBlocking { snackbars.sweep(app::sweep) }
        app.refusesSweep = false

        snackbars.gone(delete("milk"))

        assertEquals(listOf(State.DELETED, State.WIPED), listOf("bread", "milk").map(app::stateOf))
    }

    /** The work that waits for the next turn runs inside the end of the sweep's turn, before the sweep goes on. */
    @Test
    fun anUndoMadeTheMomentARefusedSweepEndsItsTurnSweepsAgain() {
        app.delete("bread")
        app.wipesAgain = true
        app.refusesSweep = true
        val release = holdTheTurn()
        scope.launch { snackbars.sweep(app::sweep) }
        scope.launch {
            snackbars.inTurn { app.refusesSweep = false }
            snackbars.offer(snackbars.leaveCount(), "milk") { app.delete("milk") }
            snackbars.endUndo()
        }

        release.complete(Unit)

        assertEquals(listOf(State.WIPED, State.WIPED), listOf("bread", "milk").map(app::stateOf))
    }

    // A message that comes by itself.

    @Test
    fun aMessageThatComesByItselfWaitsWhileAnUndoShowsAndShowsWhenItsSnackbarGoes() {
        val deleted = delete("bread")

        snackbars.tell(Message.Told("too large"))

        assertEquals("The Undo keeps its snackbar", deleted, snackbars.current.value)
        assertEquals(setOf("bread"), snackbars.openUndoIds)
        snackbars.gone(deleted)
        assertEquals("The message that waited shows", Message.Told("too large"), snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))
        snackbars.gone(Message.Told("too large"))
        assertNull("It shows once", snackbars.current.value)
    }

    @Test
    fun aMessageThatWaitedShowsAfterALeave() {
        delete("bread")
        snackbars.tell(Message.Told("too large"))

        snackbars.endUndo()

        assertEquals(Message.Told("too large"), snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))
    }

    @Test
    fun ofTheMessagesThatWaitTheLastShowsAndWithNoUndoAMessageShowsAtOnce() {
        snackbars.tell(Message.Told("first"))
        assertEquals(Message.Told("first"), snackbars.current.value)
        snackbars.tell(Message.Told("second"))
        assertEquals("It takes the place of an older message", Message.Told("second"), snackbars.current.value)

        val deleted = delete("bread")
        snackbars.tell(Message.Told("third"))
        snackbars.tell(Message.Told("fourth"))
        snackbars.gone(deleted)

        assertEquals(Message.Told("fourth"), snackbars.current.value)
        snackbars.gone(Message.Told("fourth"))
        assertNull(snackbars.current.value)
    }

    @Test
    fun aMessageThatShowsAtOnceTakesThePlaceOfOneThatStillWaits() {
        delete("bread")
        snackbars.tell(Message.Told("first"))
        snackbars.show(Message.Added)

        snackbars.tell(Message.Told("second"))

        assertEquals(Message.Told("second"), snackbars.current.value)
        snackbars.gone(Message.Told("second"))
        assertNull("The older one does not come after it", snackbars.current.value)
    }

    @Test
    fun aMessageFromAPressStillEndsTheUndoAndTheMessageThatWaitedShowsAfterIt() {
        delete("bread")
        snackbars.tell(Message.Told("too large"))

        snackbars.show(Message.Added)

        assertEquals(Message.Added, snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))
        snackbars.gone(Message.Added)
        assertEquals(Message.Told("too large"), snackbars.current.value)
    }

    @Test
    fun aMessageWaitsUntilEveryPressedUndoIsWritten() {
        val release = holdTheTurn()
        listOf("bread", "milk").forEach { id -> snackbars.show(checkNotNull(app.delete(id))).also { snackbars.undo() } }
        val shownWhen = mutableListOf<Pair<Message?, List<State>>>()
        scope.launch { snackbars.current.collect { shownWhen += it to listOf("bread", "milk").map(app::stateOf) } }

        snackbars.tell(Message.Told("too large"))
        release.complete(Unit)

        assertEquals(
            "Both are back when it shows",
            listOf(null to listOf(State.DELETED, State.DELETED), Message.Told("too large") to listOf(State.KEPT, State.KEPT)),
            shownWhen,
        )
    }

    @Test
    fun aMessageToldWhileARefusedUndoIsWrittenWaitsBehindTheSnackbarThatKeepsTheUndo() {
        delete("bread")
        app.refusesUndo = true
        val release = holdTheTurn()
        snackbars.undo()

        snackbars.tell(Message.Told("too large"))
        assertNull("It does not show while the Undo is written", snackbars.current.value)
        release.complete(Unit)

        val refused = checkNotNull(snackbars.current.value)
        assertTrue(refused is Message.CouldNotUndo)
        snackbars.gone(refused)
        assertEquals(Message.Told("too large"), snackbars.current.value)
        assertEquals(State.WIPED, app.stateOf("bread"))
    }

    /** Runs each coroutine at once. `Dispatchers.Unconfined` would make one wait that another one starts or resumes. */
    private object AtOnce : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    private enum class State { KEPT, DELETED, WIPED }

    /** The records of one deletion, each with the change number that it gave them. */
    private class Deletion(val steps: Map<String, Long>)

    private sealed interface Message {
        data class Deleted(val undo: Deletion) : Message

        data class CouldNotUndo(val undo: Deletion) : Message

        data object CouldNotChange : Message

        data object Added : Message

        data class Told(val why: String) : Message
    }

    /** An app whose notes are in a map, named by their `id`. A note that no action touched is kept. */
    private class NotesInAMap : AppUndo<Message, Deletion> {
        private val notes = HashMap<String, Pair<State, Long>>()
        private var changes = 0L

        /** The writes that the snackbars asked for and that were not refused, in their order. */
        val did = mutableListOf<String>()

        var refusesUndo = false
        var refusesWipe = false
        var refusesSweep = false
        var wipesAgain = false
        var beforeWipe: suspend () -> Unit = {}
        var afterWipe: suspend () -> Unit = {}

        fun stateOf(id: String): State = notes[id]?.first ?: State.KEPT

        /** Deletes those of [ids] that are kept. Null if there is none. */
        fun delete(vararg ids: String): Message? {
            val kept = ids.filter { stateOf(it) == State.KEPT }.ifEmpty { return null }
            return Message.Deleted(Deletion(kept.associateWith { put(it, State.DELETED) }))
        }

        fun sweep(openUndo: Set<String>) {
            if (refusesSweep) throw SQLException("Refused")
            did += "sweep"
            notes.keys.filter { stateOf(it) == State.DELETED && it !in openUndo }.forEach { put(it, State.WIPED) }
        }

        override fun undoOf(message: Message): Deletion? = when (message) {
            is Message.Deleted -> message.undo
            is Message.CouldNotUndo -> message.undo
            else -> null
        }

        override fun idsOf(undo: Deletion): Set<String> = undo.steps.keys

        override fun couldNotUndo(undo: Deletion): Message = Message.CouldNotUndo(undo)

        override val couldNotChange: Message = Message.CouldNotChange

        override val wipesAgainAtNextUndo: Boolean get() = wipesAgain

        override suspend fun undo(undo: Deletion) = write("undo", undo, State.KEPT, refusesUndo)

        override suspend fun wipe(undo: Deletion, whenWiped: () -> Unit) {
            beforeWipe()
            write("wipe", undo, State.WIPED, refusesWipe)
            whenWiped()
            afterWipe()
        }

        override suspend fun afterUndo(undo: Deletion) {
            did += "after ${undo.steps.keys.joinToString(" ")}"
        }

        /** Gives the records of [undo] that did not change since the [state]. */
        private fun write(what: String, undo: Deletion, state: State, refuses: Boolean) {
            if (refuses) throw SQLException("Refused")
            did += "$what ${undo.steps.keys.joinToString(" ")}"
            undo.steps.filter { (id, change) -> notes[id]?.second == change }.keys.forEach { put(it, state) }
        }

        private fun put(id: String, state: State): Long = (++changes).also { notes[id] = state to it }
    }
}
