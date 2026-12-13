package app.shkriuss.feature.budget

import app.shkriuss.core.data.RecordFields
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The limits of every column, the wiped forms, the settings in use and
 * the limit that counts in a month (docs/apps/budget/spec.md, "Data",
 * "Limits" and "Every stored value has limits").
 */
class BudgetRulesTest {
    // A name and a note.

    @Test
    fun aNameHasOneTo40CharactersOnOneLineWithoutSpacesAtEitherEnd() {
        assertNull(TextRules.NAME.problemOf("Food"))
        assertEquals(TextProblem.EMPTY, TextRules.NAME.problemOf(""))
        assertEquals(TextProblem.EMPTY, TextRules.NAME.problemOf("   "))
        assertNull(TextRules.NAME.problemOf("a".repeat(40)))
        assertEquals(TextProblem.TOO_LONG, TextRules.NAME.problemOf("a".repeat(41)))
        // Characters are code points: 40 emoji fit, though each is two chars.
        assertNull(TextRules.NAME.problemOf("🍞".repeat(40)))
        assertEquals("Food and drink", TextRules.NAME.clean("  Food\nand drink "))
        assertEquals("Food  x", TextRules.NAME.oneLine("Food\r\nx"))
    }

    @Test
    fun aNoteHasNoTo100Characters() {
        assertNull(TextRules.NOTE.problemOf(""))
        assertNull(TextRules.NOTE.problemOf("b".repeat(100)))
        assertEquals(TextProblem.TOO_LONG, TextRules.NOTE.problemOf("b".repeat(101)))
        assertTrue(TextRules.NOTE.isStored(""))
        assertFalse(TextRules.NOTE.isStored(" Bread"))
        assertFalse(TextRules.NOTE.isStored("Bread\nmilk"))
    }

    // The columns.

    @Test
    fun aCategoryIsStoredWithANameAndAKind() {
        assertTrue(BudgetRules.isStored(category("Food", 0)))
        assertTrue(BudgetRules.isStored(category("Salary", 1)))
        assertFalse(BudgetRules.isStored(category("Food", 2)))
        assertFalse(BudgetRules.isStored(category("", 0)))
        assertFalse(BudgetRules.isStored(category("Food ", 0)))
    }

    @Test
    fun anEntryIsStoredWithinTheLimitsOfEachColumn() {
        assertTrue(BudgetRules.isStored(entry()))
        assertTrue(BudgetRules.isStored(entry(categoryId = ID)))
        assertTrue(BudgetRules.isStored(entry(day = 0)))
        assertTrue(BudgetRules.isStored(entry(day = 47_846)))
        assertTrue(BudgetRules.isStored(entry(amountMinor = BudgetLimits.MOST_AMOUNT_MINOR)))
        assertFalse(BudgetRules.isStored(entry(kind = 2)))
        assertFalse(BudgetRules.isStored(entry(amountMinor = 0)))
        assertFalse(BudgetRules.isStored(entry(amountMinor = BudgetLimits.MOST_AMOUNT_MINOR + 1)))
        assertFalse(BudgetRules.isStored(entry(currency = "XAU")))
        assertFalse(BudgetRules.isStored(entry(currency = "gel")))
        assertFalse(BudgetRules.isStored(entry(categoryId = "0000000A-0000-4000-8000-000000000001")))
        assertFalse(BudgetRules.isStored(entry(categoryId = "food")))
        assertFalse(BudgetRules.isStored(entry(day = -1)))
        assertFalse(BudgetRules.isStored(entry(day = 47_847)))
        assertFalse(BudgetRules.isStored(entry(note = "x".repeat(101))))
    }

    @Test
    fun aLimitHasACategoryAMonthAndAnAmountWithItsCurrencyOrNeither() {
        assertTrue(BudgetRules.isStored(limit()))
        assertTrue(BudgetRules.isStored(limit(amountMinor = null, currency = "")))
        assertTrue(BudgetRules.isStored(limit(fromMonth = 1_571)))
        assertFalse(BudgetRules.isStored(limit(amountMinor = null, currency = "GEL")))
        assertFalse(BudgetRules.isStored(limit(currency = "")))
        assertFalse(BudgetRules.isStored(limit(categoryId = NO_CATEGORY)))
        assertFalse(BudgetRules.isStored(limit(fromMonth = 1_572)))
        assertFalse(BudgetRules.isStored(limit(fromMonth = -1)))
        assertFalse(BudgetRules.isStored(limit(amountMinor = 0)))
    }

    @Test
    fun aSettingsRecordHasACurrencyOfTheTable() {
        assertTrue(BudgetRules.isStored(settings("GEL", updatedAt = 1)))
        assertFalse(BudgetRules.isStored(settings("", updatedAt = 1)))
        assertFalse(BudgetRules.isStored(settings("XTS", updatedAt = 1)))
    }

    // The wiped forms.

    @Test
    fun eachWipedFormIsOutsideItsTablesLimitsAndKeepsTheRecordFields() {
        val wipedCategory = BudgetRules.wiped(category("Food", 1))
        assertEquals(category("", 0), wipedCategory)
        assertFalse(BudgetRules.isStored(wipedCategory))

        val wipedEntry = BudgetRules.wiped(entry(kind = 1, categoryId = ID, note = "Bread"))
        assertEquals(entry(kind = 0, amountMinor = 0, currency = "", categoryId = "", day = 0, note = ""), wipedEntry)
        assertFalse(BudgetRules.isStored(wipedEntry))

        val wipedLimit = BudgetRules.wiped(limit(amountMinor = null, currency = ""))
        assertEquals(limit(categoryId = "", fromMonth = 0, amountMinor = 0, currency = ""), wipedLimit)
        assertFalse(BudgetRules.isStored(wipedLimit))
    }

    // The settings in use.

    @Test
    fun theSettingsInUseAreTheNewestAndOfTwoAtOneTimeTheLargerId() {
        assertNull(BudgetRules.settingsInUse(emptyList()))
        val older = settings("GEL", updatedAt = 1, id = ID_2)
        val newer = settings("USD", updatedAt = 2, id = ID)
        assertEquals(newer, BudgetRules.settingsInUse(listOf(newer, older)))
        val sameTime = settings("EUR", updatedAt = 2, id = ID_2)
        assertEquals(sameTime, BudgetRules.settingsInUse(listOf(newer, sameTime)))
    }

    // The limit of a month.

    @Test
    fun theLatestFromMonthUpToTheMonthCountsThenTheLaterUpdateThenTheLargerId() {
        val october = MonthLimit(ID, ID, fromMonth = 681, gel(30_000), updatedAt = 5)
        val december = MonthLimit(ID_2, ID, fromMonth = 683, gel(50_000), updatedAt = 1)
        val january = MonthLimit(ID_3, ID, fromMonth = 684, null, updatedAt = 1)
        val limits = listOf(october, december, january)
        assertNull(BudgetRules.limitThatCounts(limits, 680))
        assertEquals(october, BudgetRules.limitThatCounts(limits, 682))
        assertEquals(december, BudgetRules.limitThatCounts(limits, 683))
        assertEquals("No limit counts too: then there is none", january, BudgetRules.limitThatCounts(limits, 700))

        val decemberLater = december.copy(id = ID_3, updatedAt = 2)
        assertEquals(decemberLater, BudgetRules.limitThatCounts(listOf(december, decemberLater), 683))
        val decemberLargerId = december.copy(id = ID_3)
        assertEquals(decemberLargerId, BudgetRules.limitThatCounts(listOf(decemberLargerId, december), 683))
        assertEquals("In either order", decemberLargerId, BudgetRules.limitThatCounts(listOf(december, decemberLargerId), 683))
    }

    private fun category(name: String, kind: Int) = CategoryEntity(RECORD, 1, name, kind)

    private fun entry(
        kind: Int = 0,
        amountMinor: Long = 1250,
        currency: String = "GEL",
        categoryId: String = NO_CATEGORY,
        day: Int = Days.of(DEC_16),
        note: String = "",
    ) = EntryEntity(RECORD, 1, kind, amountMinor, currency, categoryId, day, note)

    private fun limit(categoryId: String = ID, fromMonth: Int = DECEMBER, amountMinor: Long? = 50_000, currency: String = "GEL") =
        MonthLimitEntity(RECORD, 1, categoryId, fromMonth, amountMinor, currency)

    private fun settings(currency: String, updatedAt: Long, id: String = ID) =
        SettingsEntity(RecordFields(id, 1, updatedAt, null), 1, currency)

    private companion object {
        const val ID = "00000000-0000-4000-8000-000000000001"
        const val ID_2 = "00000000-0000-4000-8000-000000000002"
        const val ID_3 = "00000000-0000-4000-8000-000000000003"
        val RECORD = RecordFields(ID, 1, 1, null)
    }
}
