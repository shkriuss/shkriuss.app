package app.shkriuss.feature.trades.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.trades.FormProblems
import app.shkriuss.feature.trades.FormViewModel
import app.shkriuss.feature.trades.OpenForm
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.TextProblem
import app.shkriuss.feature.trades.TradeText

/**
 * The bottom sheet of one of the three forms, at every width
 * (docs/apps/trades/spec.md, "Rules of the three forms"). [screen] is what
 * the form shows and [formOf] finds the form in it; null closes the sheet.
 * What is typed lives in [model], so it stays when the phone is turned.
 *
 * A swipe down, a tap above the sheet and Back close it when nothing
 * changed. When something did, the sheet goes and "Discard your changes?"
 * asks; **Keep editing** brings it back. While Save writes, they only put
 * the sheet away. It comes back if the database refuses that Save, with
 * all that was typed.
 *
 * While the sheet shows and nothing is being saved, it has the snackbars
 * of [place], under the buttons of the form.
 */
@Composable
internal fun <S : Any, T, F> FormSheet(
    screen: S,
    formOf: (S) -> OpenForm<T, F>?,
    model: FormViewModel<T, F>,
    place: SnackbarPlace,
    title: @Composable (S) -> String,
    fields: @Composable ColumnScope.(S, OpenForm<T, F>) -> Unit,
) {
    val form = formOf(screen)
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(screen) }
    if (form != null) shown = screen
    // Set by the gesture itself: the sheet has gone then, whatever the form answers. Once the form has answered, and no
    // Save writes, the form alone says whether the sheet shows.
    var away by remember { mutableStateOf(false) }
    LaunchedEffect(away, form) { if (away && form == model.form.value && form?.saving != true) away = false }
    val shownForm = formOf(shown)
    val visible = form != null && !form.asksDiscard && !away
    // Not from the press on Save: the words that follow it belong to the screen, once the sheet has gone.
    val takesSnackbars = visible && !form.saving
    LaunchedEffect(takesSnackbars) { place.sheetTakes(model, takesSnackbars) }
    ShkBottomSheet(
        visible = visible,
        onDismissRequest = {
            away = true
            model.dismiss()
        },
        title = shownForm?.let { title(shown) },
        snackbarHostState = place.onSheet(model),
        roomForSnackbar = true,
    ) {
        if (shownForm != null) key(shownForm.opening) { fields(shown, shownForm) }
    }
    if (form?.asksDiscard == true) DiscardDialog(model)
}

/**
 * Where the snackbars of [host], the one of Trades, show: on the sheet of a
 * form while it is open, and otherwise on the screen under it. So the
 * **Undo** of a snackbar stays in reach when a form opens while it shows.
 * There is one place at a time, so TalkBack announces each snackbar there
 * alone.
 */
@Stable
internal class SnackbarPlace(private val host: ShkSnackbarHostState) {
    /** The form whose sheet has the snackbars, or null while the screen has them. */
    private var sheet by mutableStateOf<FormViewModel<*, *>?>(null)

    /** [host] for the screen in front, or null while a sheet has it. */
    val onScreen: ShkSnackbarHostState?
        get() = host.takeIf { sheet == null }

    /** [host] for the sheet of [form], or null while it shows elsewhere. */
    fun onSheet(form: FormViewModel<*, *>): ShkSnackbarHostState? = host.takeIf { sheet === form }

    /** The sheet of [form] takes the snackbars, or gives them back if it has them. */
    fun sheetTakes(form: FormViewModel<*, *>, takes: Boolean) {
        if (takes) sheet = form else if (sheet === form) sheet = null
    }
}

/**
 * "Discard your changes?", with **Discard** and **Keep editing**, when a
 * changed form is closed by Back, a swipe down or a tap outside. Back and a
 * tap outside the dialog keep editing.
 */
@Composable
private fun DiscardDialog(model: FormViewModel<*, *>) {
    ShkDialog(
        title = stringResource(R.string.trades_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.trades_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.trades_keep_editing), onClick = model::keepEditing),
        onDismissRequest = model::keepEditing,
    )
}

/**
 * The end of a form: the words of a Save that the database refused,
 * [notSaved], which come into sight with the buttons, and the buttons.
 * [onDelete] is for a form that edits a buy or sell.
 */
@Composable
internal fun FormEnd(form: OpenForm<*, *>, model: FormViewModel<*, *>, notSaved: String, onDelete: (() -> Unit)? = null) {
    // A form that comes back, because the database refused its Save after its sheet had gone, starts at its top. After a
    // quick Keep editing it stands where it was. The words come into sight together with the buttons: alone they would
    // stop at the window's edge, under the navigation bar.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(form.notSaved, form.asksDiscard) {
        if (form.notSaved && !form.asksDiscard) {
            // The sheet has the snackbars again in the next frame. Their room makes the form's window lower, so it must be there first.
            repeat(2) { withFrameNanos {} }
            place.bringIntoView()
        }
    }
    Column(Modifier.bringIntoViewRequester(place)) {
        if (form.notSaved) {
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(notSaved)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            if (onDelete != null) ShkTextButton(text = stringResource(R.string.trades_delete), onClick = onDelete)
            ShkTextButton(text = stringResource(R.string.trades_cancel), onClick = model::cancel)
            ShkFilledButton(text = stringResource(R.string.trades_save), onClick = model::save, enabled = !form.saving)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }
}

/** The fields of the three forms that can be wrong, from the top of a form to its end. */
internal enum class FormField(val isWrong: (FormProblems) -> Boolean) {
    ASSET({ it.asset != null }),
    QUANTITY({ it.quantity != null }),
    PRICE({ it.price != null }),
    FEE({ it.fee != null }),
    TIME({ it.time }),
    REASON({ it.reason != null }),
    LESSON({ it.lesson != null }),
}

/** Where the fields of an open form are, so that a refused Save can go to one that is out of sight. */
internal class FieldPlaces {
    private val places = FormField.entries.associateWith { BringIntoViewRequester() }

    /** The place of [field], for its [placeOf]. */
    fun of(field: FormField): BringIntoViewRequester = places.getValue(field)

    /** Scrolls to the first wrong field of [problems], with its words, if there is one. */
    suspend fun showFirstOf(problems: FormProblems) {
        FormField.entries.firstOrNull { it.isWrong(problems) }?.let { of(it).bringIntoView() }
    }
}

/** Marks where [field] is, in [places]. */
internal fun Modifier.placeOf(field: FormField, places: FieldPlaces): Modifier = bringIntoViewRequester(places.of(field))

/** The [FieldPlaces] of [form]. After each Save that a wrong field refused, the first one comes into sight. */
@Composable
internal fun rememberFieldPlaces(form: OpenForm<*, *>): FieldPlaces {
    val places = remember { FieldPlaces() }
    LaunchedEffect(form.refusals) { places.showFirstOf(form.problems) }
    return places
}

/** The field **Asset**, one line. The keyboard is asked not to learn it, nor any other field of the three forms (rule 10). */
@Composable
internal fun AssetField(value: String, onValueChange: (String) -> Unit, problem: TextProblem?, modifier: Modifier) {
    ShkTextField(
        value = value,
        onValueChange = onValueChange,
        label = stringResource(R.string.trades_asset),
        modifier = modifier,
        errorText = problem?.let { rememberFormWords().textProblem(TradeText.ASSET, it) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Next),
        keyboardLearns = false,
    )
}

/** The field **Reason** or **Lesson**, as many lines as the text needs. */
@Composable
internal fun LongTextField(field: TradeText, label: String, value: String, onValueChange: (String) -> Unit, problem: TextProblem?, modifier: Modifier) {
    ShkTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        singleLine = false,
        errorText = problem?.let { rememberFormWords().textProblem(field, it) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        keyboardLearns = false,
    )
}
