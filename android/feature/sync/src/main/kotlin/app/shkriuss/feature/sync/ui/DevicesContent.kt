package app.shkriuss.feature.sync.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkLoadingState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.feature.sync.CodeDialog
import app.shkriuss.feature.sync.DeviceRow
import app.shkriuss.feature.sync.DevicesMessage
import app.shkriuss.feature.sync.DevicesScreen
import app.shkriuss.feature.sync.DevicesViewModel
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.RenameLine

/**
 * Devices (docs/apps/sync/spec.md, "Devices"): the devices that are in,
 * this phone first, and **Add a device**, which shows a code for a new
 * device. A tap on a row opens its dialog: **Rename** and **Leave the
 * server** for this phone, **Remove** for another. [joined] is false
 * while sync stopped: no code can be shown then, a row's dialog offers
 * only **Close**, as the server takes no request of this phone, and a
 * question, **Rename** or a code that showed goes, also the question of
 * **Leave**, which would forget the server without telling it. [front] changes each time the
 * screen comes to the front: the list is read then, unless it is less
 * than a minute old. [now] is the phone's clock, for the dates.
 */
@Composable
internal fun DevicesContent(model: DevicesViewModel, format: SyncFormat, joined: Boolean, front: Int, now: Long, thisPhoneName: String?) {
    val screen by model.state.collectAsState()
    val unreadable = stringResource(R.string.sync_unreadable_name)
    LaunchedEffect(front) { model.refresh(unreadable) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var addQuestion by rememberSaveable { mutableStateOf(false) }
    val snackbars = rememberShkSnackbarHostState()
    val unreachable = stringResource(R.string.sync_could_not_reach_try_again)
    val notSaved = stringResource(R.string.sync_could_not_save)
    LaunchedEffect(screen.message) {
        val message = screen.message ?: return@LaunchedEffect
        // Marked shown once it has gone: marked first, this effect's key would change and take the snackbar away at once.
        snackbars.show(if (message == DevicesMessage.UNREACHABLE) unreachable else notSaved)
        model.messageShown(message)
    }
    val rows = screen.rows
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.sync_devices)) },
        scrollable = rows != null,
        snackbarHostState = snackbars,
        floatingActionButton = if (joined) {
            {
                ShkExtendedFloatingActionButton(
                    text = stringResource(R.string.sync_add_a_device),
                    icon = painterResource(R.drawable.sync_icon_add),
                    onClick = { addQuestion = true },
                    modifier = Modifier.onSizeChanged { buttonHeight = it.height },
                )
            }
        } else {
            null
        },
    ) {
        // The states end above Add a device, so that Try again and the last line of the words, scrolled to, are never under it.
        val aboveTheButton = Modifier.weight(1f).padding(bottom = if (joined) with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large else 0.dp)
        when {
            rows == null && screen.readFailed -> ShkErrorState(
                title = stringResource(R.string.sync_could_not_read_devices),
                action = ShkStateAction(stringResource(R.string.sync_try_again)) { model.refresh(unreadable) },
                modifier = aboveTheButton,
            )
            rows == null -> ShkLoadingState(text = stringResource(R.string.sync_reading_devices), modifier = aboveTheButton)
            else -> {
                if (screen.readFailed) ShkErrorLine(stringResource(R.string.sync_could_not_read_devices), Modifier.padding(top = ShkSpacing.Medium))
                rows.forEach { row -> DeviceItem(row, format, now, unreadable, onOpen = { open = row.id.hex }) }
            }
        }
    }
    // The name of the list read last, which the server holds: the stored one may be older if Sync stopped during a rename.
    val current = screen.rows?.firstOrNull { it.thisPhone }?.name ?: thisPhoneName.orEmpty()
    rows?.firstOrNull { it.id.hex == open }?.let { row ->
        DeviceDialog(
            row = row,
            joined = joined,
            text = rowText(row, format, now),
            title = row.name ?: unreadable,
            onRename = { model.openRename(current) },
            onLeave = { leaving = true },
            onRemove = { removing = row.id.hex },
            onClose = { open = null },
        )
    }
    // Sync stopped while a question, Rename or a code showed: the server takes no request of this phone, so they go.
    // Leave and Leave anyway too: they would forget the server without telling it, and the problem's
    // **Join again** keeps its address. A code too: a closed
    // server voided it, and **New code** would get none. A Save on its way ends first, and its dialog closes then.
    LaunchedEffect(joined, screen.busy) {
        if (!joined) {
            removing = null
            leaving = false
            addQuestion = false
            model.closeRename()
            model.closeCode()
            model.stayJoined()
        }
    }
    if (joined) rows?.firstOrNull { it.id.hex == removing }?.let { row ->
        ShkDialog(
            title = stringResource(R.string.sync_remove_question, row.name ?: unreadable),
            text = stringResource(R.string.sync_remove_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_remove), onClick = { model.remove(row.id) }, destructive = true),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = { removing = null },
            modifier = Modifier.ignoresObscuredTaps(),
        )
    }
    if (screen.renaming && joined) RenameDialog(screen, model)
    if (leaving && joined) {
        ShkDialog(
            title = stringResource(R.string.sync_leave_question),
            text = stringResource(R.string.sync_leave_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_leave), onClick = { model.leave(anyway = false) }, destructive = true),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = { leaving = false },
            modifier = Modifier.ignoresObscuredTaps(),
        )
    }
    if (screen.leaveAnyway && joined) {
        ShkDialog(
            title = stringResource(R.string.sync_leave_anyway_question),
            text = stringResource(if (screen.removalsWait) R.string.sync_leave_anyway_text_removals else R.string.sync_leave_anyway_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_leave_anyway), onClick = { model.leave(anyway = true) }, destructive = true),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = model::stayJoined,
            modifier = Modifier.ignoresObscuredTaps(),
        )
    }
    if (addQuestion && joined) {
        ShkDialog(
            title = stringResource(R.string.sync_add_question),
            text = stringResource(R.string.sync_add_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_show_the_code), onClick = model::showCode),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = { addQuestion = false },
            modifier = Modifier.ignoresObscuredTaps(),
        )
    }
    if (joined) screen.code?.let { CodeDialogContent(it, format, model) }
}

/** One device that is in: its name, and when it was added and last seen. One TalkBack item, with the action "Show details". */
@Composable
private fun DeviceItem(row: DeviceRow, format: SyncFormat, now: Long, unreadable: String, onOpen: () -> Unit) {
    val name = row.name ?: unreadable
    val spoken = if (row.thisPhone) {
        stringResource(R.string.sync_this_phone_spoken, name, format.dateSpoken(row.addedAt))
    } else if (row.seenDay > 0) {
        stringResource(R.string.sync_device_spoken, name, format.dateSpoken(row.addedAt), format.seenDaySpoken(row.seenDay))
    } else {
        stringResource(R.string.sync_device_never_seen_spoken, name, format.dateSpoken(row.addedAt))
    }
    val details = stringResource(R.string.sync_show_details)
    ShkListItem(
        headline = name,
        supportingText = rowText(row, format, now),
        onClick = onOpen,
        modifier = Modifier.semantics {
            contentDescription = spoken
            onClick(label = details) {
                onOpen()
                true
            }
        },
    )
}

/** "This phone · Added 16 Nov 2026", or "Added 2 Oct 2026 · Last seen 14 Nov". */
@Composable
private fun rowText(row: DeviceRow, format: SyncFormat, now: Long): String = when {
    row.thisPhone -> stringResource(R.string.sync_this_phone_added, format.added(row.addedAt))
    row.seenDay > 0 -> stringResource(R.string.sync_added_seen, format.added(row.addedAt), format.seenDay(row.seenDay, now))
    else -> stringResource(R.string.sync_added, format.added(row.addedAt))
}

@Composable
private fun DeviceDialog(
    row: DeviceRow,
    joined: Boolean,
    text: String,
    title: String,
    onRename: () -> Unit,
    onLeave: () -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    val close = ShkDialogAction(stringResource(R.string.sync_close), onClick = {})
    if (!joined) {
        // Sync stopped: Rename, Leave and Remove would only fail.
        ShkDialog(title = title, text = text, confirmAction = close, onDismissRequest = onClose)
    } else if (row.thisPhone) {
        ShkDialog(
            title = title,
            text = text,
            confirmAction = ShkDialogAction(stringResource(R.string.sync_rename), onClick = onRename),
            otherAction = ShkDialogAction(stringResource(R.string.sync_leave_the_server), onClick = onLeave, destructive = true),
            dismissAction = close,
            onDismissRequest = onClose,
        )
    } else {
        ShkDialog(
            title = title,
            text = text,
            confirmAction = ShkDialogAction(stringResource(R.string.sync_remove), onClick = onRemove, destructive = true),
            dismissAction = close,
            onDismissRequest = onClose,
        )
    }
}

/** **Rename**: one field, **Name**. The dialog stays open until the server took the name. */
@Composable
private fun RenameDialog(screen: DevicesScreen, model: DevicesViewModel) {
    ShkDialog(
        title = stringResource(R.string.sync_rename),
        confirmAction = ShkDialogAction(stringResource(R.string.sync_save), onClick = { model.rename(screen.renameText) }, closesDialog = false),
        dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
        onDismissRequest = model::closeRename,
    ) {
        ShkTextField(
            value = screen.renameText,
            onValueChange = model::setRenameText,
            label = stringResource(R.string.sync_name),
            errorText = screen.renameLine?.let { renameLineText(it) },
        )
    }
}

@Composable
private fun renameLineText(line: RenameLine): String = when (line) {
    RenameLine.ENTER_A_NAME -> stringResource(R.string.sync_enter_a_name)
    RenameLine.TOO_LONG -> stringResource(R.string.sync_name_too_long)
    RenameLine.UNREACHABLE -> stringResource(R.string.sync_could_not_reach_try_again)
    RenameLine.NOT_SAVED -> stringResource(R.string.sync_could_not_save)
}

/** "Add a device": the code in two groups of four, until it ends. The dialog blocks screenshots, and its buttons ignore a covered tap. */
@Composable
private fun CodeDialogContent(dialog: CodeDialog, format: SyncFormat, model: DevicesViewModel) {
    BlockScreenshots()
    val title = stringResource(R.string.sync_add_a_device)
    val guard = Modifier.ignoresObscuredTaps()
    when (dialog) {
        CodeDialog.Asking -> ShkDialog(
            title = title,
            text = stringResource(R.string.sync_asking_the_server),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = model::closeCode,
            modifier = guard,
        )
        is CodeDialog.Shown -> ShkDialog(
            title = title,
            text = stringResource(R.string.sync_code_text, format.time(dialog.code.endsAt)),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_done), onClick = {}),
            onDismissRequest = model::closeCode,
            modifier = guard,
        ) {
            CodeGroups(dialog.code.code, format, Modifier.padding(top = ShkSpacing.Medium))
        }
        CodeDialog.Ended -> ShkDialog(
            title = title,
            text = stringResource(R.string.sync_code_ended),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_new_code), onClick = model::showCode, closesDialog = false),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_done), onClick = {}),
            onDismissRequest = model::closeCode,
            modifier = guard,
        )
        CodeDialog.Failed -> ShkDialog(
            title = title,
            text = stringResource(R.string.sync_could_not_get_code),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_try_again), onClick = model::showCode, closesDialog = false),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = model::closeCode,
            modifier = guard,
        )
    }
}

