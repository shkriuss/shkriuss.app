package app.shkriuss.shelf

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.shelf.ItemContent
import app.shkriuss.feature.shelf.ItemFormViewModel
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Shelf's screens do and what TalkBack hears
 * (docs/apps/shelf/spec.md, "Screens" and "TalkBack"), with the real
 * activity and the app lock off. The rules behind the screens have their
 * own tests in feature/shelf, and the photos theirs in core/photos; these
 * check what the user sees and does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<ShelfActivity>

    /** Holds a document that is being read, so that what waits for it stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        testApp.test.databaseWork.open()
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Shelf on Items, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.shelf_no_items_yet)) {
        pickerDocuments()
        scenario = ActivityScenario.launch(ShelfActivity::class.java)
        compose.waitForText(ready)
    }

    // Items.

    @Test
    fun aNewItemIsWrittenAsItIsTypedAndItsRowIsOneItem() {
        start()
        compose.openNewItem()
        // The number of a new item, and its place.
        compose.onNode(field(words(R.string.shelf_how_many)) and hasText("1")).assertExists()
        compose.onNode(readsAs("Place, No place")).assertExists()
        compose.onNode(hasText(words(R.string.shelf_delete))).assertDoesNotExist()
        compose.type(R.string.shelf_name, " Folding chair ")
        compose.type(R.string.shelf_spot, "Box 3, top shelf")
        compose.type(R.string.shelf_how_many, "02")
        compose.type(R.string.shelf_note, "Lent to Nino")
        compose.tap(R.string.shelf_save)

        compose.waitForText(words(R.string.shelf_item_added))
        val row = readsAs("Folding chair, No place, Box 3, top shelf, 2 pieces")
        compose.waitFor(row)
        compose.onNode(row).assert(hasAction(R.string.shelf_edit))
        compose.onNode(hasText("No place · Box 3, top shelf · 2 pieces"), useUnmergedTree = true).assertExists()
        assertNoText(words(R.string.shelf_new_item))
        assertEquals(listOf(ItemContent("Folding chair", NO_PLACE, "Box 3, top shelf", 2, "Lent to Nino")), storedItems())
    }

    @Test
    fun aRowOpensItsItemAndSaveWritesTheChange() {
        val chair = seed { newChair(note = "Lent to Nino") }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, Storage room, Box 3, top shelf, 2 pieces")

        listOf("Folding chair", "Box 3, top shelf", "2", "Lent to Nino").forEach { compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and hasText(it)).assertExists() }
        compose.onNode(readsAs("Place, Storage room")).assertExists()
        compose.type(R.string.shelf_how_many, "3")
        compose.tap(R.string.shelf_save)

        compose.waitFor(readsAs("Folding chair, Storage room, Box 3, top shelf, 3 pieces"))
        assertEquals(listOf(ItemContent("Folding chair", chair.storageRoom, "Box 3, top shelf", 3, "Lent to Nino")), storedItems())
    }

    @Test
    fun aSearchLeavesWhatMatchesAndBackClearsIt() {
        seed {
            newChair(note = "The drill is under it")
            newItem("Drill")
            newItem("Lamp")
        }
        start(ready = "Lamp")
        compose.type(R.string.shelf_search, " DRILL ")

        compose.waitFor(readsAs("Folding chair, Storage room, Box 3, top shelf, 2 pieces, in the note"))
        compose.onNode(hasText("Storage room · Box 3, top shelf · 2 pieces · In the note"), useUnmergedTree = true).assertExists()
        compose.waitForGone(rowMatcher("Lamp, "))
        compose.onNode(readsAs("Drill, No place")).assertExists()

        compose.type(R.string.shelf_search, "saw")
        val none = hasText("No items match “saw”.")
        compose.waitFor(none)
        compose.onNode(none).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        pressBack()
        compose.waitFor(rowMatcher("Lamp, "))
        compose.onNode(field(words(R.string.shelf_search)) and hasText("saw", substring = true)).assertDoesNotExist()
    }

    /** The matches replace the rows that show, which may be far down the list. */
    @Test
    fun aSearchFromFarDownTheListShowsItsFirstMatch() {
        seed {
            repeat(60) { newItem("Box ${it + 100}") }
            repeat(40) { newItem("Lamp ${it + 100}") }
        }
        start(ready = "Box 100")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(rowMatcher("Lamp 139, "))
        compose.waitForGone(rowMatcher("Box 100, "))
        compose.type(R.string.shelf_search, "box")

        compose.waitForGone(rowMatcher("Lamp 139, "))
        compose.onNode(rowMatcher("Box 100, ")).assertIsDisplayed()
    }

    /** The row draws its photo, and tries it again once sync has moved the stream in. */
    @Test
    fun aRowShowsItsPhotoOnceItsStreamIsHere() {
        val photo = newPhoto(ORANGE)
        seed { newChair(photos = listOf(photo)) }
        val stream = testApp.test.services.repository.files.store.stream(photo.id)
        val bytes = stream.readBytes()
        assertTrue(stream.delete())
        start(ready = "Folding chair")
        val row = rowMatcher("Folding chair, ")
        compose.waitFor(row)
        compose.waitForTheWork()
        assertFalse("no image while the photo is not here", draws(row, ORANGE))

        stream.writeBytes(bytes)
        testApp.test.services.reader.streamMovedIn(photo.id)
        compose.waitUntil(30_000) { draws(row, ORANGE) }
    }

    // Deleting.

    @Test
    fun deleteInTheFormClosesItAndUndoBringsTheItemBack() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.tap(R.string.shelf_delete)

        compose.waitForText(words(R.string.shelf_item_deleted))
        compose.waitForText(words(R.string.shelf_no_items_yet))
        assertTrue(storedItems().isEmpty())
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(rowMatcher("Folding chair, "))
        assertEquals(1, storedItems().size)
    }

    /** Once the snackbar has gone by itself, nothing can bring the item back, so its words go too. */
    @Test
    fun aDeletedItemIsWipedWhenItsSnackbarGoesByItself() {
        val chair = seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.tap(R.string.shelf_delete)
        compose.waitForText(words(R.string.shelf_item_deleted))
        assertEquals("Folding chair", storedName(chair.item))

        // The snackbar counts on the screen's clock.
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForGone(hasText(words(R.string.shelf_item_deleted)))
        compose.waitUntil(30_000) { storedName(chair.item) == "" }
    }

    @Test
    fun anotherDestinationEndsTheUndoOfADeletedItem() {
        val chair = seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.tap(R.string.shelf_delete)
        compose.waitForText(words(R.string.shelf_item_deleted))
        compose.destination(R.string.shelf_places)

        compose.waitForGone(hasText(words(R.string.shelf_item_deleted)))
        compose.waitUntil(30_000) { storedName(chair.item) == "" }
    }

    /** A sheet covers the bottom of the screen under it, where the snackbar was. */
    @Test
    fun aFormThatOpensWhileUndoShowsHasItInReach() {
        seed { newChair().also { newItem("Lamp") } }
        start(ready = "Lamp")
        compose.openItem("Folding chair, ")
        compose.tap(R.string.shelf_delete)
        compose.waitForText(words(R.string.shelf_item_deleted))
        compose.waitForGone(rowMatcher("Folding chair, "))
        compose.openItem("Lamp, ")
        compose.type(R.string.shelf_spot, "On the desk")

        // In the window of the sheet, and there alone.
        val sheet = hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))
        compose.waitFor(hasText(words(R.string.shelf_item_deleted)) and hasAnyAncestor(sheet))
        compose.onAllNodes(hasText(words(R.string.shelf_item_deleted))).assertCountEquals(1)
        // Under the form's buttons, not over them.
        scrollToSave()
        assertIsUnder(hasText(words(DesignR.string.shk_undo)), save)
        compose.tap(hasText(words(DesignR.string.shk_undo)) and hasAnyAncestor(sheet))

        compose.waitUntil(30_000) { storedItems().size == 2 }
        // What was typed stays.
        compose.onNode(field(words(R.string.shelf_spot)) and hasText("On the desk")).assertExists()
        compose.tap(R.string.shelf_cancel)
        compose.waitFor(rowMatcher("Folding chair, "))
    }

    @Test
    fun aDeleteTheDatabaseRefusesSaysSoInTheSnackbar() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        refuseWritesTo(ItemEntity.TABLE)
        compose.tap(R.string.shelf_delete)

        compose.waitForText(words(R.string.shelf_could_not_change))
        assertEquals(1, storedItems().size)
    }

    // Places.

    @Test
    fun aNewPlaceIsWrittenAndItsRowIsOneItem() {
        start()
        compose.destination(R.string.shelf_places)
        compose.waitForText(words(R.string.shelf_no_places_yet))
        compose.tap(R.string.shelf_new_place)
        compose.waitFor(PLACE_NAME)
        compose.onNode(PLACE_NAME).assertIsFocused()
        compose.tap(inTheDialog(R.string.shelf_save))
        compose.waitFor(hasError("Enter a name."))
        compose.onNode(PLACE_NAME).performTextReplacement(" Storage room ")
        compose.tap(inTheDialog(R.string.shelf_save))

        compose.waitFor(readsAs("Storage room, No items"))
        compose.waitForGone(DIALOG)
        assertNoText(words(R.string.shelf_no_places_yet))
    }

    @Test
    fun aPlaceTheDatabaseRefusesSaysSoUnderTheFieldAndTheDialogStays() {
        start()
        compose.destination(R.string.shelf_places)
        compose.tap(R.string.shelf_new_place)
        compose.waitFor(PLACE_NAME)
        compose.onNode(PLACE_NAME).performTextReplacement("Storage room")
        refuseWritesTo(PlaceEntity.TABLE)
        compose.tap(inTheDialog(R.string.shelf_save))

        compose.waitFor(hasError(words(R.string.shelf_place_not_saved)))
        acceptWritesTo(PlaceEntity.TABLE)
        compose.tap(inTheDialog(R.string.shelf_save))
        compose.waitFor(readsAs("Storage room, No items"))
    }

    @Test
    fun aPlaceOpensInPlaceAndANewItemOfItIsInIt() {
        val chair = seed { newChair().also { newItem("Lamp") } }
        start(ready = "Lamp")
        compose.openPlace("Storage room")

        // Its rows leave out the place.
        compose.waitFor(readsAs("Folding chair, Box 3, top shelf, 2 pieces"))
        compose.onNode(hasText("Box 3, top shelf · 2 pieces"), useUnmergedTree = true).assertExists()
        compose.onNode(rowMatcher("Lamp")).assertDoesNotExist()
        compose.openNewItem()
        compose.onNode(readsAs("Place, Storage room")).assertExists()
        compose.type(R.string.shelf_name, "Drill")
        compose.tap(R.string.shelf_save)
        compose.waitFor(readsAs("Drill"))
        assertEquals(chair.storageRoom, storedItems().single { it.name == "Drill" }.placeId)

        // Back goes to Places, then to Items.
        pressBack()
        compose.waitFor(readsAs("Storage room, 2 items"))
        compose.onNode(readsAs("No place, 1 item")).assertExists()
        pressBack()
        compose.waitFor(rowMatcher("Lamp, "))
    }

    @Test
    fun noPlaceOpensWithoutAMenu() {
        seed { newItem("Lamp") }
        start(ready = "Lamp")
        compose.openPlace("No place")
        compose.waitFor(readsAs("Lamp"))
        compose.onNode(hasContentDescription(words(DesignR.string.shk_more_options))).assertDoesNotExist()
    }

    @Test
    fun renameChangesTheNameOfAnOpenPlace() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openPlace("Storage room")
        compose.openMenu()
        compose.tap(R.string.shelf_rename)
        compose.waitFor(PLACE_NAME and hasText("Storage room"))
        compose.onNode(hasText(words(R.string.shelf_rename_place))).assertExists()
        compose.onNode(PLACE_NAME).performTextReplacement("Attic")
        compose.tap(inTheDialog(R.string.shelf_save))

        compose.waitFor(title("Attic"))
        pressBack()
        compose.waitFor(readsAs("Attic, 1 item"))
    }

    @Test
    fun deletePlaceAsksFirstAndUndoBringsItBackWithItsItems() {
        val chair = seed { newChair() }
        start(ready = "Folding chair")
        compose.openPlace("Storage room")
        askToDeleteThePlace()
        compose.onNode(hasText("Its 1 item stays, under No place.")).assertExists()
        compose.tap(inTheDialog(R.string.shelf_cancel))
        compose.waitForGone(DIALOG)
        compose.onNode(title("Storage room")).assertExists()

        askToDeleteThePlace()
        compose.tap(inTheDialog(R.string.shelf_delete))
        compose.waitForText(words(R.string.shelf_place_deleted))
        compose.waitFor(readsAs("No place, 1 item"))
        compose.onNode(rowMatcher("Storage room, ")).assertDoesNotExist()
        // The item keeps its place, for the Undo.
        assertEquals(chair.storageRoom, storedItems().single().placeId)
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(readsAs("Storage room, 1 item"))
    }

    @Test
    fun whenItsPlaceIsDeletedElsewhereItClosesWithItsQuestion() {
        val chair = seed { newChair() }
        start(ready = "Folding chair")
        compose.openPlace("Storage room")
        askToDeleteThePlace()

        seed { deletePlace(chair.storageRoom) }
        compose.waitFor(readsAs("No place, 1 item"))
        compose.waitForGone(DIALOG)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun fromEightHundredFortyDpThePlaceOpensBesideTheList() {
        seed {
            newChair()
            newItem("Lamp", newPlace("Attic"))
        }
        start(ready = "Lamp")
        compose.destination(R.string.shelf_places)
        compose.waitForText(words(R.string.shelf_choose_place))

        compose.tap(rowMatcher("Storage room, "))
        compose.waitFor(rowMatcher("Folding chair, "))
        compose.onNode(rowMatcher("Storage room, ")).assertIsSelected()
        compose.tap(rowMatcher("Attic, "))
        compose.waitFor(readsAs("Lamp"))
        compose.onNode(rowMatcher("Attic, ")).assertIsSelected()
        assertNoText(words(R.string.shelf_choose_place))
    }

    // The dialog "Place" of the form.

    @Test
    fun theChooserMarksThePlaceOfTheItemAndATapChoosesAnother() {
        val attic = seed { newChair().let { newPlace("Attic") } }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.openTheChooser()
        compose.onNode(inTheChooser("Storage room")).assertIsSelected()
        compose.tap(inTheDialog(R.string.shelf_cancel))
        compose.waitForGone(DIALOG)
        compose.onNode(readsAs("Place, Storage room")).assertExists()

        compose.openTheChooser()
        compose.tap(inTheChooser("Attic"))
        compose.waitForGone(DIALOG)
        compose.waitFor(readsAs("Place, Attic"))
        compose.tap(R.string.shelf_save)
        compose.waitFor(rowMatcher("Folding chair, Attic, Box 3, "))
        assertEquals(attic, storedItems().single().placeId)
    }

    @Test
    fun aNewPlaceFromTheChooserIsChosenOnceItIsSaved() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        compose.openTheChooser()
        compose.tap(inTheDialog(R.string.shelf_new_place))
        compose.waitFor(PLACE_NAME)
        compose.onNode(PLACE_NAME).performTextReplacement("Attic")
        compose.tap(inTheDialog(R.string.shelf_save))

        compose.waitFor(readsAs("Place, Attic"))
        compose.waitForGone(DIALOG)
        compose.tap(R.string.shelf_save)
        compose.waitFor(readsAs("Drill, Attic"))
    }

    /** Only the rows in view are built, so the chosen one of 500 must be brought into view. */
    @Test
    fun theChooserOpensAtTheChosenPlace() {
        seed {
            repeat(120) { newPlace("Box ${it + 100}") }
            newItem("Lamp", newPlace("Zinc shelf"))
        }
        start(ready = "Lamp")
        compose.openItem("Lamp, Zinc shelf")
        compose.tap(rowMatcher("Place, "))

        compose.waitFor(inTheChooser("Zinc shelf"))
        compose.onNode(inTheChooser("Zinc shelf")).assertIsSelected().assertIsDisplayed()
        compose.onNode(inTheChooser("Box 100")).assertDoesNotExist()
        // The buttons stay in reach.
        compose.onNode(inTheDialog(R.string.shelf_new_place)).assertIsDisplayed()
    }

    // Saving and closing the form.

    @Test
    fun wrongFieldsSayWhyUnderThemAndNothingIsWritten() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_how_many, "0")
        compose.type(R.string.shelf_spot, "x".repeat(101))
        compose.tap(R.string.shelf_save)

        compose.waitFor(hasError("Enter a name."))
        compose.onNode(hasError("A spot has at most 100 characters.")).assertExists()
        compose.onNode(hasError("Enter a number from 1 to 9,999.")).assertExists()
        assertTrue(storedItems().isEmpty())
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysARefusedSaveScrollsToTheFirstWrongField() {
        start()
        compose.openNewItem()
        repeat(2) {
            scrollToSave()
            compose.tap(R.string.shelf_save)
            compose.waitFor(hasError("Enter a name."))
            compose.onNode(hasError("Enter a name.")).assertIsDisplayed()
        }
    }

    @Test
    fun anItemTheDatabaseRefusesSaysSoAboveTheButtonsAndTheFormStays() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        refuseWritesTo(ItemEntity.TABLE)
        compose.tap(R.string.shelf_save)

        compose.waitForText(words(R.string.shelf_item_not_saved))
        compose.onNode(hasText(words(R.string.shelf_item_not_saved)))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        acceptWritesTo(ItemEntity.TABLE)
        compose.tap(R.string.shelf_save)
        compose.waitForText(words(R.string.shelf_item_added))
        assertEquals(1, storedItems().size)
    }

    @Test
    fun closingAChangedFormAsksFirstAndKeepEditingBringsItBack() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        compose.swipeTheSheetDown()

        compose.waitForText(words(R.string.shelf_discard_question))
        compose.tap(R.string.shelf_keep_editing)
        compose.waitFor(field(words(R.string.shelf_name)) and hasText("Drill"))
        compose.swipeTheSheetDown()
        compose.tap(R.string.shelf_discard)

        compose.waitForGone(field(words(R.string.shelf_name)))
        compose.waitForText(words(R.string.shelf_no_items_yet))
        compose.openNewItem()
        compose.onNode(field(words(R.string.shelf_name)) and hasText("Drill")).assertDoesNotExist()
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnceAndItOpensAgain() {
        start()
        repeat(2) {
            compose.openNewItem()
            compose.swipeTheSheetDown()
            compose.waitForGone(field(words(R.string.shelf_name)))
            assertNoText(words(R.string.shelf_discard_question))
        }
    }

    /** The user swiped it away, so it does not come back while Save writes, nor after. */
    @Test
    fun aFormSwipedAwayWhileItsSaveWritesStaysAwayOnceItIsWritten() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        testApp.test.databaseWork.close()
        compose.tap(R.string.shelf_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.shelf_name)))
        assertNoText(words(R.string.shelf_discard_question))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.shelf_item_added))
        compose.onNode(field(words(R.string.shelf_name))).assertDoesNotExist()
        // What was under the sheet can be used: no window without a sheet is left over it.
        assertOneWindow()
        compose.openItem("Drill, ")
    }

    @Test
    fun aFormSwipedAwayWhileItsSaveWritesComesBackIfTheDatabaseRefusesIt() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        refuseWritesTo(ItemEntity.TABLE)
        testApp.test.databaseWork.close()
        compose.tap(R.string.shelf_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.shelf_name)))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.shelf_item_not_saved))
        compose.onNode(field(words(R.string.shelf_name)) and hasText("Drill")).assertExists()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatComesBackShowsThatItsSaveWasRefused() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    @Test
    fun underALongNoteAFormThatComesBackShowsThatItsSaveWasRefused() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.type(R.string.shelf_note, "Oil it.\n".repeat(40) + "Fold it.")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    /**
     * Swipes the form away while its Save waits for the database, which then
     * refuses it: the form comes back, and its words are in sight with Save
     * under them. Words at the edge of the window would be under a phone's
     * navigation bar, which Robolectric does not have.
     */
    private fun aSaveRefusedAfterTheSwipeSaysSoInSight() {
        refuseWritesTo(ItemEntity.TABLE)
        testApp.test.databaseWork.close()
        scrollToSave()
        compose.tap(R.string.shelf_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.shelf_name)))
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.shelf_item_not_saved))
        assertShowsWhole(hasText(words(R.string.shelf_item_not_saved)))
        assertShowsWhole(save)
    }

    /** The snackbar is on the screen while the form is away, and comes back with it. The room that the sheet makes for it hides neither the words nor Save. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun whileUndoShowsAFormThatComesBackShowsThatItsSaveWasRefused() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.tap(R.string.shelf_delete)
        compose.waitForText(words(R.string.shelf_item_deleted))
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        aSaveRefusedAfterTheSwipeSaysSoInSight()

        assertTheWordsAndSaveAreAboveUndo()
        // The same after Keep editing, at once too, when the sheet has not quite gone.
        for (atOnce in listOf(false, true)) {
            askAndKeepEditing(atOnce)
            assertTheWordsAndSaveAreAboveUndo()
        }
    }

    /** The form has the snackbar. Its words of a refused save, **Save** and **Undo** all show, in this order. */
    private fun assertTheWordsAndSaveAreAboveUndo() {
        val undo = hasText(words(DesignR.string.shk_undo)) and hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))
        compose.waitFor(undo)
        assertIsUnder(save, hasText(words(R.string.shelf_item_not_saved)))
        assertIsUnder(undo, save)
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.shelf_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        compose.swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.shelf_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /** The refusal comes before the screen has drawn once without the sheet: the sheet must open again, and not stay in its window unseen. */
    @Test
    fun aFormComesBackAlsoIfItsSaveIsRefusedInTheMomentOfTheSwipe() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Drill")
        refuseWritesTo(ItemEntity.TABLE)
        testApp.test.databaseWork.close()
        compose.tap(R.string.shelf_save)
        lateinit var model: ItemFormViewModel
        scenario.onActivity { model = ViewModelProvider(it)[ItemFormViewModel::class.java] }
        val isAway = { model.state.value.form?.isAway == true }

        // Frame by frame, up to the moment in which the sheet has slid down.
        compose.mainClock.autoAdvance = false
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitUntil(30_000) {
            compose.mainClock.advanceTimeByFrame()
            isAway()
        }
        testApp.test.databaseWork.open()
        compose.waitUntil(30_000) { !isAway() }
        compose.mainClock.autoAdvance = true

        compose.waitForText(words(R.string.shelf_item_not_saved))
        compose.onNode(field(words(R.string.shelf_name)) and hasText("Drill")).assertIsDisplayed()
    }

    /** The sheet of a form that closed still slides down. A choice of a place would have no form left to go to. */
    @Test
    fun whenItsItemIsDeletedElsewhereTheFormClosesWithItsChooser() {
        val chair = seed { newChair() }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.openTheChooser()

        // Frame by frame: the dialog goes at once, while the sheet still slides down.
        compose.mainClock.autoAdvance = false
        seed { deleteItem(chair.item) }
        compose.waitUntil(30_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(DIALOG).fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(title(words(R.string.shelf_edit_item))).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForGone(title(words(R.string.shelf_edit_item)))
        compose.waitForText(words(R.string.shelf_no_items_yet))
    }

    // A turn of the phone, and a stop in the background.

    @Test
    fun aFormKeepsWhatIsTypedWhenThePhoneIsTurned() {
        seed { newChair() }
        start(ready = "Folding chair")
        compose.openPlace("Storage room")
        compose.openItem("Folding chair, ")
        compose.type(R.string.shelf_name, "Deck chair")
        scenario.recreate()

        compose.waitFor(field(words(R.string.shelf_name)) and hasText("Deck chair"))
        compose.tap(R.string.shelf_cancel)
        compose.waitForGone(field(words(R.string.shelf_name)))
        // And the place is still open.
        compose.waitFor(title("Storage room"))
        compose.waitFor(rowMatcher("Folding chair, "))
    }

    /** Android stops Shelf in the background, and brings it back later with its saved state alone. */
    @Test
    fun aFormAndTheOpenPlaceComeBackAfterAStop() {
        seed { newChair() }
        compose.stoppedByAndroid(
            before = {
                compose.openPlace("Storage room")
                compose.openItem("Folding chair, ")
                compose.type(R.string.shelf_name, "Deck chair")
            },
            after = {
                compose.waitFor(field(words(R.string.shelf_name)) and hasText("Deck chair"))
                compose.tap(R.string.shelf_cancel)
                compose.waitForGone(field(words(R.string.shelf_name)))
                compose.waitFor(title("Storage room"))
            },
        )
    }

    /** Android keeps the open chooser under the number of its form, so the form must come back with that number, and no other may get it. */
    @Test
    fun theChooserComesBackAfterAStopWithItsFormAndOverNoOther() {
        seed { newItem("Lamp", newChair().storageRoom) }
        compose.stoppedByAndroid(
            before = {
                // The second form: the number of the first is also that of the first after a start.
                compose.openItem("Lamp, ")
                compose.tap(R.string.shelf_cancel)
                compose.waitForGone(field(words(R.string.shelf_name)))
                compose.openItem("Folding chair, ")
                compose.openTheChooser()
            },
            after = {
                compose.waitFor(inTheChooser("Storage room"))
                compose.tap(inTheDialog(R.string.shelf_cancel))
                compose.waitForGone(DIALOG)
                compose.onNode(field(words(R.string.shelf_name)) and hasText("Folding chair")).assertExists()
                compose.tap(R.string.shelf_cancel)
                compose.waitForGone(field(words(R.string.shelf_name)))
                repeat(3) {
                    compose.openItem("Lamp, ")
                    compose.waitForTheWork()
                    compose.onNode(DIALOG).assertDoesNotExist()
                    compose.tap(R.string.shelf_cancel)
                    compose.waitForGone(field(words(R.string.shelf_name)))
                }
            },
        )
    }

    /**
     * Android gives the screen of a turned phone a copy of what was kept.
     * It keeps that copy for a ViewModel that keeps nothing any more, so a
     * form that closed after the turn would come back with it: a second
     * Save would write the item twice, and an old text over a newer one.
     */
    @Test
    fun aFormThatClosedAfterATurnDoesNotComeBackAfterAStop() {
        listOf(R.string.shelf_save, R.string.shelf_cancel).forEach { closes ->
            val kept = compose.stoppedByAndroid(
                before = { activity ->
                    compose.openNewItem()
                    compose.type(R.string.shelf_name, "Drill")
                    compose.runOnUiThread { activity.recreate() }
                    compose.waitFor(field(words(R.string.shelf_name)) and hasText("Drill"))
                    compose.tap(closes)
                    compose.waitForGone(field(words(R.string.shelf_name)))
                },
                after = {
                    compose.waitForText(words(R.string.shelf_items))
                    compose.waitForTheWork()
                    compose.onNode(field(words(R.string.shelf_name))).assertDoesNotExist()
                },
            )
            // Nor does Android keep the words of a form that is closed: its item may be deleted meanwhile.
            assertTrue(textsIn(kept).none { "Drill" in it })
        }
        assertEquals("Saved once", 1, storedItems().size)
    }

    // Photos.

    @Test
    fun takeAPhotoStartsAndroidsCameraAndItsPhotoIsSavedWithTheItem() {
        start()
        compose.openNewItem()
        compose.tap(R.string.shelf_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        val capture = testApp.test.services.camera.captures.single().uri
        checkNotNull(resolver().openOutputStream(capture, "w")).use { it.write(chair(ORANGE)) }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        compose.waitFor(readsAs("Photo 1 of 1"))
        compose.type(R.string.shelf_name, "Folding chair")
        compose.tap(R.string.shelf_save)
        compose.waitForText(words(R.string.shelf_item_added))
        val row = rowMatcher("Folding chair, ")
        compose.waitUntil(30_000) { draws(row, ORANGE) }
    }

    @Test
    fun choosePhotosAsksForTheFreePlacesAndAPhotoCanGoAgain() {
        seed { newChair(photos = listOf(newPhoto())) }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.waitFor(readsAs("Photo 1 of 1"))
        compose.tap(R.string.shelf_choose_photos)
        val picker = compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        assertEquals(3, picker.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        compose.theOpenedScreenCloses(scenario, pickedAnswer(document("first.jpg", chair(Color.RED)), document("second.jpg", chair(Color.BLUE))))

        compose.waitFor(readsAs("Photo 3 of 3"))
        compose.onNode(readsAs("Photo 1 of 3")).assert(hasAction(R.string.shelf_open))
        compose.tap(hasContentDescription(words(R.string.shelf_remove_photo, "1")))
        compose.waitFor(readsAs("Photo 2 of 2"))
        compose.tap(R.string.shelf_save)
        compose.waitForGone(field(words(R.string.shelf_name)))
        compose.waitUntil(30_000) { testApp.test.services.repository.files.store.list()?.size == 2 }
    }

    @Test
    fun aPickedDocumentThatIsNoPhotoSaysSoOnTheSheet() {
        start()
        compose.openNewItem()
        compose.tap(R.string.shelf_choose_photos)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        compose.theOpenedScreenCloses(scenario, pickedAnswer(document("notes.jpg", "Not a photo".toByteArray())))

        compose.waitForText(words(R.string.shelf_cannot_decode))
        compose.onNode(hasText(words(R.string.shelf_save)) and hasClickAction()).assertExists()
    }

    @Test
    fun saveIsOffWhileAPhotoIsMade() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Folding chair")
        compose.tap(R.string.shelf_choose_photos)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        val picked = pickedAnswer(document("chair.jpg", chair(Color.RED)))
        // The storage does not answer, so the photo stays in the making.
        TestDocuments.onOpen = { held.await() }
        compose.theOpenedScreenCloses(scenario, picked)

        compose.waitFor(hasContentDescription(words(R.string.shelf_adding_photo)))
        compose.onNode(hasText(words(R.string.shelf_save)) and hasClickAction()).assertIsNotEnabled()
        held.countDown()
        compose.waitFor(readsAs("Photo 1 of 1"))
        compose.tap(R.string.shelf_save)
        compose.waitForText(words(R.string.shelf_item_added))
    }

    @Test
    fun aPhotoOpensInThePhotoViewWhoseSaveACopyWritesItIntoTheDocumentChosen() {
        val photos = listOf(newPhoto(), newPhoto(Color.BLUE))
        seed { newChair(photos = photos) }
        start(ready = "Folding chair")
        compose.openItem("Folding chair, ")
        compose.openPhoto(2, count = 2)
        compose.waitFor(hasContentDescription("Photo 2 of 2") and hasZoomActions)
        compose.openMenu()
        compose.tap(R.string.shelf_save_copy)
        val create = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("shelf-Folding chair-2.jpg", create.getStringExtra(Intent.EXTRA_TITLE))
        compose.theOpenedScreenCloses(scenario, document("copy.jpg"))

        compose.waitForText(words(R.string.shelf_copy_saved))
        assertEquals(photos.last().size, TestDocuments.file("copy.jpg").length())
        // Back goes to the form.
        pressBack()
        compose.waitFor(title(words(R.string.shelf_edit_item)))
    }

    /** The photo view takes the place of the whole screen. The list behind the form must not start at its top again. */
    @Test
    fun theListStaysWhereItWasBehindThePhotoView() {
        seed {
            repeat(60) { newItem("Box ${it + 100}") }
            newItem("Lamp", photos = listOf(newPhoto()))
        }
        start(ready = "Box 100")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(rowMatcher("Lamp"))
        compose.openItem("Lamp")
        compose.openPhoto(1, count = 1)
        pressBack()
        compose.waitFor(title(words(R.string.shelf_edit_item)))
        compose.tap(R.string.shelf_cancel)
        compose.waitForGone(field(words(R.string.shelf_name)))

        compose.onNode(rowMatcher("Lamp")).assertIsDisplayed()
        compose.onNode(rowMatcher("Box 100")).assertDoesNotExist()
    }

    /** Android stops Shelf in the background while the form is open, and brings it back later with its saved state alone. */
    @Test
    fun aFormThatComesBackAfterAStopSaysThatItsNewPhotosWereNotKept() {
        compose.stoppedWithANewPhotoInTheForm {
            compose.waitForText(words(R.string.shelf_photos_lost))
            compose.onNode(field(words(R.string.shelf_name)) and hasText("Folding chair")).assertExists()
            compose.onNode(readsAs("Photo 1 of 1")).assertDoesNotExist()
        }
    }

    // Settings.

    @Test
    fun settingsCountsTheShownPhotosAgainstTheLimitAndBackGoesToItems() {
        seed { newChair(photos = listOf(newPhoto(), newPhoto(Color.BLUE))) }
        start(ready = "Folding chair")
        compose.destination(R.string.shelf_settings)

        compose.waitFor(hasText("2 photos, ", substring = true) and hasText(" of 2 GB", substring = true))
        compose.onNode(hasText(words(R.string.shelf_version))).assertExists()
        pressBack()
        compose.waitFor(rowMatcher("Folding chair, "))
    }

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        start()
        compose.openLicences()
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }

        compose.tap("AndroidX libraries")
        compose.waitForText("In Shelf: Activity", substring = true)
        compose.onNode(hasText("Apache License 2.0")).assert(isHeading())
    }

    @Test
    fun backClosesTheNoticeThenLicencesThenGoesToItems() {
        start()
        compose.openTheNoticeOfTheWordList()

        val intro = words(DesignR.string.shk_licences_intro, "Shelf")
        pressBack()
        compose.waitForText(intro)
        pressBack()
        compose.waitForText(words(R.string.shelf_version))
        assertNoText(intro)
        pressBack()
        compose.waitForText(words(R.string.shelf_no_items_yet))
    }

    @Test
    fun licencesAndItsOpenNoticeStayWhenThePhoneIsTurned() {
        start()
        compose.openTheNoticeOfTheWordList()
        scenario.recreate()

        compose.waitFor(title("BIP-39 English word list"))
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Shelf"))
    }

    // The keyboard.

    /** What is typed is the user's own: the keyboard is asked not to learn it, and may still suggest. A form is a sheet and the place dialog a window of its own. */
    @Test
    fun theKeyboardIsAskedNotToLearnWhatIsTyped() {
        start()
        assertTheKeyboardDoesNotLearn(field(words(R.string.shelf_search)))
        compose.openNewItem()
        listOf(R.string.shelf_name, R.string.shelf_spot, R.string.shelf_note).forEach { assertTheKeyboardDoesNotLearn(field(words(it))) }
        compose.openTheChooser()
        compose.tap(inTheDialog(R.string.shelf_new_place))
        compose.waitFor(PLACE_NAME)
        assertTheKeyboardDoesNotLearn(PLACE_NAME)
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.shelf_save)) and hasClickAction() }

    /** Scrolls the open form to its end, where Save is. */
    private fun scrollToSave() {
        compose.onNode(save).performScrollTo()
    }

    /** What [matcher] finds is on the screen from its top to its bottom. */
    private fun assertShowsWhole(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Its height on the screen", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** All of [below] shows, and so does all of [above], which ends where it starts or before. */
    private fun assertIsUnder(below: SemanticsMatcher, above: SemanticsMatcher) {
        listOf(below, above).forEach(::assertShowsWhole)
        val top = compose.onNode(below).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNode(above).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("It starts at $top, and what is above it ends at $bottom", top >= bottom)
    }

    private fun askToDeleteThePlace() {
        compose.openMenu()
        compose.tap(R.string.shelf_delete_place)
        compose.waitForText("Delete the place Storage room?")
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun resolver() = ApplicationProvider.getApplicationContext<Application>().contentResolver

    /** Every text in [kept], at any depth. */
    private fun textsIn(kept: Any?): List<String> = when (kept) {
        is CharSequence -> listOf(kept.toString())
        is Bundle -> kept.keySet().flatMap { @Suppress("DEPRECATION") textsIn(kept.get(it)) }
        is Map<*, *> -> kept.values.flatMap(::textsIn)
        is Iterable<*> -> kept.flatMap(::textsIn)
        is Array<*> -> kept.flatMap(::textsIn)
        else -> emptyList()
    }

    /** Nothing shows [text]. */
    private fun assertNoText(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    /** What can be tapped, whose tap, as TalkBack offers it, has the words of string [action]. */
    private fun hasAction(action: Int) = SemanticsMatcher("has the action ${words(action)}") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(action)
    }

    /** An image that offers "Zoom in" and "Zoom out" to TalkBack. */
    private val hasZoomActions = SemanticsMatcher("offers Zoom in and Zoom out") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions)?.map { it.label } == listOf(words(R.string.shelf_zoom_in), words(R.string.shelf_zoom_out))
    }

    /** The screen alone: no window of a sheet or a dialog is left over it, which would take its taps. */
    private fun assertOneWindow() {
        compose.waitForIdle()
        assertEquals("windows", 1, compose.runOnUiThread { rootViews().size })
    }

    /** The one field that [matcher] finds gets the focus, and asks the keyboard not to learn what is typed, and still lets it suggest. */
    private fun assertTheKeyboardDoesNotLearn(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(matcher).assertIsFocused()
        compose.waitForIdle()
        val info = EditorInfo()
        // The newest window has it: a dialog's, not the form's behind it.
        compose.runOnUiThread { checkNotNull(rootViews().asReversed().firstNotNullOfOrNull(::textEditor)) { "no field has the focus" }.onCreateInputConnection(info) }
        assertTrue("${matcher.description}: no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("${matcher.description}: suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }

    /**
     * The root view of every window of the app: the screen's, and those of
     * a sheet or a dialog. Android keeps them in `WindowManagerGlobal`,
     * which it does not show to apps, so the test reads it by reflection.
     */
    @Suppress("UNCHECKED_CAST")
    private fun rootViews(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
        return views.toList()
    }

    /** The view that takes the keyboard's input: a Compose view, once one of its fields has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    /**
     * Whether the row that [matcher] finds draws [colour], the chair of its
     * photo, in more than a few pixels: the image of a row has no label, so
     * only what it draws tells. Drawn in software, as Meals' test does,
     * since captureToImage sometimes gave a row without what it draws on a
     * canvas.
     */
    private fun draws(matcher: SemanticsMatcher, colour: Int): Boolean {
        val bounds = compose.onAllNodes(matcher).fetchSemanticsNodes().singleOrNull()?.boundsInRoot ?: return false
        lateinit var row: Bitmap
        scenario.onActivity { activity ->
            val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            row = Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(row)
            canvas.translate(-bounds.left, -bounds.top)
            content.draw(canvas)
        }
        val pixels = IntArray(row.width * row.height)
        row.getPixels(pixels, 0, row.width, 0, 0, row.width, row.height)
        val parts = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)
        return pixels.count { pixel -> parts.all { abs(it(pixel) - it(colour)) <= COLOUR_TOLERANCE } } >= CHAIR_PIXELS
    }
}

/** The colour of a chair, far from every colour of the theme. */
private val ORANGE = Color.rgb(200, 120, 40)

/** How far a pixel of a decoded, shrunk JPEG may be from its chair's colour, on each channel. */
private const val COLOUR_TOLERANCE = 24

/** How many pixels of a chair's colour show that a row draws its photo. */
private const val CHAIR_PIXELS = 50
