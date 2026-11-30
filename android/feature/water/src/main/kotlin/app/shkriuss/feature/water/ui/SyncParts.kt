package app.shkriuss.feature.water.ui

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
import app.shkriuss.feature.water.R
import app.shkriuss.feature.water.SyncLine
import app.shkriuss.feature.water.SyncSection
import app.shkriuss.feature.water.SyncViewModel

/**
 * The section "Sync" of Settings (docs/apps/water/spec.md, "Settings
 * screen" and "Sync"): the switch "Sync with your server", one line under
 * it while sync is on, and **Open Sync** while the Sync app passes the
 * check of the suite. Nothing of it shows until it was read once.
 *
 * Turning the switch on starts [firstNeed] for sync: with the recovery
 * key there, sync turns on at once; without it, the dialog of ADR 0035
 * shows first, and sync turns on once the keys are there.
 */
@Composable
internal fun ColumnScope.SyncSectionContent(section: SyncSection, model: SyncViewModel, firstNeed: RecoveryKeyFirstNeedState, format: WaterFormat) {
    if (!section.loaded) return
    val context = LocalContext.current
    ShkSectionHeader(stringResource(R.string.water_section_sync))
    ShkSwitch(
        text = stringResource(R.string.water_sync_switch),
        checked = section.isOn,
        onCheckedChange = { on -> if (on) firstNeed.start(RecoveryKeyNeed.SYNC) else model.turnOff() },
    )
    val line = section.line
    if (section.isOn && line != null) {
        ShkText(
            text = syncLineText(line, section, format),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(top = ShkSpacing.Small, bottom = ShkSpacing.Small),
        )
    }
    if (section.canOpenSync) {
        ShkListItem(headline = stringResource(R.string.water_open_sync), onClick = { model.openSync { context.startActivity(it) } })
    }
}

/** The words of [line] (spec, "The line"). */
@Composable
private fun syncLineText(line: SyncLine, section: SyncSection, format: WaterFormat): String = when (line) {
    SyncLine.InstallSync -> stringResource(R.string.water_sync_install)
    SyncLine.UpdateBoth -> stringResource(R.string.water_sync_update_both)
    SyncLine.SyncNotRunning -> stringResource(R.string.water_sync_not_running)
    SyncLine.KeysNotNow -> stringResource(R.string.water_sync_keys_not_now)
    SyncLine.NotJoined -> stringResource(R.string.water_sync_not_joined)
    SyncLine.OtherKey -> stringResource(R.string.water_sync_other_key)
    SyncLine.UpdateWater -> stringResource(R.string.water_sync_update_water)
    SyncLine.EnterNewKey -> stringResource(R.string.water_sync_enter_new_key)
    SyncLine.UpdateSyncApp -> stringResource(R.string.water_sync_update_sync)
    SyncLine.UpdateServer -> stringResource(R.string.water_sync_update_server)
    is SyncLine.ClockOff -> stringResource(R.string.water_sync_clock_off, format.clockOff(line.offsetMillis))
    SyncLine.Fault -> stringResource(R.string.water_sync_fault)
    is SyncLine.DayLimit -> stringResource(R.string.water_sync_day_limit, section.lineTime?.let(format::timeOf).orEmpty())
    SyncLine.Full -> stringResource(R.string.water_sync_full)
    SyncLine.CannotReach -> stringResource(R.string.water_sync_cannot_reach)
    SyncLine.Comparing -> stringResource(R.string.water_sync_comparing)
    SyncLine.HasChanges -> stringResource(R.string.water_sync_has_changes)
    is SyncLine.Synced -> {
        val at = section.lineTime
        val today = section.today
        if (at == null || today == null) stringResource(R.string.water_sync_not_synced) else stringResource(R.string.water_sync_synced, format.syncedWhen(at, today))
    }
    SyncLine.NotSynced -> stringResource(R.string.water_sync_not_synced)
}
