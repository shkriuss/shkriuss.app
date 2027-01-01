package app.shkriuss.feature.repairs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.core.photos.PhotoActions
import app.shkriuss.core.photos.PhotosSection
import app.shkriuss.feature.repairs.EntryDays
import app.shkriuss.feature.repairs.EntryForm
import app.shkriuss.feature.repairs.EntryFormScreen
import app.shkriuss.feature.repairs.EntryFormViewModel
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.EntryProblems
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.NextOnes
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.SaveProblem
import app.shkriuss.feature.repairs.TextLimits
import app.shkriuss.feature.repairs.TextProblem
import java.time.LocalDate

/** The open form, and what stands around its fields. A data class: the sheet draws again only if one of the two changed. */
private data class ShownForm(val form: EntryForm, val around: EntryFormScreen)

/**
 * The entry form, a bottom sheet over the screen that opened it, at every
 * width (docs/apps/repairs/spec.md, "The entry form"): "New entry" or "Edit
 * entry". What is typed lives in the ViewModel, so it stays when the phone
 * is turned. **Log it** brings a sheet of its own, which starts at its top.
 *
 * It shows while [visible]: the screen hides it while the photo view or
 * "Discard your changes?" shows. A swipe down, a tap above it and Back
 * close it when nothing changed, and ask first when something did. While
 * Save writes, they only put the sheet away. It comes back if the database
 * refuses that Save, with all that was typed.
 *
 * [snackbar] is Repairs' one snackbar while the sheet shows, under the
 * buttons of the form, so that its words, such as why a photo was not
 * added, are not under the sheet; null while it shows elsewhere.
 */
@Composable
internal fun EntryFormSheet(
    form: EntryForm?,
    around: EntryFormScreen,
    visible: Boolean,
    models: RepairsModels,
    actions: PhotoActions,
    snackbar: ShkSnackbarHostState?,
) {
    val model = models.form
    // The sheet slides down after it closes. Until then it shows what it showed.
    var last by remember { mutableStateOf<ShownForm?>(null) }
    if (form != null) last = ShownForm(form, around)
    val shown = last ?: return
    key(shown.form.opening) {
        // Set by the gesture itself: the sheet has gone then, whatever the form answers. Once the form has answered, and
        // no Save writes, the form alone says whether the sheet shows.
        var away by remember { mutableStateOf(false) }
        LaunchedEffect(away, form) { if (away && form == model.form.value && form?.isSaving != true) away = false }
        // The keyboard opens once, not again after the photo view.
        var startsTyping by remember { mutableStateOf(shown.form.entryId == null && shown.form.fields.title.isEmpty()) }
        ShkBottomSheet(
            visible = visible && !away,
            onDismissRequest = {
                away = true
                model.dismiss()
            },
            title = stringResource(if (shown.form.entryId == null) R.string.repairs_new_entry else R.string.repairs_edit_entry),
            snackbarHostState = snackbar,
            roomForSnackbar = true,
        ) {
            val titleField = remember { FocusRequester() }
            FormFields(shown, models, actions, titleField, visible, isClosing = form == null)
            if (startsTyping) {
                LaunchedEffect(Unit) {
                    titleField.requestFocus()
                    startsTyping = false
                }
            }
        }
    }
}

/**
 * The fields of the form, from top to bottom: what was done, the kind, the
 * thing, the date, the cost with its currency, the photos, the note, the
 * next one, and the buttons. A wrong field shows its words under it, and
 * TalkBack announces them. After a refused Save the first of them is in
 * sight, and after one that wrote nothing the words that say why, with the
 * buttons, each time the sheet is [visible] again. The keyboard is asked
 * not to learn what was done, the cost or the note.
 *
 * The pickers and the dialog "Thing" show over the form while it is open.
 * Once it [isClosing], as when its entry is deleted elsewhere, they go at
 * once, not after the sheet has slid down.
 */
@Composable
private fun FormFields(
    shown: ShownForm,
    models: RepairsModels,
    actions: PhotoActions,
    titleField: FocusRequester,
    visible: Boolean,
    isClosing: Boolean,
) {
    val form = shown.form
    val fields = form.fields
    val around = shown.around
    val model = models.form
    val format = rememberRepairsFormat()
    var open by rememberSaveable { mutableStateOf<FormPart?>(null) }
    val places = rememberFieldPlaces(form)

    if (around.couldNotRead) {
        ShkErrorLine(stringResource(R.string.repairs_could_not_open))
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    ShkTextField(
        value = fields.title,
        onValueChange = model::onTitleChange,
        label = stringResource(R.string.repairs_what_was_done),
        modifier = Modifier.focusRequester(titleField).placeOf(WrongField.TITLE, places),
        errorText = form.problems.title?.let { textProblemText(it, isNote = false, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        keyboardLearns = false,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        EntryKind.entries.forEach { kind ->
            ShkFilterChip(text = format.kind(kind), selected = fields.kind == kind, onClick = { model.onKindChange(kind) })
        }
    }
    FieldItem(
        name = stringResource(R.string.repairs_thing),
        value = if (around.isThingKnown) around.thing?.name ?: stringResource(R.string.repairs_other) else null,
        onClick = { open = FormPart.THING },
    )
    Column(Modifier.placeOf(WrongField.DATE, places)) {
        FieldItem(name = stringResource(R.string.repairs_date), value = format.formDate(fields.day), onClick = { open = FormPart.DATE })
        if (form.problems.dayHasNotCome) ShkErrorLine(stringResource(R.string.repairs_day_has_not_come))
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.cost,
        onValueChange = model::onCostChange,
        label = stringResource(R.string.repairs_cost),
        modifier = Modifier.placeOf(WrongField.COST, places),
        errorText = form.problems.cost?.let { format.costProblem(it, fields.currency) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        suffix = fields.currency,
        // TalkBack reads the currency's name, not its code.
        suffixDescription = format.currencyName(fields.currency),
        keyboardLearns = false,
    )
    FieldItem(
        name = stringResource(R.string.repairs_currency),
        value = format.currencyRow(fields.currency),
        onClick = { models.chooseCurrency(fields.currency) },
    )

    PhotosSection(
        photos = around.photos,
        canAdd = around.photos.canAdd && !form.isBusy,
        words = photosSectionWords(format),
        images = models.images,
        fileKeysUsable = models.fileKeysUsable,
        actions = actions,
        onOpen = model::openPhoto,
        onRemove = model::removePhoto,
        onNotShown = model::checkPhotos,
    )

    Spacer(Modifier.height(ShkSpacing.Large))
    ShkTextField(
        value = fields.note,
        onValueChange = model::onNoteChange,
        label = stringResource(R.string.repairs_note),
        singleLine = false,
        modifier = Modifier.placeOf(WrongField.NOTE, places),
        errorText = form.problems.note?.let { textProblemText(it, isNote = true, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        keyboardLearns = false,
    )

    Column(Modifier.placeOf(WrongField.NEXT, places)) {
        NextOneFields(form, around.canAddNext, model, format, onOpen = { open = it })
    }
    FormEnd(form, around, model, format, visible)

    open?.takeUnless { isClosing }?.let { FormDialog(it, shown, model, onClose = { open = null }) }
}

/** The part "Next one": "No next one" with **Add a next one**, or its day, its time and **Remove**. */
@Composable
private fun NextOneFields(form: EntryForm, canAdd: Boolean, model: EntryFormViewModel, format: RepairsFormat, onOpen: (FormPart) -> Unit) {
    ShkSectionHeader(stringResource(R.string.repairs_next_one))
    val next = form.fields.next
    if (next == null) {
        ShkListItem(headline = stringResource(R.string.repairs_no_next_one))
        ShkTextButton(text = stringResource(R.string.repairs_add_next_one), onClick = model::addNext, enabled = canAdd)
        return
    }
    FieldItem(
        name = stringResource(R.string.repairs_next_day),
        value = format.formDate(next.day),
        spokenName = stringResource(R.string.repairs_next_day_spoken),
        onClick = { onOpen(FormPart.NEXT_DAY) },
    )
    FieldItem(
        name = stringResource(R.string.repairs_next_time),
        value = format.time(next.minute),
        spokenName = stringResource(R.string.repairs_next_time_spoken),
        onClick = { onOpen(FormPart.NEXT_TIME) },
    )
    if (form.problems.nextHasPassed) ShkErrorLine(stringResource(R.string.repairs_time_has_passed))
    val remove = stringResource(R.string.repairs_remove_next_one)
    ShkTextButton(text = stringResource(R.string.repairs_remove), onClick = model::removeNext, modifier = Modifier.semantics { contentDescription = remove })
}

/** The end of the form: why the last Save wrote nothing, and the buttons. **Save** is off while a photo is on the way. */
@Composable
private fun FormEnd(form: EntryForm, around: EntryFormScreen, model: EntryFormViewModel, format: RepairsFormat, visible: Boolean) {
    // A form that comes back, because its Save wrote nothing after its sheet had gone, starts at its top. After a quick
    // Keep editing it stands where it was, but the snackbar takes its room from it again. The words come into sight
    // together with the buttons: alone they would stop at the window's edge, under the navigation bar.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(form.saveProblem, visible) { if (visible && form.saveProblem != null) place.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(place)) {
        form.saveProblem?.let { problem ->
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(
                when (problem) {
                    SaveProblem.REFUSED -> stringResource(R.string.repairs_entry_not_saved)
                    SaveProblem.TOO_MANY_ENTRIES -> format.counted(R.plurals.repairs_too_many_entries, RepairsLimits.MOST_ENTRIES)
                },
            )
        }
        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            if (around.offersLogIt) ShkTextButton(text = stringResource(R.string.repairs_log_it), onClick = model::logIt)
            if (form.entryId != null) ShkTextButton(text = stringResource(R.string.repairs_delete), onClick = model::delete)
            ShkTextButton(text = stringResource(R.string.repairs_cancel), onClick = model::cancel)
            ShkFilledButton(text = stringResource(R.string.repairs_save), onClick = model::save, enabled = !around.photos.isAdding && !form.isBusy)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }
}

/** The dialog or picker [part] of the form. */
@Composable
private fun FormDialog(part: FormPart, shown: ShownForm, model: EntryFormViewModel, onClose: () -> Unit) {
    val fields = shown.form.fields
    val today = shown.around.today
    when (part) {
        FormPart.THING -> ThingChoice(shown.around, model, onClose)
        FormPart.DATE -> DayPicker(
            title = stringResource(R.string.repairs_date),
            day = fields.day,
            days = EntryDays.FIRST..today,
            onDayChosen = model::onDayChange,
            onClose = onClose,
        )
        FormPart.NEXT_DAY -> fields.next?.let { next ->
            DayPicker(
                title = stringResource(R.string.repairs_next_one),
                day = next.day,
                // The clock can stand after the last day. The picker opens on today, so that is always one of its days.
                days = today..maxOf(today, NextOnes.LAST_DAY),
                onDayChosen = model::onNextDayChange,
                onClose = onClose,
            )
        }
        FormPart.NEXT_TIME -> fields.next?.let { next -> NextTimePicker(next, model, onClose) }
    }
}

/**
 * The date picker for one of [days]. A [day] outside of them cannot be
 * chosen again, as that of an overdue next one, or a date of tomorrow once
 * the clock was set back. The picker then opens with no day chosen, and the
 * form keeps its day until one is.
 */
@Composable
private fun DayPicker(title: String, day: LocalDate, days: ClosedRange<LocalDate>, onDayChosen: (LocalDate) -> Unit, onClose: () -> Unit) {
    ShkDatePicker(
        title = title,
        onDateChosen = onDayChosen,
        onDismissRequest = onClose,
        selectedDate = day.takeIf { it in days },
        earliestDate = days.start,
        latestDate = days.endInclusive,
    )
}

/** The time picker of the [next] one, which refuses a time that has passed. */
@Composable
private fun NextTimePicker(next: NextOne, model: EntryFormViewModel, onClose: () -> Unit) {
    val passed = stringResource(R.string.repairs_time_has_passed)
    ShkTimePicker(
        title = stringResource(R.string.repairs_next_one),
        initialTime = timeOf(next.minute),
        onTimeChosen = { model.onNextMinuteChange(minuteOf(it)) },
        onDismissRequest = onClose,
        refuse = { time -> passed.takeIf { model.refusesNextMinute(minuteOf(time)) } },
    )
}

/**
 * The dialog "Thing": Other and every thing, by name. A tap on one chooses
 * it and closes the dialog; Cancel closes it with no change. An entry
 * whose thing is gone shows Other chosen, as the form does.
 */
@Composable
private fun ThingChoice(around: EntryFormScreen, model: EntryFormViewModel, onClose: () -> Unit) {
    val chosen = around.thing?.id ?: OTHER
    val choose = { id: String ->
        model.onThingChange(id)
        onClose()
    }
    ShkDialog(
        title = stringResource(R.string.repairs_thing),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.repairs_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        ShkRadioGroup {
            ShkRadioButton(text = stringResource(R.string.repairs_other), selected = chosen == OTHER, onClick = { choose(OTHER) })
            around.things.forEach { thing ->
                ShkRadioButton(text = thing.name, selected = chosen == thing.id, onClick = { choose(thing.id) })
            }
        }
    }
}

/**
 * "Discard your changes?", with **Discard** and **Keep editing**, when a
 * changed form is closed by Back, a swipe down or a tap outside. Back and a
 * tap outside the dialog keep editing.
 */
@Composable
internal fun DiscardDialog(model: EntryFormViewModel) {
    ShkDialog(
        title = stringResource(R.string.repairs_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.repairs_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.repairs_keep_editing), onClick = model::keepEditing),
        onDismissRequest = model::keepEditing,
    )
}

/**
 * One field of the form with its [value] under its [name]. TalkBack reads
 * both: "Date, Thu, 24 Dec 2026". It names the field [spokenName]. A field
 * whose value is not known, null, is off.
 */
@Composable
private fun FieldItem(name: String, value: String?, onClick: () -> Unit, spokenName: String = name) {
    val spoken = if (value == null) spokenName else stringResource(R.string.repairs_spoken_parts, spokenName, value)
    ShkListItem(
        headline = name,
        supportingText = value,
        onClick = onClick,
        enabled = value != null,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** The words under **What was done** or **Note**: "Use at most 100 characters." */
@Composable
private fun textProblemText(problem: TextProblem, isNote: Boolean, format: RepairsFormat): String = when (problem) {
    TextProblem.MISSING -> stringResource(R.string.repairs_title_missing)
    TextProblem.TOO_LONG -> if (isNote) {
        format.counted(R.plurals.repairs_note_too_long, TextLimits.NOTE.most)
    } else {
        format.counted(R.plurals.repairs_title_too_long, TextLimits.TITLE.most)
    }
}

/** The fields that can be wrong, from the top of the form to its end. */
private enum class WrongField(val isWrong: (EntryProblems) -> Boolean) {
    TITLE({ it.title != null }),
    DATE({ it.dayHasNotCome }),
    COST({ it.cost != null }),
    NOTE({ it.note != null }),
    NEXT({ it.nextHasPassed }),
}

/** Where the fields that can be wrong are. */
private typealias FieldPlaces = Map<WrongField, BringIntoViewRequester>

/** Marks where [field] is, in [places]. */
private fun Modifier.placeOf(field: WrongField, places: FieldPlaces): Modifier = bringIntoViewRequester(places.getValue(field))

/** The places of the fields of [form]. After each Save that a wrong field refused, the first one comes into sight: with a long note, or on a phone held sideways, it can be out of it. */
@Composable
private fun rememberFieldPlaces(form: EntryForm): FieldPlaces {
    val places = remember { WrongField.entries.associateWith { BringIntoViewRequester() } }
    LaunchedEffect(form.refusals) {
        WrongField.entries.firstOrNull { it.isWrong(form.problems) }?.let { places.getValue(it).bringIntoView() }
    }
    return places
}

/** The pickers and the dialog of the form. At most one is open; which one is kept while the phone is turned. */
private enum class FormPart { THING, DATE, NEXT_DAY, NEXT_TIME }
