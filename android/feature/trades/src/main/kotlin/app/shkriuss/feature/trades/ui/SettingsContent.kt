package app.shkriuss.feature.trades.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.feature.trades.CurrencyOpener
import app.shkriuss.feature.trades.Loading
import app.shkriuss.feature.trades.R

/**
 * Settings (docs/apps/trades/spec.md, "Settings"): one column of items
 * under section headers. The section **Money** has one row, **Currency**,
 * "US dollar (USD)", with "New trades start in this currency." under it; a
 * tap opens the currency dialog, and the currency chosen there becomes the
 * settings currency. Then Backup, Sync and Security, which start
 * [firstNeed], and About, with [versionName], the version name of the
 * installed app, such as `1.0.0`, and Licences, which [onLicences] opens.
 * The [snackbar] says when a choice could not be saved.
 */
@Composable
internal fun SettingsContent(
    models: TradesModels,
    versionName: String,
    snackbar: ShkSnackbarHostState?,
    firstNeed: RecoveryKeyFirstNeedState,
    onLicences: () -> Unit,
) {
    val setting by models.settings.state.collectAsState()
    val keys by models.keys.state.collectAsState()
    val sync by models.sync.state.collectAsState()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.trades_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, TradesDamagedFile)
        ShkSectionHeader(stringResource(R.string.trades_section_money))
        when (setting.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.trades_could_not_open))
            Loading.DONE -> CurrencyRow(setting.currency) {
                models.currencyDialog.open(CurrencyOpener.SETTINGS, setting.currency, models.settings::onCurrencyChange)
            }
        }
        // Nothing until the keys were read once, so no row says "Not set up" for a moment in an app that has its recovery key.
        // The three show together, so that none comes in above a row that a finger is on.
        keys?.takeIf { sync.loaded }?.let {
            BackupSectionContent(it.recoveryKey, firstNeed)
            SyncSectionContent(sync, models.sync, firstNeed, stringResource(R.string.trades_app_name))
            SecuritySectionContent(it, firstNeed)
        }
        ShkSectionHeader(stringResource(R.string.trades_section_about))
        ShkListItem(headline = stringResource(R.string.trades_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}

/** The row **Currency**, with what it is for under its value. TalkBack reads it as one item. */
@Composable
private fun CurrencyRow(currency: String, onClick: () -> Unit) {
    val name = stringResource(R.string.trades_currency)
    val value = rememberTradesFormat().currencyRow(currency)
    val help = stringResource(R.string.trades_currency_help)
    val spoken = stringResource(R.string.trades_spoken_parts, stringResource(R.string.trades_spoken_parts, name, value), help)
    ShkListItem(
        headline = name,
        supportingText = "$value\n$help",
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}
