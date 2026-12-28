package app.shkriuss.feature.shelf

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of docs/apps/shelf/spec.md: "Data", "The wiped form", "The place dialog" and "The item form", rules 1 and 2. */
class ShelfRulesTest {
    private val shown = RecordFields(idNumber(1), createdAt = 5, updatedAt = 7, deletedAt = null)
    private val deleted = shown.copy(updatedAt = 9, deletedAt = 9)
    private val item = ItemEntity(shown, 1, "Folding chair", idNumber(2), "Box 3", 4, "One leg is loose", photoChanges = 1)
    private val photo = PhotoEntity(shown, 1, itemId = idNumber(2), position = 3, size = 1, wrappedKey = WRAPPED_KEY)

    @Test
    fun eachTextHasItsOwnMostCharacters() {
        val limits = mapOf(ShelfText.PLACE_NAME to 60, ShelfText.ITEM_NAME to 100, ShelfText.SPOT to 100, ShelfText.NOTE to 1_000)
        assertEquals(ShelfText.entries.toSet(), limits.keys)
        limits.forEach { (text, most) ->
            assertNull("$text", text.problemOf("a".repeat(most)))
            assertEquals("$text", TextProblem.TOO_LONG, text.problemOf("a".repeat(most + 1)))
            // A character that takes two places in a Java text counts once.
            assertNull("$text", text.problemOf("\uD83E\uDE91".repeat(most)))
            assertEquals("$text", TextProblem.TOO_LONG, text.problemOf("\uD83E\uDE91".repeat(most + 1)))
            assertNull("Spaces at both ends of $text go first", text.problemOf("  " + "a".repeat(most) + "  "))
        }
    }

    @Test
    fun onlyANameMustNotBeEmpty() {
        listOf("", "   ", "\n\t").forEach { typed ->
            assertEquals(TextProblem.EMPTY, ShelfText.PLACE_NAME.problemOf(typed))
            assertEquals(TextProblem.EMPTY, ShelfText.ITEM_NAME.problemOf(typed))
            assertNull(ShelfText.SPOT.problemOf(typed))
            assertNull(ShelfText.NOTE.problemOf(typed))
        }
    }

    @Test
    fun aTextOfOneLineKeepsNoLineBreakAndNoControlCharacter() {
        listOf(ShelfText.PLACE_NAME, ShelfText.ITEM_NAME, ShelfText.SPOT).forEach { text ->
            assertEquals("a b c d e f g", text.inField("a\r\nb\nc\rd\te\u0000f\u2028g"))
            assertEquals("The space at the end stays while it is typed", "Box ", text.inField("Box "))
            assertEquals("Box 3", text.toStore(" \nBox 3\u0007 "))
        }
    }

    @Test
    fun aNoteKeepsItsLinesAndLosesOtherControlCharacters() {
        assertEquals("a\nb\nc\nde", ShelfText.NOTE.inField("a\r\nb\rc\nd\t\u0000e"))
        assertEquals("a\n b", ShelfText.NOTE.toStore("\n  a\n b \n\n"))
    }

    @Test
    fun howManyIsAWholeNumberInPlainDigits() {
        mapOf("1" to 1, "9999" to 9_999, " 12 " to 12, "03" to 3, "0000000000000000000012" to 12).forEach { (typed, number) ->
            assertEquals("“$typed”", number, Pieces.of(typed))
        }
        listOf("", " ", "0", "000", "10000", "99999999999999999999", "-1", "+1", "1,200", "1.0", "1 2", "1e3", "x", "٣", "３").forEach { typed ->
            assertNull("“$typed”", Pieces.of(typed))
        }
    }

    @Test
    fun aRowWithinTheLimitsIsAllowed() {
        assertTrue(ShelfRules.isAllowed(PlaceEntity(shown, 1, "Storage room")))
        assertTrue(ShelfRules.isAllowed(item))
        assertTrue(ShelfRules.isAllowed(item.copy(placeId = NO_PLACE, spot = "", note = "", photoChanges = 0)))
        assertTrue(ShelfRules.isAllowed(item.copy(pieces = 9_999, photoChanges = Int.MAX_VALUE)))
        assertTrue(ShelfRules.isAllowed(photo))
        assertTrue(ShelfRules.isAllowed(photo.copy(position = 0, size = 10_000_000, wrappedKey = WRAPPED_KEY.copyOf(50))))
        assertTrue(ShelfRules.isAllowed(photo.copy(wrappedKey = WRAPPED_KEY.copyOf(1_024))))
    }

    @Test
    fun aValueOutsideItsLimitsIsNotAllowed() {
        listOf("", " a", "a ", "a\nb", "a".repeat(61)).forEach { assertFalse("“$it”", ShelfRules.isAllowed(PlaceEntity(shown, 1, it))) }
        listOf(
            item.copy(name = ""),
            item.copy(name = "a\tb"),
            item.copy(name = "a".repeat(101)),
            item.copy(placeId = "Storage room"),
            item.copy(placeId = idNumber(2).uppercase() + "0"),
            item.copy(spot = " Box 3"),
            item.copy(spot = "a".repeat(101)),
            item.copy(pieces = 0),
            item.copy(pieces = 10_000),
            item.copy(note = "a\r\nb"),
            item.copy(note = "a".repeat(1_001)),
            item.copy(photoChanges = -1),
        ).forEach { assertFalse("$it", ShelfRules.isAllowed(it)) }
        listOf(
            photo.copy(itemId = ""),
            photo.copy(itemId = "chair"),
            photo.copy(position = -1),
            photo.copy(position = 4),
            photo.copy(size = 0),
            photo.copy(size = 10_000_001),
            photo.copy(wrappedKey = WRAPPED_KEY.copyOf(49)),
            photo.copy(wrappedKey = WRAPPED_KEY.copyOf(1_025)),
            photo.copy(wrappedKey = WRAPPED_KEY.copyOf().also { it[4] = 3 }),
        ).forEach { assertFalse("$it", ShelfRules.isAllowed(it)) }
    }

    @Test
    fun theWipedFormKeepsNothingButTheItemOfAPhoto() {
        assertEquals(PlaceEntity(deleted, 1, ""), ShelfRules.wiped(PlaceEntity(deleted, 1, "Storage room")))
        assertEquals(ItemEntity(deleted, 1, "", "", "", 0, "", 0), ShelfRules.wiped(item.copy(record = deleted)))
        assertEquals(PhotoEntity(deleted, 1, idNumber(2), 0, 0, ByteArray(0)), ShelfRules.wiped(photo.copy(record = deleted)))
    }

    @Test
    fun aRestoreOrSyncTakesWhatIsWithinTheLimitsAndTheWipedFormOnlyOfADeletedRecord() {
        val place = PlaceEntity(shown, 1, "Storage room")
        assertTrue(listOf(place, place.copy(record = deleted), PlaceEntity(deleted, 1, "")).all(ShelfRules::mayBeTaken))
        assertTrue(listOf(item, item.copy(record = deleted), ShelfRules.wiped(item.copy(record = deleted))).all(ShelfRules::mayBeTaken))
        assertTrue(listOf(photo, photo.copy(record = deleted), ShelfRules.wiped(photo.copy(record = deleted))).all(ShelfRules::mayBeTaken))
        assertFalse("Not deleted", ShelfRules.mayBeTaken(PlaceEntity(shown, 1, "")))
        assertFalse("Not deleted", ShelfRules.mayBeTaken(ShelfRules.wiped(item)))
        assertFalse("Not deleted", ShelfRules.mayBeTaken(ShelfRules.wiped(photo)))
        assertFalse("Half wiped", ShelfRules.mayBeTaken(ShelfRules.wiped(item.copy(record = deleted)).copy(note = "One leg is loose")))
        assertFalse("Half wiped", ShelfRules.mayBeTaken(ShelfRules.wiped(photo.copy(record = deleted)).copy(size = 5)))
        assertFalse("It names no item", ShelfRules.mayBeTaken(ShelfRules.wiped(photo.copy(record = deleted)).copy(itemId = "")))
    }
}
