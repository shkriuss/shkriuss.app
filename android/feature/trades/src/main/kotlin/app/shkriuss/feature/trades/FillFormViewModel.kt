package app.shkriuss.feature.trades

import android.database.SQLException
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the form for a buy or sell saves to. */
data class FillTarget(
    /** The `id` of the trade. */
    val tradeId: String,
    /** The currency of the trade when the form opened. */
    val currency: String,
    /** The `id` of the buy or sell, or null for a new one: "Add a buy or sell". */
    val fillId: String?,
    /** What it held when the form opened, or null for a new one. It says "Edit buy" or "Edit sell". */
    val stored: FillContent?,
)

/** What the form for a buy or sell shows. */
data class FillFormScreen(
    /** The form, or null while none is open. */
    val form: OpenForm<FillTarget, FillFields>? = null,
    /** The currency of the trade now, whose code stands after the price and the fee. */
    val currency: String = "",
    /** What is open without this buy or sell, in hundred-millionths: "Holds 10 now.", "Short 10 now." or "Nothing is open now." Null until the trade is read. */
    val held: BigInteger? = null,
    /** The line "Value 1,000.00 USD", or null. */
    val value: Money? = null,
    /** The last day of the date picker. */
    val today: LocalDate,
)

/**
 * The ViewModel of the form for a buy or sell of a trade that exists: "Add
 * a buy or sell", "Edit buy" and "Edit sell" (docs/apps/trades/spec.md,
 * "The form for a buy or sell"). [FormViewModel] says how it saves and
 * closes.
 */
class FillFormViewModel(
    repository: TradesRepository,
    snackbars: TradesSnackbars,
    private val now: TradesNow,
    saved: SavedStateHandle,
    private val writes: CoroutineScope,
    work: CoroutineContext,
    private val marks: () -> DecimalMarks = { DecimalMarks.of(Locale.getDefault()) },
) : FormViewModel<FillTarget, FillFields>("fillForm", repository, snackbars, saved, writes, work) {
    /** What the form shows. It follows [form] on the main thread, so that a field never shows an older text than the one typed. */
    val state: StateFlow<FillFormScreen> = combine(form, tradeOfForm, now.reading) { open, read, clock ->
        FillFormScreen(
            form = open,
            currency = open?.let { currencyOf(it, read) }.orEmpty(),
            held = open?.let { read?.tradeOf(it) }?.let { trade -> trade.sums.held - trade.fills.filter { it.id == open.target.fillId }.held() },
            value = open?.let { readingOf(it, read).value(it.fields) },
            today = clock.today,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, FillFormScreen(today = now.reading.value.today))

    init {
        begin()
    }

    /** **Add a buy or sell** in the trade [tradeId]. It starts on **Sell** if the trade holds some. With too many shown, a snackbar says so instead. */
    fun openNew(tradeId: String) = openWith {
        repository.counts().refusalOfAFill?.let { refusal ->
            snackbars.show(refusal)
            return@openWith null
        }
        repository.findTrade(tradeId)?.let { trade ->
            val side = if (trade.sums.held.signum() > 0) Side.SELL else Side.BUY
            val first = FillFields.empty(side, now.check())
            OpenForm(FillTarget(tradeId, trade.currency, fillId = null, stored = null), first, first)
        }
    }

    /** A tap on the buy or sell [fillId] of the trade [tradeId]. If it was deleted in that moment, nothing opens. */
    fun openEdit(tradeId: String, fillId: String) = openWith {
        repository.findTrade(tradeId)?.let { trade ->
            trade.fills.firstOrNull { it.id == fillId }?.content?.let { stored ->
                val first = FillFields.of(stored, trade.currency, marks())
                OpenForm(FillTarget(tradeId, trade.currency, fillId, stored), first, first)
            }
        }
    }

    /** The chip **Buy** or **Sell**. */
    fun onSideChange(side: Side) = change { it.copy(side = side) }

    /** The user typed in **Quantity**. */
    fun onQuantityChange(text: String) = change { it.copy(quantity = text) }

    /** The user typed in **Price**. */
    fun onPriceChange(text: String) = change { it.copy(price = text) }

    /** The user typed in **Fee**. */
    fun onFeeChange(text: String) = change { it.copy(fee = text) }

    /** The user picked a **Date**. */
    fun onDateChange(day: LocalDate) = change { it.on(day) }

    /** The user picked a **Time**. */
    fun onTimeChange(time: LocalTime) = change { it.at(time) }

    /** True if the time picker refuses [time] on the form's day: "That time has not come yet." */
    fun hasNotCome(time: LocalTime): Boolean = form.value?.let { it.fields.at(time).hasNotCome(it.first, now.check()) } == true

    /** **Delete**: the form closes at once, so a second press finds none, and the snackbar offers **Undo**. */
    fun delete() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val id = open.target.fillId ?: return
        if (!form.compareAndSet(open, null)) return
        // Read at the press: if Trades leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        writes.launch(work) {
            try {
                snackbars.offer(leaves, deleting = id) { repository.deleteFill(id)?.let(TradesMessage::Deleted) }
            } catch (_: SQLException) {
                snackbars.show(TradesMessage.NotChanged)
            }
        }
    }

    override fun tradeIdOf(target: FillTarget): String = target.tradeId

    override fun isGone(target: FillTarget, trade: Trade?): Boolean =
        trade == null || (target.fillId != null && trade.fills.none { it.id == target.fillId })

    override fun problemsOf(open: OpenForm<FillTarget, FillFields>): FormProblems =
        readingOf(open, tradeOfForm.value).problems(open.fields, now.check())

    override fun newId(target: FillTarget): String? = if (target.fillId == null) repository.newFillId() else null

    private fun readingOf(open: OpenForm<FillTarget, FillFields>, read: TradeOfForm?) =
        FillReading(currencyOf(open, read), marks(), open.first, open.target.stored)

    override fun writeOf(open: OpenForm<FillTarget, FillFields>): (suspend (makes: String?) -> TradesMessage?)? {
        val content = readingOf(open, tradeOfForm.value).content(open.fields) ?: return null
        val (tradeId, _, fillId, stored) = open.target
        return { makes ->
            val written = when {
                makes != null -> repository.addFill(makes, tradeId, content)
                fillId != null && stored != null -> repository.changeFill(fillId, stored.editTo(content))
                else -> error("A form adds a buy or sell or changes one")
            }
            when (written) {
                Written.WRITTEN, Written.NO_CHANGE -> null
                Written.TRADE_IS_GONE -> TradesMessage.TradeWasDeleted
                Written.FILL_IS_GONE -> TradesMessage.FillWasDeleted(stored?.dealing?.side ?: content.dealing.side)
            }
        }
    }

    override fun kept(open: OpenForm<FillTarget, FillFields>): Bundle = Bundle().apply {
        putString(TRADE, open.target.tradeId)
        putString(CURRENCY, open.target.currency)
        putString(FILL, open.target.fillId)
        putBundle(STORED, open.target.stored?.toBundle())
        putBundle(FIRST, open.first.toBundle())
        putBundle(FIELDS, open.fields.toBundle())
    }

    override fun formOf(kept: Bundle): OpenForm<FillTarget, FillFields>? = with(kept) {
        val target = FillTarget(
            tradeId = getString(TRADE) ?: return null,
            currency = getString(CURRENCY) ?: return null,
            fillId = getString(FILL),
            stored = getBundle(STORED)?.toFillContent(),
        )
        if ((target.fillId == null) != (target.stored == null)) return null
        OpenForm(target, first = getBundle(FIRST)?.toFillFields() ?: return null, fields = getBundle(FIELDS)?.toFillFields() ?: return null)
    }

    private companion object {
        const val TRADE = "trade"
        const val CURRENCY = "currency"
        const val FILL = "fill"
        const val STORED = "stored"
        const val FIRST = "first"
        const val FIELDS = "fields"

        /** The currency of the trade of [open], which sync can change while the form is open, or the first one until [read] is in. */
        fun currencyOf(open: OpenForm<FillTarget, FillFields>, read: TradeOfForm?): String = read?.tradeOf(open)?.currency ?: open.target.currency

        /** What a Save changes: only what differs from what the form opened with (rule 7). */
        fun FillContent.editTo(content: FillContent): FillEdit = FillEdit(
            dealing = content.dealing.takeIf { it != dealing },
            time = content.time.takeIf { it != time },
            feeMinor = content.feeMinor.takeIf { it != feeMinor },
        )
    }
}
