package app.shkriuss.feature.shelf

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner

/**
 * How the item form opens, saves and closes (docs/apps/shelf/spec.md, "The
 * item form" and "A press twice or late"). Each test runs with the work on
 * the thread of the press, and on threads of its own as in the app.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ItemFormViewModelTest(private val threads: Threads) {
    /** Where the work of a test runs. */
    enum class Threads { THE_SAME, OTHERS }

    private val held = HeldWork()
    private val work: CoroutineDispatcher = if (threads == Threads.THE_SAME) held else Dispatchers.IO
    private val parts = ShelfParts(work)
    private val shelf = parts.shelf
    private val database = parts.database
    private val repository = parts.repository
    private val snackbars = parts.snackbars

    @After
    fun close() = parts.close()

    private val ItemFormViewModel.form: ItemForm? get() = state.value.form

    private fun ItemFormViewModel.awaitForm(isRight: (ItemForm) -> Boolean = { true }): ItemForm =
        checkNotNull(state.await { screen -> screen.form?.let(isRight) == true }.form)

    private fun ItemFormViewModel.awaitClosed() = state.await { it.form == null }

    /** The form that [tap] opens, once that tap is over: for a moment after its form shows, another tap would still do nothing. */
    private fun opened(tap: ItemFormViewModel.() -> Unit): ItemFormViewModel = parts.form().also { form ->
        val jobs = form.viewModelScope.coroutineContext.job.children
        val before = jobs.toSet()
        form.tap()
        form.awaitForm()
        eventually { jobs.all { it in before } }
    }

    /** The form of a new item, open. */
    private fun newItem(placeId: String = NO_PLACE): ItemFormViewModel = opened { openNew(placeId) }

    /** The form of the item [id], open and with its photos read. */
    private fun edit(id: String): ItemFormViewModel = opened { openEdit(id) }

    /** Taps on the item [id] until its form opens: a tap right after another form showed finds that one still being opened. */
    private fun ItemFormViewModel.tapUntilOpen(id: String) = eventually {
        openEdit(id)
        form != null
    }

    /** What `Bundle` keeps of a form when Android stops Shelf: the same values in a new handle. */
    private fun SavedStateHandle.afterAStop() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    private fun items(): List<ItemContent> = database.items().all().filter { it.record.deletedAt == null }.map { checkNotNull(shelf.find(it.record.id)).content }

    // Opening

    @Test
    fun aNewItemStartsWithOnePieceInThePlaceItIsAddedFrom() {
        val room = shelf.addPlace("Storage room")
        val form = newItem(room)
        assertEquals(ItemFields("", room, "", "1", ""), form.form?.fields)
        assertNull(form.form?.itemId)
        assertEquals("Storage room", form.state.await { it.place != null }.place?.name)
        assertEquals(NO_PLACE, newItem().form?.fields?.placeId)
    }

    @Test
    fun anItemOpensWithWhatItHolds() {
        val content = content("Folding chair", idNumber(77), "Box 3", 1_200, "One leg\nis loose")
        val form = edit(shelf.add(content))
        assertEquals(ItemFields("Folding chair", idNumber(77), "Box 3", "1200", "One leg\nis loose"), form.form?.fields)
        assertNull("Its place is not here", form.state.value.place)
    }

    @Test
    fun aSecondPressOpensNoOtherForm() {
        val id = shelf.add(content("Drill"))
        val form = newItem()
        val opening = form.form?.opening
        form.onNameChange("Lamp")
        form.openNew()
        form.openEdit(id)
        stays { form.form?.opening == opening && form.form?.fields?.name == "Lamp" }
        form.cancel()
        form.openEdit(id)
        assertNotEquals("Each form is another", opening, form.awaitForm().opening)
        assertEquals("Drill", form.form?.fields?.name)
    }

    @Test
    fun aSaveInTheMomentThatTheFormShowsCounts() {
        val id = shelf.add(content("Drill"))
        val form = parts.form()
        val press = CoroutineScope(Dispatchers.Unconfined).launch {
            form.state.first { it.form != null }
            form.onNameChange("Lamp")
            form.save()
        }
        form.openEdit(id)
        eventually { press.isCompleted && form.form == null }
        assertEquals("Lamp", shelf.find(id)?.content?.name)
    }

    @Test
    fun aTapOnAnItemDeletedInThatMomentOpensNothing() {
        val id = shelf.add()
        runBlocking { repository.deleteItem(id) }
        val form = parts.form()
        form.openEdit(id)
        stays { form.form == null }
        assertNull(snackbars.current.value)
    }

    @Test
    fun atTenThousandItemsNoFormOpens() {
        fillItems(ShelfLimits.MOST_ITEMS)
        val form = parts.form()
        form.openNew()
        assertEquals(ShelfMessage.TooManyItems, snackbars.current.await { it != null })
        assertNull(form.form)
        form.tapUntilOpen(database.items().all().first().record.id)
    }

    private fun fillItems(count: Int) = database.sql(
        "WITH RECURSIVE number(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM number WHERE n < $count) " +
            "INSERT INTO item (id, createdAt, updatedAt, deletedAt, changeNumber, name, placeId, spot, pieces, note, photoChanges) " +
            "SELECT printf('10000000-0000-4000-8000-%012x', n), 1, 1, NULL, 1000000 + n, 'Item ' || n, '', '', 1, '', 0 FROM number",
    )

    @Test
    fun aFormThatCannotBeReadDoesNotOpenAndSaysSo() {
        val id = shelf.add()
        val form = parts.form()
        database.refuseReadsOfShown("photo")
        form.openEdit(id)
        assertEquals(ShelfMessage.NotChanged, snackbars.current.await { it != null })
        assertNull(form.form)
        database.acceptReadsOfShown("photo")
        form.tapUntilOpen(id)
    }

    // Typing

    @Test
    fun eachFieldKeepsWhatItMayHold() {
        val form = newItem()
        form.onNameChange("Folding\nchair")
        form.onSpotChange("Box 3\t")
        form.onPiecesChange("1\n2")
        form.onNoteChange("One\r\nleg\u0000")
        form.onPlaceChange(idNumber(5))
        assertEquals(ItemFields("Folding chair", idNumber(5), "Box 3 ", "1 2", "One\nleg"), form.form?.fields)
    }

    @Test
    fun aWrongFieldShowsItsWordsAndNothingIsWritten() {
        val form = newItem()
        form.onPiecesChange("0")
        form.onSpotChange("a".repeat(101))
        form.onNoteChange("a".repeat(1_001))
        assertEquals("No words before the first Save", ItemProblems.NONE, form.form?.problems)
        form.save()
        val refused = checkNotNull(form.form)
        assertEquals(ItemProblems(TextProblem.EMPTY, TextProblem.TOO_LONG, pieces = true, TextProblem.TOO_LONG), refused.problems)
        assertEquals(1, refused.refusals)
        form.save()
        assertEquals("The screen goes to the first wrong field again", 2, form.form?.refusals)

        form.onNameChange("Drill")
        form.onPiecesChange("2")
        form.onSpotChange("")
        form.onNoteChange("")
        assertEquals(ItemProblems.NONE, form.form?.problems)
        form.onPiecesChange("")
        assertEquals("New words wait for the next Save", ItemProblems.NONE, form.form?.problems)
        assertTrue(database.items().all().isEmpty())
    }

    // Saving

    @Test
    fun aNewItemIsStoredAndTheSnackbarSaysSo() {
        val room = shelf.addPlace("Storage room")
        val form = newItem(room)
        form.onNameChange(" Folding chair ")
        form.onSpotChange(" Box 3")
        form.onPiecesChange("03")
        form.onNoteChange("One leg is loose\n")
        form.save()
        form.awaitClosed()
        assertEquals(ShelfMessage.ItemAdded, snackbars.current.await { it != null })
        assertEquals(listOf(content("Folding chair", room, "Box 3", 3, "One leg is loose")), items())
        eventually { parts.movesOfKeys > 0 }
    }

    @Test
    fun aSaveWritesOnlyWhatChangedInTheForm() {
        val id = shelf.add(content("Drill", spot = "Box 1", note = "Old"))
        val form = edit(id)
        // Another phone changed the number and the spot meanwhile.
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), pieces = 5, spot = "Box 9"))
        form.onNameChange("Big drill")
        form.save()
        form.awaitClosed()
        assertEquals(content("Big drill", spot = "Box 9", pieces = 5, note = "Old"), shelf.find(id)?.content)
        assertNull("Only a new item has a snackbar", snackbars.current.value)
    }

    @Test
    fun thePlaceAndTheSpotAreSavedAsOne() {
        val (attic, garage) = listOf(shelf.addPlace("Attic"), shelf.addPlace("Garage"))
        val id = shelf.add(content("Drill", attic, "Box 1"))
        val form = edit(id)
        // Another phone moved it meanwhile.
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), placeId = garage, spot = "Hook"))
        form.onSpotChange("Box 2")
        form.save()
        form.awaitClosed()
        assertEquals("As the form showed them", content("Drill", attic, "Box 2"), shelf.find(id)?.content)
    }

    @Test
    fun anotherSpotDoesNotCutAnItemFromAPlaceThatIsNotHere() {
        val id = shelf.add(content("Drill", idNumber(77)))
        val form = edit(id)
        form.onSpotChange("Box 2")
        form.save()
        form.awaitClosed()
        assertEquals(content("Drill", idNumber(77), "Box 2"), shelf.find(id)?.content)
        val again = edit(id)
        again.onPlaceChange(NO_PLACE)
        again.save()
        again.awaitClosed()
        assertEquals("Only the dialog does", content("Drill", NO_PLACE, "Box 2"), shelf.find(id)?.content)
    }

    @Test
    fun aSaveWithoutAChangeWritesNothing() {
        val id = shelf.add(content("Drill", note = "Old"))
        val before = database.item(id)
        val form = edit(id)
        form.onNameChange("Drill ")
        form.onPiecesChange("01")
        form.save()
        assertNull(form.form)
        assertEquals(before, database.item(id))
        assertEquals(1, shelf.changes)
    }

    @Test
    fun aRefusedSaveKeepsTheFormWithItsWords() {
        val form = newItem()
        form.onNameChange("Drill")
        database.refuseWrites("item")
        form.save()
        val refused = form.awaitForm { it.saveProblem != null }
        assertEquals(SaveProblem.NOT_SAVED, refused.saveProblem)
        assertFalse(refused.isSaving)
        assertNull(refused.makes)
        assertEquals("Drill", refused.fields.name)
        database.acceptWrites("item")
        form.save()
        form.awaitClosed()
        assertEquals(listOf(content("Drill")), items())
    }

    @Test
    fun aSaveAtTenThousandItemsSaysWhy() {
        val form = newItem()
        form.onNameChange("One too many")
        fillItems(ShelfLimits.MOST_ITEMS)
        form.save()
        assertEquals(SaveProblem.TOO_MANY_ITEMS, form.awaitForm { it.saveProblem != null }.saveProblem)
        runBlocking { repository.deleteItem(database.items().all().first().record.id) }
        form.save()
        form.awaitClosed()
    }

    @Test
    fun aSaveOfAnItemDeletedInThatMomentClosesTheForm() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.onNameChange("Big drill")
        // The form does not know it yet: Room tells only of writes.
        database.sql("DROP TRIGGER IF EXISTS room_table_modification_trigger_item_UPDATE")
        runBlocking { repository.deleteItem(id) }
        form.save()
        form.awaitClosed()
        assertEquals("Drill", database.item(id).name)
        assertNull(snackbars.current.value)
    }

    @Test
    fun whileSaveWritesNoOtherPressCounts() {
        if (threads != Threads.THE_SAME) return
        val form = newItem()
        form.onNameChange("Drill")
        held.hold()
        form.save()
        assertEquals(true, form.form?.isSaving)
        form.save()
        form.onNameChange("Lamp")
        form.cancel()
        form.delete()
        form.discard()
        assertEquals("Drill", form.form?.fields?.name)
        held.release()
        form.awaitClosed()
        assertEquals(listOf(content("Drill")), items())
    }

    // Closing

    @Test
    fun cancelWritesNothing() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.onNameChange("Lamp")
        form.cancel()
        assertNull(form.form)
        assertEquals("Drill", shelf.find(id)?.content?.name)
        eventually { parts.movesOfKeys > 0 }
    }

    @Test
    fun aSwipeAsksOnlyWhenSomethingChanged() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.onNameChange("Drill  ")
        form.dismiss()
        assertNull("A space at the end is no change", form.form)

        val changes: List<(ItemFormViewModel) -> Unit> = listOf(
            { it.onNameChange("Lamp") },
            { it.onPlaceChange(idNumber(3)) },
            { it.onSpotChange("Box") },
            { it.onPiecesChange("") },
            { it.onNoteChange("x") },
        )
        changes.forEachIndexed { index, change ->
            form.tapUntilOpen(id)
            change(form)
            form.dismiss()
            assertEquals("Change $index", true, form.form?.asksDiscard)
            form.save()
            form.cancel()
            assertNotNull("Under the question no button counts", form.form)
            form.keepEditing()
            assertEquals(false, form.form?.asksDiscard)
            form.dismiss()
            form.discard()
            assertNull(form.form)
        }
        assertEquals(content("Drill"), shelf.find(id)?.content)
    }

    @Test
    fun aNewItemWhoseSaveFailedAsksAlsoWithNothingElseTyped() {
        val form = newItem()
        form.onNameChange("Drill")
        database.refuseWrites("item")
        form.save()
        form.awaitForm { it.saveProblem != null }
        form.onNameChange("")
        form.dismiss()
        assertEquals(true, form.form?.asksDiscard)
    }

    @Test
    fun aFormSwipedAwayWhileItSavesShowsAgainOnlyIfTheSaveIsRefused() {
        if (threads != Threads.THE_SAME) return
        val id = shelf.add(content("Lamp"))
        val form = newItem()
        form.onNameChange("Drill")
        database.refuseWrites("item")
        held.hold()
        form.save()
        form.dismiss()
        assertEquals(true, form.form?.isAway)
        held.release()
        val back = form.awaitForm { !it.isSaving }
        assertFalse(back.isAway)
        assertEquals(SaveProblem.NOT_SAVED, back.saveProblem)

        database.acceptWrites("item")
        held.hold()
        form.save()
        form.dismiss()
        form.openEdit(id)
        held.release()
        assertEquals("The tap counts once the Save ended", "Lamp", form.awaitForm { it.itemId == id }.fields.name)
        assertEquals(setOf("Drill", "Lamp"), items().map { it.name }.toSet())
    }

    @Test
    fun aSaveRefusedInTheMomentOfTheSwipeBringsTheFormBack() {
        if (threads != Threads.THE_SAME) return
        val form = newItem()
        form.onNameChange("Drill")
        database.refuseWrites("item")
        held.hold()
        form.save()
        // Runs inside the swipe, right after it found that Save writes.
        val refusal = CoroutineScope(Dispatchers.Unconfined).launch {
            form.state.first { it.form?.isAway == true }
            held.release()
            eventually { form.form?.isSaving == false }
        }
        form.dismiss()
        assertTrue(refusal.isCompleted)
        val back = checkNotNull(form.form) { "What was typed is lost" }
        assertEquals("Drill", back.fields.name)
        assertEquals(SaveProblem.NOT_SAVED, back.saveProblem)
        assertFalse(back.isAway)
    }

    @Test
    fun aFormClosesOnceItsItemIsDeletedElsewhere() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.onNameChange("Lamp")
        form.dismiss()
        runBlocking { repository.deleteItem(id) }
        form.awaitClosed()
    }

    @Test
    fun deleteClosesTheFormAndOffersUndo() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.onNameChange("Lamp")
        form.delete()
        assertNull(form.form)
        form.delete()
        val message = snackbars.current.await { it != null } as ShelfMessage.Deleted
        assertEquals(Undo.Deleted.ITEM, message.undo.deleted)
        assertNull(shelf.find(id))
        snackbars.undo()
        eventually { shelf.find(id)?.content?.name == "Drill" }
    }

    @Test
    fun deleteOfANewItemDoesNothing() {
        val form = newItem()
        form.delete()
        assertNotNull(form.form)
    }

    @Test
    fun aRefusedDeleteSaysThatNothingChanged() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        database.refuseWrites("item")
        form.delete()
        assertEquals(ShelfMessage.NotChanged, snackbars.current.await { it != null })
        assertNotNull(shelf.find(id))
    }

    @Test
    fun aDeleteCountsAlsoWhenItsScreenGoesAtOnce() {
        if (threads != Threads.THE_SAME) return
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        held.hold()
        form.delete()
        parts.endModels()
        held.release()
        eventually { shelf.find(id) == null }
    }

    // Places

    @Test
    fun theFormOffersThePlacesByName() {
        listOf("Zimmer", "Ärger", "Attic").forEach { shelf.addPlace(it) }
        val form = newItem()
        assertEquals(listOf("Ärger", "Attic", "Zimmer"), form.state.await { it.places.size == 3 }.places.map { it.name })
        parts.locale = Locale.forLanguageTag("sv")
        parts.language.check()
        form.state.await { screen -> screen.places.map { it.name } == listOf("Attic", "Zimmer", "Ärger") }
    }

    @Test
    fun aPlaceMadeInTheFormIsChosenAndStaysWhenTheFormIsCancelled() {
        val form = newItem()
        form.onSpotChange("Box 3")
        form.newPlace()
        form.placeDialog.onNameChange("Attic")
        form.placeDialog.save()
        form.state.await { it.place?.name == "Attic" }
        assertEquals("The spot stays as it is typed", "Box 3", form.form?.fields?.spot)
        form.cancel()
        assertEquals(listOf("Attic"), database.places().all().map { it.name })
    }

    @Test
    fun aPlaceMadeForAnotherFormIsNotChosen() {
        if (threads != Threads.THE_SAME) return
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.newPlace()
        form.placeDialog.onNameChange("Attic")
        held.hold()
        form.placeDialog.save()
        form.cancel()
        form.openEdit(id)
        held.release()
        form.awaitForm()
        form.placeDialog.state.await { it == null }
        stays { form.form?.fields?.placeId == NO_PLACE }
    }

    @Test
    fun thePlaceDialogClosesWithItsForm() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.newPlace()
        assertNotNull(form.placeDialog.state.value)
        runBlocking { repository.deleteItem(id) }
        form.awaitClosed()
        form.placeDialog.state.await { it == null }
    }

    @Test
    fun anItemSavedWithAPlaceDeletedMeanwhileStillNamesIt() {
        val room = shelf.addPlace("Storage room")
        val form = newItem(room)
        form.onNameChange("Drill")
        form.state.await { it.place != null }
        runBlocking { repository.deletePlace(room) }
        assertNull(form.state.await { it.place == null }.place)
        assertEquals(room, form.form?.fields?.placeId)
        form.save()
        form.awaitClosed()
        assertEquals(listOf(content("Drill", room)), items())
    }

    @Test
    fun theFormSaysThatTheItemsCannotBeRead() {
        val id = shelf.add(content("Drill"))
        val form = edit(id)
        form.state.await { it.photos.photos.isEmpty() && !it.couldNotRead }
        form.onNameChange("Lamp")
        database.refuseReadsOfShown("place")
        database.writeTo("item")
        assertEquals("Lamp", form.state.await { it.couldNotRead }.form?.fields?.name)
        database.acceptReadsOfShown("place")
        form.state.await { !it.couldNotRead }
    }

    // After a stop

    @Test
    fun aFormComesBackAfterAStop() {
        val id = shelf.add(content("Drill", spot = "Box 1"))
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openEdit(id)
        form.awaitForm()
        form.onNameChange("Big drill")
        form.onPiecesChange("x")
        eventually { saved.keys().isNotEmpty() }
        stays { true }
        val back = parts.form(saved.afterAStop())
        assertEquals(ItemFields("Big drill", NO_PLACE, "Box 1", "x", ""), back.awaitForm().fields)
        back.onPiecesChange("2")
        back.save()
        back.awaitClosed()
        assertEquals(content("Big drill", spot = "Box 1", pieces = 2), shelf.find(id)?.content)
    }

    /** Android keeps the open chooser under the number of its form: another form with that number would open with it. */
    @Test
    fun aFormKeepsItsNumberAfterAStopAndNoOtherGetsIt() {
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openNew()
        val first = form.awaitForm().opening
        form.cancel()
        form.awaitClosed()
        form.openNew()
        val second = form.awaitForm().opening
        assertNotEquals(first, second)
        form.onNameChange("Drill")
        eventually { saved.get<Bundle>("itemForm")?.getBundle("fields")?.getString("name") == "Drill" }

        val again = saved.afterAStop()
        val back = parts.form(again)
        assertEquals(second, back.awaitForm().opening)
        back.cancel()
        back.awaitClosed()
        eventually { again.keepsNoForm() }

        // Also after a stop with no form open.
        val later = parts.form(again.afterAStop())
        later.openNew()
        assertTrue(later.awaitForm().opening !in setOf(first, second))
    }

    @Test
    fun aClosedFormLeavesNothingWithAndroid() {
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openNew()
        form.awaitForm()
        form.onNameChange("Drill")
        eventually { saved.keys().isNotEmpty() }
        form.cancel()
        eventually { saved.keepsNoForm() }
    }

    @Test
    fun ofAVeryLongTextAndroidKeepsTheStart() {
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openNew()
        form.awaitForm()
        form.onNoteChange("\uD83E\uDE91".repeat(20_000))
        eventually { saved.keys().isNotEmpty() }
        eventually { parts.form(saved.afterAStop()).awaitForm().fields.note.length == 20_000 }
    }

    @Test
    fun aFormWhoseSaveWasWrittenBeforeTheStopDoesNotComeBack() {
        if (threads != Threads.THE_SAME) return
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openNew()
        form.awaitForm()
        form.onNameChange("Drill")
        held.hold()
        form.save()
        // What Android has at the moment of the stop.
        val kept = saved.afterAStop()
        held.release()
        form.awaitClosed()
        val back = parts.form(kept)
        stays { back.form == null }
        eventually { kept.keepsNoForm() }
        assertEquals(1, items().size)
    }

    @Test
    fun aFormWhoseSaveWasCutOffComesBack() {
        if (threads != Threads.THE_SAME) return
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openNew()
        form.awaitForm()
        form.onNameChange("Drill")
        database.refuseWrites("item")
        held.hold()
        form.save()
        val kept = saved.afterAStop()
        held.release()
        form.awaitForm { !it.isSaving }
        database.acceptWrites("item")
        val back = parts.form(kept)
        assertEquals("Drill", back.awaitForm().fields.name)
        back.save()
        back.awaitClosed()
        assertEquals(1, items().size)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun threads(): List<Threads> = Threads.entries
    }
}
