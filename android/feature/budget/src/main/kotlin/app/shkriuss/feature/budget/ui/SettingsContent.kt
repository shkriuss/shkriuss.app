package app.shkriuss.feature.budget.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.feature.budget.CurrencyOpener
import app.shkriuss.feature.budget.R

/**
 * Settings (docs/apps/budget/spec.md, "Settings"): one column of items
 * under section headers. The section **Money** has one row, **Currency**,
 * "Georgian lari (GEL)", with "New entries and limits start in this
 * currency." under it; a tap opens the currency dialog, and the currency
 * chosen there becomes the settings currency. Then Backup, Sync
 * ([SyncSectionContent] of `core/sync-client`) and Security
 * ([BackupAndSecuritySections]), whose rows start [firstNeed], and About,
 * with [versionName], the version name of the installed app, such as
 * `1.0.0`, and Licences, which [onLicences] opens. The [snackbar] says
 * when a choice could not be saved.
 */
@Composable
internal fun SettingsContent(
    models: BudgetModels,
    versionName: String,
    snackbar: ShkSnackbarHostState,
    firstNeed: RecoveryKeyFirstNeedState,
    onLicences: () -> Unit,
) {
    val money by models.settings.state.collectAsState()
    val keys by models.backup.state.collectAsState()
    val syncSection by models.sync.state.collectAsState()
    val format = rememberBudgetFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.budget_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, BudgetDamagedFile)
        ShkSectionHeader(stringResource(R.string.budget_section_money))
        when {
            !money.loaded -> Unit
            money.failed -> ShkErrorState(title = stringResource(R.string.budget_could_not_open))
            else -> {
                val name = stringResource(R.string.budget_currency)
                val value = format.currencyRow(money.currency)
                val help = stringResource(R.string.budget_currency_help)
                val spoken = stringResource(R.string.budget_spoken_parts, stringResource(R.string.budget_field_spoken, name, value), help)
                ShkListItem(
                    headline = name,
                    supportingText = "$value\n$help",
                    onClick = { models.currencyDialog.open(CurrencyOpener.SETTINGS, money.currency, models.settings::chooseCurrency) },
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
        }

        // The three sections show together, so that none comes in above a row a finger is on.
        if (syncSection.loaded) {
            BackupAndSecuritySections(keys, firstNeed) {
                SyncSectionContent(syncSection, models.sync, firstNeed, stringResource(R.string.budget_sync_app_name))
            }
        }

        ShkSectionHeader(stringResource(R.string.budget_section_about))
        ShkListItem(headline = stringResource(R.string.budget_version), supportingText = versionName)
        ShkListItem(headline = stringResource(R.string.budget_licences), onClick = onLicences)
    }
}

/** One setting: its [name], and its [value] under it. TalkBack reads both: "Recovery key, Not set up". */
@Composable
internal fun SettingItem(name: String, value: String, onClick: () -> Unit) {
    val spoken = stringResource(R.string.budget_field_spoken, name, value)
    ShkListItem(
        headline = name,
        supportingText = value,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}
