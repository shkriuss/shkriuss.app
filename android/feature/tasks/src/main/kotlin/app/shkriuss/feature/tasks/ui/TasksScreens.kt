package app.shkriuss.feature.tasks.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupFlow
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.tasks.Licences
import app.shkriuss.feature.tasks.R
import app.shkriuss.feature.tasks.TappedTask

/**
 * Every screen of Tasks (docs/apps/tasks/spec.md, "As in Water and
 * Reminders", navigation): Today, Lists and Settings in a navigation bar
 * under 600dp and a rail from 600dp. Today is the start screen.
 *
 * - Each destination keeps its scroll position, Lists its open list, and
 *   Today and Lists each their open form, when the user switches between
 *   them.
 * - Back from Lists or Settings goes to Today. A form, a dialog or a list
 *   open in place of Lists closes first: Back from an open list goes to
 *   Lists. So does Licences, which Settings opens in its own place. Back
 *   from Today leaves the app.
 * - A backup, a restore and the moment the recovery key is first needed
 *   are drawn once, after the destinations ([BackupFlow]), so their
 *   dialogs and the results of the file picker do not depend on which
 *   destination shows.
 *
 * A tap on a notification opens Lists, on the task's list, with its form
 * open, or Today if that task is gone (spec, "The notification", point
 * 2). The task is looked up when this is first drawn, that is after the
 * app lock, and once no dialog of a backup or a restore shows. The
 * question for notifications is drawn here, over every destination.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the open list and forms are in the
 * [TasksModels]. The activity puts this in `AppLockGate`, and every sheet
 * and dialog of Tasks is drawn from inside it. [versionName] is the
 * version name of the installed app, such as `1.0.0`.
 */
@Composable
fun TasksScreens(models: TasksModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(TasksDestination.TODAY) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val notifications by models.notifications.state.collectAsState()
    // Drawn only after the app lock. A tapped task is looked up, and its form opens, only once no dialog of a backup or a
    // restore shows: the form would lie over that dialog, and its Delete would change what the backup reads.
    LaunchedEffect(models) {
        models.backup.untilNoDialogShows()
        models.notifications.showing()
    }
    LaunchedEffect(notifications.tapped) {
        when (val tapped = notifications.tapped) {
            null -> return@LaunchedEffect
            is TappedTask.Open -> {
                destination = TasksDestination.LISTS
                models.list.open(tapped.listId)
                models.listForm.openEdit(tapped.task)
            }
            TappedTask.Missing -> destination = TasksDestination.TODAY
        }
        models.notifications.tapOpened()
    }
    // Before the content, so that the Back of an open list, a form, a dialog and that of Licences comes first.
    BackHandler(enabled = destination != TasksDestination.TODAY) { destination = TasksDestination.TODAY }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    ShkNavigationScaffold(
        destinations = TasksDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { destination = TasksDestination.entries[it] },
    ) {
        val licences = destination == TasksDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                TasksDestination.TODAY -> TodayContent(models.today, models.todayForm, models.notifications)
                TasksDestination.LISTS -> ListsContent(models.lists, models.list, models.listName, models.listForm)
                TasksDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.tasks_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models.databaseFile, models.keys, models.sync, firstNeed, versionName, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    NotificationQuestion(models.notifications)
    BackupFlow(models.backup, firstNeed, TasksBackupWords, goOnWithSync = models.sync::keysAreThere)
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Tasks, in the order the navigation shows them. */
private enum class TasksDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    TODAY(R.string.tasks_today, R.drawable.tasks_icon_today),
    LISTS(R.string.tasks_lists, R.drawable.tasks_icon_lists),
    SETTINGS(R.string.tasks_settings, R.drawable.tasks_icon_settings),
}
