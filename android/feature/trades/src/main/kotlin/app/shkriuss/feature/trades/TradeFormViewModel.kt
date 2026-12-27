package app.shkriuss.feature.trades

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.money.Currencies
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The fields of the form "Edit trade", as the user left them. */
data class TradeFields(
    /** **Asset**, as typed. */
    val asset: String,
    /** **Currency**: a code of the table. */
    val currency: String,
    /** **Reason**, as typed. */
    val reason: String,
    /** **Lesson**, as typed. */
    val lesson: String,
)

/** The form "Edit trade" while it is open. It saves to the trade whose `id` is its target. */
typealias TradeForm = OpenForm<String, TradeFields>

/**
 * The currencies that the trade of this form can take: those with as many
 * decimal places as its own, so that every stored fee keeps its meaning
 * (docs/apps/trades/spec.md, "The trade form").
 */
val TradeForm.currencies: Set<String>
    get() = Currencies.codes.filterTo(HashSet()) { Currencies.placesOf(it) == Currencies.placesOf(first.currency) }

/**
 * The ViewModel of the form "Edit trade", for the texts and the currency of
 * a trade (docs/apps/trades/spec.md, "The trade form"). [FormViewModel]
 * says how it saves and closes.
 */
class TradeFormViewModel(
    repository: TradesRepository,
    snackbars: TradesSnackbars,
    saved: SavedStateHandle,
    writes: CoroutineScope,
    work: CoroutineContext,
) : FormViewModel<String, TradeFields>("tradeForm", repository, snackbars, saved, writes, work) {
    /** The form, or null while it is not open. */
    val state: StateFlow<TradeForm?> = form.asStateFlow()

    init {
        begin()
    }

    /** **Edit**, or a tap on the reason or the lesson of the trade [id]. If it was deleted in that moment, nothing opens. */
    fun open(id: String) = openWith {
        repository.findTrade(id)?.let { trade ->
            val stored = TradeFields(trade.asset, trade.currency, trade.reason, trade.lesson)
            OpenForm(id, stored, stored)
        }
    }

    /** The user typed in **Asset**. */
    fun onAssetChange(text: String) = change { it.copy(asset = TradeText.ASSET.inField(text)) }

    /** The currency dialog chose [currency]. One that is not among [currencies] changes nothing. */
    fun onCurrencyChange(currency: String) {
        if (form.value?.currencies?.contains(currency) == true) change { it.copy(currency = currency) }
    }

    /** The user typed in **Reason**. */
    fun onReasonChange(text: String) = change { it.copy(reason = TradeText.REASON.inField(text)) }

    /** The user typed in **Lesson**. */
    fun onLessonChange(text: String) = change { it.copy(lesson = TradeText.LESSON.inField(text)) }

    override fun tradeIdOf(target: String): String = target

    override fun isGone(target: String, trade: Trade?): Boolean = trade == null

    override fun problemsOf(open: TradeForm): FormProblems = FormProblems(
        asset = TradeText.ASSET.problemOf(open.fields.asset),
        reason = TradeText.REASON.problemOf(open.fields.reason),
        lesson = TradeText.LESSON.problemOf(open.fields.lesson),
    )

    /** It changes a trade and makes none. */
    override fun newId(target: String): String? = null

    override fun writeOf(open: TradeForm): (suspend (makes: String?) -> TradesMessage?) {
        val edit = editOf(open.first, open.fields)
        return { TradesMessage.TradeWasDeleted.takeIf { repository.changeTrade(open.target, edit) == Written.TRADE_IS_GONE } }
    }

    override fun kept(open: TradeForm): Bundle = Bundle().apply {
        putString(TRADE, open.target)
        putBundle(FIRST, open.first.toBundle())
        putBundle(FIELDS, open.fields.toBundle())
    }

    override fun formOf(kept: Bundle): TradeForm? = OpenForm(
        target = kept.getString(TRADE) ?: return null,
        first = kept.getBundle(FIRST)?.toFields() ?: return null,
        fields = kept.getBundle(FIELDS)?.toFields() ?: return null,
    )

    private companion object {
        const val TRADE = "trade"
        const val FIRST = "first"
        const val FIELDS = "fields"
        const val ASSET = "asset"
        const val CURRENCY = "currency"
        const val REASON = "reason"
        const val LESSON = "lesson"

        /** What a Save changes: each value on its own, and only if it is not the one that the form opened with (rule 7). */
        fun editOf(first: TradeFields, fields: TradeFields): TradeEdit = TradeEdit(
            asset = TradeText.ASSET.toStore(fields.asset).takeIf { it != first.asset },
            currency = fields.currency.takeIf { it != first.currency },
            reason = TradeText.REASON.toStore(fields.reason).takeIf { it != first.reason },
            lesson = TradeText.LESSON.toStore(fields.lesson).takeIf { it != first.lesson },
        )

        fun TradeFields.toBundle(): Bundle = Bundle().also {
            it.putString(ASSET, asset.start())
            it.putString(CURRENCY, currency)
            it.putString(REASON, reason.start())
            it.putString(LESSON, lesson.start())
        }

        fun Bundle.toFields(): TradeFields? = TradeFields(
            asset = getString(ASSET) ?: return null,
            currency = getString(CURRENCY)?.takeIf(Currencies::isCode) ?: return null,
            reason = getString(REASON) ?: return null,
            lesson = getString(LESSON) ?: return null,
        )
    }
}
