package app.shkriuss.feature.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.budget.BudgetLimits
import app.shkriuss.feature.budget.CurrencyOpener
import app.shkriuss.feature.budget.CurrencyRow
import app.shkriuss.feature.budget.NameProblem
import app.shkriuss.feature.budget.R

/**
 * The category dialog, "New category" or "Rename category"
 * (docs/apps/budget/spec.md, "The category dialog"): **Name**, and for a
 * new category from Month **Spending** and **Income**, with **Save** and
 * **Cancel**. Save checks the name first: a wrong name, the 100
 * categories, or a write that failed, says so under the field, and the
 * dialog stays open with the name. The keyboard opens on the field, and
 * is asked not to learn the name.
 */
@Composable
internal fun CategoryDialogContent(models: BudgetModels) {
    val model = models.categoryDialog
    val dialog by model.state.collectAsState()
    val open = dialog ?: return
    val format = rememberBudgetFormat()
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (open.isRename) R.string.budget_rename_category else R.string.budget_new_category),
        confirmAction = ShkDialogAction(text = stringResource(R.string.budget_save), onClick = model::save, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.budget_cancel), onClick = {}),
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = open.name,
            onValueChange = model::onNameChange,
            label = stringResource(R.string.budget_name),
            errorText = open.problem?.let { nameProblemText(it, format) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.save() }),
            modifier = Modifier.focusRequester(field),
            // A category's name is the user's own text: the keyboard is asked not to learn it (spec, "The category dialog", point 1).
            keyboardLearns = false,
        )
        if (open.showsKinds) {
            Spacer(Modifier.height(ShkSpacing.Small))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            ) {
                KindChips(chosen = open.kind, onChoose = model::onKindChange)
            }
        }
        // In the dialog's own window, once the field is in it.
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** The words under the field Name. */
@Composable
private fun nameProblemText(problem: NameProblem, format: BudgetFormat): String = when (problem) {
    NameProblem.EMPTY -> stringResource(R.string.budget_name_empty)
    NameProblem.TOO_LONG -> {
        val most = BudgetLimits.MOST_NAME_CODE_POINTS
        pluralStringResource(R.plurals.budget_name_too_long, most, format.number(most))
    }
    NameProblem.TOO_MANY_CATEGORIES -> {
        val most = BudgetLimits.MOST_CATEGORIES
        pluralStringResource(R.plurals.budget_categories_limit, most, format.number(most))
    }
    NameProblem.COULD_NOT_SAVE -> stringResource(R.string.budget_category_not_saved)
}

/**
 * The limit dialog, "Limit for Food" (docs/apps/budget/spec.md, "The
 * limit dialog"): **Amount**, as in the form, **Currency**, the line "The
 * limit counts from December 2026. Earlier months keep theirs.", and
 * **Save**, **Cancel** and, while a limit counts in its month, **No
 * limit**. A wrong amount, or a write that failed, says so under the
 * field, and the dialog stays open. The keyboard opens on the field, and
 * is asked not to learn the amount.
 */
@Composable
internal fun LimitDialogContent(models: BudgetModels) {
    val model = models.limitDialog
    val dialog by model.state.collectAsState()
    val open = dialog ?: return
    val format = rememberBudgetFormat()
    val field = remember { FocusRequester() }
    val notSaved = stringResource(R.string.budget_limit_not_saved)
    ShkDialog(
        title = stringResource(R.string.budget_limit_for, open.category.name),
        confirmAction = ShkDialogAction(text = stringResource(R.string.budget_save), onClick = model::save, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.budget_cancel), onClick = {}),
        otherAction = if (open.hasLimit) {
            ShkDialogAction(text = stringResource(R.string.budget_no_limit), onClick = model::noLimit, closesDialog = false)
        } else {
            null
        },
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = open.amount,
            onValueChange = model::onAmountChange,
            label = stringResource(R.string.budget_amount),
            errorText = open.amountProblem?.let { format.amountProblem(it, open.currency) } ?: notSaved.takeIf { open.saveFailed },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.save() }),
            suffix = open.currency,
            // TalkBack reads the currency's name, not its code (spec, "TalkBack", point 7).
            suffixDescription = format.currencyName(open.currency),
            modifier = Modifier.focusRequester(field),
            // An amount is the user's own: the keyboard is asked not to learn it, as in the form.
            keyboardLearns = false,
        )
        Spacer(Modifier.height(ShkSpacing.Small))
        FieldItem(
            name = stringResource(R.string.budget_currency),
            value = format.currencyRow(open.currency),
            onClick = { models.currencyDialog.open(CurrencyOpener.LIMIT_DIALOG, settingsCurrencyOf(models, open.currency), model::onCurrencyChange) },
        )
        Spacer(Modifier.height(ShkSpacing.Small))
        ShkText(text = stringResource(R.string.budget_limit_counts_from, format.month(open.month)), color = ShkTheme.colors.textSecondary)
        // In the dialog's own window, once the field is in it.
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/**
 * The currency dialog, "Currency" (docs/apps/budget/spec.md, "The
 * currency dialog"): **Search currencies**, then the currencies under
 * **In use** and **All currencies**, each "Georgian lari (GEL)". A tap on
 * a row chooses it and closes the dialog; **Cancel** is its one button.
 * With no row left by the search: "No currency matches.", which TalkBack
 * announces. The keyboard is asked not to learn the search, and opens
 * only on a tap on the field, so the rows are in view first.
 */
@Composable
internal fun CurrencyDialogContent(models: BudgetModels) {
    val model = models.currencyDialog
    val dialog by model.state.collectAsState()
    val open = dialog ?: return
    val format = rememberBudgetFormat()
    ShkDialog(
        title = stringResource(R.string.budget_currency),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.budget_cancel), onClick = {}),
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = open.search,
            onValueChange = model::onSearchChange,
            label = stringResource(R.string.budget_search_currencies),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // What is searched is the user's own: the keyboard is asked not to learn it (spec, "The currency dialog", point 1).
            keyboardLearns = false,
        )
        if (open.noMatch) {
            Spacer(Modifier.height(ShkSpacing.Large))
            ShkText(
                text = stringResource(R.string.budget_no_currency_matches),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        CurrencySection(stringResource(R.string.budget_in_use), open.inUse, format, model::choose)
        CurrencySection(stringResource(R.string.budget_all_currencies), open.all, format, model::choose)
    }
}

/** The currencies [rows] under their [heading], or nothing with no row. */
@Composable
private fun CurrencySection(heading: String, rows: List<CurrencyRow>, format: BudgetFormat, onChoose: (String) -> Unit) {
    if (rows.isEmpty()) return
    ShkSectionHeader(heading)
    rows.forEach { row ->
        ShkListItem(headline = format.currencyRow(row.code, row.name), onClick = { onChoose(row.code) })
    }
}
