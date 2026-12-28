package app.shkriuss.feature.meals

import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The one snackbar of Meals and the end of its Undo: when the snackbar
 * goes, the meal and the photos of its **Delete** that are still deleted
 * are wiped (docs/apps/meals/spec.md, "Deleting and the wipe", point 2,
 * and "A press twice or late"); and a message about a photo that comes by
 * itself never takes the place of a snackbar with Undo ("Photos").
 */
@RunWith(RobolectricTestRunner::class)
class MealsSnackbarsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phone by lazy { Phone(temporary.newFolder()) }
    private val repository get() = phone.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val afterUndo = AtomicInteger()
    private val snackbars by lazy { MealsSnackbars(repository, { afterUndo.incrementAndGet() }, scope, Dispatchers.Unconfined) }

    @After
    fun close() {
        scope.cancel()
        phone.close()
    }

    private fun deleteWithUndo(id: String): MealsMessage =
        checkNotNull(runBlocking { snackbars.offer(snackbars.leaveCount()) { repository.deleteMeal(id)?.let(MealsMessage::MealDeleted) } })

    private fun nameOf(id: String): String? = runBlocking { phone.database.meals().find(id)?.name }

    private fun isWiped(id: String): Boolean = runBlocking { phone.database.meals().find(id)?.let(MealRules::isWiped) == true }

    private fun isShown(id: String): Boolean = runBlocking { repository.findMeal(id) } != null

    @Test
    fun aDeleteShowsItsSnackbarAndKeepsTheContentWhileItShows() {
        val photo = phone.newPhoto()
        val soup = phone.meal("Soup", photos = listOf(photo))

        val message = deleteWithUndo(soup)

        assertEquals(message, snackbars.current.value)
        assertEquals(setOf(soup, photo.id), snackbars.openUndoIds)
        stays { nameOf(soup) == "Soup" && phone.store.has(photo.id) }
    }

    @Test
    fun whenTheSnackbarGoesByItselfItsRecordsAreWipedAndTheKeyMoveGoesOn() {
        val photo = phone.newPhoto()
        val soup = phone.meal("Soup", photos = listOf(photo))
        val message = deleteWithUndo(soup)

        snackbars.gone(message)

        assertNull(snackbars.current.value)
        eventually { isWiped(soup) }
        eventually { !phone.store.has(photo.id) }
        eventually { snackbars.openUndoIds.isEmpty() }
        eventually { afterUndo.get() == 1 }
    }

    @Test
    fun anotherSnackbarInItsPlaceEndsTheUndo() {
        val soup = phone.meal("Soup")
        val tea = phone.meal("Tea")
        deleteWithUndo(soup)

        val second = deleteWithUndo(tea)

        assertEquals(second, snackbars.current.value)
        eventually { isWiped(soup) }
        stays { nameOf(tea) == "Tea" }
        snackbars.show(MealsMessage.MealAdded)
        eventually { isWiped(tea) }
    }

    @Test
    fun leavingTheScreenEndsTheUndoAndASnackbarWithoutUndoStays() {
        val soup = phone.meal("Soup")
        deleteWithUndo(soup)

        snackbars.endUndo()

        assertNull(snackbars.current.value)
        eventually { isWiped(soup) }
        snackbars.show(MealsMessage.MealAdded)
        snackbars.endUndo()
        assertEquals(MealsMessage.MealAdded, snackbars.current.value)
    }

    @Test
    fun undoBringsTheMealBackOnceAndTheSnackbarGoesAtTheFirstPress() {
        val photo = phone.newPhoto()
        val soup = phone.meal("Soup", photos = listOf(photo))
        val message = deleteWithUndo(soup)

        snackbars.undo(message)

        assertNull(snackbars.current.value)
        eventually { isShown(soup) }
        assertEquals(1, runBlocking { repository.shownPhotosOf(soup) }.size)
        snackbars.undo(message)
        stays { nameOf(soup) == "Soup" && phone.store.has(photo.id) }
        assertTrue(isShown(soup))
    }

    @Test
    fun aPressedUndoCountsAlsoWhenMealsLeavesBeforeItsWriteHasItsTurn() {
        val soup = phone.meal("Soup")
        val message = deleteWithUndo(soup)
        runBlocking {
            val release = CompletableDeferred<Unit>()
            // Another action, such as the sweep of a start, holds the turn.
            val held = launch { snackbars.inTurn { release.await() } }
            yield()
            snackbars.undo(message)
            assertNull("The snackbar goes at the press", snackbars.current.value)
            // Meals leaves the screen while the press waits for its turn.
            snackbars.endUndo()
            release.complete(Unit)
            held.join()
        }
        eventually { isShown(soup) }
        stays { nameOf(soup) == "Soup" }
    }

    @Test
    fun aPressedUndoCountsAlsoWhenAnotherSnackbarShowsBeforeItsWriteHasItsTurn() {
        val soup = phone.meal("Soup")
        val tea = phone.meal("Tea")
        val first = deleteWithUndo(soup)
        val second = runBlocking {
            val release = CompletableDeferred<Unit>()
            // The delete of Tea holds the turn while it writes, and then shows its own snackbar.
            val pressed = snackbars.leaveCount()
            val delete = async { snackbars.offer(pressed) { release.await().let { repository.deleteMeal(tea)?.let(MealsMessage::MealDeleted) } } }
            yield()
            snackbars.undo(first)
            release.complete(Unit)
            checkNotNull(delete.await())
        }
        eventually { isShown(soup) }
        assertEquals(second, snackbars.current.value)
        stays { nameOf(soup) == "Soup" && nameOf(tea) == "Tea" }
    }

    /** What `UndoTurns` promises to the sweep and to the move of the file keys. */
    @Test
    fun whileATurnRunsNoUndoIsMadeAndNoPressedOneIsWritten() {
        val soup = phone.meal("Soup")
        val salad = phone.meal("Salad")
        val message = deleteWithUndo(soup)
        val release = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { release.await() } }

        snackbars.undo(message)
        scope.launch { snackbars.offer(snackbars.leaveCount()) { repository.deleteMeal(salad)?.let(MealsMessage::MealDeleted) } }

        stays { !isShown(soup) && isShown(salad) }
        release.complete(Unit)
        eventually { isShown(soup) && !isShown(salad) }
    }

    @Test
    fun aSweepWhileAPressedUndoWaitsForItsTurnLeavesItsRecords() {
        val soup = phone.meal("Soup")
        val message = deleteWithUndo(soup)
        runBlocking {
            val release = CompletableDeferred<Unit>()
            val held = launch { snackbars.inTurn { release.await() } }
            yield()
            // The sweep waits for the turn before the press does, so it runs after the snackbar went and before the write.
            val sweep = launch { repository.sweep(snackbars) }
            yield()
            snackbars.undo(message)
            release.complete(Unit)
            held.join()
            sweep.join()
        }
        eventually { isShown(soup) }
        stays { nameOf(soup) == "Soup" }
    }

    @Test
    fun aPressThatArrivesAfterAnotherSnackbarTookItsPlaceCountsForNothing() {
        val soup = phone.meal("Soup")
        val message = deleteWithUndo(soup)
        snackbars.show(MealsMessage.MealAdded)

        snackbars.undo(message)

        assertEquals(MealsMessage.MealAdded, snackbars.current.value)
        eventually { isWiped(soup) }
        assertTrue(!isShown(soup))
    }

    @Test
    fun aRefusedUndoKeepsItsUndoOpenInTheSnackbarThatSaysSoAndWipesNothing() {
        val soup = phone.meal("Soup")
        val message = deleteWithUndo(soup) as MealsMessage.MealDeleted
        phone.database.refuseWritesTo("meal")

        snackbars.undo(message)

        eventually { snackbars.current.value == MealsMessage.UndoFailed(message.undo) }
        assertEquals(setOf(soup), snackbars.openUndoIds)
        stays { nameOf(soup) == "Soup" }
        phone.database.acceptWritesTo("meal")
        snackbars.undo()
        eventually { isShown(soup) }
        assertNull(snackbars.current.value)
    }

    @Test
    fun aWipeThatFailsLeavesTheRecordsDeletedForTheNextStart() {
        val soup = phone.meal("Soup")
        val message = deleteWithUndo(soup)
        phone.database.refuseWritesTo("meal")

        snackbars.gone(message)

        eventually { snackbars.openUndoIds.isEmpty() }
        assertEquals("Soup", nameOf(soup))
        assertTrue(!isShown(soup))
        phone.database.acceptWritesTo("meal")
        runBlocking { repository.sweep(snackbars) }
        assertTrue(isWiped(soup))
    }

    @Test
    fun aLeaveWhileADeleteWaitsForItsTurnEndsItsUndo() {
        val soup = phone.meal("Soup")
        runBlocking {
            val release = CompletableDeferred<Unit>()
            // Another action, such as the sweep of a start, holds the turn.
            val held = launch { snackbars.inTurn { release.await() } }
            val pressed = snackbars.leaveCount()
            val delete = async { snackbars.offer(pressed) { repository.deleteMeal(soup)?.let(MealsMessage::MealDeleted) } }
            yield()
            // Meals leaves the screen while the delete waits.
            snackbars.endUndo()
            release.complete(Unit)
            held.join()
            assertTrue(delete.await() is MealsMessage.MealDeleted)
        }
        assertNull(snackbars.current.value)
        eventually { isWiped(soup) }
    }

    @Test
    fun theSweepLeavesTheRecordsOfTheOpenUndo() {
        val soup = phone.meal("Soup")
        val tea = phone.meal("Tea")
        runBlocking { repository.deleteMeal(tea) }
        deleteWithUndo(soup)

        runBlocking { repository.sweep(snackbars) }

        assertTrue(isWiped(tea))
        assertEquals("Soup", nameOf(soup))
    }

    @Test
    fun aMessageAboutAPhotoWaitsWhileAnUndoShowsAndShowsWhenItsSnackbarGoes() {
        val soup = phone.meal("Soup")
        val deleted = deleteWithUndo(soup)
        val notAdded = MealsMessage.NotAdded(PhotoProblem.CouldNotRead)

        snackbars.tell(notAdded)

        assertEquals("The Undo keeps its snackbar", deleted, snackbars.current.value)
        assertEquals(setOf(soup), snackbars.openUndoIds)
        assertEquals("Nothing is wiped", "Soup", nameOf(soup))
        snackbars.gone(deleted)
        assertEquals("The message that waited shows", notAdded, snackbars.current.value)
        eventually { isWiped(soup) }
        snackbars.gone(notAdded)
        assertNull("It shows once", snackbars.current.value)
    }

    @Test
    fun aPressedUndoBringsTheMealBackAndThenTheMessageThatWaitedShows() {
        val soup = phone.meal("Soup")
        deleteWithUndo(soup)
        val copied = MealsMessage.Copy(CopyResult.SAVED)
        snackbars.tell(copied)

        snackbars.undo()

        assertEquals(copied, snackbars.current.await { it == copied })
        assertTrue("The meal was back before the message showed", isShown(soup))
    }

    @Test
    fun ofTheMessagesThatWaitTheLastShowsAndWithNoUndoAMessageShowsAtOnce() {
        val tooLarge = MealsMessage.NotAdded(PhotoProblem.TooLarge)
        val notRead = MealsMessage.NotAdded(PhotoProblem.CannotDecode)
        snackbars.tell(tooLarge)
        assertEquals("With no Undo it shows at once", tooLarge, snackbars.current.value)
        snackbars.tell(notRead)
        assertEquals("And it takes the place of an older message", notRead, snackbars.current.value)
        val deleted = deleteWithUndo(phone.meal("Soup"))

        snackbars.tell(tooLarge)
        snackbars.tell(notRead)

        assertEquals(deleted, snackbars.current.value)
        snackbars.gone(deleted)
        assertEquals("Only the last one that waited shows", notRead, snackbars.current.value)
    }

    @Test
    fun aMessageFromAPressStillEndsTheUndoAndTheMessageThatWaitedShowsAfterIt() {
        val soup = phone.meal("Soup")
        deleteWithUndo(soup)
        val notAdded = MealsMessage.NotAdded(PhotoProblem.NoPlaceLeft(2))
        snackbars.tell(notAdded)

        snackbars.show(MealsMessage.MealAdded)

        assertEquals(MealsMessage.MealAdded, snackbars.current.value)
        eventually { isWiped(soup) }
        snackbars.gone(MealsMessage.MealAdded)
        assertEquals(notAdded, snackbars.current.value)
    }

    @Test
    fun theSameWordsShownAgainAreAShowingOfTheirOwn() {
        snackbars.show(MealsMessage.MealAdded)
        val first = checkNotNull(snackbars.showing.value)
        snackbars.show(MealsMessage.MealAdded)
        val second = checkNotNull(snackbars.showing.value)

        assertEquals(first.message, second.message)
        assertNotEquals(first.number, second.number)
    }
}
