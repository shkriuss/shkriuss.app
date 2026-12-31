package app.shkriuss.core.security

import androidx.compose.runtime.Composable
import app.shkriuss.core.data.DatabaseFile

/**
 * The one gate around the screens of an app with a database, inside
 * `ShkTheme`:
 *
 * ```kotlin
 * setContent { ShkTheme { DataAppGate(services.databaseFile, WaterDamagedFile) { WaterScreens(models) } } }
 * ```
 *
 * It draws the app lock first ([AppLockGate]), then, while the database
 * [file] is damaged, the question about it in place of [content]
 * ([DamagedFileGate]). The order is not the app's to choose: the question
 * tells that the app holds records, and its answers change them, so it is
 * always behind the app lock.
 */
@Composable
fun DataAppGate(file: DatabaseFile, words: DamagedFileWords, content: @Composable () -> Unit) {
    AppLockGate { DamagedFileGate(file, words, content) }
}
