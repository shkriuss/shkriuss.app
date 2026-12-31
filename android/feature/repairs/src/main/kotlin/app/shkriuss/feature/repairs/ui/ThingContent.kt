package app.shkriuss.feature.repairs.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.shkListItemImageSide
import app.shkriuss.core.photos.rememberPhotoPainter
import app.shkriuss.core.photos.squareOf
import app.shkriuss.feature.repairs.DeleteThingQuestion
import app.shkriuss.feature.repairs.EntryRow
import app.shkriuss.feature.repairs.Loaded
import app.shkriuss.feature.repairs.NameProblem
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.TextLimits
import app.shkriuss.feature.repairs.Thing
import app.shkriuss.feature.repairs.ThingDialogViewModel
import app.shkriuss.feature.repairs.ThingViewModel
import app.shkriuss.feature.repairs.ThingsScreen
import app.shkriuss.feature.repairs.Total
import java.time.LocalDate

/**
 * The thing [openId], or **Other**, or "Choose a thing." beside [list]
 * while none is open (docs/apps/repairs/spec.md, "A thing"): its name in
 * the top bar, with **Rename** and **Delete thing** in the menu; the card
 * "Total"; its entries, the latest first; and the floating button **Add an
 * entry**. [onBack] closes it, under 840dp.
 */
@Composable
internal fun ThingPane(
    openId: String?,
    list: Loaded<ThingsScreen>,
    models: RepairsModels,
    format: RepairsFormat,
    snackbar: ShkSnackbarHostState?,
    onBack: (() -> Unit)?,
) {
    if (openId == null) {
        ShkScreen(snackbarHostState = snackbar) {
            ShkEmptyState(title = stringResource(R.string.repairs_choose_thing), modifier = Modifier.weight(1f))
        }
        return
    }
    val screen by models.thing.screen.collectAsState()
    val shown = (screen as? Loaded.Ready)?.value
    val thing = shown?.thing
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = titleOf(openId, thing, list), onBack = onBack, menuItems = if (thing == null) emptyList() else thingMenu(thing, models)) },
        floatingActionButton = { AddButton(R.string.repairs_add_entry, onClick = { models.addEntry(openId) }, onHeight = { buttonHeight = it }) },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when {
            screen == Loaded.Failed -> ShkErrorState(title = stringResource(R.string.repairs_could_not_open), modifier = stateSpace)
            shown == null -> Unit
            shown.rows.isEmpty() -> ShkEmptyState(
                title = stringResource(R.string.repairs_no_entries_yet),
                body = stringResource(R.string.repairs_no_entries_yet_body),
                modifier = stateSpace,
            )
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (shown.totals.isNotEmpty()) item(key = TOTAL_KEY) { TotalCard(shown.totals, format) }
                items(shown.rows, key = { it.id }) { row -> EntryItem(row, shown.today, models, format) }
                roomForButton(room)
            }
        }
    }
}

/** The name of the open thing. Until it is read, and while it cannot be, that of its row in [list]. */
@Composable
private fun titleOf(openId: String, thing: Thing?, list: Loaded<ThingsScreen>): String {
    if (openId == OTHER) return stringResource(R.string.repairs_other)
    val row = (list as? Loaded.Ready)?.value?.rows?.firstOrNull { it.thing?.id == openId }
    // While the database cannot be read, the top bar keeps the name it showed.
    var title by remember { mutableStateOf("") }
    (thing ?: row?.thing)?.let { title = it.name }
    return title
}

/** The menu of a thing: **Rename** and **Delete thing**. */
@Composable
private fun thingMenu(thing: Thing, models: RepairsModels): List<ShkMenuItem> = listOf(
    ShkMenuItem(text = stringResource(R.string.repairs_rename), onClick = { models.renameThing(thing) }),
    ShkMenuItem(text = stringResource(R.string.repairs_delete_thing), onClick = models::askDeleteThing, destructive = true),
)

/** The card "Total": one line for each currency, "540.50 GEL". TalkBack reads it as one item. */
@Composable
private fun TotalCard(totals: List<Total>, format: RepairsFormat) {
    val spoken = format.totalsSpoken(totals)
    ShkCard(modifier = Modifier.padding(vertical = ShkSpacing.Small).clearAndSetSemantics { contentDescription = spoken }) {
        ShkText(text = stringResource(R.string.repairs_total), style = ShkTextStyle.Subtitle)
        totals.forEach { ShkText(text = format.total(it), color = ShkTheme.colors.textSecondary) }
    }
}

/**
 * One entry: its first photo at the start, or no image; what was done; and
 * under it "Thu, 24 Dec · Service · 180.00 GEL · 2 photos · Next: Fri, 24
 * Dec 2027". TalkBack reads it as one item and offers "Edit"; its photo has
 * no label. While it has no image, it decodes the photo again after each
 * stream that sync or a restore moved in.
 */
@Composable
private fun EntryItem(row: EntryRow, today: LocalDate, models: RepairsModels, format: RepairsFormat) {
    val side = with(LocalDensity.current) { shkListItemImageSide().roundToPx() }
    val photo = row.photo
    val image by produceState<ImageBitmap?>(null, photo?.id, side) {
        value = null
        if (photo == null) return@produceState
        models.reader.streamsMovedIn.collect {
            if (value == null) value = models.images.squareOf(photo.id, photo.size, side, models.fileKeysUsable)
        }
    }
    val edit = { models.openEntry(row.id) }
    ShkListItem(
        headline = row.title,
        supportingText = format.entryLine(row, today),
        image = rememberPhotoPainter(image),
        onClick = edit,
        modifier = Modifier.spokenRow(format.entrySpoken(row, today), stringResource(R.string.repairs_edit), edit),
    )
}

/** The question of **Delete thing**, "Delete the thing Car?", with what goes with it, and **Delete** and **Cancel**. Delete closes it at the first press. */
@Composable
internal fun DeleteThingDialog(question: DeleteThingQuestion, model: ThingViewModel, format: RepairsFormat) {
    ShkDialog(
        title = format.deleteQuestion(question),
        text = format.deleteText(question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.repairs_delete), onClick = model::confirmDelete, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.repairs_cancel), onClick = {}),
        onDismissRequest = model::keep,
    )
}

/**
 * The thing dialog, "New thing" or "Rename thing", with one field,
 * **Name**, and **Save** and **Cancel** (docs/apps/repairs/spec.md, "The
 * thing dialog"). A name that Save refuses says so under the field, and the
 * dialog stays open with it. The keyboard opens on the field, and is asked
 * not to learn the name. Nothing shows while [model] has no dialog.
 */
@Composable
internal fun ThingDialogContent(model: ThingDialogViewModel) {
    val open by model.dialog.collectAsState()
    val dialog = open ?: return
    val format = rememberRepairsFormat()
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (dialog.thing == null) R.string.repairs_new_thing else R.string.repairs_rename_thing),
        confirmAction = ShkDialogAction(text = stringResource(R.string.repairs_save), onClick = model::save, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.repairs_cancel), onClick = {}),
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = dialog.name,
            onValueChange = model::onNameChange,
            label = stringResource(R.string.repairs_name),
            errorText = dialog.problem?.let { nameProblemText(it, format) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.save() }),
            modifier = Modifier.focusRequester(field),
            keyboardLearns = false,
        )
        // In the dialog's own window, once the field is in it.
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** The words under the field **Name**. */
@Composable
private fun nameProblemText(problem: NameProblem, format: RepairsFormat): String = when (problem) {
    NameProblem.MISSING -> stringResource(R.string.repairs_name_missing)
    NameProblem.TOO_LONG -> format.counted(R.plurals.repairs_name_too_long, TextLimits.THING_NAME.most)
    NameProblem.TOO_MANY_THINGS -> format.counted(R.plurals.repairs_too_many_things, RepairsLimits.MOST_THINGS)
    NameProblem.REFUSED -> stringResource(R.string.repairs_thing_not_saved)
}

/** The key of the card "Total". No entry has it as its `id`. */
private const val TOTAL_KEY = "total"
