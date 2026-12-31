package app.shkriuss.feature.sync.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkProgressBar
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTonalButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.core.sync.SendBlock
import app.shkriuss.feature.sync.AppLine
import app.shkriuss.feature.sync.AppRow
import app.shkriuss.feature.sync.AppsScreen
import app.shkriuss.feature.sync.AppsViewModel
import app.shkriuss.feature.sync.DeviceLine
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.RunStep
import app.shkriuss.feature.sync.SyncProblem
import app.shkriuss.feature.sync.SyncScreenParts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * Apps (docs/apps/sync/spec.md, "Apps"): the device line, **Sync now**,
 * the lines to delete a setup code, and a row for each data app. A tap on
 * a row opens its dialog. [onJoinAgain] is **Join again** and **Join
 * another server** of a problem, with whether to keep the address;
 * [onDevices] opens Devices, for the put-back line. [front] changes each
 * time the screen comes to the front: the data apps are asked then, and
 * when Apps opens.
 */
@Composable
internal fun AppsContent(
    model: AppsViewModel,
    parts: SyncScreenParts,
    format: SyncFormat,
    front: Int,
    onJoinAgain: (keepAddress: Boolean) -> Unit,
    onDevices: () -> Unit,
) {
    val screen by model.state.collectAsState()
    // Apps came to the front, or opened: each data app that a run is not serving is asked for its status, once.
    LaunchedEffect(front) { model.refresh() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var comparing by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbars = rememberShkSnackbarHostState()
    val notSaved = stringResource(R.string.sync_could_not_save)
    LaunchedEffect(screen.notSaved) {
        if (screen.notSaved) {
            // Marked shown once it has gone: marked first, this effect's key would change and take the snackbar away at once.
            snackbars.show(notSaved)
            model.notSavedShown()
        }
    }
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.sync_app_name)) }, scrollable = true, snackbarHostState = snackbars) {
        DeviceLineRow(screen, format, model, onJoinAgain, onDevices)
        ShkFilledButton(
            text = stringResource(if (screen.running) R.string.sync_syncing else R.string.sync_now),
            onClick = model::syncNow,
            enabled = !screen.running,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
        if (screen.runRefused) ShkErrorLine(stringResource(R.string.sync_run_refused), Modifier.padding(top = ShkSpacing.Medium))
        DeleteSetupCodeLines(screen.state.deleteSetupCode, model::setupCodeDeleted)
        ShkSectionHeader(stringResource(R.string.sync_apps))
        val rows = screen.rows
        when {
            rows == null -> Unit
            rows.isEmpty() -> ShkEmptyState(title = stringResource(R.string.sync_no_data_app))
            else -> rows.forEach { row -> AppRowItem(row, screen, format, onOpen = { open = row.app.packageName }) }
        }
    }
    val openRow = screen.rows?.firstOrNull { it.app.packageName == open }
    // On the screen's scope, not the dialog's: the dialog closes at the tap, while the check of the app goes on.
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (openRow != null) {
        AppDialog(
            openRow,
            screen,
            format,
            onOpenApp = { app -> scope.launch { parts.open(context, app) } },
            onCompare = { comparing = openRow.app.packageName },
            onClose = { open = null },
        )
    }
    val compareRow = screen.rows?.firstOrNull { it.app.packageName == comparing }
    // The phone stopped, or a comparison began, while the question showed: Compare would do nothing.
    LaunchedEffect(compareRow?.canCompare) { if (compareRow?.canCompare == false) comparing = null }
    if (compareRow != null && compareRow.canCompare) {
        ShkDialog(
            title = stringResource(R.string.sync_compare_question, compareRow.app.label),
            text = stringResource(R.string.sync_compare_text, compareRow.app.label),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_compare), onClick = { model.compare(compareRow.app) }),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = { comparing = null },
        )
    }
}

/** The device line, one TalkBack item that is read once, politely, when it changes, and the button of a problem. */
@Composable
private fun DeviceLineRow(
    screen: AppsScreen,
    format: SyncFormat,
    model: AppsViewModel,
    onJoinAgain: (keepAddress: Boolean) -> Unit,
    onDevices: () -> Unit,
) {
    val device = screen.device
    ShkText(
        text = deviceLineText(device, screen, format),
        style = ShkTextStyle.Subtitle,
        color = if (device is DeviceLine.Problem) ShkTheme.colors.error else ShkTheme.colors.text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (device !is DeviceLine.Problem) return
    val button = when (device.problem) {
        SyncProblem.CLOSED -> R.string.sync_join_another_server to { onJoinAgain(false) }
        SyncProblem.REMOVED, SyncProblem.NOT_A_DEVICE, SyncProblem.KEYS_GONE -> R.string.sync_join_again to { onJoinAgain(true) }
        SyncProblem.PUT_BACK -> R.string.sync_devices to onDevices
        SyncProblem.DAY_LIMIT -> null
        else -> R.string.sync_try_again to model::tryAgain
    }
    if (button != null) {
        ShkTonalButton(text = stringResource(button.first), onClick = button.second, modifier = Modifier.padding(top = ShkSpacing.Small))
    }
}

@Composable
private fun deviceLineText(device: DeviceLine, screen: AppsScreen, format: SyncFormat): String = when (device) {
    is DeviceLine.Problem -> problemText(device.problem, screen, format)
    DeviceLine.Syncing -> stringResource(R.string.sync_syncing)
    is DeviceLine.Synced -> stringResource(R.string.sync_synced, format.whenWas(device.at, screen.now))
    DeviceLine.NotSynced -> stringResource(R.string.sync_not_synced)
}

/** The line of [problem] (docs/apps/sync/spec.md, "Problems"). */
@Composable
private fun problemText(problem: SyncProblem, screen: AppsScreen, format: SyncFormat): String {
    val state = screen.state
    return when (problem) {
        SyncProblem.CLOSED -> stringResource(R.string.sync_problem_closed)
        SyncProblem.REMOVED -> stringResource(R.string.sync_problem_removed)
        SyncProblem.NOT_A_DEVICE -> stringResource(R.string.sync_problem_not_a_device)
        SyncProblem.KEYS_GONE -> stringResource(R.string.sync_problem_keys_gone)
        SyncProblem.UPDATE_SYNC -> stringResource(R.string.sync_update_sync)
        SyncProblem.UPDATE_SERVER -> stringResource(R.string.sync_update_server)
        SyncProblem.CLOCK -> stringResource(R.string.sync_problem_clock, format.clockOff(state.clockOff ?: 0))
        SyncProblem.FAULT -> stringResource(R.string.sync_problem_fault)
        SyncProblem.DAY_LIMIT -> stringResource(R.string.sync_problem_day_limit, format.time(state.dayWaitUntil ?: 0))
        SyncProblem.FULL -> stringResource(R.string.sync_problem_full)
        SyncProblem.CERTIFICATE_DATES -> stringResource(R.string.sync_problem_certificate_dates)
        SyncProblem.CANNOT_REACH -> state.syncedAt?.let { stringResource(R.string.sync_problem_cannot_reach_since, format.since(it, screen.now)) }
            ?: stringResource(R.string.sync_problem_cannot_reach)
        SyncProblem.PUT_BACK -> stringResource(R.string.sync_problem_put_back)
    }
}

/** One data app: its name, its first line, its counts, and a bar while its files move. One TalkBack item, with the action "Show details". */
@Composable
private fun AppRowItem(row: AppRow, screen: AppsScreen, format: SyncFormat, onOpen: () -> Unit) {
    val label = row.app.label
    val line = row.line?.let { appLineText(it, label, format) }
    val counts = countsText(row, format, stringResource(R.string.sync_counts_separator))
    val spokenSeparator = stringResource(R.string.sync_counts_separator_spoken)
    val spoken = listOfNotNull(label, row.line?.let { appLineSpoken(it, label, format) }, countsText(row, format, spokenSeparator))
        .joinToString(spokenSeparator)
    val details = stringResource(R.string.sync_show_details)
    Column {
        ShkListItem(
            headline = label,
            supportingText = listOfNotNull(line, counts).joinToString("\n").ifEmpty { null },
            onClick = onOpen,
            modifier = Modifier.semantics {
                contentDescription = spoken
                onClick(label = details) {
                    onOpen()
                    true
                }
            },
        )
        val running = row.line as? AppLine.Running
        if (running != null && running.total > 0 && (running.step == RunStep.SENDING_FILES || running.step == RunStep.FETCHING_FILES)) {
            // The row says how far it got: the bar only shows it.
            ShkProgressBar(
                value = (running.done.toDouble() / running.total).toFloat().coerceIn(0f, 1f),
                label = label,
                valueText = format.size(running.done),
                modifier = Modifier
                    .padding(bottom = ShkSpacing.Small)
                    .clearAndSetSemantics {},
            )
        }
    }
}

/** "12 records skipped · 3 records not sent · 1 file did not match", each part only when above 0, or null. */
@Composable
private fun countsText(row: AppRow, format: SyncFormat, separator: String): String? = listOfNotNull(
    row.skipped.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_records_skipped, quantity(it), format.count(it)) },
    row.notSent.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_records_not_sent, quantity(it), format.count(it)) },
    row.filesMismatched.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_files_mismatched, quantity(it), format.count(it)) },
).joinToString(separator).ifEmpty { null }

/** A count as the quantity of a plural. */
private fun quantity(count: Long): Int = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

/** The first line of a row, in the words of the spec, for the app [app]. */
@Composable
internal fun appLineText(line: AppLine, app: String, format: SyncFormat): String = when (line) {
    AppLine.UpdateBoth -> stringResource(R.string.sync_update_both, app)
    AppLine.OpenOnce -> stringResource(R.string.sync_open_once, app)
    AppLine.NoAnswer -> stringResource(R.string.sync_app_did_not_answer, app)
    AppLine.Off -> stringResource(R.string.sync_off_in, app)
    AppLine.CannotUseKeys -> stringResource(R.string.sync_cannot_use_keys, app, app)
    is AppLine.Blocked -> when (line.block) {
        SendBlock.UPDATE_THE_APP, SendBlock.NONE -> stringResource(R.string.sync_update_app, app)
        SendBlock.ENTER_THE_NEW_RECOVERY_KEY -> stringResource(R.string.sync_enter_new_key, app)
        SendBlock.WAITS_FOR_THE_SERVER -> stringResource(R.string.sync_waits_for_server, app)
        SendBlock.SERVER_NAMES_AN_OLDER_KEY -> stringResource(R.string.sync_older_key, app)
    }
    is AppLine.Running -> when (line.step) {
        RunStep.FETCHING -> stringResource(R.string.sync_fetching)
        RunStep.SENDING -> stringResource(R.string.sync_sending)
        RunStep.COMPARING -> stringResource(R.string.sync_comparing_now)
        RunStep.SENDING_FILES -> stringResource(R.string.sync_sending_files, format.size(line.done), format.size(line.total))
        RunStep.FETCHING_FILES -> stringResource(R.string.sync_fetching_files, format.size(line.done), format.size(line.total))
    }
    AppLine.ItemFailed -> stringResource(R.string.sync_item_failed, app)
    AppLine.FilesWaitForWifi -> stringResource(R.string.sync_files_wait)
    is AppLine.ComparisonWaits -> stringResource(R.string.sync_comparison_waits, format.time(line.until))
    AppLine.Comparing -> stringResource(R.string.sync_comparing)
    AppLine.HasChanges -> stringResource(R.string.sync_has_changes)
    AppLine.HasFiles -> stringResource(R.string.sync_has_files)
    AppLine.UpToDate -> stringResource(R.string.sync_up_to_date)
}

/** The first line as TalkBack reads it: sizes in words. */
@Composable
private fun appLineSpoken(line: AppLine, app: String, format: SyncFormat): String = when {
    line is AppLine.Running && line.step == RunStep.SENDING_FILES ->
        stringResource(R.string.sync_sending_files_spoken, format.sizeSpoken(line.done), format.sizeSpoken(line.total))
    line is AppLine.Running && line.step == RunStep.FETCHING_FILES ->
        stringResource(R.string.sync_fetching_files_spoken, format.sizeSpoken(line.done), format.sizeSpoken(line.total))
    else -> appLineText(line, app, format)
}

/**
 * The dialog of a row: its lines, when it last synced, and **Compare
 * everything** (only while sync is on there, it can sync and no
 * comparison runs), **Open Water** (only for an app that passed the check
 * of its certificate) and **Close**.
 */
@Composable
private fun AppDialog(
    row: AppRow,
    screen: AppsScreen,
    format: SyncFormat,
    onOpenApp: (packageName: String) -> Unit,
    onCompare: () -> Unit,
    onClose: () -> Unit,
) {
    val label = row.app.label
    val synced = row.goodAt?.let { stringResource(R.string.sync_last_synced, format.whenWas(it, screen.now)) } ?: stringResource(R.string.sync_not_synced)
    val text = listOfNotNull(row.line?.let { appLineText(it, label, format) }, countsText(row, format, stringResource(R.string.sync_counts_separator)), synced)
        .joinToString("\n")
    // TalkBack reads sizes in words, as on the row.
    val spoken = listOfNotNull(
        row.line?.let { appLineSpoken(it, label, format) },
        countsText(row, format, stringResource(R.string.sync_counts_separator_spoken)),
        synced,
    ).joinToString("\n")
    // An app that failed the check of its certificate is not opened from Sync: it may be another app under the same name.
    val openApp = if (row.passed) {
        ShkDialogAction(stringResource(R.string.sync_open_app, label), onClick = { onOpenApp(row.app.packageName) })
    } else {
        null
    }
    val close = ShkDialogAction(stringResource(R.string.sync_close), onClick = {})
    val compare = if (row.canCompare) ShkDialogAction(stringResource(R.string.sync_compare_everything), onClick = onCompare) else null
    ShkDialog(
        title = label,
        confirmAction = compare ?: openApp ?: close,
        otherAction = if (compare != null) openApp else null,
        dismissAction = if (compare != null || openApp != null) close else null,
        onDismissRequest = onClose,
    ) {
        // The dialog's own text line, drawn here so that TalkBack gets the spoken sizes.
        ShkText(text, color = ShkTheme.colors.textSecondary, modifier = Modifier.semantics { contentDescription = spoken })
    }
}
