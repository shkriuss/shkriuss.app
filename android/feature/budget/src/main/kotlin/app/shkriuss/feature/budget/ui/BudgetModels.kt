package app.shkriuss.feature.budget.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.money.CurrencyDialogViewModel
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.budget.BudgetNow
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.BudgetSnackbars
import app.shkriuss.feature.budget.CategoryDialogViewModel
import app.shkriuss.feature.budget.CategoryViewModel
import app.shkriuss.feature.budget.CurrencyOpener
import app.shkriuss.feature.budget.EntriesViewModel
import app.shkriuss.feature.budget.EntryFormViewModel
import app.shkriuss.feature.budget.LimitDialogViewModel
import app.shkriuss.feature.budget.MonthViewModel
import app.shkriuss.feature.budget.SettingsViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The ViewModels of Budget's screens, made once for the activity [owner]
 * and kept while the phone is turned. Budget has no navigation library
 * (ADR 0003, point 2): the three destinations, the open category, the
 * form and the dialogs are these ViewModels and the screen's saved state.
 *
 * There is one form and one of each dialog, which every destination
 * opens, so a form or a dialog stays open over whatever shows.
 */
class BudgetModels(owner: ViewModelStoreOwner, services: BudgetServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    private val provider = ViewModelProvider(
        owner,
        viewModelFactory {
            initializer { MonthViewModel(services.repository, services.shownMonth, services.now) }
            initializer { EntriesViewModel(services.repository, services.shownMonth, services.now) }
            initializer { CategoryViewModel(services.repository, services.snackbars, services.shownMonth, services.now) }
            initializer { EntryFormViewModel(services.repository, services.snackbars, services.now) }
            initializer { CategoryDialogViewModel(services.repository) }
            initializer { LimitDialogViewModel(services.repository, services.snackbars, services.now) }
            initializer { CurrencyDialogViewModel(services.repository::currenciesInUse, services.now.reading) }
            initializer { SettingsViewModel(services.repository, services.snackbars) }
            initializer { KeysViewModel(services.keys) }
            initializer { SyncSectionViewModel(services.sync) }
        },
    )

    /** Month: the cards, the sections and the month bar. */
    val month: MonthViewModel = provider[MonthViewModel::class.java]

    /** Entries: the entries of the shown month by day. */
    val entries: EntriesViewModel = provider[EntriesViewModel::class.java]

    /** The open category, with its menu and the question of **Delete category**. */
    val category: CategoryViewModel = provider[CategoryViewModel::class.java]

    /** The entry form, a bottom sheet. */
    val form: EntryFormViewModel = provider[EntryFormViewModel::class.java]

    /** The dialog of **New category** and **Rename**. */
    val categoryDialog: CategoryDialogViewModel = provider[CategoryDialogViewModel::class.java]

    /** The limit dialog. */
    val limitDialog: LimitDialogViewModel = provider[LimitDialogViewModel::class.java]

    /** The currency dialog, which the form, the limit dialog and Settings open. */
    val currencyDialog: CurrencyDialogViewModel = provider[CurrencyDialogViewModel::class.java]

    /** Settings: the section Money. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    // Backup has a factory of its own: it reads the keys through the ViewModel above, so that the rows follow.
    private val backupProvider = ViewModelProvider(
        owner,
        viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } },
    )

    /** Backup and restore, and the ways on after the recovery key was first needed. */
    val backup: BackupViewModel = backupProvider[BackupViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /** The one snackbar of Budget. */
    val snackbars: BudgetSnackbars = services.snackbars

    /** The phone's clock for the screens. */
    val now: BudgetNow = services.now

    private val repository = services.repository

    /**
     * The clock and the phone's region are read again, so today, this
     * month, a shown month that follows it, and the settings currency
     * while no settings record is stored, are right at once, also if the
     * clock, the time zone, the phone's language or its region changed
     * while Budget was away. Settings reads the keys again: on the way
     * back from a screen of `core/security` the recovery key or the app
     * lock may have changed. The section "Sync" asks the Sync app again:
     * this is also the way back from it (Water's spec, "Sync", the line).
     * The activity calls it each time it comes to the front.
     */
    fun check() {
        now.check()
        repository.checkRegion()
        keys.refresh()
        sync.refresh()
    }

    /**
     * Runs while the screens show. A currency dialog or a new category
     * opened from the form closes when the form closes, or asks "Discard
     * your changes?". A currency dialog opened from the limit dialog closes
     * when that closes. So it is when their entry or category is deleted
     * elsewhere (docs/apps/budget/spec.md, "The entry form", rule 8). A
     * choice made there would have nothing left to go to.
     */
    suspend fun closeDialogsWithTheirOpeners(): Unit = coroutineScope {
        launch {
            form.state.map { it.form?.asksDiscard != false }.distinctUntilChanged().filter { it }.collect {
                currencyDialog.closeIfOpenedBy(CurrencyOpener.FORM)
                categoryDialog.closeIfOpenedByTheForm()
            }
        }
        limitDialog.state.map { it == null }.distinctUntilChanged().filter { it }.collect {
            currencyDialog.closeIfOpenedBy(CurrencyOpener.LIMIT_DIALOG)
        }
    }

    /**
     * Budget leaves the screen: a snackbar with **Undo** goes, and its
     * Undo ends (docs/apps/budget/spec.md, "Deleting and the wipe", point
     * 3). The activity calls it when it stops, but not for a turn of the
     * phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}
