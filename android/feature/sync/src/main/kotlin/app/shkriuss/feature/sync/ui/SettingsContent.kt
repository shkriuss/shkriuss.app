package app.shkriuss.feature.sync.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSwitch
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTonalButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.SettingsMessage
import app.shkriuss.feature.sync.SyncSettingsViewModel

/**
 * Sync's Settings (docs/apps/sync/spec.md, "Settings"): Network, with
 * **Files on mobile data**; Server, with its address, **Close the
 * server** and the line of a close that waits; and About, with the version and Licences, which [onLicences]
 * opens. The layout is Water's.
 */
@Composable
internal fun SettingsContent(model: SyncSettingsViewModel, versionName: String, onLicences: () -> Unit) {
    val screen by model.state.collectAsState()
    var closeQuestion by rememberSaveable { mutableStateOf(false) }
    val snackbars = rememberShkSnackbarHostState()
    val unreachable = stringResource(R.string.sync_could_not_reach_try_again)
    val notSaved = stringResource(R.string.sync_could_not_save)
    LaunchedEffect(screen.message) {
        val message = screen.message ?: return@LaunchedEffect
        // Marked shown once it has gone: marked first, this effect's key would change and take the snackbar away at once.
        snackbars.show(if (message == SettingsMessage.UNREACHABLE) unreachable else notSaved)
        model.messageShown(message)
    }
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.sync_settings)) }, scrollable = true, snackbarHostState = snackbars) {
        ShkSectionHeader(stringResource(R.string.sync_section_network))
        ShkSwitch(
            text = stringResource(R.string.sync_files_on_mobile),
            checked = screen.filesOnMobile,
            onCheckedChange = model::setFilesOnMobile,
        )
        ShkText(
            text = stringResource(R.string.sync_files_on_mobile_line),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(top = ShkSpacing.ExtraSmall),
        )

        val address = screen.address
        if (address != null) {
            ShkSectionHeader(stringResource(R.string.sync_section_server))
            ShkListItem(headline = stringResource(R.string.sync_server), supportingText = address)
            if (screen.canClose) {
                ShkListItem(
                    headline = stringResource(R.string.sync_close_the_server),
                    onClick = { closeQuestion = true },
                    enabled = !screen.closing && !screen.cancelling,
                )
            }
            if (screen.closeWaits) CloseWaits(enabled = !screen.cancelling, onCancel = model::cancelClose)
        }

        ShkSectionHeader(stringResource(R.string.sync_section_about))
        ShkListItem(headline = stringResource(R.string.sync_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
    // The question goes when Close is no longer offered, as when a run found this phone stopped.
    LaunchedEffect(screen.canClose) { if (!screen.canClose) closeQuestion = false }
    if (closeQuestion && screen.canClose) {
        ShkDialog(
            title = stringResource(R.string.sync_close_question),
            text = stringResource(R.string.sync_close_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_close_the_server), onClick = model::close, destructive = true),
            dismissAction = ShkDialogAction(stringResource(R.string.sync_cancel), onClick = {}),
            onDismissRequest = { closeQuestion = false },
            modifier = Modifier.ignoresObscuredTaps(),
        )
    }
}

/** The line of a close that got no answer, which TalkBack reads once, politely, when it shows, and its **Cancel**. */
@Composable
private fun CloseWaits(enabled: Boolean, onCancel: () -> Unit) {
    ShkText(
        text = stringResource(R.string.sync_close_waits),
        color = ShkTheme.colors.textSecondary,
        modifier = Modifier
            .padding(top = ShkSpacing.ExtraSmall)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
    // For TalkBack the button says what it cancels.
    val label = stringResource(R.string.sync_cancel_closing)
    ShkTonalButton(
        text = stringResource(R.string.sync_cancel),
        onClick = onCancel,
        modifier = Modifier
            .padding(top = ShkSpacing.Small)
            .semantics { contentDescription = label },
        enabled = enabled,
    )
}
