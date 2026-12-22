package app.shkriuss.feature.budget

import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the screens, the form and the dialogs do when the database cannot
 * be read for a moment: a screen says that it could not open the budget,
 * and shows its data again once it can be read, with a write or without;
 * the form and the dialogs go on following their records. On a real
 * database in memory, whose column or table has another name while its
 * reads must fail.
 */
@RunWith(RobolectricTestRunner::class)
class FailedReadsTest {
    private val database = memoryDatabase()
    private val clock = clockAt()
    private val repository = BudgetRepository(database, clock, TestIdSource(), checkpoint = { true }, defaultCurrency = { "GEL" })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val snackbars = BudgetSnackbars(repository, scope, Dispatchers.Unconfined)
    private val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { awaitCancellation() }
    private val shownMonth = ShownMonth(now)
    private val work = Dispatchers.Unconfined

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }

    private fun month() = models.started(MonthViewModel(repository, shownMonth, now, work) { Locale.ENGLISH })

    private fun entries() = models.started(EntriesViewModel(repository, shownMonth, now, work))

    private fun category() = models.started(CategoryViewModel(repository, snackbars, shownMonth, now, work))

    private fun form() = models.started(EntryFormViewModel(repository, snackbars, now, work, { ENGLISH_MARKS }) { Locale.ENGLISH })

    private fun limitDialog() = models.started(LimitDialogViewModel(repository, snackbars, now, work) { ENGLISH_MARKS })

    private fun addCategory(name: String): Category = runBlocking { checkNotNull(repository.addCategory(name, Kind.SPENDING)) }

    private fun addEntry(categoryId: String = NO_CATEGORY): Entry =
        runBlocking { checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), categoryId, DEC_16, "Bread"))) }

    /** The reads of the shown rows of [table] fail, and one is asked for. */
    private fun readsFail(table: String) {
        database.refuseReadsOfShown(table)
        database.writeTo(table)
    }

    @Test
    fun monthShowsItsDataAgainAfterItCouldNotBeRead() {
        addEntry()
        val month = month()
        month.state.await { it.cards.size == 1 }
        readsFail(EntryEntity.TABLE)
        month.state.await { it.failed }

        database.acceptReadsOfShown(EntryEntity.TABLE)
        addCategory("Food")

        val screen = month.state.await { !it.failed }
        assertEquals(1, screen.cards.size)
        assertEquals(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"), screen.newEntry)
    }

    @Test
    fun entriesShowThemselvesAgainAfterTheyCouldNotBeRead() {
        val bread = addEntry()
        val entries = entries()
        entries.state.await { it.days.size == 1 }
        readsFail(EntryEntity.TABLE)
        entries.state.await { it.failed }

        database.acceptReadsOfShown(EntryEntity.TABLE)
        addCategory("Food")

        assertEquals(bread, entries.state.await { !it.failed }.days.single().rows.single().entry)
    }

    @Test
    fun theMonthBarStaysWhileTheMonthCannotBeReadAndAMoveReadsAgain() {
        addEntry()
        val month = month()
        val entries = entries()
        month.state.await { it.loaded }
        entries.state.await { it.loaded }
        readsFail(EntryEntity.TABLE)

        assertEquals(MonthBar(DECEMBER, isThisMonth = true), month.state.await { it.failed }.bar)
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), entries.state.await { it.failed }.bar)
        month.previousMonth()
        assertTrue("The bar moves also while no month can be read", month.state.await { it.bar.month == DECEMBER - 1 }.failed)
        assertTrue(entries.state.await { it.bar.month == DECEMBER - 1 }.failed)

        database.acceptReadsOfShown(EntryEntity.TABLE)
        entries.nextMonth()

        assertEquals(1, month.state.await { !it.failed }.cards.size)
        assertEquals(1, entries.state.await { !it.failed }.days.size)
    }

    @Test
    fun aCategoryShowsItselfAgainAfterItCouldNotBeReadAndClosesOnceItIsDeleted() {
        val food = addCategory("Food")
        val bread = addEntry(food.id)
        val key = CategoryKey(food.id, Kind.SPENDING)
        val category = category()
        category.open(key)
        category.state.await { it.days.size == 1 }
        readsFail(EntryEntity.TABLE)
        assertEquals("The category stays open", key, category.state.await { it.failed }.key)

        database.acceptReadsOfShown(EntryEntity.TABLE)
        addCategory("Milk")

        val screen = category.state.await { !it.failed }
        assertEquals(food, screen.category)
        assertEquals(bread, screen.days.single().rows.single().entry)
        runBlocking { repository.deleteCategory(food.id) }
        assertNull(category.state.await { it.key == null }.category)
    }

    @Test
    fun theFormShowsItsCategoriesAgainAfterTheyCouldNotBeReadAndKeepsWhatIsTyped() {
        val food = addCategory("Food")
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        form.state.await { it.category == food }
        form.onAmountChange("12.50")
        readsFail(CategoryEntity.TABLE)
        assertEquals("12.50", form.state.await { it.failed }.form?.amount)

        database.acceptReadsOfShown(CategoryEntity.TABLE)
        addEntry()

        val screen = form.state.await { !it.failed }
        assertEquals(food, screen.category)
        assertEquals(listOf(food), screen.categories)
        assertEquals("12.50", screen.form?.amount)
    }

    @Test
    fun settingsShowsTheCurrencyAgainAfterItCouldNotBeReadAtAWriteOfAnotherTable() {
        runBlocking { repository.setCurrency("USD") }
        val settings = models.started(SettingsViewModel(repository, snackbars, work))
        settings.state.await { it.loaded }
        readsFail(SettingsEntity.TABLE)
        settings.state.await { it.failed }

        database.acceptReadsOfShown(SettingsEntity.TABLE)
        addCategory("Food")

        assertEquals("USD", settings.state.await { !it.failed }.currency)
    }

    /** While a screen or the form shows the error, it offers hardly a way to write, so none of them may need a write. */
    @Test
    fun whatCouldNotBeReadShowsItselfAgainWithoutAWrite() {
        runBlocking { repository.setCurrency("USD") }
        val food = addCategory("Food")
        addEntry(food.id)
        val month = month()
        val entries = entries()
        val category = category()
        category.open(CategoryKey(food.id, Kind.SPENDING))
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        val settings = models.started(SettingsViewModel(repository, snackbars, work))
        month.state.await { it.loaded }
        entries.state.await { it.loaded }
        category.state.await { it.category == food }
        form.state.await { it.category == food }
        settings.state.await { it.loaded }
        form.onAmountChange("12.50")
        readsFail(SettingsEntity.TABLE)
        readsFail(CategoryEntity.TABLE)
        month.state.await { it.failed }
        entries.state.await { it.failed }
        category.state.await { it.failed }
        form.state.await { it.failed }
        settings.state.await { it.failed }

        database.acceptReadsOfShown(SettingsEntity.TABLE)
        database.acceptReadsOfShown(CategoryEntity.TABLE)

        assertEquals(1, month.state.await { !it.failed }.cards.size)
        assertEquals(1, entries.state.await { !it.failed }.days.size)
        assertEquals(food, category.state.await { !it.failed }.category)
        assertEquals("12.50", form.state.await { !it.failed && it.category == food }.form?.amount)
        assertEquals("USD", settings.state.await { !it.failed }.currency)
    }

    /**
     * Room cannot watch a table that it cannot find, so no read starts.
     * Nothing is written when the database can be read again, so the
     * screens find it by themselves, and then follow each write.
     */
    @Test
    fun screensThatStartWhileTheDatabaseCannotBeReadShowTheirDataOnceItCanAndFollowItsWrites() {
        val food = addCategory("Food")
        addEntry(food.id)
        database.rename("category RENAME TO category_away")
        val month = month()
        val entries = entries()
        val category = category()
        category.open(CategoryKey(food.id, Kind.SPENDING))
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        val settings = models.started(SettingsViewModel(repository, snackbars, work))
        val limit = limitDialog()
        limit.open(food, DECEMBER, null, "GEL")
        month.state.await { it.failed }
        entries.state.await { it.failed }
        category.state.await { it.failed && it.key != null }
        form.state.await { it.failed }
        settings.state.await { it.failed }

        database.rename("category_away RENAME TO category")

        month.state.await { !it.failed && it.cards.size == 1 }
        entries.state.await { !it.failed && it.days.single().rows.size == 1 }
        category.state.await { !it.failed && it.category == food }
        form.state.await { !it.failed && it.category == food }
        settings.state.await { !it.failed && it.currency == "GEL" }

        addEntry(food.id)
        val milk = addCategory("Milk")
        runBlocking {
            repository.setLimit(food.id, DECEMBER, gel(50_000))
            repository.setCurrency("USD")
        }

        month.state.await { it.newEntry?.currency == "USD" }
        entries.state.await { it.days.single().rows.size == 2 }
        category.state.await { it.days.single().rows.size == 2 && it.limit?.money == gel(50_000) }
        form.state.await { milk in it.categories }
        settings.state.await { it.currency == "USD" }
        limit.state.await { it?.hasLimit == true }
    }

    /** Room never begins again to watch a table that it once could not. Entries shown then would follow no write. */
    @Test
    fun entriesThatRoomCannotWatchKeepTheirErrorAndNeverShowOldOnes() {
        addEntry()
        val entries = database.whileRoomCannotStartToWatch { entries().also { entries -> entries.state.await { it.failed } } }

        addEntry()

        stays(LONGER_THAN_A_NEW_START) { entries.state.value.failed }
    }

    /**
     * Only the first read runs into the failure of Room. The others would
     * show entries once and follow no write: one that starts with it, one
     * that a move to another month starts, and one of a later screen.
     */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAlsoAfterAMoveAndWhenItOpensLater() {
        val food = addCategory("Food")
        addEntry(food.id)
        val (month, entries) = database.whileRoomCannotStartToWatch {
            Pair(month(), entries()).also { (month, entries) ->
                month.state.await { it.failed }
                entries.state.await { it.failed }
            }
        }
        val category = category()
        category.open(CategoryKey(food.id, Kind.SPENDING))
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        val settings = models.started(SettingsViewModel(repository, snackbars, work))

        month.previousMonth()
        month.nextMonth()
        addEntry(food.id)

        category.state.await { it.failed }
        form.state.await { it.failed }
        settings.state.await { it.failed }
        stays(LONGER_THAN_A_NEW_START) {
            month.state.value.failed && entries.state.value.failed && category.state.value.failed &&
                form.state.value.failed && settings.state.value.failed
        }
    }

    @Test
    fun noLimitFollowsTheLimitAgainAfterItCouldNotBeRead() {
        val food = addCategory("Food")
        runBlocking { repository.setLimit(food.id, DECEMBER, gel(50_000)) }
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, gel(50_000), "GEL")
        readsFail(MonthLimitEntity.TABLE)
        stays { dialog.state.value?.hasLimit == true }

        database.acceptReadsOfShown(MonthLimitEntity.TABLE)
        runBlocking { repository.setLimit(food.id, DECEMBER, null) }

        dialog.state.await { it?.hasLimit == false }
    }

    @Test
    fun theDialogsOfACategoryStillCloseWithItAfterItCouldNotBeRead() {
        val food = addCategory("Food")
        // Once Month has read, Room watches every table: it could not start to while one has another name.
        month().state.await { it.loaded }
        val rename = models.started(CategoryDialogViewModel(repository, work))
        rename.openRename(food)
        val limit = limitDialog()
        limit.open(food, DECEMBER, null, "GEL")
        // A read by the `id` does not name `deletedAt`: it fails while the whole table has another name.
        database.rename("category RENAME TO category_away")
        database.writeTo("category_away")
        stays { rename.state.value != null && limit.state.value != null }

        database.rename("category_away RENAME TO category")
        runBlocking { repository.deleteCategory(food.id) }

        rename.state.await { it == null }
        limit.state.await { it == null }
    }

    @Test
    fun theFormOfAnEntryStillClosesWithItAfterItCouldNotBeRead() {
        val bread = addEntry()
        val form = form()
        form.openEdit(EntryRow(bread, null))
        form.state.await { it.form != null }
        database.rename("entry RENAME TO entry_away")
        database.writeTo("entry_away")
        stays { form.state.value.form != null }

        database.rename("entry_away RENAME TO entry")
        runBlocking { repository.deleteEntry(bread.id) }

        form.state.await { it.form == null }
    }

    private companion object {
        /** While the tables cannot be read, the reads start again after two seconds. */
        const val LONGER_THAN_A_NEW_START = 3_000L
    }
}
