package app.shkriuss.feature.budget

import android.database.SQLException
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.budget.data.MonthLimitEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The writes and reads of Budget's repository on a real database in
 * memory (docs/apps/budget/spec.md, "Data", "Limits", "Deleting and the
 * wipe" and "When things go wrong").
 */
@RunWith(RobolectricTestRunner::class)
class BudgetRepositoryTest {
    private val database = memoryDatabase()
    private val clock: TestClock = clockAt()
    private val ids = TestIdSource()
    private var pokes = 0
    private var checkpoints = 0
    private val repository = BudgetRepository(
        database,
        clock,
        ids,
        checkpoint = { checkpoints++; true },
        changed = { pokes++ },
        defaultCurrency = { "GEL" },
    )

    @After
    fun close() {
        database.close()
    }

    // Categories.

    @Test
    fun aNewCategoryIsStoredWithItsNameAndKind() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val salary = checkNotNull(repository.addCategory("Salary", Kind.INCOME))
        assertEquals(Category(food.id, "Food", Kind.SPENDING, clock.nowMillis), repository.findCategory(food.id))
        assertEquals(Kind.INCOME, repository.findCategory(salary.id)?.kind)
        assertEquals(2, pokes)
    }

    @Test
    fun newCategoryAddsNoneWhile100AreKept() = runBlocking {
        repeat(100) { checkNotNull(repository.addCategory("Category $it", Kind.SPENDING)) }
        assertNull(repository.addCategory("One more", Kind.INCOME))
        assertEquals(100, database.categories().liveCount())
    }

    @Test
    fun aDeletedCategoryDoesNotCountAndUndoBringsItBackPast100() = runBlocking {
        val first = checkNotNull(repository.addCategory("Category 0", Kind.SPENDING))
        repeat(99) { checkNotNull(repository.addCategory("Category ${it + 1}", Kind.SPENDING)) }
        val deleted = checkNotNull(repository.deleteCategory(first.id))
        assertNotNull("The deleted category does not count", repository.addCategory("One more", Kind.SPENDING))
        assertTrue(repository.undo(deleted))
        assertEquals(101, database.categories().liveCount())
    }

    @Test
    fun renameWritesOnlyAChangeAndNothingForAGoneCategory() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        assertEquals(Written.WRITTEN, repository.renameCategory(food.id, "Groceries"))
        assertEquals("Groceries", repository.findCategory(food.id)?.name)
        val pokesBefore = pokes
        assertEquals(Written.NOTHING, repository.renameCategory(food.id, "Groceries"))
        assertEquals(pokesBefore, pokes)
        checkNotNull(repository.deleteCategory(food.id))
        assertEquals(Written.GONE, repository.renameCategory(food.id, "Food"))
        assertEquals(Written.GONE, repository.renameCategory(TestIdSource.idNumber(99), "Food"))
    }

    @Test
    fun aWriteOutsideTheLimitsIsNeverMade() = runBlocking {
        assertThrowsIllegalArgument { repository.addCategory("", Kind.SPENDING) }
        assertThrowsIllegalArgument { repository.addEntry(NewEntry(Kind.SPENDING, gel(0), NO_CATEGORY, DEC_16, "")) }
        assertThrowsIllegalArgument { repository.addEntry(NewEntry(Kind.SPENDING, Money(1, "XAU"), NO_CATEGORY, DEC_16, "")) }
        assertThrowsIllegalArgument { repository.addEntry(NewEntry(Kind.SPENDING, gel(1), NO_CATEGORY, DEC_16, " note")) }
        assertThrowsIllegalArgument { repository.addEntry(NewEntry(Kind.SPENDING, gel(1), NO_CATEGORY, LocalDate.of(2101, 1, 1), "")) }
        assertEquals(0, database.categories().every().size + database.entries().every().size)
    }

    // Entries.

    @Test
    fun anEntryIsStoredWithItsCategoryAsTheFormChoseIt() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread")))
        assertEquals(Entry(bread.id, Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread", clock.nowMillis), repository.findEntry(bread.id))

        // A category deleted in that moment is still named: the entry shows under No category.
        checkNotNull(repository.deleteCategory(food.id))
        val milk = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(300), food.id, DEC_16, "")))
        assertEquals(food.id, repository.findEntry(milk.id)?.categoryId)
    }

    @Test
    fun theFormAddsNoEntryWhile100000AreKept() = runBlocking {
        database.keep100000Entries()
        assertEquals(100_000, database.entries().liveCount())
        assertNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(100), NO_CATEGORY, DEC_16, "")))
        assertEquals(100_000, database.entries().liveCount())
    }

    @Test
    fun aDeletedEntryDoesNotCountAndUndoBringsItBackPast100000() = runBlocking {
        database.keep100000Entries()
        val kept = database.entries().every().first().record.id
        val deleted = checkNotNull(repository.deleteEntry(kept))
        assertNotNull("The deleted entry does not count", repository.addEntry(NewEntry(Kind.SPENDING, gel(100), NO_CATEGORY, DEC_16, "")))
        assertTrue(repository.undo(deleted))
        assertEquals(100_001, database.entries().liveCount())
    }

    @Test
    fun aChangeWritesOnlyThePartsOfTheEditAndKeepsTheRestAsStoredNow() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val salary = checkNotNull(repository.addCategory("Salary", Kind.INCOME))
        val entry = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread")))
        // Sync changes the note while a form is open.
        syncChangesNote(entry.id, "Bread and milk")

        assertEquals(Written.WRITTEN, repository.changeEntry(entry.id, EntryEdit(money = usd(500))))
        assertEquals(Entry(entry.id, Kind.SPENDING, usd(500), food.id, DEC_16, "Bread and milk", entry.createdAt), repository.findEntry(entry.id))

        assertEquals(Written.WRITTEN, repository.changeEntry(entry.id, EntryEdit(kindAndCategory = Kind.INCOME to salary.id, day = DEC_16.minusDays(1))))
        assertEquals(Entry(entry.id, Kind.INCOME, usd(500), salary.id, DEC_16.minusDays(1), "Bread and milk", entry.createdAt), repository.findEntry(entry.id))

        val pokesBefore = pokes
        assertEquals(Written.NOTHING, repository.changeEntry(entry.id, EntryEdit(note = "Bread and milk")))
        assertEquals(Written.NOTHING, repository.changeEntry(entry.id, EntryEdit()))
        assertEquals(pokesBefore, pokes)

        checkNotNull(repository.deleteEntry(entry.id))
        assertEquals(Written.GONE, repository.changeEntry(entry.id, EntryEdit(note = "x")))
    }

    // Limits.

    @Test
    fun aLimitCountsFromTheShownMonthAndAnEarlierOneStaysForEarlierMonths() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        assertEquals(Written.WRITTEN, repository.setLimit(food.id, DECEMBER - 2, gel(30_000)))
        assertEquals(Written.WRITTEN, repository.setLimit(food.id, DECEMBER, gel(50_000)))
        val limits = database.limits().liveOf(food.id).sortedBy { it.fromMonth }
        assertEquals(listOf(DECEMBER - 2 to 30_000L, DECEMBER to 50_000L), limits.map { it.fromMonth to it.amountMinor })
        assertEquals(gel(30_000), limitIn(food.id, DECEMBER - 1))
        assertEquals(gel(50_000), limitIn(food.id, DECEMBER + 5))
    }

    @Test
    fun theLimitThatCountsWithThatFromMonthIsUpdated() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        assertEquals(Written.WRITTEN, repository.setLimit(food.id, DECEMBER, usd(20_000)))
        assertEquals(listOf(DECEMBER to 20_000L), database.limits().liveOf(food.id).map { it.fromMonth to it.amountMinor })
        assertEquals("USD", database.limits().liveOf(food.id).single().currency)
    }

    @Test
    fun theSameLimitOrNoLimitWithNoneWritesNothing() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        assertEquals(Written.NOTHING, repository.setLimit(food.id, DECEMBER, null))
        repository.setLimit(food.id, DECEMBER - 1, gel(50_000))
        val pokesBefore = pokes
        assertEquals("It already counts, from an earlier month", Written.NOTHING, repository.setLimit(food.id, DECEMBER, gel(50_000)))
        assertEquals(pokesBefore, pokes)
        assertEquals(1, database.limits().every().size)
    }

    @Test
    fun noLimitCountsFromTheShownMonthAndALaterLimitStays() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER - 1, gel(50_000))
        repository.setLimit(food.id, DECEMBER + 2, gel(70_000))
        assertEquals(Written.WRITTEN, repository.setLimit(food.id, DECEMBER, null))
        assertEquals(gel(50_000), limitIn(food.id, DECEMBER - 1))
        assertNull(limitIn(food.id, DECEMBER))
        assertNull(limitIn(food.id, DECEMBER + 1))
        assertEquals(gel(70_000), limitIn(food.id, DECEMBER + 2))
        val none = database.limits().liveOf(food.id).single { it.fromMonth == DECEMBER }
        assertEquals(null to "", none.amountMinor to none.currency)
    }

    @Test
    fun aLimitIsSetOnlyForASpendingCategoryThatIsStoredAndNotDeleted() = runBlocking {
        val salary = checkNotNull(repository.addCategory("Salary", Kind.INCOME))
        assertEquals(Written.GONE, repository.setLimit(salary.id, DECEMBER, gel(1)))
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        checkNotNull(repository.deleteCategory(food.id))
        assertEquals(Written.GONE, repository.setLimit(food.id, DECEMBER, gel(1)))
        assertEquals(Written.GONE, repository.setLimit(TestIdSource.idNumber(99), DECEMBER, gel(1)))
        assertEquals(0, database.limits().every().size)
    }

    // Settings.

    @Test
    fun theFirstChangeOfTheCurrencyCreatesTheSettingsRecordAndLaterOnesUpdateIt() = runBlocking {
        assertEquals("GEL", repository.currency().first().getOrThrow())
        assertEquals("The default writes nothing", Written.NOTHING, repository.setCurrency("GEL"))
        assertEquals(0, database.settings().every().size)
        assertEquals(Written.WRITTEN, repository.setCurrency("USD"))
        assertEquals(Written.WRITTEN, repository.setCurrency("EUR"))
        assertEquals(Written.NOTHING, repository.setCurrency("EUR"))
        val records = database.settings().every()
        assertEquals(listOf("EUR"), records.map { it.currency })
        assertEquals("EUR", repository.currency().first().getOrThrow())
        assertThrowsIllegalArgument { repository.setCurrency("XXX") }
    }

    // Reads.

    @Test
    fun aMonthHoldsItsOwnEntriesAndEveryCategoryAndLimitThatIsNotDeleted() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val gone = checkNotNull(repository.addCategory("Gone", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER - 3, gel(30_000))
        val first = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(100), food.id, LocalDate.of(2026, 12, 1), "")))
        val last = checkNotNull(repository.addEntry(NewEntry(Kind.INCOME, gel(200), NO_CATEGORY, LocalDate.of(2026, 12, 31), "")))
        repository.addEntry(NewEntry(Kind.SPENDING, gel(300), food.id, LocalDate.of(2026, 11, 30), ""))
        repository.addEntry(NewEntry(Kind.SPENDING, gel(400), food.id, LocalDate.of(2027, 1, 1), ""))
        val deleted = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(500), food.id, DEC_16, "")))
        repository.deleteEntry(deleted.id)
        repository.deleteCategory(gone.id)

        val records = repository.month(DECEMBER).first().getOrThrow()
        assertEquals(listOf(food.id), records.categories.map { it.id })
        assertEquals(listOf(DECEMBER - 3), records.limits.map { it.fromMonth })
        assertEquals(setOf(first.id, last.id), records.entries.map { it.id }.toSet())
        assertEquals("GEL", records.currency)
        assertEquals("In every month", 3, repository.entryCountOf(food.id))
    }

    @Test
    fun theCurrenciesInUseAreTheSettingsCurrencyAndThoseOfEntriesAndLimitsThatAreNotDeleted() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.addEntry(NewEntry(Kind.SPENDING, usd(100), NO_CATEGORY, DEC_16, ""))
        repository.setLimit(food.id, DECEMBER, Money(500, "JPY"))
        val deleted = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, Money(100, "EUR"), NO_CATEGORY, DEC_16, "")))
        repository.deleteEntry(deleted.id)
        assertEquals(setOf("GEL", "USD", "JPY"), repository.currenciesInUse())
    }

    // Deleting, Undo and the wipe.

    @Test
    fun deleteCategoryMarksItAndAllItsLimitsDeletedAndLeavesItsEntries() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER - 1, gel(30_000))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread")))
        val entryBefore = checkNotNull(database.entries().find(bread.id))

        val undo = checkNotNull(repository.deleteCategory(food.id))

        assertEquals(Undo.Action.CATEGORY_DELETED, undo.action)
        assertEquals(3, undo.ids.size)
        assertNull(repository.findCategory(food.id))
        assertEquals(0, database.limits().live().size)
        assertEquals("Its entries are not changed", entryBefore, database.entries().find(bread.id))
        assertEquals("Their content stays until the Undo ends", "Food", database.categories().find(food.id)?.name)
        assertNull("Deleted already", repository.deleteCategory(food.id))
    }

    @Test
    fun undoBringsBackTheRecordsOfItsActionThatDidNotChangeSince() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        val undo = checkNotNull(repository.deleteCategory(food.id))
        assertTrue(repository.undo(undo))
        assertEquals("Food", repository.findCategory(food.id)?.name)
        assertEquals(1, database.limits().live().size)
        assertFalse("Twice: once", repository.undo(undo))
    }

    @Test
    fun undoOfDeleteCategoryKeepsWhichOfTwoLimitsOfOneMonthCounts() = runBlocking {
        // A restore or sync can bring two limits of one category from one month ("Limits", point 1). The clock stands still.
        for ((newer, older) in listOf(TestIdSource.idNumber(901) to TestIdSource.idNumber(902), TestIdSource.idNumber(904) to TestIdSource.idNumber(903))) {
            val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
            val backup = RecordWriter(database, database.limits(), clock, ids)
            backup.takeFromBackup(MonthLimitEntity(RecordFields(newer, 1, clock.nowMillis - 1_000, null), 0, food.id, DECEMBER, 50_000, "GEL"))
            backup.takeFromBackup(MonthLimitEntity(RecordFields(older, 1, clock.nowMillis - 2_000, null), 0, food.id, DECEMBER, null, ""))
            assertEquals(gel(50_000), limitIn(food.id, DECEMBER))

            assertTrue(repository.undo(checkNotNull(repository.deleteCategory(food.id))))

            assertEquals("The newer limit counts again, newer ID $newer", gel(50_000), limitIn(food.id, DECEMBER))
        }
    }

    @Test
    fun undoLeavesARecordThatChangedAgain() = runBlocking {
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, "Bread")))
        val first = checkNotNull(repository.deleteEntry(bread.id))
        assertTrue(repository.undo(first))
        val second = checkNotNull(repository.deleteEntry(bread.id))
        assertFalse("The first snackbar's Undo finds another change number", repository.undo(first))
        assertNull(repository.findEntry(bread.id))
        assertTrue(repository.undo(second))
        assertNotNull(repository.findEntry(bread.id))
    }

    @Test
    fun theWipeClearsTheRecordsOfItsActionThatAreStillDeletedAndCheckpoints() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        val undo = checkNotNull(repository.deleteCategory(food.id))
        val deletedAt = checkNotNull(database.categories().find(food.id)).record
        val pokesBefore = pokes

        repository.wipe(undo)

        val category = checkNotNull(database.categories().find(food.id))
        assertEquals("" to 0, category.name to category.kind)
        assertEquals("The record fields stay, updatedAt too", deletedAt, category.record)
        val limit = database.limits().every().single()
        assertEquals(MonthLimitEntity(limit.record, limit.changeNumber, "", 0, 0, ""), limit)
        assertEquals(1, checkpoints)
        assertEquals("The deletions can go now", pokesBefore + 1, pokes)
        assertFalse("Nothing to bring back", repository.undo(undo))
    }

    @Test
    fun theWipeLeavesARecordBroughtBackOrDeletedAgain() = runBlocking {
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, "Bread")))
        val first = checkNotNull(repository.deleteEntry(bread.id))
        repository.undo(first)
        repository.wipe(first)
        assertEquals("Bread", repository.findEntry(bread.id)?.note)
        val second = checkNotNull(repository.deleteEntry(bread.id))
        repository.wipe(first)
        assertEquals("Left to its own Undo", "Bread", database.entries().find(bread.id)?.note)
        repository.wipe(second)
        assertEquals("", database.entries().find(bread.id)?.note)
    }

    @Test
    fun theSweepWipesEveryDeletedRecordButThoseOfAnOpenUndo() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, "Bread")))
        repository.deleteCategory(food.id)
        val open = checkNotNull(repository.deleteEntry(bread.id))

        assertTrue(repository.sweep(openUndo = open.ids))

        assertEquals("", database.categories().find(food.id)?.name)
        assertEquals("", database.limits().every().single().categoryId)
        assertEquals("Bread", database.entries().find(bread.id)?.note)
        repository.sweep()
        assertEquals("", database.entries().find(bread.id)?.note)
        val pokesBefore = pokes
        repository.sweep()
        assertEquals("Nothing left to wipe: no poke", pokesBefore, pokes)
    }

    @Test
    fun theSweepDeletesALimitThatIsOlderThanTheDeletionOfItsCategoryWithTheCategorysTime() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val rent = checkNotNull(repository.addCategory("Rent", Kind.SPENDING))
        repository.setLimit(rent.id, DECEMBER, usd(20_000))
        clock.advanceBy(60_000)
        repository.wipe(checkNotNull(repository.deleteCategory(food.id)))
        val deletion = checkNotNull(database.categories().find(food.id)).record.updatedAt
        // Limits that another phone set before it knew of the deletion, each in a currency of its own.
        limitCame(1, food.id, updatedAt = deletion - 1, currency = "EUR")
        limitCame(2, food.id, updatedAt = deletion, currency = "JPY")
        limitCame(3, food.id, updatedAt = deletion + 1, currency = "CHF")
        limitCame(4, TestIdSource.idNumber(800), updatedAt = 1, currency = "KWD")
        val left = database.limits().live().filter { it.currency != "EUR" }
        val pokesBefore = pokes
        clock.advanceBy(60_000)

        repository.sweep()

        val gone = checkNotNull(database.limits().find(TestIdSource.idNumber(901)))
        assertEquals("With the category's time, not now", RecordFields(gone.record.id, 1, deletion, deletion), gone.record)
        assertEquals("Its content is cleared", BudgetRules.wiped(gone), gone)
        assertEquals(
            "One as new as the deletion or newer stays, so does one whose category is not stored, and the limit of another category",
            left.toSet(),
            database.limits().live().toSet(),
        )
        assertEquals(4, left.size)
        assertEquals("Its currency is not in use any more", setOf("GEL", "USD", "JPY", "CHF", "KWD"), repository.currenciesInUse())
        assertEquals("The deletion can go", pokesBefore + 1, pokes)

        repository.sweep()
        assertEquals("Nothing left to delete: no poke", pokesBefore + 1, pokes)
    }

    @Test
    fun aLimitThatCameWhileTheUndoOfItsCategoryIsOpenWaitsForItsEnd() = runBlocking {
        for (undone in listOf(true, false)) {
            val number = if (undone) 11L else 12L
            val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
            clock.advanceBy(60_000)
            val undo = checkNotNull(repository.deleteCategory(food.id))
            limitCame(number, food.id, updatedAt = clock.nowMillis - 1, currency = "EUR")
            repository.sweep(openUndo = undo.ids)
            assertEquals("The Undo can still bring the category back", 1, database.limits().liveOf(food.id).size)

            if (undone) repository.undo(undo)
            repository.wipe(undo)

            assertEquals("Undone: $undone", if (undone) Money(70_000, "EUR") else null, limitIn(food.id, DECEMBER))
            assertEquals("Undone: $undone", if (undone) 1 else 0, database.limits().liveOf(food.id).size)
            if (undone) repository.wipe(checkNotNull(repository.deleteCategory(food.id)))
        }
        assertEquals(emptyList<MonthLimitEntity>(), database.limits().live())
    }

    @Test
    fun aSweepTheDatabaseRefusesStillCheckpoints() = runBlocking {
        val bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, "Bread")))
        repository.deleteEntry(bread.id)
        database.refuseWritesTo("entry")
        val checkpointsBefore = checkpoints
        val pokesBefore = pokes
        try {
            repository.sweep()
            fail("The sweep was refused")
        } catch (_: SQLException) {
        }
        // A wipe whose checkpoint was not made before Budget stopped is mended here (spec, "Deleting and the wipe", point 5).
        assertEquals(checkpointsBefore + 1, checkpoints)
        assertEquals("Bread", database.entries().find(bread.id)?.note)
        assertEquals("Nothing was written: no poke", pokesBefore, pokes)
    }

    @Test
    fun aCheckpointThatCannotFinishIsTriedAgainLater() = runBlocking {
        var tries = 0
        val waits = mutableListOf<Long>()
        val slow = BudgetRepository(
            database,
            clock,
            ids,
            background = this,
            checkpoint = { ++tries >= 3 },
            wait = { waits += it },
        )
        assertFalse(slow.sweep())
        // The retries run in this scope, after a pause each. With a time limit: with no retry the test fails, and does not hang.
        withTimeout(5_000) { while (tries < 3) yield() }
        assertEquals(listOf(1_000L, 5_000L), waits)
    }

    // Pokes.

    @Test
    fun eachWriteThatWritesPokesTheSyncAppOnce() = runBlocking {
        suspend fun pokesOf(write: suspend () -> Unit): Int {
            val before = pokes
            write()
            return pokes - before
        }
        lateinit var food: Category
        lateinit var bread: Entry
        lateinit var deleted: Undo
        assertEquals("New category", 1, pokesOf { food = checkNotNull(repository.addCategory("Food", Kind.SPENDING)) })
        assertEquals("Rename", 1, pokesOf { repository.renameCategory(food.id, "Groceries") })
        assertEquals("A save of a new entry", 1, pokesOf { bread = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread"))) })
        assertEquals("A save of a change", 1, pokesOf { repository.changeEntry(bread.id, EntryEdit(note = "Bread and milk")) })
        assertEquals("A limit", 1, pokesOf { repository.setLimit(food.id, DECEMBER, gel(50_000)) })
        assertEquals("The currency", 1, pokesOf { repository.setCurrency("USD") })
        assertEquals("Delete", 1, pokesOf { deleted = checkNotNull(repository.deleteEntry(bread.id)) })
        assertEquals("Undo", 1, pokesOf { repository.undo(deleted) })
        assertEquals("Delete category", 1, pokesOf { deleted = checkNotNull(repository.deleteCategory(food.id)) })
        assertEquals("The wipe", 1, pokesOf { repository.wipe(deleted) })
    }

    // A write fails.

    @Test
    fun aRefusedWriteThrowsAndChangesNothing() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.setLimit(food.id, DECEMBER, gel(50_000))
        database.refuseWritesTo("month_limit")
        val pokesBefore = pokes
        try {
            repository.deleteCategory(food.id)
            fail("The delete was refused")
        } catch (_: SQLException) {
        }
        assertEquals("One transaction: the category stays too", "Food", repository.findCategory(food.id)?.name)
        assertEquals(pokesBefore, pokes)
    }

    /** The limit of [categoryId] that counts in [month], as Month finds it. */
    private suspend fun limitIn(categoryId: String, month: Int): Money? =
        BudgetRules.limitThatCounts(database.limits().liveOf(categoryId).map { MonthLimit(it.record.id, it.categoryId, it.fromMonth, it.amountMinor?.let { minor -> Money(minor, it.currency) }, it.record.updatedAt) }, month)?.money

    /** A limit that another phone set in the category [categoryId] at [updatedAt] is stored here, as a restore or sync stores it. */
    private suspend fun limitCame(number: Long, categoryId: String, updatedAt: Long, currency: String) {
        val came = MonthLimitEntity(RecordFields(TestIdSource.idNumber(900 + number), 1, updatedAt, null), 0, categoryId, DECEMBER, 70_000, currency)
        RecordWriter(database, database.limits(), clock, ids).takeFromBackup(came)
    }

    /** Sync brings another phone's version of the entry [id], with the note [note], edited a minute later. */
    private suspend fun syncChangesNote(id: String, note: String) {
        val stored = checkNotNull(database.entries().find(id))
        val came = stored.copy(note = note, changeNumber = 0, record = stored.record.copy(updatedAt = stored.record.updatedAt + 60_000))
        RecordWriter(database, database.entries(), TestClock(), TestIdSource()).takeFromSync(came) { _, _ -> 0 }
    }

    private suspend fun assertThrowsIllegalArgument(action: suspend () -> Unit) {
        try {
            action()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("Expected an IllegalArgumentException")
    }
}
