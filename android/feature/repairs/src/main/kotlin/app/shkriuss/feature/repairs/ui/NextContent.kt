package app.shkriuss.feature.repairs.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.repairs.Loaded
import app.shkriuss.feature.repairs.NextRow
import app.shkriuss.feature.repairs.R

/**
 * Next (docs/apps/repairs/spec.md, "Next"): the line about notifications,
 * then every entry with a next one, soonest first, under **Overdue** and
 * **To come**. A section with no entry is left out. One list at every
 * width: a tap opens the entry's form over it, where **Log it** is. The
 * [snackbar] shows on it, or null while it shows elsewhere.
 */
@Composable
internal fun NextContent(models: RepairsModels, snackbar: ShkSnackbarHostState?) {
    val screen by models.next.screen.collectAsState()
    val format = rememberRepairsFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.repairs_next)) }, snackbarHostState = snackbar) {
        val fill = Modifier.weight(1f)
        when (val now = screen) {
            Loaded.Waiting -> Unit
            Loaded.Failed -> ShkErrorState(title = stringResource(R.string.repairs_could_not_open), modifier = fill)
            is Loaded.Ready -> {
                NotificationLine(models.reminders)
                val (overdue, toCome, today) = now.value
                if (overdue.isEmpty() && toCome.isEmpty()) {
                    ShkEmptyState(
                        title = stringResource(R.string.repairs_nothing_to_come),
                        body = stringResource(R.string.repairs_nothing_to_come_body),
                        modifier = fill,
                    )
                } else {
                    val overdueHeading = stringResource(R.string.repairs_overdue)
                    val toComeHeading = stringResource(R.string.repairs_to_come)
                    LazyColumn(fill.fillMaxWidth()) {
                        section(overdueHeading, overdue) { row ->
                            NextItem(row, format.nextLine(row, today), format.nextSpoken(row, today, isOverdue = true), models)
                        }
                        section(toComeHeading, toCome) { row ->
                            NextItem(row, format.nextLine(row, today), format.nextSpoken(row, today, isOverdue = false), models)
                        }
                    }
                }
            }
        }
    }
}

/** The [rows] under their [heading], or nothing with no row. */
private fun LazyListScope.section(heading: String, rows: List<NextRow>, row: @Composable (NextRow) -> Unit) {
    if (rows.isEmpty()) return
    // No entry has a heading as its `id`.
    item(key = heading) { ShkSectionHeader(heading) }
    items(rows, key = { it.entryId }) { row(it) }
}

/** One next one: what was done, and under it [line], "Car · Fri, 24 Dec 2027, 09:00". TalkBack reads it as one item, [spoken]. */
@Composable
private fun NextItem(row: NextRow, line: String, spoken: String, models: RepairsModels) {
    val edit = { models.openEntry(row.entryId) }
    ShkListItem(
        headline = row.title,
        supportingText = line,
        onClick = edit,
        modifier = Modifier.spokenRow(spoken, stringResource(R.string.repairs_edit), edit),
    )
}
