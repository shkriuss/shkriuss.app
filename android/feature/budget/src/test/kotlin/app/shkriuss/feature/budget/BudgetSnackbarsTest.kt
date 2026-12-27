package app.shkriuss.feature.budget

import app.shkriuss.core.testing.TestIdSource
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The one snackbar of Budget and the end of its Undo: when the snackbar
 * goes, the records of its action that are still deleted are wiped
 * (docs/apps/budget/spec.md, "Deleting and the wipe", points 2 and 3, and
 * "A press twice or late").
 */
@RunWith(RobolectricTestRunner::class)
class BudgetSnackbarsTest {
    private val database = memoryDatabase()
    private val repository = BudgetRepository(database, clockAt(), TestIdSource(), checkpoint = { true }, defaultCurrency = { "GEL" })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val snackbars = BudgetSnackbars(repository, scope, Dispatchers.Unconfined)

    @After
    fun close() {
        scope.cancel()
        database.close()
    }

    private fun addEntry(note: String): Entry =
        runBlocking { checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, note))) }

    private fun deleteWithUndo(entry: Entry): BudgetMessage =
        checkNotNull(runBlocking { snackbars.offer(snackbars.leaveCount(), deleting = entry.id) { repository.deleteEntry(entry.id)?.let(BudgetMessage::EntryDeleted) } })

    private fun noteOf(entry: Entry): String? = runBlocking { database.entries().find(entry.id)?.note }

    private fun isWiped(entry: Entry): Boolean = noteOf(entry) == ""

    @Test
    fun anActionWithUndoShowsItsSnackbarAndKeepsTheContentWhileItShows() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        assertEquals(message, snackbars.current.value)
        assertEquals(bread.id, (message as BudgetMessage.EntryDeleted).undo.ids.single())
        assertEquals(setOf(bread.id), snackbars.openUndoIds)
        stays { noteOf(bread) == "Bread" }
    }

    @Test
    fun whenTheSnackbarGoesByItselfItsRecordsAreWiped() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        snackbars.gone(message)
        assertNull(snackbars.current.value)
        eventually { isWiped(bread) }
        eventually { snackbars.openUndoIds.isEmpty() }
    }

    @Test
    fun anotherSnackbarInItsPlaceEndsTheUndo() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        deleteWithUndo(bread)
        val second = deleteWithUndo(milk)
        assertEquals(second, snackbars.current.value)
        eventually { isWiped(bread) }
        stays { noteOf(milk) == "Milk" }
        snackbars.show(BudgetMessage.EntryAdded)
        eventually { isWiped(milk) }
    }

    @Test
    fun leavingTheScreenEndsTheUndoAndASnackbarWithoutUndoStays() {
        val bread = addEntry("Bread")
        deleteWithUndo(bread)
        snackbars.endUndo()
        assertNull(snackbars.current.value)
        eventually { isWiped(bread) }

        snackbars.show(BudgetMessage.EntryAdded)
        snackbars.endUndo()
        assertEquals(BudgetMessage.EntryAdded, snackbars.current.value)
    }

    @Test
    fun undoBringsTheRecordsBackOnceAndTheSnackbarGoesAtTheFirstPress() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        snackbars.undo(message)
        assertNull(snackbars.current.value)
        eventually { runBlocking { repository.findEntry(bread.id) } != null }
        snackbars.undo(message)
        stays { noteOf(bread) == "Bread" }
        assertEquals("Bread", runBlocking { repository.findEntry(bread.id) }?.note)
    }

    @Test
    fun aPressedUndoCountsAlsoWhenBudgetLeavesBeforeItsWriteHasItsTurn() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        runBlocking {
            val release = CompletableDeferred<Unit>()
            // Another action, such as the sweep of a start, holds the turn.
            val held = launch { snackbars.inTurn { release.await() } }
            yield()
            snackbars.undo(message)
            assertNull("The snackbar goes at the press", snackbars.current.value)
            // Budget leaves the screen while the press waits for its turn.
            snackbars.endUndo()
            release.complete(Unit)
            held.join()
        }
        eventually { runBlocking { repository.findEntry(bread.id) }?.note == "Bread" }
        stays { noteOf(bread) == "Bread" }
    }

    @Test
    fun aPressedUndoCountsAlsoWhenAnotherSnackbarShowsBeforeItsWriteHasItsTurn() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        val first = deleteWithUndo(bread)
        val second = runBlocking {
            val release = CompletableDeferred<Unit>()
            // The delete of Milk holds the turn while it writes, and then shows its own snackbar.
            val pressed = snackbars.leaveCount()
            val delete = async { snackbars.offer(pressed, deleting = milk.id) { release.await().let { repository.deleteEntry(milk.id)?.let(BudgetMessage::EntryDeleted) } } }
            yield()
            snackbars.undo(first)
            release.complete(Unit)
            checkNotNull(delete.await())
        }
        eventually { runBlocking { repository.findEntry(bread.id) }?.note == "Bread" }
        assertEquals(second, snackbars.current.value)
        stays { noteOf(bread) == "Bread" && noteOf(milk) == "Milk" }
    }

    /** What `UndoTurns` promises to the sweep, also to the one before a backup. */
    @Test
    fun whileATurnRunsNoUndoIsMadeAndNoPressedOneIsWritten() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        val message = deleteWithUndo(bread)
        val isShown = { entry: Entry -> runBlocking { repository.findEntry(entry.id) } != null }
        val release = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { release.await() } }

        snackbars.undo(message)
        scope.launch { snackbars.offer(snackbars.leaveCount(), deleting = milk.id) { repository.deleteEntry(milk.id)?.let(BudgetMessage::EntryDeleted) } }

        stays { !isShown(bread) && isShown(milk) }
        release.complete(Unit)
        eventually { isShown(bread) && !isShown(milk) }
    }

    @Test
    fun aSweepWhileAPressedUndoWaitsForItsTurnLeavesItsRecords() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        runBlocking {
            val release = CompletableDeferred<Unit>()
            val held = launch { snackbars.inTurn { release.await() } }
            yield()
            // The sweep waits for the turn before the press does, so it runs after the snackbar went and before the write.
            val sweep = launch { snackbars.sweep(repository::sweep) }
            yield()
            snackbars.undo(message)
            release.complete(Unit)
            held.join()
            sweep.join()
        }
        eventually { runBlocking { repository.findEntry(bread.id) }?.note == "Bread" }
        stays { noteOf(bread) == "Bread" }
    }

    @Test
    fun aPressThatArrivesAfterAnotherSnackbarTookItsPlaceCountsForNothing() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        snackbars.show(BudgetMessage.EntryAdded)
        snackbars.undo(message)
        assertEquals(BudgetMessage.EntryAdded, snackbars.current.value)
        eventually { isWiped(bread) }
        assertNull(runBlocking { repository.findEntry(bread.id) })
    }

    @Test
    fun aRefusedUndoKeepsItsUndoOpenInTheSnackbarThatSaysSoAndWipesNothing() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread) as BudgetMessage.EntryDeleted
        database.refuseWritesTo("entry")
        snackbars.undo(message)
        eventually { snackbars.current.value == BudgetMessage.UndoFailed(message.undo) }
        assertEquals(setOf(bread.id), snackbars.openUndoIds)
        stays { noteOf(bread) == "Bread" }

        database.acceptWritesTo("entry")
        snackbars.undo()
        eventually { runBlocking { repository.findEntry(bread.id) } != null }
        assertNull(snackbars.current.value)
    }

    @Test
    fun aWipeThatFailsLeavesTheRecordsDeletedForTheNextStart() {
        val bread = addEntry("Bread")
        val message = deleteWithUndo(bread)
        database.refuseWritesTo("entry")
        snackbars.gone(message)
        eventually { snackbars.openUndoIds.isEmpty() }
        assertEquals("Bread", noteOf(bread))
        assertNull(runBlocking { repository.findEntry(bread.id) })

        database.acceptWritesTo("entry")
        runBlocking { snackbars.inTurn { open -> repository.sweep(open) } }
        assertTrue(isWiped(bread))
    }

    @Test
    fun aWipeThatFailsIsTriedAgainWhenTheNextUndoEnds() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        val first = deleteWithUndo(bread)
        database.refuseWritesTo("entry")
        snackbars.gone(first)
        eventually { snackbars.openUndoIds.isEmpty() }
        assertEquals("Bread", noteOf(bread))

        database.acceptWritesTo("entry")
        val second = deleteWithUndo(milk)
        stays { noteOf(bread) == "Bread" }
        snackbars.gone(second)
        eventually { isWiped(milk) }
        eventually { isWiped(bread) }
    }

    @Test
    fun aLeaveWhileADeleteWaitsForItsTurnEndsItsUndo() {
        val bread = addEntry("Bread")
        runBlocking {
            val release = CompletableDeferred<Unit>()
            // Another action, such as the sweep of a start, holds the turn.
            val held = launch { snackbars.inTurn { release.await() } }
            val pressed = snackbars.leaveCount()
            val delete = async { snackbars.offer(pressed, deleting = bread.id) { repository.deleteEntry(bread.id)?.let(BudgetMessage::EntryDeleted) } }
            yield()
            // Budget leaves the screen while the delete waits.
            snackbars.endUndo()
            release.complete(Unit)
            held.join()
            assertTrue(delete.await() is BudgetMessage.EntryDeleted)
        }
        assertNull(snackbars.current.value)
        eventually { isWiped(bread) }
    }

    @Test
    fun anUndoThatEndsWhileItsActionWritesIsWipedAtOnce() {
        val bread = addEntry("Bread")
        val shown = runBlocking {
            snackbars.offer(snackbars.leaveCount(), deleting = bread.id) {
                // Budget left the screen while the delete wrote.
                snackbars.endUndo()
                repository.deleteEntry(bread.id)?.let(BudgetMessage::EntryDeleted)
            }
        }
        assertTrue(shown is BudgetMessage.EntryDeleted)
        assertNull(snackbars.current.value)
        eventually { isWiped(bread) }
    }

    @Test
    fun theSweepLeavesTheRecordsOfTheOpenUndo() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        runBlocking { repository.deleteEntry(milk.id) }
        deleteWithUndo(bread)
        runBlocking { snackbars.inTurn { open -> repository.sweep(open) } }
        assertEquals("", noteOf(milk))
        assertEquals("Bread", noteOf(bread))
    }

    /** Runs a coroutine that is resumed at once, on the thread that resumes it, inside the call that resumes it. */
    private object AtOnce : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    /**
     * A sweep that the database refuses is tried again at the end of the
     * next Undo, also of an Undo made and ended the moment the sweep's turn
     * ends (spec, "A write fails", the wipe). The work that waits for the
     * next turn runs inside the end of the sweep's turn, before the sweep
     * goes on, so it finds whatever the sweep kept before its turn ended.
     */
    @Test
    fun anUndoMadeTheMomentARefusedSweepEndsItsTurnSweepsAgain() {
        val bread = addEntry("Bread")
        val milk = addEntry("Milk")
        runBlocking { repository.deleteEntry(bread.id) }
        database.refuseWritesTo("entry")
        var breadWiped = false
        runBlocking {
            // Holds the turn until the sweep waits for it, and the next turn waits behind the sweep.
            val release = CompletableDeferred<Unit>()
            val held = launch { snackbars.inTurn { release.await() } }
            yield()
            launch(start = CoroutineStart.UNDISPATCHED) { snackbars.sweep(repository::sweep) }
            launch(AtOnce, start = CoroutineStart.UNDISPATCHED) {
                snackbars.inTurn {}
                database.acceptWritesTo("entry")
                deleteWithUndo(milk)
                snackbars.endUndo()
                eventually { isWiped(milk) }
                breadWiped = runCatching { eventually { isWiped(bread) } }.isSuccess
            }
            release.complete(Unit)
            held.join()
        }
        assertTrue("The refused sweep was tried again", breadWiped)
    }

    @Test
    fun theSameWordsShownAgainAreAShowingOfTheirOwn() {
        snackbars.show(BudgetMessage.EntryAdded)
        val first = checkNotNull(snackbars.showing.value)
        snackbars.show(BudgetMessage.EntryAdded)
        val second = checkNotNull(snackbars.showing.value)
        assertEquals(first.message, second.message)
        assertNotEquals(first.number, second.number)
    }
}
