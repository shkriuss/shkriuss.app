package app.shkriuss.core.security

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSettingRow

/**
 * The section "Security" of an app's Settings (docs/apps/water/spec.md,
 * "Settings screen"), the same in every app with a recovery key:
 *
 * - **Recovery key** always opens the security screen
 *   ([SecurityScreens.securityIntent]).
 * - **App lock** needs the recovery key. It starts [firstNeed]: with the
 *   key there, the app goes on to the app lock screen at once; without it,
 *   the dialog of ADR 0035 shows first.
 *
 * [keys] is what [KeysViewModel] read. The app draws the section only once
 * there is something: otherwise a row could say "Not set up" for a moment
 * in an app that has its recovery key.
 */
@Composable
fun ColumnScope.SecuritySectionContent(keys: KeysNow, firstNeed: RecoveryKeyFirstNeedState) {
    val context = LocalContext.current
    ShkSectionHeader(stringResource(R.string.sec_settings_section))
    ShkSettingRow(
        name = stringResource(R.string.sec_settings_recovery_key),
        value = stringResource(
            when (keys.recoveryKey) {
                RecoveryKeyLine.NOT_SET_UP -> R.string.sec_settings_recovery_key_not_set_up
                RecoveryKeyLine.UNFINISHED -> R.string.sec_settings_recovery_key_unfinished
                RecoveryKeyLine.SET_UP -> R.string.sec_settings_recovery_key_set_up
                RecoveryKeyLine.NOT_READ -> R.string.sec_settings_recovery_key_not_read
            },
        ),
        onClick = { context.startActivity(SecurityScreens.securityIntent(context)) },
    )
    ShkSettingRow(
        name = stringResource(R.string.sec_settings_app_lock),
        value = stringResource(
            when (keys.appLock) {
                AppLockLine.OFF -> R.string.sec_settings_app_lock_off
                AppLockLine.ON -> R.string.sec_settings_app_lock_on
                AppLockLine.NEEDS_REPAIR -> R.string.sec_settings_app_lock_needs_repair
            },
        ),
        onClick = { firstNeed.start(RecoveryKeyNeed.APP_LOCK) },
    )
}
