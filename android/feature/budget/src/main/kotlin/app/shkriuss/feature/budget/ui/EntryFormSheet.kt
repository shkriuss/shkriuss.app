package app.shkriuss.feature.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.budget.BudgetLimits
import app.shkriuss.feature.budget.CurrencyOpener
import app.shkriuss.feature.budget.Days
import app.shkriuss.feature.budget.EntryForm
import app.shkriuss.feature.budget.EntryFormScreen
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.TextProblem

/**
 * The entry form, a bottom sheet over the screen that opened it, at every
 * width (docs/apps/budget/spec.md, "The entry form"): "New entry" or
 * "Edit entry". What is typed lives in the ViewModel, so it stays when the
 * phone is turned. A swipe down, a tap above it and Back close it, as
 * Cancel does.
 *
 * While the database cannot be read, the sheet says so, with Cancel.
 */
@Composable
internal fun EntryFormSheet(models: BudgetModels) {
    val model = models.form
    // When Android stops Budget, the form goes, but Android keeps which of its dialogs was open. So what it keeps belongs to
    // this ViewModel, which goes with the form: a dialog stays when the phone is turned, and never opens over a later form.
    key(model.id) {
        val screen by model.state.collectAsState()
        // The sheet slides down after it closes. Until then it shows what it showed.
        var shown by remember { mutableStateOf(screen) }
        if (screen.form != null) shown = screen
        val form = shown.form
        ShkBottomSheet(
            visible = screen.form != null,
            onDismissRequest = model::dismissSheet,
            title = form?.let { stringResource(if (it.isEdit) R.string.budget_edit_entry else R.string.budget_new_entry) },
        ) {
            if (form == null) return@ShkBottomSheet
            key(shown.opening) {
                if (shown.failed) {
                    ShkErrorState(
                        title = stringResource(R.string.budget_could_not_open),
                        action = ShkStateAction(stringResource(R.string.budget_cancel), model::cancel),
                    )
                } else {
                    FormFields(form, shown, models, closing = screen.form == null)
                }
            }
        }
    }
}

/**
 * The fields of the form, from top to bottom: the kind, the amount, the
 * currency, the category, the date, the note, and the buttons. A wrong
 * field shows its words under it, and TalkBack announces them. A Save
 * refused for the amount scrolls to it. A new entry starts with the
 * keyboard on the amount. The keyboard is asked not to learn the amount or
 * the note.
 *
 * The category dialog and the date picker show over the form while it is
 * open. Once it is [closing], as when its entry is deleted elsewhere, they
 * go at once, not after the sheet has slid down.
 */
@Composable
private fun FormFields(form: EntryForm, screen: EntryFormScreen, models: BudgetModels, closing: Boolean) {
    val model = models.form
    val format = rememberBudgetFormat()
    var open by rememberSaveable { mutableStateOf<FormPart?>(null) }
    val amountField = remember { FocusRequester() }
    if (!form.isEdit) LaunchedEffect(Unit) { amountField.requestFocus() }
    // On a phone held sideways the amount is out of sight at Save, and its words would be too.
    val amountPlace = remember { BringIntoViewRequester() }
    LaunchedEffect(form.amountRefusals) { if (form.amountProblem != null) amountPlace.bringIntoView() }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        KindChips(chosen = form.kind, onChoose = model::onKindChange)
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = form.amount,
        onValueChange = model::onAmountChange,
        label = stringResource(R.string.budget_amount),
        errorText = form.amountProblem?.let { format.amountProblem(it, form.currency) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        suffix = form.currency,
        // TalkBack reads the currency's name, not its code (spec, "TalkBack", point 7).
        suffixDescription = format.currencyName(form.currency),
        modifier = Modifier.focusRequester(amountField).bringIntoViewRequester(amountPlace),
        // An amount is the user's own: the keyboard is asked not to learn it (spec, "The entry form", point 2).
        keyboardLearns = false,
    )

    Spacer(Modifier.height(ShkSpacing.Small))
    FieldItem(
        name = stringResource(R.string.budget_currency),
        value = format.currencyRow(form.currency),
        onClick = { models.currencyDialog.open(CurrencyOpener.FORM, settingsCurrencyOf(models, form.currency), model::onCurrencyChange) },
    )
    FieldItem(
        name = stringResource(R.string.budget_category),
        value = screen.category?.name ?: stringResource(R.string.budget_no_category),
        onClick = { open = FormPart.CATEGORY },
    )
    FieldItem(
        name = stringResource(R.string.budget_date),
        value = format.formDate(form.day),
        onClick = { open = FormPart.DATE },
    )

    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = form.note,
        onValueChange = model::onNoteChange,
        label = stringResource(R.string.budget_note),
        errorText = form.noteProblem?.let { noteProblemText(it, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        // The note is the user's own text: the keyboard is asked not to learn it (spec, "The entry form", point 6).
        keyboardLearns = false,
    )

    if (form.limitError) {
        Spacer(Modifier.height(ShkSpacing.Small))
        val most = BudgetLimits.MOST_ENTRIES
        ShkErrorLine(pluralStringResource(R.plurals.budget_entries_limit, most, format.number(most)))
    }
    if (form.saveFailed) {
        Spacer(Modifier.height(ShkSpacing.Small))
        ShkErrorLine(stringResource(R.string.budget_entry_not_saved))
    }

    Spacer(Modifier.height(ShkSpacing.Large))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        if (form.isEdit) ShkTextButton(text = stringResource(R.string.budget_delete), onClick = model::delete)
        if (screen.canAddAgain) ShkTextButton(text = stringResource(R.string.budget_add_again), onClick = model::addAgain)
        ShkTextButton(text = stringResource(R.string.budget_cancel), onClick = model::cancel)
        ShkFilledButton(text = stringResource(R.string.budget_save), onClick = model::save)
    }
    Spacer(Modifier.height(ShkSpacing.Large))

    val close = { open = null }
    when (open.takeUnless { closing }) {
        FormPart.CATEGORY -> CategoryPicker(form, screen, models, onClose = close)
        FormPart.DATE -> ShkDatePicker(
            title = stringResource(R.string.budget_date),
            onDateChosen = model::onDayChange,
            onDismissRequest = close,
            selectedDate = form.day,
            earliestDate = Days.FIRST,
            latestDate = Days.LAST,
        )
        null -> Unit
    }
}

/** **Spending** and **Income**, two filter chips, the [chosen] one marked. In the form and in the category dialog. */
@Composable
internal fun KindChips(chosen: Kind, onChoose: (Kind) -> Unit) {
    ShkFilterChip(text = stringResource(R.string.budget_spending), selected = chosen == Kind.SPENDING, onClick = { onChoose(Kind.SPENDING) })
    ShkFilterChip(text = stringResource(R.string.budget_income), selected = chosen == Kind.INCOME, onClick = { onChoose(Kind.INCOME) })
}

/**
 * The dialog of the field Category: No category and each category of the
 * entry's kind, by name, as a `ShkRadioGroup`. A tap on one chooses it
 * and closes the dialog. **New category** opens the category dialog for
 * that kind, which chooses the new category once it is saved; **Cancel**
 * closes it with no change.
 */
@Composable
private fun CategoryPicker(form: EntryForm, screen: EntryFormScreen, models: BudgetModels, onClose: () -> Unit) {
    val chosen = screen.category?.id ?: NO_CATEGORY
    val choose = { categoryId: String ->
        models.form.onCategoryChange(categoryId)
        onClose()
    }
    ShkDialog(
        title = stringResource(R.string.budget_category),
        confirmAction = ShkDialogAction(
            text = stringResource(R.string.budget_new_category),
            onClick = { models.categoryDialog.openNewFor(form.kind, models.form::onCategoryAdded) },
        ),
        dismissAction = ShkDialogAction(text = stringResource(R.string.budget_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        ShkRadioGroup {
            ShkRadioButton(text = stringResource(R.string.budget_no_category), selected = chosen == NO_CATEGORY, onClick = { choose(NO_CATEGORY) })
            screen.categories.forEach { category ->
                ShkRadioButton(text = category.name, selected = chosen == category.id, onClick = { choose(category.id) })
            }
        }
    }
}

/**
 * The currency that the dialog's **In use** starts with: the settings
 * currency, or [fallback] while Settings has not read it, so that a
 * currency can always be chosen.
 */
internal fun settingsCurrencyOf(models: BudgetModels, fallback: String): String =
    models.settings.state.value.currency.ifEmpty { fallback }

/** The words under the field Note: "A note has at most 100 characters." A note may be empty. */
@Composable
private fun noteProblemText(problem: TextProblem, format: BudgetFormat): String? = when (problem) {
    TextProblem.EMPTY -> null
    TextProblem.TOO_LONG -> {
        val most = BudgetLimits.MOST_NOTE_CODE_POINTS
        pluralStringResource(R.plurals.budget_note_too_long, most, format.number(most))
    }
}

/** The dialogs of the form. At most one is open; which one is kept while the phone is turned. */
private enum class FormPart { CATEGORY, DATE }
