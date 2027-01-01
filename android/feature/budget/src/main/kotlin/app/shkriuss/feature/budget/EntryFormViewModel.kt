package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.AmountText
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.TypedAmount
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What an edited entry's form opened with: the values a Save compares with (docs/apps/budget/spec.md, "The entry form", rule 5). */
data class FormValues(
    /** The kind. */
    val kind: Kind,
    /** The amount and its currency. */
    val money: Money,
    /** The category the form showed: the entry's, or [NO_CATEGORY] when it shows under No category. */
    val categoryId: String,
    /** The day. */
    val day: LocalDate,
    /** The note. */
    val note: String,
)

/**
 * The entry form, "New entry" ([entryId] null) or "Edit entry"
 * (docs/apps/budget/spec.md, "The entry form"). It keeps what the user
 * typed while the phone is turned.
 */
data class EntryForm(
    /** The entry being edited, or null for a new one. */
    val entryId: String?,
    /** **Spending** or **Income**. */
    val kind: Kind,
    /** The field **Amount**, as typed. */
    val amount: String,
    /** The currency: "Georgian lari (GEL)". */
    val currency: String,
    /** The category chosen, or [NO_CATEGORY]. */
    val categoryId: String,
    /** The date. */
    val day: LocalDate,
    /** The field **Note**, as typed. */
    val note: String,
    /** After a Save with a wrong amount: the words under the field, in [currency]. */
    val amountProblem: AmountProblem? = null,
    /** Counts the Saves refused for a wrong amount. At each one the screen scrolls to the amount, which may be out of sight. */
    val amountRefusals: Int = 0,
    /** After a Save with a note that is too long: "A note has at most 100 characters." */
    val noteProblem: TextProblem? = null,
    /** After a Save of a new entry while 100,000 are kept: "Budget keeps 100,000 entries. Delete some to add more." */
    val limitError: Boolean = false,
    /**
     * After a Save that the database refused: "Could not save the entry.
     * Try again.", above the form's buttons. Nothing was written. It stays
     * until the next Save.
     */
    val saveFailed: Boolean = false,
    /** True while Save writes. Another Save does nothing then, and the form takes no change. */
    val saving: Boolean = false,
    /** True while the question "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** What an edited entry's form opened with. Null for a new entry. */
    val opened: FormValues? = null,
    /** What the fields showed when the form opened. */
    val first: FirstFields,
) {
    /** True for "Edit entry", which also offers **Delete** and **Add again**. */
    val isEdit: Boolean
        get() = entryId != null

    /** True after a Save that wrote nothing though every field was right. The form says why above its buttons. */
    val saveRefused: Boolean
        get() = limitError || saveFailed

    /** True while the buttons and the fields of the form count. */
    internal val takesPresses: Boolean
        get() = !saving && !asksDiscard
}

/** What the fields of a form showed when it opened, also those of a new entry: what is still the same is no change. */
data class FirstFields(
    /** The kind. */
    val kind: Kind,
    /** The amount, as typed. Empty for a new entry, but not after **Add again**. */
    val amount: String,
    /** The currency. */
    val currency: String,
    /** The category, or [NO_CATEGORY]. */
    val categoryId: String,
    /** The date. */
    val day: LocalDate,
    /** The note. */
    val note: String,
)

/** What the form shows. */
data class EntryFormScreen(
    /** The form, while it is open. */
    val form: EntryForm? = null,
    /** True while the categories cannot be read: "Could not open your budget." The form keeps what was typed. */
    val failed: Boolean = false,
    /** The category the form shows, or null for No category: also for one that is deleted or of the other kind. */
    val category: Category? = null,
    /** The categories of the form's kind, for the category dialog after No category, in the order of Month. */
    val categories: List<Category> = emptyList(),
    /** True while **Add again** shows: an edited entry's form has no change. */
    val canAddAgain: Boolean = false,
    /**
     * Counts the forms opened. The screen starts each form afresh by it:
     * at its top, with the keyboard on the amount of a new entry.
     */
    val opening: Int = 0,
)

/**
 * The ViewModel of the entry form, a bottom sheet at every width, which
 * Month, Entries and a category open: a new entry from **Add an entry**,
 * an existing one from a tap on its row. It checks the form as the spec
 * says, writes through [repository], and shows its snackbars in
 * [snackbars].
 *
 * Save, **Delete** and **Add again** take one press at a time and close
 * the form after it. A save the database refuses changes nothing: the
 * form stays open with what was typed, and says so
 * ([EntryForm.saveFailed]), and opens again if its sheet was swiped away
 * while it wrote. A sheet swiped away from a form with a change asks
 * before the form closes ([dismissSheet]). A form open on an entry that is
 * deleted elsewhere closes. [marks] are the phone's decimal marks, read at
 * each use; the order of the categories is that of [locale] at each reading
 * of [now].
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class EntryFormViewModel(
    private val repository: BudgetRepository,
    private val snackbars: BudgetSnackbars,
    private val now: BudgetNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val marks: () -> DecimalMarks = { DecimalMarks.of(Locale.getDefault()) },
    private val locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /**
     * Drawn at random. What Android keeps of the dialogs of the form belongs to
     * this ID, and after Android stopped the app a new ViewModel has another
     * one. The ViewModel itself can't take its place: on some phones its hash
     * can be the same number again.
     */
    val id: UUID = UUID.randomUUID()

    private val form = MutableStateFlow<EntryForm?>(null)
    private val opened = MutableStateFlow(0)

    /**
     * What the form shows. A read of the categories that fails shows as
     * [EntryFormScreen.failed] until one that is tried again works.
     * Meanwhile the form keeps what was typed, and Cancel still closes it.
     */
    val state: StateFlow<EntryFormScreen> = combine(
        form,
        repository.formRecords(),
        now.reading,
        opened,
    ) { open, read, _, opening ->
        val categories = read.getOrNull()?.categories.orEmpty()
        EntryFormScreen(
            form = open,
            failed = read.isFailure,
            category = open?.let { categories.firstOrNull { category -> category.id == it.categoryId && category.kind == it.kind } },
            categories = open?.let { categories.filter { category -> category.kind == it.kind }.sortedWith(BudgetSummaries.categoryOrder(locale())) }
                .orEmpty(),
            canAddAgain = open != null && open.isEdit && !hasChange(open),
            opening = opening,
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, EntryFormScreen())

    init {
        // An entry deleted anywhere closes a form open on it. A read that fails closes nothing, and the next one that works counts.
        viewModelScope.launch(work) {
            form.map { it?.entryId }.distinctUntilChanged().collectLatest { id ->
                if (id != null) repository.entry(id).ignoreReadFailure().filter { it == null }.collect { closeIfOpenOn(id) }
            }
        }
    }

    /**
     * **Add an entry**: a new entry as [start] says, with an empty amount
     * and note. The clock is read at the press, as for **Add again**, so a
     * change of the date or the time zone since the last reading counts:
     * today in this month, or the 1st of the shown month in any other.
     */
    fun openNew(start: NewEntryStart) {
        val reading = now.check()
        val day = reading.newEntryDay(start.month ?: reading.thisMonth)
        open(FirstFields(start.kind, amount = "", start.currency, start.categoryId, day, note = ""))
    }

    /**
     * **Add an entry** on a screen that may still read its month, as right
     * after a start: the form opens once [start] knows what it starts
     * with. If the month cannot be read, [start] gives null, and nothing
     * opens. Nor does it over a form that opened meanwhile.
     */
    fun openNewOnceRead(start: suspend () -> NewEntryStart?) {
        viewModelScope.launch(work) {
            val known = start() ?: return@launch
            if (form.value == null) openNew(known)
        }
    }

    /**
     * A tap on [row]: the form of its entry. The amount shows as it is
     * typed, in the phone's decimal mark; the category is the one the row
     * shows, No category for one that is deleted or of the other kind.
     */
    fun openEdit(row: EntryRow) {
        val entry = row.entry
        val values = FormValues(entry.kind, entry.money, row.category?.id ?: NO_CATEGORY, entry.day, entry.note)
        open(fieldsOf(values, values.day), entry.id, values)
    }

    /** The user chose [kind]. Choosing the other kind sets the category to No category, since the category is of the old kind. */
    fun onKindChange(kind: Kind) = change { open -> if (open.kind == kind) open else open.copy(kind = kind, categoryId = NO_CATEGORY) }

    /** The user typed in **Amount**. A shown problem of the amount follows what is typed. */
    fun onAmountChange(text: String) = change { open ->
        open.copy(amount = text, amountProblem = open.amountProblem?.let { problemOf(text, open.currency) })
    }

    /** The user chose [currency] in the currency dialog. A shown problem of the amount follows it. */
    fun onCurrencyChange(currency: String) = change { open ->
        if (!Currencies.isCode(currency)) return@change open
        open.copy(currency = currency, amountProblem = open.amountProblem?.let { problemOf(open.amount, currency) })
    }

    /** The user chose [categoryId] in the category dialog: [NO_CATEGORY] or a category of the entry's kind. */
    fun onCategoryChange(categoryId: String) = change { open -> open.copy(categoryId = categoryId) }

    /** **New category** in the category dialog saved [category]: the form chooses it, if it is still of the form's kind. */
    fun onCategoryAdded(category: Category) = change { open -> if (category.kind == open.kind) open.copy(categoryId = category.id) else open }

    /** The user picked [day] in `ShkDatePicker`, from 1 Jan 1970 to 31 Dec 2100. */
    fun onDayChange(day: LocalDate) = change { open -> open.copy(day = day.coerceIn(Days.FIRST, Days.LAST)) }

    /** The user typed in **Note**. It has one line. A shown problem of the note follows what is typed. */
    fun onNoteChange(text: String) = change { open ->
        val note = TextRules.NOTE.oneLine(text)
        open.copy(note = note, noteProblem = open.noteProblem?.let { TextRules.NOTE.problemOf(note) })
    }

    /**
     * **Save**. A wrong field shows its words and nothing is written. With
     * no change it closes and writes nothing. Otherwise it writes only
     * what changed and closes; a new entry shows "Entry added". A new
     * entry while 100,000 are kept is refused: the form stays, with its
     * words. A write the database refuses keeps the form open with what
     * was typed.
     */
    fun save() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val read = amountOf(open.amount, open.currency)
        val amountProblem = (read as? TypedAmount.Refused)?.problem
        val checked = open.copy(
            amountProblem = amountProblem,
            amountRefusals = if (amountProblem != null) open.amountRefusals + 1 else open.amountRefusals,
            noteProblem = TextRules.NOTE.problemOf(open.note),
            limitError = false,
            saveFailed = false,
        )
        if (read !is TypedAmount.Amount || checked.noteProblem != null) {
            form.value = checked
            return
        }
        val money = Money(read.minor, open.currency)
        val note = TextRules.NOTE.clean(open.note)
        val values = open.opened
        val edit = values?.let { editOf(open, money, note, it) }
        if (open.entryId != null && edit == EntryEdit()) {
            form.value = null
            return
        }
        val writing = checked.copy(saving = true)
        form.value = writing
        val opening = opened.value
        viewModelScope.launch(work) {
            try {
                if (open.entryId == null) {
                    val added = repository.addEntry(NewEntry(open.kind, money, open.categoryId, open.day, note))
                    if (added == null) {
                        stayOpen(writing, opening, checked.copy(limitError = true))
                        return@launch
                    }
                    // Also when its sheet was swiped away while it wrote: the entry is added.
                    form.compareAndSet(writing, null)
                    snackbars.show(BudgetMessage.EntryAdded)
                } else {
                    // Also when the entry was deleted in that moment: then nothing was written.
                    repository.changeEntry(open.entryId, checkNotNull(edit))
                    form.compareAndSet(writing, null)
                }
            } catch (_: SQLException) {
                // Nothing changed. Only the form that was saved stays open, with what was typed, and says so.
                stayOpen(writing, opening, checked.copy(saveFailed = true))
            }
        }
    }

    /**
     * The save of [writing] wrote nothing: its form stays open as
     * [refused], with what was typed and its words. If [dismissSheet]
     * closed it while it wrote, it opens again, unless another form opened
     * since [opening].
     */
    private fun stayOpen(writing: EntryForm, opening: Int, refused: EntryForm) {
        if (form.compareAndSet(writing, refused)) return
        if (opened.value == opening && form.compareAndSet(null, refused)) opened.update { it + 1 }
    }

    /**
     * **Delete** in "Edit entry": the form closes at once, so a second
     * press does nothing, the entry is marked deleted, and the snackbar
     * "Entry deleted" offers Undo. While Save writes it does nothing. A
     * write the database refuses changes nothing, and the snackbar says so.
     * A pressed delete is written also when the screen goes while it waits
     * for its turn.
     */
    fun delete() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val id = open.entryId ?: return
        form.value = null
        // Read where the press arrives: a leave while the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        viewModelScope.launch(work) {
            withContext(NonCancellable) {
                try {
                    snackbars.offer(pressed, deleting = id) { repository.deleteEntry(id)?.let(BudgetMessage::EntryDeleted) }
                } catch (_: SQLException) {
                    snackbars.show(BudgetMessage.CouldNotChange)
                }
            }
        }
    }

    /**
     * **Add again**, while an edited entry's form has no change: the form
     * closes, and a new one opens with the entry as it is stored, the same
     * kind, amount, currency, category and note, and today's date. Nothing
     * is written until its Save. If the entry is gone, nothing opens. If
     * the database cannot be read, the new form starts from what this one
     * opened with.
     */
    fun addAgain() {
        val open = form.value ?: return
        val id = open.entryId ?: return
        val values = open.opened ?: return
        if (!open.takesPresses || hasChange(open)) return
        form.value = null
        viewModelScope.launch(work) {
            val stored = try {
                val entry = repository.findEntry(id) ?: return@launch
                val category = repository.findCategory(entry.categoryId)?.takeIf { it.kind == entry.kind }
                FormValues(entry.kind, entry.money, category?.id ?: NO_CATEGORY, entry.day, entry.note)
            } catch (_: SQLException) {
                values
            }
            // Only if no other form opened meanwhile.
            if (form.value != null) return@launch
            open(fieldsOf(stored, now.check().today))
        }
    }

    /** **Cancel**: the form closes and nothing is written. While Save writes it does nothing: the form closes when the write ends. */
    fun cancel() = form.update { open -> open?.takeUnless { it.takesPresses } }

    /**
     * The sheet of the form was swiped away, or closed with Back or by a
     * tap above it. A form with a change, or one whose last Save was
     * refused ([EntryForm.saveRefused]), stays, without its sheet, and
     * "Discard your changes?" asks. Any other form closes.
     *
     * While Save writes, the form closes at once: that save goes on, and a
     * new entry it adds still shows "Entry added". If the database refuses
     * it, or 100,000 entries are kept, the form opens again with what was
     * typed and says so, unless another form opened meanwhile. A save that
     * is refused while the sheet still slides down finds the form here
     * with its words, so it asks.
     */
    fun dismissSheet() = form.update { open -> open?.takeIf { !it.saving && (it.saveRefused || hasChange(it)) }?.copy(asksDiscard = true) }

    /** **Discard** in "Discard your changes?": the form closes and nothing is written. */
    fun discard() = form.update { open -> open?.takeUnless { it.asksDiscard } }

    /** **Keep editing** in "Discard your changes?", or Back from it: the sheet comes back with all that was typed. */
    fun keepEditing() = form.update { it?.copy(asksDiscard = false) }

    /** Opens the form of a new entry, or of the entry [id], which opened with [values], on [first]. */
    private fun open(first: FirstFields, id: String? = null, values: FormValues? = null) {
        form.value = EntryForm(
            entryId = id,
            kind = first.kind,
            amount = first.amount,
            currency = first.currency,
            categoryId = first.categoryId,
            day = first.day,
            note = first.note,
            opened = values,
            first = first,
        )
        opened.update { it + 1 }
    }

    /** What the fields show for [values], dated [day]: the amount as it is typed, in the phone's decimal mark. */
    private fun fieldsOf(values: FormValues, day: LocalDate) = FirstFields(
        kind = values.kind,
        amount = AmountText.of(values.money.minor, values.money.currency, marks()),
        currency = values.money.currency,
        categoryId = values.categoryId,
        day = day,
        note = values.note,
    )

    /**
     * True if the form [open] holds something else than it opened with, as
     * the user sees it and Save would write it: "12.5" is no change of
     * "12.50", nor is a space at the end of the note.
     */
    private fun hasChange(open: EntryForm): Boolean {
        val first = open.first
        return open.kind != first.kind ||
            open.currency != first.currency ||
            open.categoryId != first.categoryId ||
            open.day != first.day ||
            TextRules.NOTE.clean(open.note) != TextRules.NOTE.clean(first.note) ||
            !isSameAmount(open.amount, first.amount, open.currency)
    }

    /** True if [text] and [other] are typed alike, or are the same amount in [currency]. One that Save would refuse is like no other. */
    private fun isSameAmount(text: String, other: String, currency: String): Boolean =
        text == other || amountOf(text, currency).let { it is TypedAmount.Amount && it == amountOf(other, currency) }

    /** What the typed amount [text] is in [currency], or why Save refuses it. */
    private fun amountOf(text: String, currency: String): TypedAmount = AmountText.read(text, currency, marks(), BudgetLimits.MOST_AMOUNT_MINOR)

    /** The entry [id] is deleted. A form open on it closes and writes nothing. One that is saving ends by its write. */
    private fun closeIfOpenOn(id: String) {
        val open = form.value ?: return
        if (open.entryId == id && !open.saving) form.compareAndSet(open, null)
    }

    private fun problemOf(text: String, currency: String): AmountProblem? = (amountOf(text, currency) as? TypedAmount.Refused)?.problem

    /** Changes the open form by [edit]. While Save writes or "Discard your changes?" shows, the form takes no change. */
    private fun change(edit: (EntryForm) -> EntryForm) {
        form.value = form.value?.let { open -> if (open.takesPresses) edit(open) else open }
    }

    private companion object {
        /**
         * What a Save of [open] changes, against what it opened with,
         * [values] (rule 5): the amount with its currency, if either
         * differs; the kind with its category, if either differs; the date
         * and the note each on its own.
         */
        fun editOf(open: EntryForm, money: Money, note: String, values: FormValues): EntryEdit = EntryEdit(
            money = money.takeIf { it != values.money },
            kindAndCategory = (open.kind to open.categoryId).takeIf { it != (values.kind to values.categoryId) },
            day = open.day.takeIf { it != values.day },
            note = note.takeIf { it != values.note },
        )
    }
}
