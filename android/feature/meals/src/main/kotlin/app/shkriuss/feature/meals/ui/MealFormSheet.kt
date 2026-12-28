package app.shkriuss.feature.meals.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkIconButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkProgressCircle
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkShapes
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.core.photos.PhotoActions
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.meals.FormPhoto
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
 * [snackbar] is Meals' one snackbar while the sheet shows, so its words,
 * such as why a photo was not added, are not under the sheet; null while
 * it shows elsewhere.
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
    ) {
        if (form == null) return@ShkBottomSheet
        key(shown.opening) { FormFields(form, shown, models, actions, closing = screen.form == null) }
    }
}

/**
 * The fields of the form, from top to bottom: the kind, what you ate, the
 * date and the time, the photos, the note, and the buttons. A wrong field
 * shows its words under it, and TalkBack announces them. After a refused
 * Save the first of them is in sight. The keyboard does not open by
 * itself, so a photo can come first, and it is asked not to learn the name
 * or the note.
 *
 * The date and time pickers show over the form while it is open. Once it
 * is [closing], as when its meal is deleted elsewhere, they go at once,
 * not after the sheet has slid down.
 */
@Composable
private fun FormFields(form: MealForm, screen: MealFormScreen, models: MealsModels, actions: PhotoActions, closing: Boolean) {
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

    if (screen.failed) {
        ErrorLine(stringResource(R.string.meals_could_not_open))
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
        if (form.timeLater) ErrorLine(stringResource(R.string.meals_time_later))
    }

    PhotosSection(form, screen, models, actions, format)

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

    if (form.saveFailed) {
        Spacer(Modifier.height(ShkSpacing.Small))
        ErrorLine(stringResource(R.string.meals_not_saved))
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
 * **Photos**: a heading, then the photos as squares of 96dp in rows that
 * wrap, each with **Remove** at its corner, and a square with a progress
 * circle for a photo being made. Then **Take a photo** and **Choose
 * photos** while the meal takes more, both off while a photo is being
 * made, and "Adding a photo", which TalkBack announces.
 */
@Composable
private fun PhotosSection(form: MealForm, screen: MealFormScreen, models: MealsModels, actions: PhotoActions, format: MealsFormat) {
    ShkSectionHeader(stringResource(R.string.meals_photos))
    if (screen.photos.isNotEmpty() || screen.making) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            screen.photos.forEachIndexed { index, photo ->
                key(photo.id) { PhotoSquare(photo, index, screen.photos.size, models, format) }
            }
            if (screen.making) MakingSquare()
        }
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    if (form.photosLost) {
        ErrorLine(stringResource(R.string.meals_photos_lost))
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    if (screen.freePlaces > 0) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            ShkTextButton(text = stringResource(R.string.meals_take_photo), onClick = actions.takePhoto, enabled = screen.canAddPhotos)
            ShkTextButton(text = stringResource(R.string.meals_choose_photos), onClick = actions.choosePhotos, enabled = screen.canAddPhotos)
        }
    }
    if (screen.making) {
        Spacer(Modifier.height(ShkSpacing.Small))
        ShkText(
            text = stringResource(R.string.meals_adding_photo),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * One photo of the form: a square of 96dp with the photo cut to fill it,
 * or empty while it is read or when it cannot be shown, and then its words
 * under it. A tap opens the photo view. **Remove**, a 48dp button at its
 * corner, takes it out of the meal.
 *
 * TalkBack reads it as one item, "Photo 1 of 2", with its words when it
 * cannot be shown, and offers "Open". The button reads "Remove photo 1".
 */
@Composable
private fun PhotoSquare(photo: FormPhoto, index: Int, count: Int, models: MealsModels, format: MealsFormat) {
    val model = models.form
    val colors = ShkTheme.colors
    val side = with(LocalDensity.current) { SQUARE.roundToPx() }
    val image by produceState<ImageBitmap?>(null, photo.id, photo.state, side) {
        value = null
        if (photo.state != FileState.READY) return@produceState
        val decoded = decodeSquare(models, photo.id, photo.size, side)
        // A read that met damage marks the photo damaged: its square says so (spec, "Photos that cannot be opened").
        if (decoded == null) models.form.checkPhotosAgain()
        value = decoded
    }
    val words = photoStateText(photo.state)
    val name = format.photoOf(index, count)
    val spoken = words?.let { stringResource(R.string.meals_spoken_parts, name, it) } ?: name
    Column(Modifier.width(SQUARE)) {
        Box(Modifier.size(SQUARE)) {
            Box(
                modifier = Modifier
                    .size(SQUARE)
                    .clip(ShkShapes.Field)
                    .background(colors.surface)
                    .clickable(onClickLabel = stringResource(R.string.meals_open)) { model.openPhoto(photo.id) }
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                rememberPainter(image)?.let { painter ->
                    Image(painter = painter, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(SQUARE))
                }
            }
            RemoveButton(
                label = stringResource(R.string.meals_remove_photo, format.number(index + 1)),
                onClick = { model.removePhoto(photo.id) },
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
        if (words != null) {
            Spacer(Modifier.height(ShkSpacing.ExtraSmall))
            // Read with the square, as one item.
            ShkText(text = words, style = ShkTextStyle.Caption, color = colors.textSecondary, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/**
 * **Remove** at the corner of a photo: a 48dp button, its cross on a
 * filled circle, so it shows on any photo.
 */
@Composable
private fun RemoveButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(ShkSpacing.MinTouchTarget), contentAlignment = Alignment.Center) {
        Box(Modifier.size(REMOVE_CIRCLE).background(ShkTheme.colors.surfaceHigh, CircleShape))
        ShkIconButton(icon = painterResource(R.drawable.meals_icon_remove), contentDescription = label, onClick = onClick)
    }
}

/** The square of a photo being made: a progress circle, which TalkBack reads as "Adding a photo". */
@Composable
private fun MakingSquare() {
    Box(
        modifier = Modifier
            .size(SQUARE)
            .clip(ShkShapes.Field)
            .background(ShkTheme.colors.surface),
        contentAlignment = Alignment.Center,
    ) {
        ShkProgressCircle(label = stringResource(R.string.meals_adding_photo))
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

/** Words that refuse a field, or say that something failed, in the error colour. A live region, so TalkBack announces them. */
@Composable
private fun ErrorLine(text: String) {
    ShkText(
        text = text,
        color = ShkTheme.colors.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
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

/** The side of a photo's square. */
private val SQUARE = 96.dp

/** The circle behind the cross of **Remove**. */
private val REMOVE_CIRCLE = 32.dp

private const val MINUTES_PER_HOUR = 60
