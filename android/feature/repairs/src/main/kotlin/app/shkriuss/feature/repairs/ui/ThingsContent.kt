package app.shkriuss.feature.repairs.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.repairs.Loaded
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.ThingRow
import app.shkriuss.feature.repairs.ThingsScreen
import java.time.LocalDate

/**
 * Things and one thing open (docs/apps/repairs/spec.md, "Things" and "A
 * thing"), by the width of the window:
 *
 * - Under 840dp, Things alone, and a tapped thing in its place, with Back.
 * - From 840dp, `ShkListDetailScaffold`: Things, 360dp wide, with the open
 *   thing marked, and the open thing beside it, or "Choose a thing."
 *
 * The question of **Delete thing** is drawn over both. The [snackbar]
 * shows on the screen in front: the open thing, or Things once it closes,
 * and beside Things from 840dp. It is null while it shows elsewhere.
 */
@Composable
internal fun ThingsContent(models: RepairsModels, snackbar: ShkSnackbarHostState?, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val list by models.things.screen.collectAsState()
    val openId by models.thing.openId.collectAsState()
    val question by models.thing.question.collectAsState()
    val format = rememberRepairsFormat()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    ShkListDetailScaffold(
        detailOpen = openId != null,
        onCloseDetail = models.thing::close,
        list = {
            ThingsPane(
                screen = list,
                models = models,
                format = format,
                openId = openId.takeIf { twoPanes },
                // In one pane, Things shows only while no thing is open, and has the snackbar then.
                snackbar = snackbar.takeIf { !twoPanes },
            )
        },
        detail = { onBack ->
            // Each thing opens at its top, with a state of its own.
            key(openId) { ThingPane(openId, list, models, format, snackbar, onBack) }
        },
        windowWidth = windowWidth,
    )
    question?.let { DeleteThingDialog(it, models.thing, format) }
}

/**
 * Things: the line about notifications, one row per thing, last **Other**
 * while it has an entry, and the floating button **New thing**. From 840dp
 * the thing open beside it, [openId], is marked.
 */
@Composable
private fun ThingsPane(screen: Loaded<ThingsScreen>, models: RepairsModels, format: RepairsFormat, openId: String?, snackbar: ShkSnackbarHostState?) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.repairs_things)) },
        floatingActionButton = { AddButton(R.string.repairs_new_thing, onClick = models::newThing, onHeight = { buttonHeight = it }) },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when (screen) {
            Loaded.Waiting -> Unit
            Loaded.Failed -> ShkErrorState(title = stringResource(R.string.repairs_could_not_open), modifier = stateSpace)
            is Loaded.Ready -> {
                NotificationLine(models.reminders)
                val (rows, today) = screen.value
                if (rows.isEmpty()) {
                    ShkEmptyState(
                        title = stringResource(R.string.repairs_no_things),
                        body = stringResource(R.string.repairs_no_things_body),
                        modifier = stateSpace,
                    )
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(rows, key = { it.thing?.id ?: OTHER }) { row ->
                            val id = row.thing?.id ?: OTHER
                            ThingItem(row, today, format, selected = id == openId, onOpen = { models.thing.open(id) })
                        }
                        roomForButton(room)
                    }
                }
            }
        }
    }
}

/** One thing, or **Other**: its name, and under it "12 entries · Next: Oil change, Fri, 24 Dec 2027". */
@Composable
private fun ThingItem(row: ThingRow, today: LocalDate, format: RepairsFormat, selected: Boolean, onOpen: () -> Unit) {
    val name = row.thing?.name ?: stringResource(R.string.repairs_other)
    ShkListItem(
        headline = name,
        supportingText = format.thingLine(row, today),
        onClick = onOpen,
        selected = selected,
        modifier = Modifier.spokenRow(format.thingSpoken(name, row, today), stringResource(R.string.repairs_open), onOpen),
    )
}
