package app.shkriuss.feature.trades.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkSettingRow
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.money.CurrencyDialogContent
import app.shkriuss.feature.trades.CurrencyOpener
import app.shkriuss.feature.trades.NewTradeFields
import app.shkriuss.feature.trades.NewTradeFormScreen
import app.shkriuss.feature.trades.OpenForm
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradeForm
import app.shkriuss.feature.trades.TradeText
import app.shkriuss.feature.trades.currencies

/**
 * The three forms of Trades and the currency dialog, drawn once over
 * whatever shows (docs/apps/trades/spec.md, "The new trade form", "The
 * trade form" and "The form for a buy or sell"). At most one form is open,
 * and its sheet takes the snackbars of [place].
 */
@Composable
internal fun TradeForms(models: TradesModels, place: SnackbarPlace) {
    NewTradeSheet(models, place)
    TradeSheet(models, place)
    FillSheet(models, place)
    // After the forms, so that the dialog comes over the one that opened it.
    val tradeForm by models.tradeForm.state.collectAsState()
    val words = rememberFormWords()
    CurrencyDialogContent(models.currencyDialog, onlySomeLine = tradeForm?.let { words.onlyCurrencies(it.first.currency) })
}

/** The form "New trade": the asset, in which the keyboard opens, the currency, the first buy or sell, and the reason. */
@Composable
private fun NewTradeSheet(models: TradesModels, place: SnackbarPlace) {
    val model = models.newTradeForm
    val screen by model.state.collectAsState()
    FormSheet(screen, formOf = { it.form }, model, place, title = { stringResource(R.string.trades_new_trade) }) { shown, form ->
        NewTradeFormFields(shown, form, models, closing = screen.form == null)
    }
}

@Composable
private fun NewTradeFormFields(shown: NewTradeFormScreen, form: OpenForm<Unit, NewTradeFields>, models: TradesModels, closing: Boolean) {
    val model = models.newTradeForm
    val fields = form.fields
    val places = rememberFieldPlaces(form)
    val asset = remember { FocusRequester() }
    // Not when the form comes back with something in it, as after Keep editing: the keyboard would cover it again.
    LaunchedEffect(Unit) { if (!form.isChanged) asset.requestFocus() }
    AssetField(fields.asset, model::onAssetChange, form.problems.asset, Modifier.placeOf(FormField.ASSET, places).focusRequester(asset))
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkSettingRow(
        name = stringResource(R.string.trades_currency),
        value = rememberTradesFormat().currencyRow(fields.currency),
        onClick = {
            // The sheet of a form that closed still slides down: a choice would have nothing left to go to.
            if (model.isTaken) models.currencyDialog.open(CurrencyOpener.NEW_TRADE_FORM, form.first.currency, model::onCurrencyChange)
        },
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    FillFieldsPart(
        fields.fill,
        form.problems,
        FillSurroundings(fields.currency, held = null, shown.value, shown.today),
        model,
        places,
        closing,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    LongTextField(
        TradeText.REASON,
        stringResource(R.string.trades_reason),
        fields.reason,
        model::onReasonChange,
        form.problems.reason,
        Modifier.placeOf(FormField.REASON, places),
    )
    FormEnd(form, model, notSaved = stringResource(R.string.trades_trade_not_saved))
}

/** The form "Edit trade": the asset, the currency, the reason and the lesson. The keyboard does not open by itself. */
@Composable
private fun TradeSheet(models: TradesModels, place: SnackbarPlace) {
    val model = models.tradeForm
    val state by model.state.collectAsState()
    FormSheet(TradeFormScreen(state), formOf = { it.form }, model, place, title = { stringResource(R.string.trades_edit_trade) }) { _, form ->
        TradeFormFields(form, models)
    }
}

/** What the form "Edit trade" shows: the form alone. */
private data class TradeFormScreen(val form: TradeForm?)

@Composable
private fun TradeFormFields(form: TradeForm, models: TradesModels) {
    val model = models.tradeForm
    val fields = form.fields
    val places = rememberFieldPlaces(form)
    AssetField(fields.asset, model::onAssetChange, form.problems.asset, Modifier.placeOf(FormField.ASSET, places))
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkSettingRow(
        name = stringResource(R.string.trades_currency),
        value = rememberTradesFormat().currencyRow(fields.currency),
        onClick = {
            if (model.isTaken) {
                models.currencyDialog.open(CurrencyOpener.TRADE_FORM, form.first.currency, only = form.currencies, model::onCurrencyChange)
            }
        },
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    LongTextField(
        TradeText.REASON,
        stringResource(R.string.trades_reason),
        fields.reason,
        model::onReasonChange,
        form.problems.reason,
        Modifier.placeOf(FormField.REASON, places),
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    LongTextField(
        TradeText.LESSON,
        stringResource(R.string.trades_lesson),
        fields.lesson,
        model::onLessonChange,
        form.problems.lesson,
        Modifier.placeOf(FormField.LESSON, places),
    )
    FormEnd(form, model, notSaved = stringResource(R.string.trades_trade_not_saved))
}

/** The form of a buy or sell: "Add a buy or sell", "Edit buy" or "Edit sell", by what was stored when it opened. */
@Composable
private fun FillSheet(models: TradesModels, place: SnackbarPlace) {
    val model = models.fillForm
    val screen by model.state.collectAsState()
    val title: @Composable (Side?) -> String = { stored ->
        stringResource(
            when (stored) {
                null -> R.string.trades_add_fill
                Side.BUY -> R.string.trades_edit_buy
                Side.SELL -> R.string.trades_edit_sell
            },
        )
    }
    FormSheet(screen, formOf = { it.form }, model, place, title = { title(it.form?.target?.stored?.dealing?.side) }) { shown, form ->
        val stored = form.target.stored?.dealing?.side
        FillFieldsPart(
            form.fields,
            form.problems,
            FillSurroundings(shown.currency, shown.held, shown.value, shown.today),
            model,
            rememberFieldPlaces(form),
            closing = screen.form == null,
        )
        FormEnd(
            form,
            model,
            // By the name that the form has: a new one by the chosen chip.
            notSaved = stringResource(
                when (stored ?: form.fields.side) {
                    Side.BUY -> R.string.trades_buy_not_saved
                    Side.SELL -> R.string.trades_sell_not_saved
                },
            ),
            onDelete = if (stored == null) null else model::delete,
        )
    }
}
