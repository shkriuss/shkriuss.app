package app.shkriuss.core.money

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme

/**
 * The currency dialog, "Currency" (docs/apps/budget/spec.md, "The
 * currency dialog"), the same in every app with money: **Search
 * currencies**, then the currencies under **In use** and **All
 * currencies**, each "Georgian lari (GEL)". A tap on a row chooses it and
 * closes the dialog; **Cancel** is its one button. With no row left by the
 * search: "No currency matches.", which TalkBack announces. The keyboard
 * is asked not to learn the search, and opens only on a tap on the field,
 * so the rows are in view first. Nothing shows while [model] is closed.
 *
 * [onlySomeLine] is for an app that opens the dialog with only some
 * currencies: it says why, above the lists, whenever the dialog offers
 * only some, also when the search leaves no row.
 */
@Composable
fun CurrencyDialogContent(model: CurrencyDialogViewModel, onlySomeLine: String? = null) {
    val dialog by model.state.collectAsState()
    val open = dialog ?: return
    val words = rememberMoneyWords()
    ShkDialog(
        title = stringResource(R.string.money_currency),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.money_cancel), onClick = {}),
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = open.search,
            onValueChange = model::onSearchChange,
            label = stringResource(R.string.money_search_currencies),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // What is searched is the user's own: the keyboard is asked not to learn it (spec, "The currency dialog", point 1).
            keyboardLearns = false,
        )
        if (open.offersOnlySome && onlySomeLine != null) {
            Spacer(Modifier.height(ShkSpacing.Large))
            ShkText(text = onlySomeLine, color = ShkTheme.colors.textSecondary)
        }
        if (open.noMatch) {
            Spacer(Modifier.height(ShkSpacing.Large))
            ShkText(
                text = stringResource(R.string.money_no_currency_matches),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        CurrencySection(stringResource(R.string.money_in_use), open.inUse, words, model::choose)
        CurrencySection(stringResource(R.string.money_all_currencies), open.all, words, model::choose)
    }
}

/** The currencies [rows] under their [heading], or nothing with no row. */
@Composable
private fun CurrencySection(heading: String, rows: List<CurrencyRow>, words: MoneyWords, onChoose: (String) -> Unit) {
    if (rows.isEmpty()) return
    ShkSectionHeader(heading)
    rows.forEach { row ->
        ShkListItem(headline = words.currencyRow(row.code, row.name), onClick = { onChoose(row.code) })
    }
}
