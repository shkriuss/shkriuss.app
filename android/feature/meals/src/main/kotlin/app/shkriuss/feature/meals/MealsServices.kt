package app.shkriuss.feature.meals

import android.app.Activity
import android.content.Context
import android.database.SQLException
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Everything of Meals that lives as long as the app: its database, the
 * folder of streams, the repository on them, the making and the reading
 * of photos, the one snackbar, the move of the file keys, the date of
 * the screens, and backup and restore. The app class builds one, calls
 * [start] when the app starts, and hands it out through [MealsHost]. Nothing here is found by
 * a lookup: the ViewModels get what they need through their constructors.
 *
 * [crypto] is the app's one `ShkCrypto`, made with [APP_NAME]: its file
 * keys seal the key of every photo, and its backup keys lock a backup.
 * `gateOpen` is true while the gate of
 * the app lock is open; with [onScreen] it makes [fileKeysUsable]. [work]
 * runs the reads and writes off the main thread, and [zone] is the
 * phone's time zone for the screens.
 */
class MealsServices(
    context: Context,
    /** The app's one database. */
    val database: MealsDatabase,
    clock: Clock,
    ids: IdSource,
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    gateOpen: Flow<Boolean>,
    /** Runs the reads and writes. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /**
     * The scope of the work that outlives a screen, such as the adds of
     * photos, the saves and the drops of new photos, which the form's
     * ViewModel runs here.
     */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** True while a screen of Meals is on the screen, from its start to its stop. */
    private val shown = MutableStateFlow(false)

    /**
     * True while Meals is on the screen and the gate of the app lock is
     * open. Only then may something new load the file keys: a photo's key
     * is made, or the form reads the states of its photos. Away from the
     * screen nothing new starts, also while the gate stays open, as it does
     * with the app lock off (docs/security/crypto-design.md, "Keys in
     * memory", point 5).
     */
    val fileKeysUsable: Flow<Boolean> = combine(shown, gateOpen) { onScreen, open -> onScreen && open }

    /**
     * Held by each photo being made from its key to its stream, and by the
     * move of the file keys while it finishes, so the move never ends while
     * a key is wrapped before its record exists.
     */
    private val fileKeys = Mutex()

    /** The meals and the records of their photos, the folder of their streams and the capture file. */
    val repository: MealsRepository = MealsRepository(
        database,
        clock,
        ids,
        PhotoStore(File(context.noBackupFilesDir, PHOTOS_FOLDER), File(context.noBackupFilesDir, CAMERA_FOLDER)),
        background = scope,
    )

    /** The one snackbar of Meals. When its Undo ends, the move of the file keys goes on. */
    val snackbars: MealsSnackbars = MealsSnackbars(repository, { keyMove.run() }, scope, work)

    /** The move of the file keys to the recovery key, only while Meals may use the file keys. */
    val keyMove: PhotoKeyMove = PhotoKeyMove(repository, crypto, fileKeys, snackbars, work, fileKeysUsable, scope)

    /** The making of photos, while Meals is on the screen and the gate is open. */
    val adds: PhotoAdds = PhotoAdds(repository, crypto.files, fileKeysUsable, fileKeys, work)

    /** The state of each photo, the images and **Save a copy**. */
    val reader: PhotoReader = PhotoReader(repository, crypto.files, ::aKeysetIsDamaged, work)

    /** The date and the minute of the screens: Today moves at midnight. */
    val today: MealsToday = MealsToday(clock, scope, zone)

    /** Whether this run waits for the camera: only then does the camera provider open the capture file. */
    val camera: CameraWait = CameraWait()

    /** Backup and restore, and what Settings shows about the recovery key and the app lock. */
    val backups: MealsBackups = MealsBackups(
        Backups(
            context.contentResolver,
            crypto.backups,
            APP_NAME,
            // After a restore, the sweep of every start: deleted records are wiped, and the photos of deleted and wiped
            // meals go with their meal's time (docs/apps/meals/spec.md, "Backup contents", point 3).
            // A stream that moves in replaces one a read may have found damaged.
            MealsBackupContent(
                database,
                repository,
                clock,
                ids,
                afterRestore = ::sweep,
                streamMovedIn = reader::streamMovedIn,
            ),
            // In the no-backup files folder, next to the keys and the streams, and not in the cache folder, which
            // Android may empty at any time. On the same file system as the streams, so a stream moves in by a rename
            // (docs/architecture/backup-format.md, "Staging").
            File(context.noBackupFilesDir, STAGING_FOLDER),
            clock,
            work,
        ),
        crypto,
        repository,
        snackbars,
        keyMove,
        clock,
        zone,
        work,
    )

    /**
     * Call once in the app class's `onCreate`. Off the main thread, it
     * empties what a restore left behind when the app stopped in the middle
     * of it (`MealsBackups.start`). It removes the capture file of an
     * earlier run, then sweeps (`MealsRepository.sweep`): deleted records
     * are wiped, the photos of deleted and wiped meals go with their meal's
     * time, streams that no record needs and every part go, and the
     * write-ahead file is checkpointed. Then it goes on with a pending move
     * of the file keys. What fails is tried again at the next start.
     */
    fun start() {
        backups.start(scope)
        scope.launch {
            repository.store.removeCapture()
            sweep()
            keyMove.run()
        }
    }

    /** The sweep of every start, also after a restore. What fails is tried again at the next start. */
    private suspend fun sweep() {
        try {
            repository.sweep(snackbars)
        } catch (_: SQLException) {
            // Tried again at the next start (docs/apps/meals/spec.md, "A write fails").
        }
    }

    /** Call from the activity's `onStart` with true and its `onStop` with false. Photos are made only while it is true. */
    fun onScreen(isShown: Boolean) {
        shown.value = isShown
    }

    /** True if a keyset file that seals file keys, or one the words repair, is damaged: no photo opens until it is put right. */
    private fun aKeysetIsDamaged(): Boolean = try {
        val status = crypto.status()
        status.needsRepair || status.filesCanBeGivenUp
    } catch (_: BlobException) {
        false
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/meals/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("meals")

        /** The folder of the streams, in the no-backup files folder. */
        const val PHOTOS_FOLDER: String = "photos"

        /** The folder of the capture file, in the no-backup files folder. */
        const val CAMERA_FOLDER: String = "camera"

        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only `Backups` uses it. */
        private const val STAGING_FOLDER = "shk-restore"
    }
}

/**
 * The app class of Meals. Android creates the screens itself, so they
 * reach [MealsServices] through the app class, as the screens of
 * `core/security` reach its `SecurityHost`.
 */
interface MealsHost {
    /** The app's one [MealsServices]. */
    val meals: MealsServices
}

/** The [MealsServices] of the app this screen belongs to. */
val Activity.mealsServices: MealsServices
    get() = (application as? MealsHost ?: error("The app class must implement MealsHost")).meals
