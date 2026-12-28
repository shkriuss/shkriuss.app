package app.shkriuss.feature.budget

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.MonthLimitEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the app class starts: the sweep of every start, which wipes what a
 * stop left deleted and leaves alone the records of an Undo that is still
 * open (docs/apps/budget/spec.md, "Deleting and the wipe", point 4).
 */
@RunWith(RobolectricTestRunner::class)
class BudgetServicesTest {
    private val database = memoryDatabase()
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val keys = SoftwareKeysApp(File(context.filesDir, "shk-keys"), BudgetServices.APP_NAME)
    private val services = BudgetServices(context, BudgetDatabase.file(context), database, clock, ids, keys.crypto, Dispatchers.Unconfined)

    @After
    fun close() {
        services.scope.cancel()
        database.close()
    }

    private fun addEntry(repository: BudgetRepository, note: String): Entry =
        runBlocking { checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1250), NO_CATEGORY, DEC_16, note))) }

    private fun noteOf(entry: Entry): String? = runBlocking { database.entries().find(entry.id)?.note }

    @Test
    fun aStartWipesWhatAStopLeftDeleted() {
        // An earlier run of Budget deleted the entry and stopped before its Undo ended.
        val earlier = BudgetRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" })
        val bread = addEntry(earlier, "Bread")
        runBlocking { earlier.deleteEntry(bread.id) }
        stays { noteOf(bread) == "Bread" }

        services.start()

        eventually { noteOf(bread) == "" }
    }

    @Test
    fun aStartDeletesALimitThatAnOlderVersionLeftWithoutItsCategory() {
        // A limit that another phone set before it knew that its category was deleted here.
        val earlier = BudgetRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" })
        val food = runBlocking { checkNotNull(earlier.addCategory("Food", Kind.SPENDING)) }
        clock.advanceBy(60_000)
        runBlocking {
            earlier.wipe(checkNotNull(earlier.deleteCategory(food.id)))
            val came = MonthLimitEntity(RecordFields(TestIdSource.idNumber(900), 1, clock.nowMillis - 1, null), 0, food.id, DECEMBER, 70_000, "USD")
            RecordWriter(database, database.limits(), clock, ids).takeFromBackup(came)
        }

        services.start()

        eventually { runBlocking { database.limits().live() }.isEmpty() }
    }

    @Test
    fun aSweepOfAStartThatIsRefusedIsTriedAgainWhenTheNextUndoEnds() {
        // An earlier run of Budget deleted the entry and stopped before its Undo ended.
        val earlier = BudgetRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" })
        val bread = addEntry(earlier, "Bread")
        val milk = addEntry(earlier, "Milk")
        runBlocking { earlier.deleteEntry(bread.id) }
        database.refuseWritesTo("entry")

        services.start()
        // The sweep holds the turn until it ended and kept that it failed.
        runBlocking { services.snackbars.inTurn {} }
        assertEquals("Bread", noteOf(bread))

        database.acceptWritesTo("entry")
        runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = milk.id) { services.repository.deleteEntry(milk.id)?.let(BudgetMessage::EntryDeleted) } }
        services.snackbars.endUndo()
        eventually { noteOf(milk) == "" }
        eventually { noteOf(bread) == "" }
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val bread = addEntry(services.repository, "Bread")
        runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = bread.id) { services.repository.deleteEntry(bread.id)?.let(BudgetMessage::EntryDeleted) } }

        services.start()

        stays { noteOf(bread) == "Bread" }
        services.snackbars.endUndo()
        eventually { noteOf(bread) == "" }
    }
}
