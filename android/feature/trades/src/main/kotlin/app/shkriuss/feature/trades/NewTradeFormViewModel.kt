package app.shkriuss.feature.trades

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/** The fields of the form "New trade", as the user left them. */
data class NewTradeFields(
    /** **Asset**, as typed. */
    val asset: String,
    /** **Currency**: a code of the table. */
    val currency: String,
    /** The fields of the first buy or sell. */
    val fill: FillFields,
    /** **Reason**, as typed. */
    val reason: String,
)

/** What the form "New trade" shows. */
data class NewTradeFormScreen(
    /** The form, or null while it is not open. */
    val form: OpenForm<Unit, NewTradeFields>? = null,
    /** The line "Value 1,000.00 USD", or null. */
    val value: Money? = null,
    /** The last day of the date picker. */
    val today: LocalDate,
)

/**
 * The ViewModel of the form "New trade" (docs/apps/trades/spec.md, "The new
 * trade form"). Save stores the trade and its first buy or sell together.
 * [FormViewModel] says how it saves and closes.
 */
class NewTradeFormViewModel(
    repository: TradesRepository,
    snackbars: TradesSnackbars,
    private val now: TradesNow,
    saved: SavedStateHandle,
    writes: CoroutineScope,
    work: CoroutineContext,
    private val marks: () -> DecimalMarks = { DecimalMarks.of(Locale.getDefault()) },
) : FormViewModel<Unit, NewTradeFields>("newTradeForm", repository, snackbars, saved, writes, work) {
    /** What the form shows. It follows [form] on the main thread, so that a field never shows an older text than the one typed. */
    val state: StateFlow<NewTradeFormScreen> = combine(form, now.reading) { open, clock ->
        NewTradeFormScreen(open, open?.let { readingOf(it).value(it.fields.fill) }, clock.today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NewTradeFormScreen(today = now.reading.value.today))

    init {
        begin()
    }

    /** **New trade**: it starts in the settings currency, on **Buy**, now. With too many shown, a snackbar says so instead. */
    fun open() = openWith {
        repository.counts().refusalOfATrade?.let { refusal ->
            snackbars.show(refusal)
            return@openWith null
        }
        val first = NewTradeFields(asset = "", repository.findCurrency(), FillFields.empty(Side.BUY, now.check()), reason = "")
        OpenForm(Unit, first, first)
    }

    /** The user typed in **Asset**. */
    fun onAssetChange(text: String) = change { it.copy(asset = TradeText.ASSET.inField(text)) }

    /** The currency dialog chose [currency]. What was typed stays, also a fee that is none in it: Save then says so. */
    fun onCurrencyChange(currency: String) = change { if (Currencies.isCode(currency)) it.copy(currency = currency) else it }

    /** The user typed in **Reason**. */
    fun onReasonChange(text: String) = change { it.copy(reason = TradeText.REASON.inField(text)) }

    /** The chip **Buy** or **Sell**. A trade that starts with a sell is short. */
    fun onSideChange(side: Side) = changeFill { it.copy(side = side) }

    /** The user typed in **Quantity**. */
    fun onQuantityChange(text: String) = changeFill { it.copy(quantity = text) }

    /** The user typed in **Price**. */
    fun onPriceChange(text: String) = changeFill { it.copy(price = text) }

    /** The user typed in **Fee**. */
    fun onFeeChange(text: String) = changeFill { it.copy(fee = text) }

    /** The user picked a **Date**. */
    fun onDateChange(day: LocalDate) = changeFill { it.on(day) }

    /** The user picked a **Time**. */
    fun onTimeChange(time: LocalTime) = changeFill { it.at(time) }

    /** True if the time picker refuses [time] on the form's day: "That time has not come yet." */
    fun hasNotCome(time: LocalTime): Boolean =
        form.value?.let { it.fields.fill.at(time).hasNotCome(it.first.fill, now.check()) } == true

    private fun changeFill(edit: (FillFields) -> FillFields) = change { it.copy(fill = edit(it.fill)) }

    override fun tradeIdOf(target: Unit): String? = null

    /** There is no record yet that could be deleted elsewhere. */
    override fun isGone(target: Unit, trade: Trade?): Boolean = false

    override fun problemsOf(open: OpenForm<Unit, NewTradeFields>): FormProblems =
        readingOf(open).problems(open.fields.fill, now.check()).copy(
            asset = TradeText.ASSET.problemOf(open.fields.asset),
            reason = TradeText.REASON.problemOf(open.fields.reason),
        )

    override fun newId(target: Unit): String = repository.newTradeId()

    private fun readingOf(open: OpenForm<Unit, NewTradeFields>) = FillReading(open.fields.currency, marks(), open.first.fill)

    override fun writeOf(open: OpenForm<Unit, NewTradeFields>): (suspend (makes: String?) -> TradesMessage?)? {
        val fields = open.fields
        val first = readingOf(open).content(fields.fill) ?: return null
        val trade = NewTrade(TradeText.ASSET.toStore(fields.asset), fields.currency, TradeText.REASON.toStore(fields.reason), first)
        return { makes ->
            repository.addTrade(checkNotNull(makes), trade)
            TradesMessage.TradeAdded
        }
    }

    override fun kept(open: OpenForm<Unit, NewTradeFields>): Bundle = Bundle().apply {
        putBundle(FIRST, open.first.toBundle())
        putBundle(FIELDS, open.fields.toBundle())
    }

    override fun formOf(kept: Bundle): OpenForm<Unit, NewTradeFields>? {
        val first = kept.getBundle(FIRST)?.toFields() ?: return null
        return OpenForm(Unit, first, fields = kept.getBundle(FIELDS)?.toFields() ?: return null)
    }

    private companion object {
        const val FIRST = "first"
        const val FIELDS = "fields"
        const val ASSET = "asset"
        const val CURRENCY = "currency"
        const val FILL = "fill"
        const val REASON = "reason"

        fun NewTradeFields.toBundle(): Bundle = Bundle().also {
            it.putString(ASSET, asset.start())
            it.putString(CURRENCY, currency)
            it.putBundle(FILL, fill.toBundle())
            it.putString(REASON, reason.start())
        }

        fun Bundle.toFields(): NewTradeFields? = NewTradeFields(
            asset = getString(ASSET) ?: return null,
            currency = getString(CURRENCY)?.takeIf(Currencies::isCode) ?: return null,
            fill = getBundle(FILL)?.toFillFields() ?: return null,
            reason = getString(REASON) ?: return null,
        )
    }
}
