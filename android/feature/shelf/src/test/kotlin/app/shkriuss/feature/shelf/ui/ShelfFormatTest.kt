package app.shkriuss.feature.shelf.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.shelf.ItemRow
import app.shkriuss.feature.shelf.PlaceProblem
import app.shkriuss.feature.shelf.SaveProblem
import app.shkriuss.feature.shelf.ShelfText
import app.shkriuss.feature.shelf.TextProblem
import app.shkriuss.feature.shelf.data.PhotoTotals
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The lines, counts and sizes that Shelf's screens show, and the words TalkBack reads for them (docs/apps/shelf/spec.md, "Screens" and "TalkBack"). */
@RunWith(RobolectricTestRunner::class)
class ShelfFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = ShelfFormat(resources, Locale.UK)

    private fun row(place: String? = "Storage room", spot: String = "Box 3, top shelf", pieces: Int = 3, isFoundInNote: Boolean = false) =
        ItemRow("chair", "Folding chair", place, spot, pieces, photo = null, isFoundInNote = isFoundInNote)

    @Test
    fun aRowOfItemsSaysWhereTheItemIsAndHowManyThereAre() {
        assertEquals("Storage room · Box 3, top shelf · 3 pieces", format.itemLine(row()))
        assertEquals("The number shows only from 2", "Storage room · Box 3, top shelf", format.itemLine(row(pieces = 1)))
        assertEquals("Storage room", format.itemLine(row(spot = "", pieces = 1)))
        assertEquals("No place · Box 3, top shelf", format.itemLine(row(place = null, pieces = 1)))
        assertEquals("No place", format.itemLine(row(place = null, spot = "", pieces = 1)))
        assertEquals("Storage room · 1,200 pieces", format.itemLine(row(spot = "", pieces = 1_200)))
        assertEquals("Storage room · Box 3, top shelf · In the note", format.itemLine(row(pieces = 1, isFoundInNote = true)))
    }

    @Test
    fun aRowOfAnOpenPlaceLeavesOutThePlace() {
        assertEquals("Box 3, top shelf · 3 pieces", format.itemLineInPlace(row()))
        assertEquals("3 pieces", format.itemLineInPlace(row(spot = "")))
        assertEquals("With neither, no line", null, format.itemLineInPlace(row(spot = "", pieces = 1)))
        assertEquals("Folding chair, Box 3, top shelf, 3 pieces", format.itemSpokenInPlace(row()))
        assertEquals("Folding chair", format.itemSpokenInPlace(row(spot = "", pieces = 1)))
    }

    @Test
    fun talkBackReadsARowOfItemsAsOneItem() {
        assertEquals("Folding chair, Storage room, Box 3, top shelf, 2 pieces", format.itemSpoken(row(pieces = 2)))
        assertEquals("Folding chair, No place", format.itemSpoken(row(place = null, spot = "", pieces = 1)))
        assertEquals("Folding chair, Storage room, in the note", format.itemSpoken(row(spot = "", pieces = 1, isFoundInNote = true)))
    }

    /** A name can hold what a text with arguments gives a meaning to. */
    @Test
    fun whatTheUserTypedStaysAsItIs() {
        assertEquals("100% %1\$s · Box %d", format.itemLine(row(place = "100% %1\$s", spot = "Box %d", pieces = 1)))
        assertEquals("Delete the place 100% %s?", format.deleteQuestion("100% %s"))
    }

    @Test
    fun aPlaceCountsItsItems() {
        assertEquals("12 items", format.itemCount(12))
        assertEquals("1 item", format.itemCount(1))
        assertEquals("No items", format.itemCount(0))
        assertEquals("10,000 items", format.itemCount(10_000))
        assertEquals("Storage room, 12 items", format.placeSpoken("Storage room", 12))
    }

    @Test
    fun theQuestionOfDeletePlaceSaysWhatStays() {
        assertEquals("Delete the place Storage room?", format.deleteQuestion("Storage room"))
        assertEquals("Its 12 items stay, under No place.", format.deleteText(12))
        assertEquals("Its 1 item stays, under No place.", format.deleteText(1))
        assertEquals("It has no items.", format.deleteText(0))
    }

    @Test
    fun aRefusedTextSaysWhyWithItsLimit() {
        assertEquals("Enter a name.", format.textProblem(ShelfText.ITEM_NAME, TextProblem.EMPTY))
        assertEquals("A name has at most 100 characters.", format.textProblem(ShelfText.ITEM_NAME, TextProblem.TOO_LONG))
        assertEquals("A name has at most 60 characters.", format.textProblem(ShelfText.PLACE_NAME, TextProblem.TOO_LONG))
        assertEquals("A spot has at most 100 characters.", format.textProblem(ShelfText.SPOT, TextProblem.TOO_LONG))
        assertEquals("A note has at most 1,000 characters.", format.textProblem(ShelfText.NOTE, TextProblem.TOO_LONG))
        assertEquals("Enter a number from 1 to 9,999.", format.wrongNumber())
    }

    @Test
    fun aRefusedSaveSaysWhy() {
        assertEquals("Could not save the item. Try again.", format.saveProblem(SaveProblem.NOT_SAVED))
        assertEquals("Shelf keeps 10,000 items. Delete some to add more.", format.saveProblem(SaveProblem.TOO_MANY_ITEMS))
        assertEquals("Enter a name.", format.placeProblem(PlaceProblem.EMPTY))
        assertEquals("A name has at most 60 characters.", format.placeProblem(PlaceProblem.TOO_LONG))
        assertEquals("Shelf keeps 500 places. Delete one to add another.", format.placeProblem(PlaceProblem.TOO_MANY))
        assertEquals("Could not save the place. Try again.", format.placeProblem(PlaceProblem.NOT_SAVED))
    }

    @Test
    fun photosAreNamedByTheirNumberAndCountedAgainstTheLimits() {
        assertEquals("Photo 2 of 3", format.photoOf(index = 1, count = 3))
        assertEquals("Remove photo 1", format.removePhoto(index = 0))
        assertEquals("310 photos, 160 MB of 2 GB", format.photosLine(PhotoTotals(310, 160_000_000)))
        assertEquals("1 photo, 512 kB of 2 GB", format.photosLine(PhotoTotals(1, 512_000)))
        assertEquals("No photos", format.photosLine(PhotoTotals(0, 0)))
        assertEquals("An item holds at most 4 photos. 2 photos were not added.", format.noPlaceLeft(2))
        assertEquals("An item holds at most 4 photos. 1 photo was not added.", format.noPlaceLeft(1))
        assertEquals("Shelf keeps 2 GB of photos. Delete some to add more.", format.allFull())
    }

    @Test
    fun sizesAreInStepsOf1000WithOneDecimalUnder10() {
        assertEquals("0 B", format.size(0))
        assertEquals("999 B", format.size(999))
        assertEquals("1 MB", format.size(999_500))
        assertEquals("2.4 MB", format.size(2_449_999))
        assertEquals("2.5 MB", format.size(2_450_000))
        assertEquals("10 MB", format.size(9_960_000))
        assertEquals("1 GB", format.size(999_600_000))
        assertEquals("1,200 GB", format.size(1_200_000_000_000))
    }

    @Test
    fun countsFollowTheNumberFormatOfThePhone() {
        val german = ShelfFormat(resources, Locale.GERMANY)
        assertEquals("1.200 pieces", german.itemLineInPlace(row(spot = "", pieces = 1_200)))
        assertEquals("2,4 MB", german.size(2_400_000))
    }
}
