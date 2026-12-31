package app.shkriuss.feature.trades

import android.database.SQLException
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.data.ignoreReadFailure
import app.shkriuss.core.money.AmountProblem
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** The words under the fields of a form (docs/apps/trades/spec.md, "Rules of the three forms", rules 1 to 5). Null or false: the field is right, or not in this form. */
data class FormProblems(
    /** Under **Asset**. */
    val asset: TextProblem? = null,
    /** Under **Reason**. */
    val reason: TextProblem? = null,
    /** Under **Lesson**. */
    val lesson: TextProblem? = null,
    /** Under **Quantity**. */
    val quantity: NumberProblem? = null,
    /** Under **Price**. */
    val price: NumberProblem? = null,
    /** Under **Fee**. Never that it is empty or zero: that is no fee. */
    val fee: AmountProblem? = null,
    /** Under **Time**: "That time has not come yet." */
    val time: Boolean = false,
) {
    /** True if a field is wrong, so that Save does nothing. */
    val any: Boolean
        get() = this != NONE

    /** The words that show already, as the fields are [now]: they change or go while the user types. New ones wait for the next Save. */
    internal fun following(now: FormProblems): FormProblems = FormProblems(
        asset = now.asset.takeIf { asset != null },
        reason = now.reason.takeIf { reason != null },
        lesson = now.lesson.takeIf { lesson != null },
        quantity = now.quantity.takeIf { quantity != null },
        price = now.price.takeIf { price != null },
        fee = now.fee.takeIf { fee != null },
        time = now.time && time,
    )

    internal companion object {
        /** No words. */
        val NONE: FormProblems = FormProblems()
    }
}

/**
 * One of the three forms while it is open (docs/apps/trades/spec.md, "Rules
 * of the three forms"). [T] is what it saves to, and [F] its fields as
 * they are typed.
 */
data class OpenForm<T, F>(
    /** What it saves to. */
    val target: T,
    /** The fields as the form showed them first. */
    val first: F,
    /** The fields now. */
    val fields: F,
    /** The words under the fields, once a Save was refused. */
    val problems: FormProblems = FormProblems.NONE,
    /** Counts the Saves that a wrong field refused. At each one the screen goes to the first wrong field. */
    val refusals: Int = 0,
    /** True after a Save that the database refused, until the next: "Could not save the trade. Try again." */
    val notSaved: Boolean = false,
    /** True while the question "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** True while Save writes. The form then takes no other press and no change. */
    val saving: Boolean = false,
    /** Counts the forms that this ViewModel opened. */
    internal val opening: Long = 0,
    /** The `id` of the record that a running Save makes, or null. */
    internal val makes: String? = null,
) {
    /** True if Back, a swipe down or a tap outside asks before it closes the form. */
    val isChanged: Boolean
        get() = fields != first

    internal val takesPresses: Boolean
        get() = !saving && !asksDiscard
}

/** The trade that an open form belongs to, as it was read last for the form that is the [opening]th. */
internal data class TradeOfForm(val opening: Long, val trade: Trade?) {
    /** The trade, or null if it is deleted or was read for an earlier form than [open]. */
    fun tradeOf(open: OpenForm<*, *>): Trade? = trade.takeIf { opening == open.opening }
}

/**
 * What the ViewModels of the three forms share: how a form opens, takes
 * changes, saves and closes (docs/apps/trades/spec.md, "Rules of the three
 * forms", "A press twice or late" and "On this phone only").
 *
 * - **Save** takes one press at a time. A wrong field shows its words and
 *   nothing is written. A Save that wrote, or found its record deleted,
 *   closes the form. One that the database refused leaves it open.
 * - A form closes when its trade, or its buy or sell, is deleted elsewhere
 *   ([isGone]). While Save writes, the answer of the write decides.
 * - Android keeps the open form in [saved], under [name], so that it comes
 *   back after a stop. A form whose Save made its record before the stop
 *   does not: a second Save would add the record twice. If only the screen
 *   was stopped and that Save still writes, the form waits for its end.
 *
 * The writes run in [writes], which lives as long as the app, so that a
 * press counts also when the screen goes at once. Reads run on [work].
 */
abstract class FormViewModel<T, F> internal constructor(
    private val name: String,
    internal val repository: TradesRepository,
    internal val snackbars: TradesSnackbars,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    internal val work: CoroutineContext,
) : ViewModel() {
    internal val form = MutableStateFlow<OpenForm<T, F>?>(null)
    private var openings = 0L
    private var reading: Job? = null

    /** The `id` of the trade that the form belongs to, or null for a new trade. */
    internal abstract fun tradeIdOf(target: T): String?

    /** True if the form on [target] has nothing left to save to in [trade], its trade now. */
    internal abstract fun isGone(target: T, trade: Trade?): Boolean

    /** What is wrong in [open]. */
    internal abstract fun problemsOf(open: OpenForm<T, F>): FormProblems

    /** The `id` that a Save of [target] gives the record it makes, or null if it makes none. */
    internal abstract fun newId(target: T): String?

    /** The write that a Save of [open] does, as its fields are now, or null if one is wrong. It gets the `id` from [newId], and gives the snackbar that follows, or null. */
    internal abstract fun writeOf(open: OpenForm<T, F>): (suspend (makes: String?) -> TradesMessage?)?

    /** What Android keeps of [open], but for [OpenForm.makes]. */
    internal abstract fun kept(open: OpenForm<T, F>): Bundle

    /** The form that [kept] gave, or null if it cannot be read. */
    internal abstract fun formOf(kept: Bundle): OpenForm<T, F>?

    /** The trade that the open form belongs to, read again for each form and after each write. A read that fails changes nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val tradeOfForm: StateFlow<TradeOfForm?> = form
        .map { open -> open?.let { it.opening to tradeIdOf(it.target) } }
        .distinctUntilChanged()
        .flatMapLatest { opened -> opened?.let { (opening, id) -> id?.let { tradesOf(opening, it) } } ?: emptyFlow() }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    private fun tradesOf(opening: Long, id: String): Flow<TradeOfForm> =
        repository.trade(id).ignoreReadFailure().map { TradeOfForm(opening, it) }

    /** Brings back the form that Android kept, then keeps each one in its place, and closes a form whose record is gone. Each ViewModel calls it last in its `init`. */
    internal fun begin() {
        val kept = saved.get<Bundle>(name)
        val back = kept?.let(::formOf)?.copy(opening = ++openings, makes = kept.getString(MAKES))
        if (back != null && back.makes == null) form.value = back
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            if (back?.makes != null) bringBackUnlessMade(back, back.makes)
            form.collect(::keep)
        }
        viewModelScope.launch(work) {
            combine(form, tradeOfForm) { open, read -> open to read }.collect { (open, read) ->
                if (open != null && !open.saving && read?.opening == open.opening && isGone(open.target, read.trade)) form.compareAndSet(open, null)
            }
        }
    }

    private suspend fun bringBackUnlessMade(back: OpenForm<T, F>, id: String) {
        while (true) {
            try {
                if (!withContext(work) { repository.isStored(id) }) form.compareAndSet(null, back.copy(makes = null))
                return
            } catch (_: SQLException) {
                // Until it is known, the form stays as Android kept it.
                delay(TRY_AGAIN_MILLIS)
            }
        }
    }

    /**
     * Keeps [open], or null once the form is closed. Null is written and
     * not taken out: AndroidX passes over a [saved] with nothing in it, and
     * then keeps what it held when the screen was made again last, as at a
     * turn of the phone. The closed form would come back with it.
     */
    private fun keep(open: OpenForm<T, F>?) {
        saved[name] = open?.let { kept(it).apply { putString(MAKES, it.makes) } }
    }

    /** True while the form is open, and from the press that opens it. */
    internal val isTaken: Boolean
        get() = form.value != null || reading?.isActive == true

    /** Opens the form that [read] gives, unless one is open or being read already. With null none opens. If the database cannot be read, a snackbar says so. */
    internal fun openWith(read: suspend () -> OpenForm<T, F>?) {
        if (isTaken) return
        val opening = ++openings
        reading = viewModelScope.launch(work) {
            try {
                read()?.let { form.compareAndSet(null, it.copy(opening = opening)) }
            } catch (_: SQLException) {
                snackbars.show(TradesMessage.NotChanged)
            }
        }
    }

    /** Changes the fields of the open form. The words that show follow. */
    internal fun change(edit: (F) -> F) = form.update { open ->
        if (open == null || !open.takesPresses) return@update open
        val changed = open.copy(fields = edit(open.fields))
        if (open.problems.any) changed.copy(problems = open.problems.following(problemsOf(changed))) else changed
    }

    /** **Save**. */
    fun save() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val problems = problemsOf(open)
        val write = if (problems.any) null else writeOf(open)
        if (write == null) {
            form.compareAndSet(open, open.copy(problems = problems, refusals = open.refusals + 1, notSaved = false))
            return
        }
        val saving = open.copy(problems = problems, notSaved = false, saving = true, makes = newId(open.target))
        if (!form.compareAndSet(open, saving)) return
        writes.launch(work) {
            form.value = try {
                write(saving.makes)?.let(snackbars::show)
                null
            } catch (_: SQLException) {
                saving.copy(saving = false, makes = null, notSaved = true)
            }
        }
    }

    /** **Cancel**: the form closes and nothing is written. */
    fun cancel() = close { it.takesPresses }

    /** Back, a swipe down or a tap outside: as [cancel], but a form with a change asks first. */
    fun dismiss() = form.update { open ->
        when {
            open == null || !open.takesPresses -> open
            open.isChanged -> open.copy(asksDiscard = true)
            else -> null
        }
    }

    /** **Discard** in the question. */
    fun discard() = close { it.asksDiscard }

    /** **Keep editing** in the question, or Back from it. */
    fun keepEditing() = form.update { it?.copy(asksDiscard = false) }

    private fun close(condition: (OpenForm<T, F>) -> Boolean) = form.update { open -> open?.takeUnless(condition) }

    private companion object {
        /** Where [OpenForm.makes] is kept. */
        const val MAKES = "makes"
    }
}
