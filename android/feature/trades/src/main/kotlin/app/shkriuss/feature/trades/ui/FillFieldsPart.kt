package app.shkriuss.feature.trades.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkSettingRow
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.core.money.Money
import app.shkriuss.feature.trades.FillFields
import app.shkriuss.feature.trades.FillInput
import app.shkriuss.feature.trades.FormProblems
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradeDays
import java.math.BigInteger
import java.time.LocalDate

/** What stands around the fields of a buy or sell and is not typed. */
internal class FillSurroundings(
    /** The currency of the trade, whose code stands after the price and the fee. */
    val currency: String,
    /** What the trade has open without this buy or sell, or null in the form of a new trade. */
    val held: BigInteger?,
    /** The line "Value 1,000.00 USD", or null while the quantity or the price cannot be read. */
    val value: Money?,
    /** The last day of the date picker. */
    val today: LocalDate,
)

/**
 * The fields of a buy or sell, in its own form and in the one of a new
 * trade (docs/apps/trades/spec.md, "The form for a buy or sell", points 1
 * to 6): the chips **Buy** and **Sell**, the quantity, the price, the line
 * with their product, the fee, the date and the time. A wrong field shows
 * its words under it, and TalkBack announces them.
 *
 * The date and time pickers show over the form while it is open. Once it is
 * [closing], as when its trade is deleted elsewhere, they go at once, not
 * after the sheet has slid down.
 */
@Composable
internal fun FillFieldsPart(
    fields: FillFields,
    problems: FormProblems,
    around: FillSurroundings,
    input: FillInput,
    places: FieldPlaces,
    closing: Boolean,
) {
    val format = rememberTradesFormat()
    val words = rememberFormWords()
    var open by rememberSaveable { mutableStateOf<FillPicker?>(null) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        ShkFilterChip(text = stringResource(R.string.trades_buy), selected = fields.side == Side.BUY, onClick = { input.onSideChange(Side.BUY) })
        ShkFilterChip(text = stringResource(R.string.trades_sell), selected = fields.side == Side.SELL, onClick = { input.onSideChange(Side.SELL) })
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.quantity,
        onValueChange = input::onQuantityChange,
        label = stringResource(R.string.trades_quantity),
        modifier = Modifier.placeOf(FormField.QUANTITY, places),
        supportingText = around.held?.let(format::heldNow),
        errorText = problems.quantity?.let(words::quantityProblem),
        keyboardOptions = NUMBER,
        keyboardLearns = false,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.price,
        onValueChange = input::onPriceChange,
        label = stringResource(R.string.trades_price),
        modifier = Modifier.placeOf(FormField.PRICE, places),
        errorText = problems.price?.let { words.priceProblem(it, around.currency) },
        keyboardOptions = NUMBER,
        suffix = around.currency,
        suffixDescription = format.currencyName(around.currency),
        keyboardLearns = false,
    )
    around.value?.let { value ->
        // Not a live region: TalkBack reads it when it is reached, not at each digit.
        val spoken = format.valueSpoken(value)
        ShkText(
            text = format.value(value),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(top = ShkSpacing.Small).semantics { contentDescription = spoken },
        )
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.fee,
        onValueChange = input::onFeeChange,
        label = stringResource(R.string.trades_fee),
        modifier = Modifier.placeOf(FormField.FEE, places),
        errorText = problems.fee?.let { words.feeProblem(it, around.currency) },
        keyboardOptions = NUMBER.copy(imeAction = ImeAction.Done),
        suffix = around.currency,
        suffixDescription = format.currencyName(around.currency),
        keyboardLearns = false,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkSettingRow(
        name = stringResource(R.string.trades_date),
        value = format.date(fields.time.toLocalDate()),
        onClick = { open = FillPicker.DATE },
    )
    Column(Modifier.placeOf(FormField.TIME, places)) {
        ShkSettingRow(
            name = stringResource(R.string.trades_time),
            value = format.time(fields.time.toLocalTime()),
            onClick = { open = FillPicker.TIME },
        )
        if (problems.time) ShkErrorLine(stringResource(R.string.trades_time_later))
    }
    open.takeUnless { closing }?.let { FillPickers(it, fields, around.today, input, onClose = { open = null }) }
}

/** The date picker, from 1 January 1970 to [today], or the time picker, which refuses a time that has not come yet. */
@Composable
private fun FillPickers(open: FillPicker, fields: FillFields, today: LocalDate, input: FillInput, onClose: () -> Unit) {
    val later = stringResource(R.string.trades_time_later)
    when (open) {
        FillPicker.DATE -> ShkDatePicker(
            title = stringResource(R.string.trades_date),
            onDateChosen = input::onDateChange,
            onDismissRequest = onClose,
            selectedDate = fields.time.toLocalDate(),
            earliestDate = TradeDays.FIRST,
            latestDate = today,
        )
        FillPicker.TIME -> ShkTimePicker(
            title = stringResource(R.string.trades_time),
            initialTime = fields.time.toLocalTime(),
            onTimeChosen = input::onTimeChange,
            onDismissRequest = onClose,
            refuse = { time -> later.takeIf { input.hasNotCome(time) } },
        )
    }
}

/** A field for a number: the decimal keyboard. */
private val NUMBER = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next)

/** The two pickers. At most one is open; which one is kept while the phone is turned. */
private enum class FillPicker { DATE, TIME }
