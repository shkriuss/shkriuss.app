package app.shkriuss.feature.budget.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupFlow
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.core.money.CurrencyDialogContent
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.budget.BudgetMessage
import app.shkriuss.feature.budget.BudgetSnackbars
import app.shkriuss.feature.budget.Licences
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.offeredUndo

/**
 * Every screen of Budget (docs/apps/budget/spec.md, "As in Water, Tasks
 * and Notes", navigation): Month, Entries and Settings, in a navigation
 * bar under 600dp and a rail from 600dp. Month is the start screen.
 *
 * - Each destination keeps its scroll position, and Month its open
 *   category, when the user switches between them. Changing the
 *   destination ends the **Undo** of a snackbar.
 * - Back from Entries or Settings goes to Month. A form, a dialog or a
 *   category open in place of Month closes first, and so does Licences,
 *   which Settings opens in its own place. Back from Month leaves the app.
 * - The one snackbar of Budget shows on the screen in front, and on the
 *   sheet of the entry form while it is open: a sheet covers the bottom
 *   of the screen under it, and the **Undo** there.
 * - The entry form and the dialogs of a category, a limit and a currency
 *   are drawn once, after the destinations, so each stays open over
 *   whatever shows, and a dialog that a form or a dialog opens comes over
 *   it.
 * - A backup, a restore and the moment the recovery key is first needed
 *   are drawn once, after the destinations ([BackupFlow]), so their
 *   dialogs and the results of the file picker do not depend on which
 *   destination shows.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the open category, the form and the
 * dialogs are in the [BudgetModels]. The activity puts this in
 * `AppLockGate`, and every sheet, dialog and menu of Budget is drawn from
 * inside it. [versionName] is the version name of the installed app, such
 * as `1.0.0`.
 */
@Composable
fun BudgetScreens(models: BudgetModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(BudgetDestination.MONTH) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: BudgetDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    LaunchedEffect(models) { models.closeDialogsWithTheirOpeners() }
    // Back from Entries or Settings goes to Month. On Month, an open category has its own Back, and so has Licences.
    BackHandler(enabled = destination != BudgetDestination.MONTH) { go(BudgetDestination.MONTH) }
    val snackbar = rememberShkSnackbarHostState()
    BudgetSnackbar(models.snackbars, snackbar)
    val form = models.form.state.collectAsState()
    // Not while "Discard your changes?" shows: the sheet has gone then. One place at a time, so TalkBack announces each once.
    val onForm by remember(form) { derivedStateOf { form.value.form?.asksDiscard == false } }
    val onScreen = snackbar.takeIf { !onForm }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    ShkNavigationScaffold(
        destinations = BudgetDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { go(BudgetDestination.entries[it]) },
    ) {
        val licences = destination == BudgetDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                BudgetDestination.MONTH -> MonthContent(models, onScreen)
                BudgetDestination.ENTRIES -> EntriesContent(models, onScreen)
                BudgetDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.budget_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models, versionName, onScreen, firstNeed, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    // In this order, so that a dialog opened from the form or the limit dialog comes over it.
    EntryFormSheet(models, snackbar.takeIf { onForm })
    LimitDialogContent(models)
    CategoryDialogContent(models)
    CurrencyDialogContent(models.currencyDialog)
    BackupFlow(models.backup, firstNeed, BudgetBackupWords, goOnWithSync = models.sync::keysAreThere)
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Budget, in the order the navigation shows them. */
private enum class BudgetDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    MONTH(R.string.budget_month, R.drawable.budget_icon_month),
    ENTRIES(R.string.budget_entries, R.drawable.budget_icon_entries),
    SETTINGS(R.string.budget_settings, R.drawable.budget_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun BudgetSnackbar(snackbars: BudgetSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberBudgetFormat()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { budgetMessageText(it.message, format) },
        offersUndo = { it.message.offeredUndo != null },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}

/** The words of the snackbar [message] (docs/apps/budget/spec.md, "Screens" and "A write fails"). */
@Composable
private fun budgetMessageText(message: BudgetMessage, format: BudgetFormat): String = when (message) {
    is BudgetMessage.EntryDeleted -> stringResource(R.string.budget_entry_deleted)
    is BudgetMessage.CategoryDeleted -> stringResource(R.string.budget_category_deleted)
    BudgetMessage.EntryAdded -> stringResource(R.string.budget_entry_added)
    BudgetMessage.CouldNotChange -> stringResource(R.string.budget_could_not_change)
    // The same words, and Undo with them: the press can be tried again.
    is BudgetMessage.UndoFailed -> stringResource(R.string.budget_could_not_change)
    is BudgetMessage.MonthEnded -> stringResource(R.string.budget_month_ended, format.month(message.month))
    BudgetMessage.CurrencyNotSaved -> stringResource(R.string.budget_currency_not_saved)
}
