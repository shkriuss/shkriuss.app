package app.shkriuss.feature.repairs

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every column, how a typed text gets there, and the wiped form (docs/apps/repairs/spec.md, "Data"). */
class RepairsRulesTest {
    private val shown = RecordFields(idNumber(1), createdAt = 5, updatedAt = 7, deletedAt = null)
    private val deleted = shown.copy(deletedAt = 7)
    private val thing = ThingEntity(shown, 1, "Car")
    private val entry = EntryEntity(
        shown, 1, idNumber(2), kind = 1, title = "Oil change", day = 20_811, costMinor = 18_000, currency = "GEL",
        note = "5W-30", photoChanges = 1, nextDay = 21_176, nextMinute = 540,
    )
    private val photo = PhotoEntity(shown, 1, idNumber(2), position = 0, size = 512_000, wrappedKey = SOME_KEY)

    @Test
    fun aNameHasOneTo60CharactersOnOneLine() {
        val name = TextLimits.THING_NAME
        assertEquals(TextProblem.MISSING, name.problemOf(""))
        assertEquals("Only spaces and line breaks", TextProblem.MISSING, name.problemOf(" \n\t "))
        assertNull(name.problemOf("a"))
        assertNull(name.problemOf("  " + "a".repeat(60) + "\n"))
        assertEquals(TextProblem.TOO_LONG, name.problemOf("a".repeat(61)))
        // A character outside the first plane takes two places in a String, and counts as one.
        assertNull(name.problemOf("🚗".repeat(60)))
        assertEquals(TextProblem.TOO_LONG, name.problemOf("🚗".repeat(61)))
    }

    @Test
    fun whatWasDoneHas100CharactersAndANote2000OrNone() {
        assertEquals(TextProblem.MISSING, TextLimits.TITLE.problemOf(" "))
        assertNull(TextLimits.TITLE.problemOf("a".repeat(100)))
        assertEquals(TextProblem.TOO_LONG, TextLimits.TITLE.problemOf("a".repeat(101)))
        assertNull(TextLimits.NOTE.problemOf(""))
        assertNull(TextLimits.NOTE.problemOf("a".repeat(2_000)))
        assertEquals(TextProblem.TOO_LONG, TextLimits.NOTE.problemOf("a".repeat(2_001)))
    }

    @Test
    fun aPastedTextBecomesOneLineAndANoteKeepsItsLines() {
        val pasted = " Oil\r\nand\u2028filter\tnew\u0007 "
        assertEquals(" Oil and filter new  ", TextLimits.TITLE.inField(pasted))
        assertEquals("Oil and filter new", TextLimits.TITLE.toStore(pasted))
        assertEquals(" Oil\nand\nfilternew ", TextLimits.NOTE.inField(pasted))
        assertEquals("a\n\nb", TextLimits.NOTE.toStore("\n a\n\r\nb\r\n"))
        assertEquals("a\nb\nc", TextLimits.NOTE.toStore("a\rb\u2029c"))
    }

    @Test
    fun aRecordHoldsATextOnlyAsSaveStoresIt() {
        assertTrue(RepairsRules.isWithinLimits(thing))
        listOf("", " Car", "Car ", "Ca\nr", "Ca\u0000r", "a".repeat(61)).forEach { assertFalse("\"$it\"", RepairsRules.isWithinLimits(thing.copy(name = it))) }
        listOf("", " Oil", "Oil\u2028", "a".repeat(101)).forEach { assertFalse("\"$it\"", RepairsRules.isWithinLimits(entry.copy(title = it))) }
        listOf("", "a\nb").forEach { assertTrue("\"$it\"", RepairsRules.isWithinLimits(entry.copy(note = it))) }
        listOf(" ", "a\r\nb", "a\n", "a\tb", "a".repeat(2_001)).forEach { assertFalse("\"$it\"", RepairsRules.isWithinLimits(entry.copy(note = it))) }
    }

    @Test
    fun anEntryNamesAThingByItsIdOrNone() {
        listOf(OTHER, idNumber(9)).forEach { assertTrue(RepairsRules.isWithinLimits(entry.copy(thingId = it))) }
        listOf("car", idNumber(10).uppercase(), idNumber(9).dropLast(1)).forEach { assertFalse(it, RepairsRules.isWithinLimits(entry.copy(thingId = it))) }
    }

    @Test
    fun theNumbersOfAnEntryHaveLimits() {
        fun fits(vararg rows: EntryEntity) = rows.map(RepairsRules::isWithinLimits)
        assertEquals(listOf(true, false, false), fits(entry.copy(kind = 0), entry.copy(kind = 2), entry.copy(kind = -1)))
        assertEquals(listOf(true, true, false, false), fits(entry.copy(day = 0), entry.copy(day = 2_932_896), entry.copy(day = -1), entry.copy(day = 2_932_897)))
        assertEquals(listOf(true, true, false), fits(entry.copy(photoChanges = 0), entry.copy(photoChanges = Int.MAX_VALUE), entry.copy(photoChanges = -1)))
        assertEquals("9999-12-31", EntryDays.LAST, dateOf(2_932_896))
    }

    @Test
    fun aCostHasACurrencyAndNoCostHasNone() {
        fun fits(minor: Long?, currency: String) = RepairsRules.isWithinLimits(entry.copy(costMinor = minor, currency = currency))
        assertTrue(fits(null, ""))
        assertTrue(fits(1, "GEL"))
        assertTrue(fits(999_999_999_999, "JPY"))
        assertFalse("A repair that cost nothing has no cost", fits(0, "GEL"))
        assertFalse(fits(-1, "GEL"))
        assertFalse(fits(1_000_000_000_000, "GEL"))
        assertFalse(fits(1, ""))
        assertFalse(fits(1, "gel"))
        assertFalse(fits(1, "ZZZ"))
        assertFalse(fits(null, "GEL"))
    }

    @Test
    fun aNextOneHasADayAndATimeOrNeither() {
        fun fits(day: Int?, minute: Int?) = RepairsRules.isWithinLimits(entry.copy(nextDay = day, nextMinute = minute))
        assertTrue(fits(null, null))
        assertTrue(fits(0, 0))
        assertTrue(fits(2_932_896, 1_439))
        assertFalse(fits(1, null))
        assertFalse(fits(null, 1))
        assertFalse(fits(-1, 0))
        assertFalse(fits(2_932_897, 0))
        assertFalse(fits(0, -1))
        assertFalse(fits(0, 1_440))
    }

    @Test
    fun aPhotoHasAnEntryAPlaceASizeAndAKey() {
        fun fits(vararg rows: PhotoEntity) = rows.map(RepairsRules::isWithinLimits)
        assertEquals(listOf(true, true, false, false), fits(photo, photo.copy(position = 7), photo.copy(position = 8), photo.copy(position = -1)))
        assertEquals(listOf(true, true, false, false), fits(photo.copy(size = 1), photo.copy(size = 10_000_000), photo.copy(size = 0), photo.copy(size = 10_000_001)))
        assertEquals(listOf(false, false), fits(photo.copy(entryId = ""), photo.copy(entryId = "x")))
        assertEquals(
            listOf(false, true, true, false),
            fits(*listOf(49, 50, 1_024, 1_025).map { photo.copy(wrappedKey = SOME_KEY.copyOf(it)) }.toTypedArray()),
        )
        (0..4).forEach { at -> assertEquals("Byte $at", listOf(false), fits(photo.copy(wrappedKey = SOME_KEY.copyOf().also { it[at]++ }))) }
    }

    @Test
    fun theWipedFormKeepsTheRecordFieldsAndTheEntryOfAPhoto() {
        assertEquals(ThingEntity(deleted, 1, ""), RepairsRules.wiped(thing.copy(record = deleted)))
        assertEquals(EntryEntity(deleted, 1, "", 0, "", 0, null, "", "", 0, null, null), RepairsRules.wiped(entry.copy(record = deleted)))
        assertEquals(PhotoEntity(deleted, 1, idNumber(2), 0, 0, ByteArray(0)), RepairsRules.wiped(photo.copy(record = deleted)))
    }

    @Test
    fun aRecordMayBeTakenWithItsContentOrWipedToTheLastColumn() {
        assertTrue(RepairsRules.mayBeTaken(thing))
        assertTrue(RepairsRules.mayBeTaken(entry))
        assertTrue(RepairsRules.mayBeTaken(photo))
        val goneThing = thing.copy(record = deleted)
        val goneEntry = entry.copy(record = deleted)
        val gonePhoto = photo.copy(record = deleted)
        assertTrue("Deleted, with its content", RepairsRules.mayBeTaken(goneThing) && RepairsRules.mayBeTaken(goneEntry) && RepairsRules.mayBeTaken(gonePhoto))

        val wipedThing = RepairsRules.wiped(goneThing)
        val wipedEntry = RepairsRules.wiped(goneEntry)
        val wipedPhoto = RepairsRules.wiped(gonePhoto)
        assertTrue(RepairsRules.mayBeTaken(wipedThing) && RepairsRules.mayBeTaken(wipedEntry) && RepairsRules.mayBeTaken(wipedPhoto))
        assertFalse("Wiped, but not deleted", RepairsRules.mayBeTaken(wipedThing.copy(record = shown)))
        assertFalse(RepairsRules.mayBeTaken(wipedEntry.copy(record = shown)))
        assertFalse(RepairsRules.mayBeTaken(wipedPhoto.copy(record = shown)))
        assertFalse("A wiped photo of no entry", RepairsRules.mayBeTaken(wipedPhoto.copy(entryId = "")))
        val partly = listOf(
            wipedEntry.copy(thingId = idNumber(2)), wipedEntry.copy(kind = 1), wipedEntry.copy(title = "a"), wipedEntry.copy(day = 1),
            wipedEntry.copy(costMinor = 1, currency = "GEL"), wipedEntry.copy(note = "a"), wipedEntry.copy(photoChanges = 1),
            wipedEntry.copy(nextDay = 0, nextMinute = 0),
        )
        // With a title and all else empty, it is a whole entry again, and with anything else it is partly wiped.
        assertEquals(partly.map { it.title == "a" }, partly.map(RepairsRules::mayBeTaken))
        listOf(wipedPhoto.copy(position = 1), wipedPhoto.copy(size = 1), wipedPhoto.copy(wrappedKey = SOME_KEY)).forEach {
            assertFalse("$it", RepairsRules.mayBeTaken(it))
        }
    }
}
