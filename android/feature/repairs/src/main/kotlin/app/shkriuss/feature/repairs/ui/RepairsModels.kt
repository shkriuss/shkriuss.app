package app.shkriuss.feature.repairs.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.money.CurrencyDialogViewModel
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.feature.repairs.CurrencyOpener
import app.shkriuss.feature.repairs.EntryFormViewModel
import app.shkriuss.feature.repairs.NextViewModel
import app.shkriuss.feature.repairs.RemindersViewModel
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.RepairsSnackbars
import app.shkriuss.feature.repairs.SettingsViewModel
import app.shkriuss.feature.repairs.Thing
import app.shkriuss.feature.repairs.ThingDialogViewModel
import app.shkriuss.feature.repairs.ThingViewModel
import app.shkriuss.feature.repairs.ThingsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * The ViewModels of Repairs' screens, made once for the activity [owner]
 * and kept while the phone is turned. Repairs has no navigation library
 * (ADR 0003, point 2): the three destinations, the open thing, the form
 * with its photo view and the dialogs are these ViewModels and the
 * screen's saved state.
 *
 * There is one form and one of each dialog, so each stays open over
 * whatever shows.
 */
class RepairsModels(owner: ViewModelStoreOwner, services: RepairsServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    /** Things: the rows of the list. */
    val things: ThingsViewModel

    /** The open thing, with the question of **Delete thing**. */
    val thing: ThingViewModel

    /** The dialog "New thing" or "Rename thing". */
    val thingDialog: ThingDialogViewModel

    /** Next: what is overdue and what is to come. */
    val next: NextViewModel

    /** Settings: the section Photos. */
    val settings: SettingsViewModel

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel

    /** Backup and restore, and the way on once the recovery key is there. */
    val backup: BackupViewModel

    /** The entry form, with its photos and the photo view. */
    val form: EntryFormViewModel

    /** The currency dialog, which the form opens. */
    val currencyDialog: CurrencyDialogViewModel

    /** The line and the question about notifications, and a tap on one. */
    val reminders: RemindersViewModel

    init {
        // The ViewModels outlive this object when the phone is turned, so they hold the parts of the services only, and
        // each other. The form asks for notifications, and a tap on one opens the form: the form finds the other here. The
        // backup reads the keys through the other, so that the rows of Settings follow.
        var reminders: RemindersViewModel? = null
        val provider = with(services) {
            ViewModelProvider(
                owner,
                viewModelFactory {
                    initializer { ThingsViewModel(repository, now, work) }
                    initializer { ThingViewModel(repository, snackbars, now, createSavedStateHandle(), scope, work) }
                    initializer { ThingDialogViewModel(repository, scope, work) }
                    initializer { NextViewModel(repository, now, work) }
                    initializer { SettingsViewModel(repository, work) }
                    initializer { KeysViewModel(keys) }
                    initializer {
                        EntryFormViewModel(
                            repository,
                            adds,
                            camera,
                            reader,
                            snackbars,
                            now,
                            createSavedStateHandle(),
                            scope,
                            work,
                            fileKeysUsable,
                            savedWithNext = { reminders?.ask() },
                            afterClose = { keyMove.run() },
                        )
                    }
                },
            )
        }
        things = provider[ThingsViewModel::class.java]
        thing = provider[ThingViewModel::class.java]
        thingDialog = provider[ThingDialogViewModel::class.java]
        next = provider[NextViewModel::class.java]
        settings = provider[SettingsViewModel::class.java]
        form = provider[EntryFormViewModel::class.java]
        val keys = provider[KeysViewModel::class.java]
        this.keys = keys
        val withOthers = with(services) {
            val form = form
            val thing = thing
            ViewModelProvider(
                owner,
                viewModelFactory {
                    initializer { CurrencyDialogViewModel(form::currenciesInUse, now.reading) }
                    initializer { RemindersViewModel(this@with.reminders, repository, thing::open, form::openEdit, work) }
                    initializer { BackupViewModel(backups, keys::read) }
                },
            )
        }
        currencyDialog = withOthers[CurrencyDialogViewModel::class.java]
        backup = withOthers[BackupViewModel::class.java]
        reminders = withOthers[RemindersViewModel::class.java]
        this.reminders = reminders
    }

    /** The one snackbar of Repairs. */
    val snackbars: RepairsSnackbars = services.snackbars

    /** The streams of the photos, which say when sync or a restore moved one in. */
    internal val reader: StreamReader = services.reader

    /** The images of the photos, decoded in memory. */
    internal val images: PhotoImages = services.images

    /** True while Repairs is on the screen and its gate is open: only then are photos decoded. */
    internal val fileKeysUsable: Flow<Boolean> = services.fileKeysUsable

    /**
     * Reads again what can have changed while Repairs was away: whether
     * notifications can show, whether the photos of the form can be opened,
     * and the recovery key and the app lock, as after a screen of
     * `core/security`. The clock is read by [RepairsServices.onScreen]. The
     * activity calls it each time it comes to the front.
     */
    fun check() {
        reminders.check()
        form.checkPhotos()
        keys.refresh()
    }

    /** **New thing**. Once it is saved, it opens. */
    internal fun newThing() = openOne { thingDialog.openNew(whenAdded = thing::open) }

    /** **Rename** in the menu of the open [thing]. */
    internal fun renameThing(thing: Thing) = openOne { thingDialog.openRename(thing) }

    /** **Delete thing** in the same menu asks first. */
    internal fun askDeleteThing() = openOne { thing.delete() }

    /** **Add an entry** in the open thing [thingId]. */
    internal fun addEntry(thingId: String) = openOne { form.openNew(thingId) }

    /** A tap on the entry [id]. */
    internal fun openEntry(id: String) = openOne { form.openEdit(id) }

    /** The row **Currency** of the form, which shows [currency]. The sheet of a form that closed still slides down: a choice would have nothing left to go to. */
    internal fun chooseCurrency(currency: String) {
        if (form.isTaken) currencyDialog.open(CurrencyOpener.ENTRY_FORM, currency, form::onCurrencyChange)
    }

    /** One form or dialog at a time: of two quick presses on different buttons, as on a tablet, only the first one opens something. */
    private fun openOne(open: () -> Unit) {
        if (!form.isTaken && thingDialog.dialog.value == null && thing.question.value == null) open()
    }

    /**
     * Runs while the screens show. The currency dialog closes when the form
     * closes, as when its entry is deleted elsewhere: a choice made there
     * would have nothing left to go to.
     */
    internal suspend fun closeCurrencyDialogWithForm() =
        form.form.map { it == null }.distinctUntilChanged().filter { it }.collect { currencyDialog.closeIfOpenedBy(CurrencyOpener.ENTRY_FORM) }
}
