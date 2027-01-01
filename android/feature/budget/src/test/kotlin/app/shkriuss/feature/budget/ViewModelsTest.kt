package app.shkriuss.feature.budget

import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.CurrencyDialogViewModel
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.budget.data.BudgetDatabase
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Collections
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ViewModels of Month, Entries, a category, the entry form, the
 * category, limit and currency dialogs and Settings, on a real database
 * in memory, at 09:30 on Wednesday 16 December 2026, in UTC, on an
 * English phone in Georgia. Their work runs at once on the thread that starts it,
 * and each test waits for the state it expects: Room's reads come a
 * moment later.
 */
@RunWith(RobolectricTestRunner::class)
class ViewModelsTest {
    private val database = memoryDatabase()
    private val clock: TestClock = clockAt()

    /** The currency of the phone's region, which a test changes. */
    @Volatile
    private var region = "GEL"
    private val repository = BudgetRepository(database, clock, TestIdSource(), checkpoint = { true }, defaultCurrency = { region })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val snackbars = BudgetSnackbars(repository, scope, Dispatchers.Unconfined)
    private val waitEnds = Channel<Unit>(Channel.UNLIMITED)

    /** The one clock of the screens, as `BudgetServices` builds it, with a wait that the test ends. */
    private val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { waitEnds.receive() }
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

    private fun category(work: CoroutineContext = this.work) = models.started(CategoryViewModel(repository, snackbars, shownMonth, now, work))

    private fun categoryDialog() = models.started(CategoryDialogViewModel(repository, work))

    private fun limitDialog() = models.started(LimitDialogViewModel(repository, snackbars, now, work) { ENGLISH_MARKS })

    private fun currencyDialog() = models.started(CurrencyDialogViewModel(repository::currenciesInUse, now.reading, work) { Locale.ENGLISH })

    private fun form(work: CoroutineContext = this.work) = models.started(EntryFormViewModel(repository, snackbars, now, work, { ENGLISH_MARKS }) { Locale.ENGLISH })

    private fun settings() = models.started(SettingsViewModel(repository, snackbars, work))

    private fun addCategory(name: String, kind: Kind = Kind.SPENDING): Category = runBlocking { checkNotNull(repository.addCategory(name, kind)) }

    private fun addEntry(money: Money, categoryId: String = NO_CATEGORY, kind: Kind = Kind.SPENDING, day: LocalDate = DEC_16, note: String = ""): Entry =
        runBlocking { checkNotNull(repository.addEntry(NewEntry(kind, money, categoryId, day, note))) }

    private fun findEntry(id: String): Entry? = runBlocking { repository.findEntry(id) }

    /** Waits until the month's records are as [condition] says. A write starts and returns at once, so a test waits for it. */
    private fun recordsBecome(condition: (MonthRecords) -> Boolean): MonthRecords = runBlocking {
        withTimeout(5_000) { repository.month(DECEMBER).map { it.getOrThrow() }.first(condition) }
    }

    /** Runs [press] while another action with Undo is written, so that a delete that it starts waits for its turn. */
    private fun whileAnotherTurnRuns(press: () -> Unit) {
        val ends = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { ends.await() } }
        press()
        ends.complete(Unit)
    }

    /** Moves the clock to [time] and lets the clock of the screens read it, as at a whole minute. */
    private fun clockTo(time: LocalDateTime) {
        clock.setTo(time)
        now.check()
    }

    // Month.

    /**
     * Before the database answers, Month and Entries already have the
     * shown month, so their title does not change at start and TalkBack
     * announces only a move (spec, "TalkBack", point 6). Their work is
     * held, so the database never answers here.
     */
    @Test
    fun beforeTheDatabaseAnswersMonthAndEntriesHaveTheShownMonth() {
        shownMonth.previous()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
        }
        val november = MonthBar(DECEMBER - 1, isThisMonth = false)

        assertEquals(MonthScreen(loaded = false, bar = november), models.started(MonthViewModel(repository, shownMonth, now, held) { Locale.ENGLISH }).state.value)
        assertEquals(EntriesScreen(loaded = false, bar = november), models.started(EntriesViewModel(repository, shownMonth, now, held)).state.value)
    }

    @Test
    fun monthStartsOnThisMonthAndSaysWhenItIsEmpty() {
        val screen = month().state.await { it.loaded }
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), screen.bar)
        assertTrue(screen.isEmpty)
        assertEquals(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"), screen.newEntry)
    }

    @Test
    fun monthShowsTheCardsAndTheSectionsOfTheShownMonth() {
        val food = addCategory("Food")
        val salary = addCategory("Salary", Kind.INCOME)
        addEntry(gel(1250), food.id)
        addEntry(gel(300_000), salary.id, Kind.INCOME)
        addEntry(usd(500))
        val screen = month().state.await { it.cards.size == 2 }
        assertEquals(CurrencyCard("GEL", BigInteger.valueOf(1250), BigInteger.valueOf(300_000)), screen.cards.first())
        assertEquals(listOf(food.id, NO_CATEGORY), screen.sections.spending.map { it.categoryId })
        assertEquals(listOf(salary.id), screen.sections.income.map { it.categoryId })
        assertFalse(screen.isEmpty)
    }

    @Test
    fun aMoveOnMonthMovesEntriesAndANewEntryIsDatedOnThe1st() {
        val month = month()
        val entries = entries()
        addEntry(gel(100), day = LocalDate.of(2026, 11, 20))
        month.previousMonth()
        val screen = entries.state.await { it.bar.month == DECEMBER - 1 && it.days.isNotEmpty() }
        assertEquals(LocalDate.of(2026, 11, 20), screen.days.single().day)
        val start = checkNotNull(month.state.await { it.bar.month == DECEMBER - 1 }.newEntry)
        assertEquals(DECEMBER - 1, start.month)
        val form = form()
        form.openNew(start)
        assertEquals(LocalDate.of(2026, 11, 1), form.state.await { it.form != null }.form!!.day)
        entries.thisMonth()
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), month.state.await { it.bar.month == DECEMBER }.bar)
    }

    @Test
    fun aReadThatFailsShowsTheErrorState() {
        val month = month()
        month.state.await { it.loaded }
        database.refuseReadsOf("entry")
        addCategory("Food")
        assertTrue(month.state.await { it.failed }.failed)
    }

    @Test
    fun addAnEntryReadsTheClockAtThePress() {
        val start = checkNotNull(month().state.await { it.loaded }.newEntry)
        assertNull("This month's new entry follows the clock", start.month)
        // Past midnight, before the next whole minute reads the clock.
        clock.setTo(LocalDateTime.of(2026, 12, 17, 0, 0, 5))
        val form = form()
        form.openNew(start)
        assertEquals(LocalDate.of(2026, 12, 17), form.state.await { it.form != null }.form!!.day)
    }

    // Entries.

    @Test
    fun entriesShowTheDaysOfTheShownMonthWithTheirCategories() {
        val food = addCategory("Food")
        val bread = addEntry(gel(1250), food.id, note = "Bread")
        val salary = addEntry(gel(300_000), kind = Kind.INCOME, day = DEC_16.minusDays(1))
        val screen = entries().state.await { it.days.size == 2 }
        assertEquals(listOf(DEC_16, DEC_16.minusDays(1)), screen.days.map { it.day })
        assertEquals(EntryRow(bread, food), screen.days.first().rows.single())
        assertEquals(EntryRow(salary, null), screen.days.last().rows.single())
        assertEquals(2026, screen.thisYear)
    }

    // A category.

    @Test
    fun aCategoryShowsItsLineItsLimitAndItsEntries() {
        val food = addCategory("Food")
        runBlocking { repository.setLimit(food.id, DECEMBER, gel(50_000)) }
        val bread = addEntry(gel(32_050), food.id)
        addEntry(gel(100))
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        val screen = viewModel.state.await { it.days.isNotEmpty() && it.limit != null }
        assertEquals(food, screen.category)
        assertEquals(LimitRow(gel(50_000), DECEMBER, canChange = true), screen.limit)
        assertEquals(BigInteger.valueOf(17_950), (screen.line as CategoryLine.AgainstLimit).left)
        assertEquals(listOf(bread.id), screen.days.flatMap { it.rows }.map { it.entry.id })
        assertEquals(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"), screen.newEntry)
        assertTrue(screen.canRenameAndDelete)
    }

    @Test
    fun noCategoryOpensTheEntriesOfItsSectionsKind() {
        addEntry(gel(100))
        val income = addEntry(gel(200), kind = Kind.INCOME)
        val viewModel = category()
        viewModel.open(CategoryKey(NO_CATEGORY, Kind.INCOME))
        val screen = viewModel.state.await { it.days.isNotEmpty() }
        assertNull(screen.category)
        assertFalse(screen.canRenameAndDelete)
        assertEquals(listOf(income.id), screen.days.flatMap { it.rows }.map { it.entry.id })
        assertEquals(NewEntryStart(Kind.INCOME, NO_CATEGORY, null, "GEL"), screen.newEntry)
    }

    @Test
    fun inAnEarlierMonthTheLimitCannotChange() {
        val food = addCategory("Food")
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        shownMonth.previous()
        assertEquals(LimitRow(null, null, canChange = false), viewModel.state.await { it.month == DECEMBER - 1 && it.limit != null }.limit)
    }

    @Test
    fun deleteCategoryAsksWithTheCountThenDeletesClosesAndOffersUndo() {
        val food = addCategory("Food")
        runBlocking { repository.setLimit(food.id, DECEMBER, gel(50_000)) }
        val bread = addEntry(gel(100), food.id)
        addEntry(gel(100), food.id, day = LocalDate.of(2025, 3, 1))
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }

        viewModel.askDelete()
        assertEquals(DeleteCategoryQuestion(food, entryCount = 2), viewModel.state.await { it.question != null }.question)
        viewModel.confirmDelete()
        viewModel.confirmDelete()

        assertNull(viewModel.state.await { it.key == null }.category)
        eventually { snackbars.current.value is BudgetMessage.CategoryDeleted }
        val message = snackbars.current.value as BudgetMessage.CategoryDeleted
        assertEquals(food.id, findEntry(bread.id)?.categoryId)

        snackbars.undo(message)
        recordsBecome { it.categories.isNotEmpty() && it.limits.isNotEmpty() }
        stays { viewModel.state.value.key == null }
    }

    @Test
    fun aLeaveAfterDeleteCategoryWasPressedEndsItsUndo() {
        val food = addCategory("Food")
        val gate = Gate()
        val viewModel = category(gate)
        gate.open()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }
        viewModel.askDelete()
        viewModel.state.await { it.question != null }
        gate.close()
        viewModel.confirmDelete()
        // Budget leaves the screen after the press, before the delete's work has started.
        snackbars.endUndo()
        gate.open()
        eventually { runBlocking { database.categories().find(food.id) }?.name == "" }
        assertNull(snackbars.current.value)
    }

    @Test
    fun deleteCategoryIsWrittenAlsoWhenTheScreenGoesWhileItWaitsForItsTurn() {
        val food = addCategory("Food")
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }
        viewModel.askDelete()
        viewModel.state.await { it.question != null }

        whileAnotherTurnRuns {
            viewModel.confirmDelete()
            viewModel.viewModelScope.cancel()
        }

        eventually { runBlocking { repository.findCategory(food.id) } == null }
    }

    @Test
    fun aCategoryDeletedElsewhereClosesAndATapOnOneOpensNothing() {
        val food = addCategory("Food")
        val bread = addEntry(gel(100), food.id)
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }
        runBlocking { repository.deleteCategory(food.id) }
        viewModel.state.await { it.key == null }

        // The check of the first tap can close Food before the screen's read has the delete. Only a read
        // that has it shows Bread under No category, so the tap below comes after the screen holds no Food.
        viewModel.open(CategoryKey(NO_CATEGORY, Kind.SPENDING))
        viewModel.state.await { screen -> screen.days.any { day -> day.rows.any { it.entry.id == bread.id } } }
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        // The tap closes No category. While Room's thread still brings a read, the state follows a moment later.
        viewModel.state.await { it.key == null }
        stays { viewModel.state.value.key == null }
    }

    @Test
    fun afterAReadThatFailsBackStillClosesTheCategory() {
        val food = addCategory("Food")
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }
        database.refuseReadsOf("entry")
        addCategory("Milk")
        assertEquals(CategoryKey(food.id, Kind.SPENDING), viewModel.state.await { it.failed }.key)
        viewModel.close()
        assertTrue(viewModel.state.await { it.key == null }.failed)
    }

    @Test
    fun aTapOnACategoryDeletedBeforeTheScreensReadHasTheDeleteOpensNothing() {
        // Two databases on one file: the screen's database does not hear of a write through the other one,
        // so its read keeps Food, as in the moment between a delete and the screen's next read.
        val screens = BudgetDatabase.open(BudgetDatabase.file(context))
        val elsewhere = BudgetDatabase.open(BudgetDatabase.file(context))
        try {
            val stored = BudgetRepository(screens, clock, TestIdSource(), checkpoint = { true })
            val food = runBlocking { checkNotNull(stored.addCategory("Food", Kind.SPENDING)) }
            val viewModel = models.started(CategoryViewModel(stored, snackbars, shownMonth, now, work))
            viewModel.open(CategoryKey(food.id, Kind.SPENDING))
            viewModel.state.await { it.category != null }
            viewModel.close()
            viewModel.state.await { it.key == null }
            runBlocking { BudgetRepository(elsewhere, clock, TestIdSource(), checkpoint = { true }).deleteCategory(food.id) }

            viewModel.open(CategoryKey(food.id, Kind.SPENDING))
            stays { viewModel.state.value.key == null }
        } finally {
            screens.close()
            elsewhere.close()
            context.deleteDatabase(BudgetDatabase.FILE_NAME)
        }
    }

    @Test
    fun aTapOnTheCategoryAlreadyOpenLeavesItAsItIs() {
        val food = addCategory("Food")
        val key = CategoryKey(food.id, Kind.SPENDING)
        val viewModel = category()
        viewModel.open(key)
        viewModel.state.await { it.category != null }
        // Every state the screen passes through, as from 840dp, where Month stays beside the open category.
        val shown = Collections.synchronizedList(ArrayList<CategoryKey?>())
        val watching = scope.launch { viewModel.state.collect { shown += it.key } }

        viewModel.open(key)
        stays { viewModel.state.value.key == key }
        watching.cancel()
        assertEquals(listOf(key), shown.toList().distinct())
    }

    @Test
    fun aTapWhoseCheckCannotReadTheDatabaseOpensTheCategory() {
        val food = addCategory("Food")
        val viewModel = category()
        viewModel.state.await { it.loaded }
        database.refuseReadsOf("category")

        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        assertEquals(CategoryKey(food.id, Kind.SPENDING), viewModel.state.await { it.key != null }.key)
    }

    @Test
    fun anOpenCategoryDeletedElsewhereStaysClosedWhenItComesBack() {
        val food = addCategory("Food")
        val viewModel = category()
        viewModel.open(CategoryKey(food.id, Kind.SPENDING))
        viewModel.state.await { it.category != null }
        val undo = runBlocking { checkNotNull(repository.deleteCategory(food.id)) }
        viewModel.state.await { it.key == null }

        assertTrue(runBlocking { repository.undo(undo) })
        recordsBecome { it.categories.isNotEmpty() }
        stays { viewModel.state.value.key == null }
    }

    // The category dialog.

    @Test
    fun newCategoryChecksTheNameAndAddsItOfTheKindChosen() {
        val dialog = categoryDialog()
        dialog.openNew()
        dialog.save()
        assertEquals(NameProblem.EMPTY, dialog.state.value?.problem)
        dialog.onNameChange("x".repeat(41))
        assertEquals("The shown problem follows what is typed", NameProblem.TOO_LONG, dialog.state.value?.problem)
        dialog.onNameChange("  Salary\n")
        assertNull(dialog.state.value?.problem)
        dialog.onKindChange(Kind.INCOME)
        dialog.save()
        dialog.state.await { it == null }
        val added = recordsBecome { it.categories.isNotEmpty() }.categories.single()
        assertEquals("Salary" to Kind.INCOME, added.name to added.kind)
    }

    @Test
    fun newCategoryFromTheFormHasTheEntrysKindAndIsChosenThere() {
        val dialog = categoryDialog()
        var chosen: Category? = null
        dialog.openNewFor(Kind.INCOME) { chosen = it }
        assertFalse(dialog.state.value!!.showsKinds)
        dialog.onKindChange(Kind.SPENDING)
        dialog.onNameChange("Gifts")
        dialog.save()
        dialog.state.await { it == null }
        eventually { chosen != null }
        val added = checkNotNull(chosen)
        assertEquals("Gifts" to Kind.INCOME, added.name to added.kind)
    }

    @Test
    fun aNewCategoryFromTheFormClosesWithTheFormButOneFromMonthDoesNot() {
        val dialog = categoryDialog()
        dialog.openNew()
        dialog.closeIfOpenedByTheForm()
        assertTrue(dialog.state.value != null)

        dialog.openNewFor(Kind.INCOME) { }
        dialog.onNameChange("Gifts")
        dialog.closeIfOpenedByTheForm()
        assertNull(dialog.state.value)
        assertTrue(runBlocking { repository.month(DECEMBER).first().getOrThrow() }.categories.isEmpty())
    }

    @Test
    fun renameWithNoChangeClosesAndWritesNothing() {
        val food = addCategory("Food")
        val before = runBlocking { database.categories().find(food.id) }
        val dialog = categoryDialog()
        dialog.openRename(food)
        dialog.onNameChange("Food ")
        dialog.save()
        assertNull(dialog.state.value)
        stays { runBlocking { database.categories().find(food.id) } == before }

        dialog.openRename(food)
        dialog.onNameChange("Groceries")
        dialog.save()
        recordsBecome { it.categories.single().name == "Groceries" }
    }

    @Test
    fun newCategoryWhile100AreKeptAndARefusedWriteKeepTheDialogOpen() {
        val first = (0 until 100).map { addCategory("Category $it") }.first()
        val dialog = categoryDialog()
        dialog.openNew()
        dialog.onNameChange("One more")
        dialog.save()
        assertEquals(NameProblem.TOO_MANY_CATEGORIES, dialog.state.await { it?.saving == false }?.problem)

        database.refuseWritesTo("category")
        dialog.openRename(first)
        dialog.onNameChange("Groceries")
        dialog.save()
        assertEquals(NameProblem.COULD_NOT_SAVE, dialog.state.await { it?.saving == false }?.problem)
        assertEquals("Groceries", dialog.state.value?.name)
    }

    @Test
    fun renameClosesWhenItsCategoryIsDeletedElsewhere() {
        val food = addCategory("Food")
        val dialog = categoryDialog()
        dialog.openRename(food)
        runBlocking { repository.deleteCategory(food.id) }
        dialog.state.await { it == null }
    }

    // The limit dialog.

    @Test
    fun theLimitDialogFillsTheLimitThatCountsAndSavesFromItsMonth() {
        val food = addCategory("Food")
        runBlocking { repository.setLimit(food.id, DECEMBER - 2, gel(50_000)) }
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, gel(50_000), "USD")
        assertEquals(LimitDialog(food, DECEMBER, "500.00", "GEL", hasLimit = true), dialog.state.value)
        dialog.onAmountChange("300")
        dialog.save()
        dialog.state.await { it == null }
        val limits = recordsBecome { it.limits.size == 2 }.limits.sortedBy { it.fromMonth }
        assertEquals(listOf(DECEMBER - 2 to gel(50_000), DECEMBER to gel(30_000)), limits.map { it.fromMonth to it.money })
    }

    @Test
    fun withNoLimitTheDialogStartsEmptyInTheSettingsCurrencyWithoutNoLimit() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER + 1, null, "USD")
        assertEquals(LimitDialog(food, DECEMBER + 1, "", "USD", hasLimit = false), dialog.state.value)
        dialog.noLimit()
        assertEquals("No limit shows only while one counts", DECEMBER + 1, dialog.state.value?.month)
    }

    @Test
    fun noLimitShowsAndHidesAsALimitComesToCountInTheDialogsMonthOrStops() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, null, "GEL")
        // A write elsewhere, as sync makes one, while the dialog is open: a limit from November counts in December.
        runBlocking { repository.setLimit(food.id, DECEMBER - 1, gel(50_000)) }
        dialog.state.await { it?.hasLimit == true }
        // Then no limit from December on.
        runBlocking { repository.setLimit(food.id, DECEMBER, null) }
        dialog.state.await { it?.hasLimit == false }
        dialog.noLimit()
        assertEquals("No limit does nothing once none counts", false, dialog.state.value?.saving)
        assertEquals("", dialog.state.value?.amount)
    }

    @Test
    fun noLimitSetsNoLimitFromTheDialogsMonth() {
        val food = addCategory("Food")
        runBlocking { repository.setLimit(food.id, DECEMBER, gel(50_000)) }
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, gel(50_000), "GEL")
        dialog.noLimit()
        dialog.state.await { it == null }
        recordsBecome { records -> records.limits.single().money == null }
    }

    @Test
    fun theLimitDialogChecksTheAmountAsTheFormDoes() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, null, "JPY")
        dialog.save()
        assertEquals(AmountProblem.EMPTY, dialog.state.value?.amountProblem)
        dialog.onAmountChange("12.5")
        assertEquals("The shown problem follows what is typed", AmountProblem.TOO_MANY_PLACES, dialog.state.value?.amountProblem)
        dialog.onAmountChange("125")
        assertNull(dialog.state.value?.amountProblem)
        dialog.onAmountChange("12.5")
        dialog.save()
        assertEquals(AmountProblem.TOO_MANY_PLACES, dialog.state.value?.amountProblem)
        dialog.onCurrencyChange("KWD")
        assertNull("It follows the currency too", dialog.state.value?.amountProblem)
        stays { runBlocking { database.limits().every() }.isEmpty() }
    }

    /** The reading of an amount is shared (`core/money`), and Budget gives it Budget's own largest amount ("Money", point 6). */
    @Test
    fun aLimitIsAtMostTheLargestAmount() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, null, "GEL")
        dialog.onAmountChange("10000000000")
        dialog.save()
        assertEquals(AmountProblem.TOO_LARGE, dialog.state.value?.amountProblem)
        // The shown problem follows what is typed.
        dialog.onAmountChange("10000000000.00")
        assertEquals(AmountProblem.TOO_LARGE, dialog.state.value?.amountProblem)
        dialog.onAmountChange("9999999999.99")
        assertNull(dialog.state.value?.amountProblem)
        dialog.save()
        dialog.state.await { it == null }
        assertEquals(gel(999_999_999_999), recordsBecome { it.limits.isNotEmpty() }.limits.single().money)
    }

    @Test
    fun aSaveAfterTheDialogsMonthEndedWritesNothingAndSaysSo() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, null, "GEL")
        dialog.onAmountChange("500")
        clockTo(LocalDateTime.of(2027, 1, 1, 0, 0))
        dialog.save()
        assertNull(dialog.state.value)
        assertEquals(BudgetMessage.MonthEnded(DECEMBER), snackbars.current.value)
        stays { runBlocking { database.limits().every() }.isEmpty() }
    }

    @Test
    fun inAnEarlierMonthTheLimitDialogDoesNotOpen() {
        val food = addCategory("Food")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER - 1, null, "GEL")
        assertNull(dialog.state.value)
    }

    @Test
    fun aRefusedLimitKeepsTheDialogOpenAndItClosesWhenItsCategoryIsDeleted() {
        val food = addCategory("Food")
        database.refuseWritesTo("month_limit")
        val dialog = limitDialog()
        dialog.open(food, DECEMBER, null, "GEL")
        dialog.onAmountChange("500")
        dialog.save()
        assertTrue(dialog.state.await { it?.saving == false }!!.saveFailed)
        database.acceptWritesTo("month_limit")
        runBlocking { repository.deleteCategory(food.id) }
        dialog.state.await { it == null }
    }

    // The currency dialog.

    @Test
    fun theCurrencyDialogListsTheCurrenciesInUseAndAllByNameAndSearches() {
        addEntry(usd(100))
        val dialog = currencyDialog()
        var chosen: String? = null
        dialog.open(CurrencyOpener.SETTINGS, "GEL") { chosen = it }
        val open = dialog.state.await { it?.inUse?.size == 2 }!!
        assertEquals(listOf("GEL", "USD"), open.inUse.map { it.code })
        assertEquals(Currencies.codes.size, open.all.size)
        val names = open.all.map { it.name ?: it.code }
        assertEquals(names.sortedWith(java.text.Collator.getInstance(Locale.ENGLISH)), names)

        dialog.onSearchChange("LARI")
        assertEquals(listOf("GEL"), dialog.state.await { it?.search == "LARI" }!!.all.map { it.code })
        dialog.onSearchChange("zzzz")
        assertTrue(dialog.state.await { it?.search == "zzzz" }!!.noMatch)

        dialog.choose("GEL")
        assertEquals("GEL", chosen)
        dialog.state.await { it == null }
    }

    @Test
    fun theCurrencyDialogClosesWithWhatOpenedItAndNothingIsChosen() {
        val dialog = currencyDialog()
        var chosen: String? = null
        dialog.open(CurrencyOpener.FORM, "GEL") { chosen = it }
        dialog.state.await { it != null }
        // Not opened by the limit dialog: it stays.
        dialog.closeIfOpenedBy(CurrencyOpener.LIMIT_DIALOG)
        assertTrue(dialog.state.value != null)

        dialog.closeIfOpenedBy(CurrencyOpener.FORM)
        dialog.state.await { it == null }
        dialog.choose("USD")
        assertNull(chosen)
    }

    // The entry form.

    @Test
    fun aNewEntryIsCheckedSavedAndSaysEntryAdded() {
        val food = addCategory("Food")
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        form.state.await { it.form != null }
        form.save()
        form.state.await { it.form?.amountProblem == AmountProblem.EMPTY }
        form.onAmountChange("12.5")
        form.state.await { it.form?.amount == "12.5" && it.form.amountProblem == null }
        form.onNoteChange(" Bread\n")
        form.save()
        form.state.await { it.form == null }
        assertEquals(BudgetMessage.EntryAdded, snackbars.current.value)
        val entry = recordsBecome { it.entries.isNotEmpty() }.entries.single()
        assertEquals(listOf(Kind.SPENDING, gel(1250), food.id, DEC_16, "Bread"), listOf(entry.kind, entry.money, entry.categoryId, entry.day, entry.note))
    }

    @Test
    fun eachWrongFieldShowsItsWords() {
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "JPY"))
        form.state.await { it.form != null }
        form.onAmountChange("12.5")
        form.onNoteChange("n".repeat(101))
        form.save()
        val shown = form.state.await { it.form?.amountProblem != null }.form!!
        assertEquals(AmountProblem.TOO_MANY_PLACES, shown.amountProblem)
        assertEquals(TextProblem.TOO_LONG, shown.noteProblem)
        form.onCurrencyChange("GEL")
        form.state.await { it.form?.currency == "GEL" && it.form.amountProblem == null }
    }

    @Test
    fun anEntryIsAtMostTheLargestAmount() {
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.onAmountChange("10000000000")
        form.save()
        form.state.await { it.form?.amountProblem == AmountProblem.TOO_LARGE }
        // The shown problem follows what is typed.
        form.onAmountChange("10000000000.00")
        assertEquals(AmountProblem.TOO_LARGE, form.state.await { it.form?.amount == "10000000000.00" }.form?.amountProblem)
        form.onAmountChange("9999999999.99")
        form.state.await { it.form?.amount == "9999999999.99" && it.form.amountProblem == null }
        form.save()
        form.state.await { it.form == null }
        val entry = recordsBecome { it.entries.isNotEmpty() }.entries.single()
        assertEquals(gel(999_999_999_999), entry.money)

        // Its form opens with no change in it.
        form.openEdit(EntryRow(entry, null))
        assertTrue(form.state.await { it.form != null }.canAddAgain)
    }

    @Test
    fun eachSaveRefusedForTheAmountAsksTheScreenToShowIt() {
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.save()
        assertEquals(1, form.state.await { it.form?.amountProblem != null }.form!!.amountRefusals)
        form.save()
        // Also with the same words.
        form.state.await { it.form?.amountRefusals == 2 }

        // Another field is wrong, not the amount.
        form.onAmountChange("12.5")
        form.onNoteChange("n".repeat(101))
        form.save()
        assertEquals(2, form.state.await { it.form?.noteProblem != null }.form!!.amountRefusals)
    }

    @Test
    fun anEditOpensWithTheAmountAsTypedAndWritesOnlyWhatChanged() {
        val food = addCategory("Food")
        val entry = addEntry(gel(124_050), food.id, note = "Bread")
        val form = form()
        form.openEdit(EntryRow(entry, food))
        form.state.await { it.form != null }
        assertEquals("1240.50", form.state.await { it.form != null }.form!!.amount)
        assertTrue(form.state.await { it.category == food }.canAddAgain)

        // Sync changes the amount while the form is open.
        syncChangesAmount(entry.id, 99_00)
        form.onNoteChange("Bread and milk")
        assertFalse(form.state.await { it.form?.note == "Bread and milk" }.canAddAgain)
        form.save()
        form.state.await { it.form == null }
        eventually { findEntry(entry.id)?.note == "Bread and milk" }
        assertEquals("The amount sync brought stays", gel(99_00), findEntry(entry.id)?.money)
    }

    @Test
    fun aSaveWithNoChangeClosesAndWritesNothing() {
        val entry = addEntry(gel(1250))
        val before = runBlocking { database.entries().find(entry.id) }
        val form = form()
        form.openEdit(EntryRow(entry, null))
        form.state.await { it.form != null }
        form.onAmountChange("12.5")
        form.save()
        form.state.await { it.form == null }
        stays { runBlocking { database.entries().find(entry.id) } == before }
    }

    @Test
    fun choosingTheOtherKindSetsTheCategoryToNoCategory() {
        val food = addCategory("Food")
        val salary = addCategory("Salary", Kind.INCOME)
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, food.id, null, "GEL"))
        form.state.await { it.form != null }
        assertEquals(listOf(food), form.state.await { it.category == food }.categories)
        form.onKindChange(Kind.INCOME)
        val screen = form.state.await { it.form?.kind == Kind.INCOME }
        assertEquals(NO_CATEGORY, screen.form?.categoryId)
        assertEquals(listOf(salary), screen.categories)
        form.onCategoryAdded(food)
        form.onNoteChange("After")
        assertEquals("A category of the other kind is not chosen", NO_CATEGORY, form.state.await { it.form?.note == "After" }.form?.categoryId)
    }

    @Test
    fun deleteClosesTheFormAndOffersUndo() {
        val entry = addEntry(gel(1250), note = "Bread")
        val form = form()
        form.openEdit(EntryRow(entry, null))
        form.state.await { it.form != null }
        form.delete()
        form.state.await { it.form == null }
        eventually { snackbars.current.value is BudgetMessage.EntryDeleted }
        val message = snackbars.current.value as BudgetMessage.EntryDeleted
        assertNull(findEntry(entry.id))
        snackbars.undo(message)
        eventually { findEntry(entry.id) != null }
    }

    @Test
    fun aLeaveAfterDeleteWasPressedEndsItsUndo() {
        val entry = addEntry(gel(1250), note = "Bread")
        val gate = Gate()
        val form = form(gate)
        form.openEdit(EntryRow(entry, null))
        form.delete()
        // Budget leaves the screen after the press, before the delete's work has started.
        snackbars.endUndo()
        gate.open()
        eventually { runBlocking { database.entries().find(entry.id) }?.note == "" }
        assertNull(snackbars.current.value)
    }

    @Test
    fun deleteIsWrittenAlsoWhenTheScreenGoesWhileItWaitsForItsTurn() {
        val entry = addEntry(gel(1250), note = "Bread")
        val form = form()
        form.openEdit(EntryRow(entry, null))
        form.state.await { it.form != null }

        whileAnotherTurnRuns {
            form.delete()
            form.viewModelScope.cancel()
        }

        eventually { findEntry(entry.id) == null }
    }

    @Test
    fun aDeleteRefusedAfterTheScreenWentStillSaysSo() {
        val entry = addEntry(gel(1250), note = "Bread")
        val form = form()
        form.openEdit(EntryRow(entry, null))
        form.state.await { it.form != null }
        database.refuseWritesTo("entry")

        whileAnotherTurnRuns {
            form.delete()
            form.viewModelScope.cancel()
        }

        eventually { snackbars.current.value == BudgetMessage.CouldNotChange }
        assertEquals("Bread", findEntry(entry.id)?.note)
    }

    @Test
    fun addAgainOpensANewFormWithTheEntryAsStoredAndTodaysDate() {
        val food = addCategory("Food")
        val entry = addEntry(gel(1250), food.id, day = LocalDate.of(2026, 12, 2), note = "Bread")
        val form = form()
        form.openEdit(EntryRow(entry, food))
        form.state.await { it.form != null }
        val opening = form.state.value.opening
        form.addAgain()
        val screen = form.state.await { it.opening > opening && it.form != null }
        val first = FirstFields(Kind.SPENDING, "12.50", "GEL", food.id, DEC_16, "Bread")
        assertEquals(EntryForm(null, Kind.SPENDING, "12.50", "GEL", food.id, DEC_16, "Bread", first = first), screen.form)
        assertEquals("Nothing is written until its Save", 1, recordsBecome { true }.entries.size)
    }

    @Test
    fun aFormOpenOnAnEntryDeletedElsewhereCloses() {
        val entry = addEntry(gel(1250))
        val form = form()
        form.openEdit(EntryRow(entry, null))
        form.state.await { it.form != null }
        runBlocking { repository.deleteEntry(entry.id) }
        form.state.await { it.form == null }
    }

    @Test
    fun aRefusedSaveKeepsTheFormOpenWithWhatWasTyped() {
        database.refuseWritesTo("entry")
        val form = form()
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.state.await { it.form != null }
        form.onAmountChange("12.5")
        form.save()
        // The form's state follows the database too, so it can still show the form before Save: wait for its answer.
        val shown = form.state.await { it.form?.saveFailed == true }.form!!
        assertFalse(shown.saving)
        assertEquals("12.5", shown.amount)
    }

    /** Right after a start the month is still being read. The form waits for it, and opens once however often the button is pressed. */
    @Test
    fun addAnEntryOpensTheFormOnceTheMonthIsRead() {
        val form = form()
        val read = CompletableDeferred<NewEntryStart?>()
        repeat(2) { form.openNewOnceRead(read::await) }
        stays { form.state.value.form == null }
        read.complete(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        assertEquals(1, form.state.await { it.form != null }.opening)

        // Month and Entries give what a press then starts with, and nothing while they can't be read.
        val starts = listOf(month()::newEntry, entries()::newEntry)
        for (start in starts) assertEquals(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"), runBlocking { start() })
        form.cancel()
        form.openNewOnceRead { null }
        stays { form.state.value.form == null }
    }

    // "Discard your changes?"

    private val newGel = NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL")

    /** The form, once it answered a swipe: null if it closed. Only an open form is swiped, and the state shows it a moment after it opens. */
    private fun EntryFormViewModel.afterASwipe(): EntryForm? {
        state.await { it.form != null }
        dismissSheet()
        return state.await { it.form?.asksDiscard != false }.form
    }

    @Test
    fun aFormWithoutAChangeClosesAtOnce() {
        val food = addCategory("Food")
        val bread = EntryRow(addEntry(gel(1250), food.id, note = "Bread"), food)
        val form = form()
        val changes: List<Pair<String, (EntryForm) -> Unit>> = listOf(
            "nothing" to {},
            "a space at the end of the note" to { form.onNoteChange(it.note + " ") },
            "typed and erased" to { form.onAmountChange(it.amount + "1"); form.onAmountChange(it.amount) },
            "the same amount typed shorter" to { if (it.isEdit) form.onAmountChange("12.5") },
            "another currency and back" to { form.onCurrencyChange("USD"); form.onCurrencyChange(it.currency) },
            "another kind and back" to { form.onKindChange(Kind.INCOME); form.onKindChange(it.kind); form.onCategoryChange(it.categoryId) },
            "a Save stopped by the amount" to { if (!it.isEdit) form.save() },
        )
        val forms = listOf<() -> Unit>({ form.openNew(newGel) }, { form.openEdit(bread) })
        for ((change, make) in changes) for (open in forms) {
            open()
            make(form.state.await { it.form != null }.form!!)
            assertNull(change, form.afterASwipe())
        }

        // Nor has the new form of Add again one.
        form.openEdit(bread)
        val opening = form.state.await { it.canAddAgain }.opening
        form.addAgain()
        form.state.await { it.opening > opening && it.form != null }
        assertNull(form.afterASwipe())
    }

    @Test
    fun aFormWithAChangeAsksBeforeItCloses() {
        val food = addCategory("Food")
        val bread = addEntry(gel(1250), food.id, note = "Bread")
        val form = form()
        val changes: List<Pair<String, () -> Unit>> = listOf(
            "kind" to { form.onKindChange(Kind.INCOME) },
            "amount" to { form.onAmountChange("7") },
            "an amount that Save refuses" to { form.onAmountChange("7.505") },
            "currency" to { form.onCurrencyChange("USD") },
            "category" to { form.onCategoryChange("another") },
            "date" to { form.onDayChange(LocalDate.of(2026, 12, 2)) },
            "note" to { form.onNoteChange("Milk") },
        )
        val forms = listOf<() -> Unit>({ form.openNew(newGel) }, { form.openEdit(EntryRow(bread, food)) })
        for ((change, make) in changes) for (open in forms) {
            open()
            val opened = form.state.await { it.form != null }.form
            make()
            val typed = form.state.await { it.form != opened }.form!!
            assertEquals(change, typed.copy(asksDiscard = true), form.afterASwipe())
            form.keepEditing()
            assertEquals(change, typed, form.state.await { it.form?.asksDiscard == false }.form)
            form.afterASwipe()
            form.discard()
            form.state.await { it.form == null }
        }
        // Cancel never asks.
        form.openNew(newGel)
        form.onAmountChange("7")
        form.cancel()
        form.state.await { it.form == null }
        assertEquals(listOf(bread), recordsBecome { true }.entries)
    }

    /** The sheet is on its way down then, and a second press or a late one can still come. */
    @Test
    fun underTheQuestionNothingElseOfTheFormCounts() {
        database.refuseWritesTo("entry")
        val form = form()
        form.openNew(newGel)
        form.onAmountChange("7")
        // No question shows yet.
        form.discard()
        form.dismissSheet()
        form.dismissSheet()
        val asked = form.state.await { it.form?.asksDiscard == true }

        form.onAmountChange("8")
        form.onDayChange(LocalDate.of(2026, 12, 2))
        form.save()
        form.cancel()
        stays(300) { form.state.value == asked }
    }

    /** With its first values again after a refused Save, an edited entry's form offers Delete and Add again, which don't count under the question either. */
    @Test
    fun aFormWhoseSaveWasRefusedAsksAlsoWithItsFirstValuesAgain() {
        val bread = addEntry(gel(1250), note = "Bread")
        database.refuseWritesTo("entry")
        val form = form()
        form.openEdit(EntryRow(bread, null))
        form.onNoteChange("Milk")
        form.save()
        form.state.await { it.form?.saveFailed == true }
        form.onNoteChange("Bread")
        val asked = form.afterASwipe()
        assertTrue(asked?.saveFailed == true)

        form.addAgain()
        form.delete()
        stays(300) { form.state.value.form == asked }
        assertEquals(bread, findEntry(bread.id))
    }

    /** The sheet slides for a moment after a swipe, and the save can be refused in it: the form is here still, and must not go without a word. */
    @Test
    fun aSaveRefusedWhileTheSheetStillSlidesDownAsksBeforeTheFormCloses() {
        database.refuseWritesTo("entry")
        val form = form()
        form.openNew(newGel)
        form.onAmountChange("7")
        form.save()
        form.state.await { it.form?.saveFailed == true }

        assertTrue(form.afterASwipe()?.asksDiscard == true)
        form.keepEditing()
        val screen = form.state.await { it.form?.asksDiscard == false }
        assertEquals(listOf("7", true, 1), listOf(screen.form?.amount, screen.form?.saveFailed, screen.opening))
    }

    @Test
    fun anEntryDeletedElsewhereClosesItsFormAlsoUnderTheQuestion() {
        val bread = addEntry(gel(1250), note = "Bread")
        val form = form()
        form.openEdit(EntryRow(bread, null))
        form.onNoteChange("Milk")
        assertTrue(form.afterASwipe()?.asksDiscard == true)
        runBlocking { repository.deleteEntry(bread.id) }
        form.state.await { it.form == null }
    }

    @Test
    fun aSaveRefusedAfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        database.refuseWritesTo("entry")
        val gate = Gate()
        val form = form(gate)
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.onAmountChange("12.5")
        form.onNoteChange("Bread")
        form.save()
        form.dismissSheet()
        gate.open()
        val screen = form.state.await { it.form?.saveFailed == true && it.opening == 2 }
        assertEquals(listOf("12.5", "Bread", false), listOf(screen.form!!.amount, screen.form.note, screen.form.saving))
    }

    @Test
    fun aNewEntryRefusedFor100000AfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        database.keep100000Entries()
        val gate = Gate()
        val form = form(gate)
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.onAmountChange("12.5")
        form.save()
        form.dismissSheet()
        gate.open()
        val screen = form.state.await { it.form?.limitError == true && it.opening == 2 }
        assertEquals(listOf("12.5", false), listOf(screen.form!!.amount, screen.form.saving))
    }

    @Test
    fun aRefusedSaveOfASwipedAwaySheetDoesNotOpenAgainAfterAnotherFormOpened() {
        database.refuseWritesTo("entry")
        val gate = Gate()
        val form = form(gate)
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.onAmountChange("12.5")
        form.save()
        form.dismissSheet()
        form.openNew(NewEntryStart(Kind.INCOME, NO_CATEGORY, null, "GEL"))
        form.cancel()
        gate.open()
        form.state.await { it.opening == 2 }
        stays { form.state.value.form == null }
    }

    @Test
    fun aNewEntrySavedAfterTheSheetWasSwipedAwayStillSaysEntryAdded() {
        val gate = Gate()
        val form = form(gate)
        form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
        form.onAmountChange("12.5")
        form.save()
        form.dismissSheet()
        gate.open()
        eventually { snackbars.current.value == BudgetMessage.EntryAdded }
        assertEquals(gel(1250), recordsBecome { it.entries.isNotEmpty() }.entries.single().money)
        assertNull(form.state.await { it.opening == 1 }.form)
    }

    // Settings.

    @Test
    fun choosingACurrencyWritesItAndARefusedWriteSaysSo() {
        val settings = settings()
        assertEquals("GEL", settings.state.await { it.loaded }.currency)
        settings.chooseCurrency("USD")
        settings.state.await { it.currency == "USD" }

        database.refuseWritesTo("settings")
        settings.chooseCurrency("EUR")
        eventually { snackbars.current.value == BudgetMessage.CurrencyNotSaved }
        assertEquals("USD", settings.state.value.currency)
    }

    @Test
    fun withNoSettingsRecordTheCurrencyFollowsAChangeOfTheRegion() {
        val settings = settings()
        val month = month()
        assertEquals("GEL", settings.state.await { it.loaded }.currency)
        region = "EUR"
        repository.checkRegion()
        settings.state.await { it.currency == "EUR" }
        month.state.await { it.newEntry?.currency == "EUR" }
        assertEquals(Written.NOTHING, runBlocking { repository.setCurrency("EUR") })
        assertEquals(0, runBlocking { database.settings().every() }.size)
    }

    /**
     * Work of a ViewModel that waits until [open], then runs one task at a
     * time on another thread, as on the main thread. A test swipes a sheet
     * away, or leaves the screen, before a write has even started. Holding
     * the database's writer does not wait for sure here: Room finds a
     * connection by the thread first, and with `Dispatchers.Unconfined` a
     * thread can keep a connection that another coroutine holds.
     */
    private class Gate : CoroutineDispatcher() {
        private val after = Dispatchers.Default.limitedParallelism(1)
        private val waiting = ArrayList<Pair<CoroutineContext, Runnable>>()
        private var isOpen = false

        override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(this) {
            if (isOpen) after.dispatch(context, block) else waiting += context to block
        }

        /** Runs the work that waited, in order, and all work from now on. */
        fun open() = synchronized(this) {
            isOpen = true
            waiting.forEach { (context, block) -> after.dispatch(context, block) }
            waiting.clear()
        }

        /** Holds the work from now on until the next [open]. */
        fun close() = synchronized(this) {
            isOpen = false
        }
    }

    /** Sync brings another phone's version of the entry [id], with the amount [minor], edited a minute later. */
    private fun syncChangesAmount(id: String, minor: Long) = runBlocking {
        val stored = checkNotNull(database.entries().find(id))
        val came = stored.copy(amountMinor = minor, changeNumber = 0, record = stored.record.copy(updatedAt = stored.record.updatedAt + 60_000))
        RecordWriter(database, database.entries(), TestClock(), TestIdSource()).takeFromSync(came) { _, _ -> 0 }
    }
}
