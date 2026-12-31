package app.shkriuss.feature.meals.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import app.shkriuss.core.backup.BackupFileWords
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.feature.meals.R

/** The words of Meals in the dialogs of a backup and a restore, which `core/backup` draws. */
internal val MealsBackupWords: BackupWords = BackupWords(
    appName = R.string.meals_app_name,
    counted = R.plurals.meals_meal_count,
    notWiped = R.string.meals_backup_not_wiped_text,
    files = BackupFileWords(
        counted = R.plurals.meals_photo_count,
        checking = R.string.meals_backup_checking_photos,
        leftOut = R.plurals.meals_backup_left_out,
        stillMoving = R.string.meals_backup_photos_moving_text,
        notMovedIn = R.string.meals_restored_photos_left_text,
    ),
)

/**
 * The sections "Backup" ([BackupSectionContent]) and "Security"
 * ([SecuritySectionContent]) of Settings (docs/apps/water/spec.md,
 * "Settings screen", as docs/apps/meals/spec.md, "As in Water, Tasks and
 * Notes", says), with [between] them, the section "Sync". Nothing of them
 * shows until the keys were read once, so no row says "Not set up" for a
 * moment in an app that has its recovery key. While the recovery key
 * cannot be read, its row says that, and everything else shows.
 */
@Composable
internal fun ColumnScope.BackupAndSecuritySections(
    keys: KeysNow?,
    firstNeed: RecoveryKeyFirstNeedState,
    /** What shows between the two: the section "Sync". */
    between: @Composable ColumnScope.() -> Unit = {},
) {
    if (keys == null) return
    BackupSectionContent(keys.recoveryKey, firstNeed)
    between()
    SecuritySectionContent(keys, firstNeed)
}
