package app.shkriuss.core.sync

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSwitch
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyNeed

/**
 * The section "Sync" of a data app's Settings (docs/apps/water/spec.md,
 * "Settings screen" and "Sync"), the same in every app that syncs: the
 * switch "Sync with your server", one line under it while sync is on, and
 * **Open Sync** while the Sync app passes the check of the suite. Nothing
 * of it shows until it was read once. [appName] is the app's name, as its
 * words say it: "Install the Sync app to sync Water."
 *
 * Turning the switch on starts [firstNeed] for sync: with the recovery
 * key there, sync turns on at once; without it, the dialog of ADR 0035
 * shows first, and sync turns on once the keys are there. The app's
 * first-need dialog then calls [SyncSectionViewModel.keysAreThere].
 */
@Composable
fun ColumnScope.SyncSectionContent(section: SyncSection, model: SyncSectionViewModel, firstNeed: RecoveryKeyFirstNeedState, appName: String) {
    if (!section.loaded || section.unreadable) return
    val context = LocalContext.current
    val format = rememberSyncLineFormat()
    ShkSectionHeader(stringResource(R.string.appsync_section))
    ShkSwitch(
        text = stringResource(R.string.appsync_switch),
        checked = section.isOn,
        onCheckedChange = { on -> if (on) firstNeed.start(RecoveryKeyNeed.SYNC) else model.turnOff() },
    )
    val line = section.line
    if (section.isOn && line != null) {
        ShkText(
            text = syncLineText(line, section, format, appName),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(top = ShkSpacing.Small, bottom = ShkSpacing.Small),
        )
    }
    if (section.canOpenSync) {
        ShkListItem(headline = stringResource(R.string.appsync_open_sync), onClick = { model.openSync { context.startActivity(it) } })
    }
}

/** The words of [line] (docs/apps/water/spec.md, "The line"), with [appName] where they name the app. */
@Composable
private fun syncLineText(line: SyncLine, section: SyncSection, format: SyncLineFormat, appName: String): String = when (line) {
    SyncLine.InstallSync -> stringResource(R.string.appsync_install, appName)
    SyncLine.UpdateBoth -> stringResource(R.string.appsync_update_both, appName)
    SyncLine.SyncNotRunning -> stringResource(R.string.appsync_not_running)
    SyncLine.KeysNotNow -> stringResource(R.string.appsync_keys_not_now, appName)
    SyncLine.NotJoined -> stringResource(R.string.appsync_not_joined)
    SyncLine.OtherKey -> stringResource(R.string.appsync_other_key, appName)
    SyncLine.UpdateApp -> stringResource(R.string.appsync_update_app, appName)
    SyncLine.EnterNewKey -> stringResource(R.string.appsync_enter_new_key, appName)
    SyncLine.UpdateSyncApp -> stringResource(R.string.appsync_update_sync)
    SyncLine.UpdateServer -> stringResource(R.string.appsync_update_server)
    is SyncLine.ClockOff -> stringResource(R.string.appsync_clock_off, format.clockOff(line.offsetMillis))
    SyncLine.Fault -> stringResource(R.string.appsync_fault)
    is SyncLine.DayLimit -> stringResource(R.string.appsync_day_limit, section.lineTime?.let(format::timeOf).orEmpty())
    SyncLine.Full -> stringResource(R.string.appsync_full)
    SyncLine.CannotReach -> stringResource(R.string.appsync_cannot_reach)
    SyncLine.FilesWaitForWiFi -> stringResource(R.string.appsync_files_wait)
    SyncLine.Comparing -> stringResource(R.string.appsync_comparing)
    SyncLine.HasChanges -> stringResource(R.string.appsync_has_changes)
    is SyncLine.Synced -> {
        val at = section.lineTime
        val today = section.today
        if (at == null || today == null) stringResource(R.string.appsync_not_synced) else stringResource(R.string.appsync_synced, format.syncedWhen(at, today))
    }
    SyncLine.NotSynced -> stringResource(R.string.appsync_not_synced)
}
