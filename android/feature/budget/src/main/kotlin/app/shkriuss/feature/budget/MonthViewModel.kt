package app.shkriuss.feature.budget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/**
 * What a new entry starts with, from **Add an entry** (docs/apps/budget/spec.md,
 * "Month", point 6, and "A category", point 6): the kind and category it
 * starts in, the shown month that dates it, and the settings currency.
 */
data class NewEntryStart(
    /** Spending, or the kind of the open category. */
    val kind: Kind,
    /** No category, or the open category. */
    val categoryId: String,
    /**
     * The shown month, or null while it follows this month. The form reads
     * the clock when it opens and dates the entry today in this month, or
     * on the 1st of the shown month in any other ([BudgetClock.newEntryDay]).
     */
    val month: Int?,
    /** The settings currency. */
    val currency: String,
)

/** What **Add an entry** starts with under the month bar [bar]: a shown month that is this month follows the clock. */
internal fun newEntryMonth(bar: MonthBar): Int? = bar.month.takeUnless { bar.isThisMonth }

/** What Month shows (docs/apps/budget/spec.md, "Month"). */
data class MonthScreen(
    /** False until the first read of the database is in. */
    val loaded: Boolean,
    /** True while the database cannot be read: "Could not open your budget." It is read again until that works, and at once by a move. */
    val failed: Boolean = false,
    /** The month bar: before the first read, as [ShownMonth.current] has it. It stays while the database cannot be read. */
    val bar: MonthBar,
    /** A card for each currency that an entry of the shown month has, the settings currency first, then by code. */
    val cards: List<CurrencyCard> = emptyList(),
    /** The sections **Spending** and **Income**. */
    val sections: MonthSections = MonthSections(emptyList(), emptyList()),
    /** True with no category and no entry in the shown month: "Nothing in December 2026. Tap Add an entry to start." */
    val isEmpty: Boolean = false,
    /** What **Add an entry** opens: spending, in No category. */
    val newEntry: NewEntryStart? = null,
)

/**
 * The ViewModel of Month. It follows the database, the shown month and
 * [now]: the sections are put in order again at each reading of the
 * clock, so when the phone's language changes, which starts the screen
 * again, the order follows it ([BudgetNow.check]). **Previous month**,
 * **Next month** and **This month** move [shownMonth], which Entries
 * shares. A tap on a row opens the [CategoryViewModel]; **New category**
 * the [CategoryDialogViewModel]; **Add an entry** the
 * [EntryFormViewModel] with [newEntry].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MonthViewModel(
    repository: BudgetRepository,
    private val shownMonth: ShownMonth,
    now: BudgetNow,
    work: CoroutineContext = EmptyCoroutineContext,
    locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /** What the screen shows. */
    val state: StateFlow<MonthScreen> = shownMonth.bar.flatMapLatest { bar ->
        combine(repository.month(bar.month), now.reading) { read, _ ->
            val records = read.getOrElse { return@combine MonthScreen(loaded = true, failed = true, bar = bar) }
            MonthScreen(
                loaded = true,
                bar = bar,
                cards = BudgetSummaries.cards(records),
                sections = BudgetSummaries.sections(records, locale()),
                isEmpty = records.categories.isEmpty() && records.entries.isEmpty(),
                newEntry = NewEntryStart(Kind.SPENDING, NO_CATEGORY, newEntryMonth(bar), records.currency),
            )
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, MonthScreen(loaded = false, bar = shownMonth.current))

    /** What **Add an entry** opens, once the month was read: a tap can come before that. Null if it cannot be read. */
    suspend fun newEntry(): NewEntryStart? = state.first { it.loaded }.newEntry

    /** **Previous month**. */
    fun previousMonth() = shownMonth.previous()

    /** **Next month**. */
    fun nextMonth() = shownMonth.next()

    /** **This month**. */
    fun thisMonth() = shownMonth.thisMonth()
}

/** What Entries shows (docs/apps/budget/spec.md, "Entries"). */
data class EntriesScreen(
    /** False until the first read of the database is in. */
    val loaded: Boolean,
    /** True while the database cannot be read: "Could not open your budget." It is read again until that works, and at once by a move. */
    val failed: Boolean = false,
    /** The month bar, as on [MonthScreen.bar]. */
    val bar: MonthBar,
    /** The entries of the shown month by day, the latest day first. With none: "No entries in December 2026." */
    val days: List<EntryDay> = emptyList(),
    /** This year: a day heading has its year when it is another. */
    val thisYear: Int = 0,
    /** What **Add an entry** opens, as on Month. */
    val newEntry: NewEntryStart? = null,
)

/**
 * The ViewModel of Entries. It follows the database, the shown month and
 * [now], as [MonthViewModel] does, and moves the same [shownMonth]. A tap
 * on a row opens the [EntryFormViewModel] on that entry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EntriesViewModel(
    repository: BudgetRepository,
    private val shownMonth: ShownMonth,
    now: BudgetNow,
    work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    /** What the screen shows. */
    val state: StateFlow<EntriesScreen> = shownMonth.bar.flatMapLatest { bar ->
        combine(repository.month(bar.month), now.reading) { read, reading ->
            val records = read.getOrElse { return@combine EntriesScreen(loaded = true, failed = true, bar = bar) }
            EntriesScreen(
                loaded = true,
                bar = bar,
                days = BudgetSummaries.days(records.entries, records.categories),
                thisYear = reading.today.year,
                newEntry = NewEntryStart(Kind.SPENDING, NO_CATEGORY, newEntryMonth(bar), records.currency),
            )
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, EntriesScreen(loaded = false, bar = shownMonth.current))

    /** What **Add an entry** opens, once the month was read: a tap can come before that. Null if it cannot be read. */
    suspend fun newEntry(): NewEntryStart? = state.first { it.loaded }.newEntry

    /** **Previous month**. */
    fun previousMonth() = shownMonth.previous()

    /** **Next month**. */
    fun nextMonth() = shownMonth.next()

    /** **This month**. */
    fun thisMonth() = shownMonth.thisMonth()
}
