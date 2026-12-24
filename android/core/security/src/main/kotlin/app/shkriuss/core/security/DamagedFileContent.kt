package app.shkriuss.core.security

import android.app.Activity
import android.content.Intent
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.SetAsideFile
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkLoadingState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkStateAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/**
 * Shows an app's [content], or, while its database [file] is damaged, one
 * question in its place: **Try again** or **Start empty**. Every app with a
 * database puts its screens in it, inside [AppLockGate]:
 *
 * ```kotlin
 * AppLockGate { DamagedFileGate(services.databaseFile, WaterDamagedFile) { WaterScreens(models) } }
 * ```
 *
 * So the question is behind the app lock as every other screen is, and no
 * screen of the app shows records that it could read only in part, or
 * takes a new one that it cannot keep. The question comes at once when
 * SQLite finds the damage, over whatever shows, and at each start until
 * the user chose (docs/architecture/data.md, "A damaged file").
 */
@Composable
fun DamagedFileGate(file: DatabaseFile, words: DamagedFileWords, content: @Composable () -> Unit) {
    val isDamaged by file.isDamaged.collectAsState()
    // Also while all is well: it reads what was put aside, so that the section of Settings is there when Settings opens.
    val model = damagedFileViewModel(file)
    if (isDamaged) DamagedFileQuestion(model, words.of(file.remains)) else content()
}

@Composable
private fun DamagedFileQuestion(model: DamagedFileViewModel, words: DamagedFileWords) {
    val screen by model.state.collectAsState()
    ShkScreen {
        if (screen.checking) {
            ShkLoadingState(text = stringResource(R.string.sec_damaged_checking), modifier = Modifier.weight(1f))
        } else {
            ShkErrorState(
                title = stringResource(words.title),
                body = stringResource(words.body),
                action = ShkStateAction(stringResource(R.string.sec_try_again), model::tryAgain),
                secondAction = ShkStateAction(stringResource(R.string.sec_damaged_start_empty), model::askToStart),
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (screen.askingToStart) {
        ShkDialog(
            title = stringResource(R.string.sec_damaged_start_empty_question),
            text = stringResource(words.startEmpty),
            confirmAction = ShkDialogAction(stringResource(R.string.sec_damaged_start_empty), model::startEmpty),
            dismissAction = ShkDialogAction(stringResource(R.string.sec_cancel), {}),
            onDismissRequest = model::closeQuestion,
        )
    }
    val activity = LocalActivity.current
    val startAgain = LocalStartAgain.current
    LaunchedEffect(screen.startAgain) { if (screen.startAgain && activity != null) startAgain(activity) }
}

/**
 * The section "Damaged file" of an app's Settings, the first one: a row
 * for each file that **Start empty** put aside, which deletes it after a
 * question. Without one, nothing of the section shows.
 */
@Composable
fun ColumnScope.DamagedFileSection(file: DatabaseFile, words: DamagedFileWords) {
    val model = damagedFileViewModel(file)
    val screen by model.state.collectAsState()
    if (screen.setAside.isNotEmpty()) {
        ShkSectionHeader(stringResource(R.string.sec_damaged_section))
        screen.setAside.forEach { aside ->
            ShkListItem(
                headline = stringResource(R.string.sec_damaged_delete),
                supportingText = stringResource(R.string.sec_damaged_put_aside, dateOf(aside), Formatter.formatShortFileSize(LocalContext.current, aside.bytes)),
                onClick = { model.askToDelete(aside) },
            )
        }
    }
    screen.askingToDelete?.let { aside ->
        ShkDialog(
            title = stringResource(R.string.sec_damaged_delete_question),
            text = stringResource(checkNotNull(words.of(aside.remains).delete), dateOf(aside)),
            confirmAction = ShkDialogAction(stringResource(R.string.sec_damaged_delete_confirm), { model.delete(aside) }, destructive = true),
            dismissAction = ShkDialogAction(stringResource(R.string.sec_cancel), {}),
            onDismissRequest = model::closeQuestion,
        )
    }
}

/** The day [aside] was put aside, such as "22 December 2026", in the phone's format, time zone and language. */
@Composable
private fun dateOf(aside: SetAsideFile): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale) }
    return format.format(Instant.ofEpochMilli(aside.atMillis).atZone(ZoneId.systemDefault()))
}

/** One for the screen: the question and the section share it. */
@Composable
private fun damagedFileViewModel(file: DatabaseFile): DamagedFileViewModel {
    val activity = LocalActivity.current as? ComponentActivity ?: error("The damaged file needs the screen's ComponentActivity")
    return remember(activity) { activity.viewModelOf { DamagedFileViewModel(file, activity.securityHost.crypto) } }
}

/** How the app starts again. A test gives its own, since the real one ends the process. */
internal val LocalStartAgain = staticCompositionLocalOf<(Activity) -> Unit> { ::startAgain }

/**
 * Ends the app's process and opens the app again. What runs has met the
 * damage, such as Room, which may no longer follow the writes, so all of
 * it goes. Both steps are in one turn of the main thread: Android then
 * finds a new screen that waits for a process, and starts one. If a phone
 * does not, the app is closed, and the next start does the same.
 */
private fun startAgain(activity: Activity) {
    val launch = checkNotNull(activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.component)
    activity.startActivity(Intent.makeRestartActivityTask(launch))
    exitProcess(0)
}
