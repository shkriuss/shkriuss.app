package app.shkriuss.feature.meals.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.meals.BackupViewModel
import app.shkriuss.feature.meals.DayViewModel
import app.shkriuss.feature.meals.HistoryViewModel
import app.shkriuss.feature.meals.MealFormViewModel
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.MealsSnackbars
import app.shkriuss.feature.meals.MealsToday
import app.shkriuss.feature.meals.SettingsViewModel
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * The ViewModels of Meals' screens, made once for the activity [owner]
 * and kept while the phone is turned. Meals has no navigation library
 * (ADR 0003, point 2): the three destinations, the open day, the form
 * and its photo view are these ViewModels and the screen's saved state.
 *
 * There is one form, which Today and every day open, so it stays open
 * over whatever shows.
 */
class MealsModels(owner: ViewModelStoreOwner, services: MealsServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    private val provider = ViewModelProvider(
        owner,
        viewModelFactory {
            initializer { DayViewModel(services.repository, services.today, day = null) }
            initializer { HistoryViewModel(services.repository, services.today, createSavedStateHandle()) }
            initializer { OpenDayHolder { day -> DayViewModel(services.repository, services.today, day) } }
            initializer {
                // The form outlives this object when the phone is turned, so it holds the services' parts only.
                MealFormViewModel(
                    services.repository,
                    services.adds,
                    services.camera,
                    services.reader,
                    services.snackbars,
                    services.today,
                    createSavedStateHandle(),
                    services.scope,
                    fileKeysUsable = services.fileKeysUsable,
                    afterClose = { services.keyMove.run() },
                )
            }
            initializer { SettingsViewModel(services.repository) }
            initializer { BackupViewModel(services.backups) }
            initializer { SyncSectionViewModel(services.sync) }
        },
    )

    /** Today: the meals of today, which follows the date at midnight. */
    val today: DayViewModel = provider[DayViewModel::class.java]

    /** History: one row per day with a meal, and the open day. */
    val history: HistoryViewModel = provider[HistoryViewModel::class.java]

    /** The ViewModel of the day open in History. */
    private val openDays: OpenDayHolder = provider[OpenDayHolder::class.java]

    /** The meal form, a bottom sheet, and its photo view. */
    val form: MealFormViewModel = provider[MealFormViewModel::class.java]

    /** Settings: the section Photos. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** Backup and restore, and the rows "Recovery key" and "App lock" of Settings. */
    val backup: BackupViewModel = provider[BackupViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /** The one snackbar of Meals. */
    val snackbars: MealsSnackbars = services.snackbars

    /** The streams of the photos, which say when sync or a restore moved one in. */
    val reader: StreamReader = services.reader

    /** The images of the photos, decoded in memory. */
    val images: PhotoImages = services.images

    /** The address of the capture file, which the camera writes into. */
    val capture: Uri = services.camera.captureUri

    /** True while Meals is on the screen and its gate is open: only then are photos decoded. */
    val fileKeysUsable: Flow<Boolean> = services.fileKeysUsable

    /** The date and the minute of the screens. */
    val clock: MealsToday = services.today

    /** The ViewModel of the open [day]. Another day gets a new one, and the one before goes with its reads. */
    fun dayModel(day: LocalDate): DayViewModel = openDays.modelOf(day)

    /**
     * The clock is read again, so today is right at once, also if the
     * clock or the time zone changed while Meals was away. On the way back
     * from a screen of `core/security` the keys may have changed: Settings
     * reads them again, the move of the file keys goes on, and the form
     * reads the states of its photos again. The section "Sync" asks the
     * Sync app again: this is also the way back from it (Water's spec,
     * "Sync", the line). The activity calls it each time it comes to the
     * front.
     */
    fun check() {
        clock.check()
        backup.refresh()
        sync.refresh()
        form.checkPhotosAgain()
    }

    /**
     * Meals leaves the screen: a snackbar with **Undo** goes, and its Undo
     * ends (docs/apps/meals/spec.md, "Deleting and the wipe", as in Notes).
     * The activity calls it when it stops, but not for a turn of the phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}

/**
 * Keeps the ViewModel of the day open in History, in a store of its own,
 * while the phone is turned. When another day opens, the one before is
 * cleared, so only one open day reads the database at a time.
 */
internal class OpenDayHolder(private val make: (LocalDate) -> DayViewModel) : ViewModel() {
    private val store = ViewModelStore()
    private var shown: LocalDate? = null

    /** The ViewModel of [day], made the first time it is asked for. */
    fun modelOf(day: LocalDate): DayViewModel {
        if (day != shown) {
            store.clear()
            shown = day
        }
        return ViewModelProvider.create(store, viewModelFactory { initializer { make(day) } })[DayViewModel::class]
    }

    override fun onCleared() {
        store.clear()
    }
}
