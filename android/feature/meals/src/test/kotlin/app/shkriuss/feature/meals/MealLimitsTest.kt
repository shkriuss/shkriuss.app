package app.shkriuss.feature.meals

import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.photos.StoredPhoto
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The limits, defaults and rules of docs/apps/meals/spec.md as plain
 * code: the kind of a new meal by its time, what the name and the note
 * keep of what is typed, the limits of every stored value, the wiped form
 * and the length of a stream.
 */
class MealLimitsTest {
    private val mealId = "7d0f8e2a-4b1c-4d3e-9f5a-6b7c8d9e0f1a"
    private val photoId = "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"

    private fun meal(
        kind: Int = 1,
        name: String = "Khachapuri",
        day: Int = MealDays.of(DEC_16),
        minute: Int = FIVE_PAST_ONE,
        note: String = "",
        photoChanges: Int = 0,
        deletedAt: Long? = null,
    ) = MealEntity(RecordFields(mealId, 100, 200, deletedAt), 1, kind, name, day, minute, note, photoChanges)

    private fun photo(position: Int = 0, size: Long = 2_400, key: ByteArray = Phone.WRAPPED_KEY, deletedAt: Long? = null, meal: String = mealId) =
        PhotoEntity(RecordFields(photoId, 100, 200, deletedAt), 2, meal, position, size, key)

    @Test
    fun aNewMealTakesTheKindOfItsTime() {
        assertEquals(MealKind.SNACK, MealKind.at(4 * 60 + 59))
        assertEquals(MealKind.BREAKFAST, MealKind.at(5 * 60))
        assertEquals(MealKind.BREAKFAST, MealKind.at(10 * 60 + 59))
        assertEquals(MealKind.LUNCH, MealKind.at(11 * 60))
        assertEquals(MealKind.LUNCH, MealKind.at(15 * 60 + 59))
        assertEquals(MealKind.SNACK, MealKind.at(16 * 60))
        assertEquals(MealKind.SNACK, MealKind.at(17 * 60 + 59))
        assertEquals(MealKind.DINNER, MealKind.at(18 * 60))
        assertEquals(MealKind.DINNER, MealKind.at(22 * 60 + 59))
        assertEquals(MealKind.SNACK, MealKind.at(23 * 60))
        assertEquals(MealKind.SNACK, MealKind.at(0))
    }

    /** `core/photos` makes the photo. One larger than a record holds could not be saved, and the meal with it. */
    @Test
    fun aRecordHoldsTheLargestPhotoThatIsMade() {
        assertTrue(StoredPhoto.MOST_BYTES <= MealLimits.MOST_PHOTO_BYTES)
    }

    @Test
    fun eachKindHasItsNumber() {
        assertEquals(listOf(0, 1, 2, 3), MealKind.entries.map { it.code })
        assertEquals(MealKind.DINNER, MealKind.ofCode(2))
        assertNull(MealKind.ofCode(4))
    }

    @Test
    fun theDaysMealsKeepsAreFrom1970To9999() {
        assertEquals(0, MealDays.of(LocalDate.of(1970, 1, 1)))
        assertEquals(2_932_896, MealDays.of(LocalDate.of(9999, 12, 31)))
        assertEquals(DEC_16, MealDays.dateOf(MealDays.of(DEC_16)))
        assertThrows(IllegalArgumentException::class.java) { MealDays.of(LocalDate.of(1969, 12, 31)) }
        assertThrows(IllegalArgumentException::class.java) { MealDays.of(LocalDate.of(10_000, 1, 1)) }
    }

    @Test
    fun aNameKeepsOneLineWithNoControlCharacterAndLosesItsSpacesAtSave() {
        assertEquals("Bread and cheese", MealText.name("Bread\nand\tcheese"))
        assertEquals("One line break is one space", "a b c", MealText.name("a\r\nb\u2028c"))
        assertEquals("Soup", MealText.savedName("  Soup  "))
        assertEquals("", MealText.savedName(" \n "))
    }

    @Test
    fun aNoteKeepsItsLinesAsNewLinesAndLosesOtherControlCharacters() {
        assertEquals("one\ntwo\nthree\nfour\nfive", MealText.note("one\r\ntwo\rthree\u2028four\u2029five"))
        assertEquals("abc", MealText.note("a\u0000b\tc"))
        assertEquals("Spicy", MealText.savedNote("\n  Spicy \n\n"))
    }

    @Test
    fun aNameHasAtMost100CharactersAndANoteAtMost500CountedInCodePoints() {
        assertNull(MealText.nameProblem("a".repeat(100)))
        assertEquals(TextProblem.TOO_LONG, MealText.nameProblem("a".repeat(101)))
        // Spaces at the ends go at Save, so they do not count.
        assertNull(MealText.nameProblem(" " + "a".repeat(100) + " "))
        // An emoji is one character, though two chars in Kotlin.
        assertNull(MealText.nameProblem("\uD83E\uDD5F".repeat(100)))
        assertNull(MealText.noteProblem("b".repeat(500)))
        assertEquals(TextProblem.TOO_LONG, MealText.noteProblem("b".repeat(501)))
    }

    @Test
    fun aMealIsStoredOnlyWithinItsLimits() {
        assertTrue(MealRules.isStored(meal()))
        assertTrue(MealRules.isStored(meal(kind = 3, name = "", note = "line\nline", minute = 1_439, photoChanges = Int.MAX_VALUE)))
        assertFalse(MealRules.isStored(meal(kind = 4)))
        assertFalse(MealRules.isStored(meal(kind = -1)))
        assertFalse(MealRules.isStored(meal(name = "a".repeat(101))))
        assertFalse(MealRules.isStored(meal(name = " Soup")))
        assertFalse(MealRules.isStored(meal(name = "a\nb")))
        assertFalse(MealRules.isStored(meal(note = "b".repeat(501))))
        assertFalse(MealRules.isStored(meal(note = "line\n")))
        assertFalse(MealRules.isStored(meal(note = "a\tb")))
        assertFalse(MealRules.isStored(meal(minute = 1_440)))
        assertFalse(MealRules.isStored(meal(minute = -1)))
        assertFalse(MealRules.isStored(meal(day = -1)))
        assertFalse(MealRules.isStored(meal(day = 2_932_897)))
        assertFalse(MealRules.isStored(meal(photoChanges = -1)))
    }

    @Test
    fun aPhotoIsStoredOnlyWithinItsLimitsAndInTheWipedFormOnlyWhenDeleted() {
        assertTrue(MealRules.isStored(photo()))
        assertTrue(MealRules.isStored(photo(position = 3, size = 10_000_000)))
        assertFalse(MealRules.isStored(photo(position = 4)))
        assertFalse(MealRules.isStored(photo(size = 0)))
        assertFalse(MealRules.isStored(photo(size = 10_000_001)))
        assertFalse(MealRules.isStored(photo(key = ByteArray(65))))
        assertFalse(MealRules.isStored(photo(key = Phone.WRAPPED_KEY.copyOf(49))))
        assertFalse(MealRules.isStored(photo(meal = "not-an-id")))
        assertFalse(MealRules.isStored(photo(meal = mealId.uppercase())))
        val wiped = MealRules.wiped(photo(deletedAt = 300))
        assertTrue(MealRules.isStored(wiped))
        assertFalse(MealRules.isStored(wiped.copy(record = wiped.record.copy(deletedAt = null))))
        // A deleted photo that is wiped only in part is refused.
        assertFalse(MealRules.isStored(photo(deletedAt = 300, position = 0, size = 0)))
        assertTrue(MealRules.isStored(photo(deletedAt = 300)))
    }

    @Test
    fun theWipedFormClearsTheContentAndKeepsTheRecordFieldsAndTheMeal() {
        val wipedMeal = MealRules.wiped(meal(note = "Spicy", photoChanges = 3, deletedAt = 300))
        assertEquals(meal(kind = 0, name = "", day = 0, minute = 0, note = "", photoChanges = 0, deletedAt = 300), wipedMeal)
        assertTrue(MealRules.isWiped(wipedMeal))
        // The wiped meal is within the limits of a meal.
        assertTrue(MealRules.isStored(wipedMeal))
        val wipedPhoto = MealRules.wiped(photo(position = 2, deletedAt = 300))
        assertEquals(0, wipedPhoto.position)
        assertEquals(0L, wipedPhoto.size)
        assertEquals(0, wipedPhoto.wrappedKey.size)
        assertEquals(mealId, wipedPhoto.mealId)
        assertEquals(RecordFields(photoId, 100, 200, 300), wipedPhoto.record)
    }

    @Test
    fun photoChangesGoesBackTo0AfterTheLargestNumber() {
        assertEquals(1, MealRules.nextPhotoChanges(0))
        assertEquals(0, MealRules.nextPhotoChanges(Int.MAX_VALUE))
    }

    @Test
    fun theLengthOfAStreamFollowsTheRuleOfCryptoDesign() {
        assertEquals(45L + 1 + 16, StreamLength.of(1))
        assertEquals(45L + 1_048_520 + 16, StreamLength.of(1_048_520))
        // The spec's example: a JPEG of 1,048,521 bytes gives a stream of 1,048,598.
        assertEquals(1_048_598L, StreamLength.of(1_048_521))
        assertEquals(45L + 1_048_520 + 1_048_560 + 32, StreamLength.of(1_048_520L + 1_048_560))
        assertEquals(45L + 1_048_520 + 1_048_561 + 48, StreamLength.of(1_048_520L + 1_048_561))
    }
}
