package app.shkriuss.feature.meals.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.core.photos.PhotoActions
import app.shkriuss.core.photos.PhotosSection
import app.shkriuss.feature.meals.MealDays
import app.shkriuss.feature.meals.MealForm
import app.shkriuss.feature.meals.MealFormScreen
import app.shkriuss.feature.meals.MealFormViewModel
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealLimits
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.TextProblem
import java.time.LocalTime

/**
 * The meal form, a bottom sheet over the screen that opened it, at every
 * width (docs/apps/meals/spec.md, "The meal form"): "New meal" or "Edit
 * meal". What is typed lives in the ViewModel, so it stays when the phone
 * is turned.
 *
 * It shows while [visible]: the screen hides it while the photo view or
 * "Discard your changes?" shows. A swipe down, a tap above it and Back
 * close it when nothing changed, and ask first when something did. While
 * Save writes, they close the sheet and the save goes on.
 *
 * [snackbar] is Meals' one snackbar while the sheet shows, under the
 * buttons of the form, so that its words, such as why a photo was not
 * added, are not under the sheet; null while it shows elsewhere.
 */
@Composable
internal fun MealFormSheet(
    screen: MealFormScreen,
    visible: Boolean,
    models: MealsModels,
    actions: PhotoActions,
    snackbar: ShkSnackbarHostState?,
) {
    val model = models.form
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(screen) }
    if (screen.form != null) shown = screen
    val form = shown.form
    ShkBottomSheet(
        visible = visible,
        onDismissRequest = model::dismissSheet,
        title = form?.let { stringResource(if (it.isEdit) R.string.meals_edit_meal else R.string.meals_new_meal) },
        snackbarHostState = snackbar,
        roomForSnackbar = true,
    ) {
        if (form == null) return@ShkBottomSheet
        key(form.opening) { FormFields(form, shown, models, actions, visible, closing = screen.form == null) }
    }
}

/**
 * The fields of the form, from top to bottom: the kind, what you ate, the
 * date and the time, the photos, the note, and the buttons. A wrong field
 * shows its words under it, and TalkBack announces them. After a refused
 * Save the first of them is in sight, and after one that the database
 * refused "Could not save the meal. Try again." is, with the buttons, each
 * time the sheet is [visible] again. The keyboard does not open by itself,
 * so a photo can come first, and it is asked not to learn the name or the
 * note.
 *
 * The date and time pickers show over the form while it is open. Once it
 * is [closing], as when its meal is deleted elsewhere, they go at once,
 * not after the sheet has slid down.
 */
@Composable
private fun FormFields(form: MealForm, screen: MealFormScreen, models: MealsModels, actions: PhotoActions, visible: Boolean, closing: Boolean) {
    val model = models.form
    val format = rememberMealsFormat()
    var open by rememberSaveable { mutableStateOf<FormPart?>(null) }
    // With a long note, or on a phone held sideways, the name and the time are out of sight at Save, and their words
    // would be too. The note's words show without it, next to Save.
    val namePlace = remember { BringIntoViewRequester() }
    val timePlace = remember { BringIntoViewRequester() }
    LaunchedEffect(form.refusals) {
        if (form.nameProblem != null) namePlace.bringIntoView() else if (form.timeLater) timePlace.bringIntoView()
    }
    // A form that opens again, because the database refused its Save after its sheet had gone, starts at its top. After a
    // quick Keep editing it stands where it was, but the snackbar takes its room from it again. The words come into sight
    // together with the buttons: alone they would stop at the window's edge, under the navigation bar.
    val notSavedPlace = remember { BringIntoViewRequester() }
    LaunchedEffect(form.saveFailed, visible) { if (visible && form.saveFailed) notSavedPlace.bringIntoView() }

    if (screen.failed) {
        ShkErrorLine(stringResource(R.string.meals_could_not_open))
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        MealKind.entries.forEach { kind ->
            ShkFilterChip(text = format.kind(kind), selected = form.kind == kind, onClick = { model.onKindChange(kind) })
        }
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = form.name,
        onValueChange = model::onNameChange,
        label = stringResource(R.string.meals_what_you_ate),
        modifier = Modifier.bringIntoViewRequester(namePlace),
        errorText = form.nameProblem?.let { textProblemText(it, isNote = false, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        // What you ate is your own: the keyboard is asked not to learn it (spec, "The meal form", point 6).
        keyboardLearns = false,
    )

    Spacer(Modifier.height(ShkSpacing.Small))
    FieldItem(
        name = stringResource(R.string.meals_date),
        value = format.formDate(form.day),
        onClick = {
            model.onDatePress()
            open = FormPart.DATE
        },
    )
    Column(Modifier.bringIntoViewRequester(timePlace)) {
        FieldItem(name = stringResource(R.string.meals_time), value = format.time(form.minuteOfDay), onClick = { open = FormPart.TIME })
        if (form.timeLater) ShkErrorLine(stringResource(R.string.meals_time_later))
    }

    PhotosSection(
        photos = screen.itsPhotos,
        canAdd = screen.canAddPhotos,
        words = photosSectionWords(format),
        images = models.images,
        fileKeysUsable = models.fileKeysUsable,
        actions = actions,
        onOpen = model::openPhoto,
        onRemove = model::removePhoto,
        onNotShown = model::checkPhotosAgain,
    )

    Spacer(Modifier.height(ShkSpacing.Large))
    ShkTextField(
        value = form.note,
        onValueChange = model::onNoteChange,
        label = stringResource(R.string.meals_note),
        singleLine = false,
        errorText = form.noteProblem?.let { textProblemText(it, isNote = true, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        // The note is your own text: the keyboard is asked not to learn it (spec, "The meal form", point 6).
        keyboardLearns = false,
    )

    Column(Modifier.bringIntoViewRequester(notSavedPlace)) {
        if (form.saveFailed) {
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(stringResource(R.string.meals_not_saved))
        }

        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            if (form.isEdit) ShkTextButton(text = stringResource(R.string.meals_delete), onClick = model::delete)
            ShkTextButton(text = stringResource(R.string.meals_cancel), onClick = model::cancel)
            // Off while a photo is being made, or the camera or the picker is open (spec, "The meal form", rule 3).
            ShkFilledButton(text = stringResource(R.string.meals_save), onClick = model::save, enabled = !screen.adding && !form.saving)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }

    val close = { open = null }
    val later = stringResource(R.string.meals_time_later)
    when (open.takeUnless { closing }) {
        FormPart.DATE -> ShkDatePicker(
            title = stringResource(R.string.meals_date),
            onDateChosen = model::onDayChange,
            onDismissRequest = close,
            selectedDate = form.day,
            earliestDate = MealDays.FIRST,
            // The picker ends at today when it opens (spec, "The clock or the time zone changes").
            latestDate = screen.today,
        )
        FormPart.TIME -> ShkTimePicker(
            title = stringResource(R.string.meals_time),
            initialTime = LocalTime.of(form.minuteOfDay / MINUTES_PER_HOUR, form.minuteOfDay % MINUTES_PER_HOUR),
            onTimeChosen = { time -> model.onTimeChange(minuteOf(time)) },
            onDismissRequest = close,
            refuse = { time -> later.takeIf { model.refusesTime(minuteOf(time)) } },
        )
        null -> Unit
    }
}

/**
 * "Discard your changes?", with **Discard** and **Keep editing**, when a
 * changed form is closed by Back, a swipe down or a tap outside. Back and a
 * tap outside the dialog keep editing.
 */
@Composable
internal fun DiscardDialog(model: MealFormViewModel) {
    ShkDialog(
        title = stringResource(R.string.meals_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.meals_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.meals_keep_editing), onClick = model::keepEditing),
        onDismissRequest = model::keepEditing,
    )
}

/** One field of the form with its [value] under its [name]. TalkBack reads both: "Date, Wed, 16 Dec 2026". */
@Composable
private fun FieldItem(name: String, value: String, onClick: () -> Unit) {
    val spoken = stringResource(R.string.meals_field_spoken, name, value)
    ShkListItem(
        headline = name,
        supportingText = value,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** The words under the name or the note: "A name has at most 100 characters." */
@Composable
private fun textProblemText(problem: TextProblem, isNote: Boolean, format: MealsFormat): String = when (problem) {
    TextProblem.TOO_LONG -> if (isNote) {
        pluralStringResource(R.plurals.meals_note_too_long, MealLimits.MOST_NOTE, format.number(MealLimits.MOST_NOTE))
    } else {
        pluralStringResource(R.plurals.meals_name_too_long, MealLimits.MOST_NAME, format.number(MealLimits.MOST_NAME))
    }
}

/** The minute of the day of [time]. */
private fun minuteOf(time: LocalTime): Int = time.hour * MINUTES_PER_HOUR + time.minute

/** The pickers of the form. At most one is open; which one is kept while the phone is turned. */
private enum class FormPart { DATE, TIME }

private const val MINUTES_PER_HOUR = 60
