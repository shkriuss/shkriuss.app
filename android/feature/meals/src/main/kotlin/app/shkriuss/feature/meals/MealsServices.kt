package app.shkriuss.feature.meals

import android.app.Activity
import android.content.Context
import android.database.SQLException
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.core.sync.AndroidSyncApp
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.DataAppSync
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Everything of Meals that lives as long as the app: its database, the
 * folder of streams, the repository on them, the making and the reading
 * of photos, the one snackbar, the move of the file keys, the date of
 * the screens, backup and restore, and sync. The app class builds one,
 * calls [start] when the app starts, and hands it out through
 * [MealsHost]. Nothing here is found by a lookup: the ViewModels get what
 * they need through their constructors.
 *
 * [crypto] is the app's one `ShkCrypto`, made with [APP_NAME]: its file
 * keys seal the key of every photo, its backup keys lock a backup, and
 * its record keys seal what syncs. `gateOpen` is true while the gate of
 * the app lock is open; with [onScreen] it makes [fileKeysUsable]. [work]
 * runs the reads and writes and the calls of the Sync app off the main
 * thread, and [zone] is the phone's time zone for the screens. [syncApp]
 * is the Sync app on this phone. [openStream] opens the stream file of a
 * photo to show it, to check it and to back it up. Tests pass their own.
 */
class MealsServices(
    context: Context,
    /** The file of [database], for the question that shows when it is damaged, with the folder of the streams. */
    val databaseFile: DatabaseWithFiles,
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
    syncApp: SyncApp = AndroidSyncApp(context),
    openStream: (File) -> InputStream = ::FileInputStream,
) {
    /**
     * The scope of the work that outlives a screen, such as the adds of
     * photos, the saves and the drops of new photos, which the form's
     * ViewModel runs here.
     */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many screens of Meals are started. Another app can open a second
     * one over the first. Android then starts the screen that comes before
     * it stops the one that goes, also on Back, so one yes or no would end
     * at no with a screen still there.
     */
    private val startedScreens = MutableStateFlow(0)

    /**
     * True while Meals is on the screen and the gate of the app lock is
     * open. Only then may something new load the file keys: a photo's key
     * is made, or the form reads the states of its photos. Away from the
     * screen nothing new starts, also while the gate stays open, as it does
     * with the app lock off (docs/security/crypto-design.md, "Keys in
     * memory", point 5).
     */
    val fileKeysUsable: Flow<Boolean> = combine(startedScreens, gateOpen) { started, open -> started > 0 && open }.distinctUntilChanged()

    /**
     * Held by each photo being made from its key to its stream, and by the
     * move of the file keys while it finishes, so the move never ends while
     * a key is wrapped before its record exists.
     */
    private val fileKeys = Mutex()

    /**
     * The capture files, one for each open camera, and whether this run
     * waits for that camera: only then does the camera provider open the
     * file. The authority of the provider is that of the manifest.
     */
    val camera: PhotoCamera = PhotoCamera(File(context.noBackupFilesDir, CAMERA_FOLDER), authority = context.packageName + CAMERA_AUTHORITY_END)

    /**
     * The meals and the records of their photos, and the folder of their
     * streams. After each write of its own that
     * wrote, a wipe too, the Sync app is poked, but not for what sync
     * itself took (docs/apps/meals/spec.md, "Sync", point 7). A stream
     * that sync moves in replaces one a read may have found damaged.
     */
    val repository: MealsRepository = MealsRepository(
        database,
        clock,
        ids,
        StreamStore(databaseFile),
        background = scope,
        changed = { sync.poke() },
        streamMovedIn = { reader.streamMovedIn(it) },
    )

    /** The one snackbar of Meals. When its Undo ends, the move of the file keys goes on. */
    val snackbars: MealsSnackbars = MealsSnackbars(repository, { keyMove.run() }, scope, work)

    /**
     * The move of the file keys to the recovery key, only while Meals may
     * use the file keys. Once it finished, the records of the photos may
     * go: a poke.
     */
    val keyMove: FileKeyMove = FileKeyMove(
        repository,
        crypto,
        fileKeys,
        snackbars,
        work,
        fileKeysUsable,
        scope,
        databaseFile,
        moved = { sync.poke() },
    )

    /** The making of photos, while Meals is on the screen and the gate is open. */
    val adds: PhotoAdds = PhotoAdds(repository, crypto.files, fileKeysUsable, fileKeys, work, MealLimits.MOST_ALL_PHOTO_BYTES)

    /** The state of each photo, and **Save a copy**. */
    val reader: StreamReader = StreamReader(repository, crypto, fileKeysUsable, work, openStream)

    /** The look through every photo before a backup, and what a restore asks about a photo that is here. */
    internal val filesLook: FilesLook = FilesLook(repository, reader, fileKeysUsable, work)

    /** The images of the photos, decoded in memory. */
    val images: PhotoImages = PhotoImages(reader, work)

    /** The date and the minute of the screens: Today moves at midnight. */
    val today: MealsToday = MealsToday(clock, scope, zone)

    /** Backup and restore, and what Settings shows about the recovery key and the app lock. */
    val backups: MealsBackups = MealsBackups(
        Backups(
            context.contentResolver,
            crypto.backups,
            APP_NAME,
            // After a restore, the sweep of every start: deleted records are wiped, and the photos of deleted and wiped
            // meals go with their meal's time (docs/apps/meals/spec.md, "Backup contents", point 3).
            MealsBackupContent(
                database,
                repository,
                clock,
                ids,
                filesLook,
                streamsCome = ::streamsCome,
                afterRestore = ::afterRestore,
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
        camera,
        keyMove,
        filesLook,
        clock,
        zone,
        work,
    )

    /** Where sync writes a fetched stream: in the no-backup files folder, beside the streams, so it moves in by a rename. */
    internal val fetchFolder: File = File(context.noBackupFilesDir, FETCH_FOLDER)

    /**
     * Sync in Meals: its state in the `sync_` tables of [database], its
     * records sealed with the record keys of [crypto], its streams moved in
     * and out under the lock of the repository's streams. Every photo's
     * record waits while the move of the file keys is pending, and a new
     * recovery key runs that move (docs/apps/meals/spec.md, "Sync").
     */
    internal val syncContent = MealsSyncContent(
        database,
        repository,
        clock,
        ids,
        fileKeysPending = { crypto.setup.fileKeyMoveIsPending() },
        // Sync's own work: it pokes nothing.
        sealAgain = { keyMove.run(poke = false) },
        undoMayBringBack = snackbars::undoMayBringBack,
        fetchFolder = fetchFolder,
    )

    /** Sync's side in Meals, which the courier provider answers through. Tests call it as the Sync app would. */
    val syncClient: SyncClient = SyncClient(
        database,
        syncContent,
        SyncKeys.ofSealer(crypto.records),
        clock,
        fetchFolder,
    )

    /** The answers of Meals' courier provider to the Sync app. */
    val courier: CourierAnswers = CourierAnswers(syncClient)

    /** The Sync section of Settings, and the pokes. Meals stores photos, so its line can say that they wait for Wi-Fi. */
    val sync: DataAppSync = DataAppSync(syncClient, syncApp, scope, work, clock, zone, hasFiles = true)

    /**
     * Call once in the app class's `onCreate`. Off the main thread, it
     * empties what a restore left behind when the app stopped in the middle
     * of it (`MealsBackups.start`). It removes the capture files of an
     * earlier run, then sweeps (`MealsRepository.sweep`): deleted records
     * are wiped, the photos of deleted and wiped meals go with their meal's
     * time, streams that no record needs and every part go, and the
     * write-ahead file is checkpointed. The bytes of a fetch of a deleted
     * photo go too. The old file keys that were kept for a damaged database
     * go, once none is put aside. Then it goes on with a pending move of
     * the file keys. What fails is tried again at the next start.
     *
     * Returns the job that looks at the streams that sync cannot place
     * ([lookAtStreams]). Unlike the rest it has no end: a test that waits
     * for the work of the start leaves it out.
     */
    fun start(): Job {
        backups.start(scope)
        scope.launch {
            camera.removeLeftCaptures()
            sweep()
            deleteUnneededFileKeys(databaseFile, crypto)
            keyMove.run()
        }
        return scope.launch { lookAtStreams() }
    }

    /**
     * While Meals may use its file keys: reads each stream here that is
     * another one than sync knows for its photo, and says whether it is
     * whole, so that sync replaces only a damaged one (docs/apps/meals/spec.md,
     * "Sync"). It starts when the keys may be used again, and each time
     * sync asks, and stops when that ends. After a look that gave sync
     * something to do, a poke.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun lookAtStreams() = fileKeysUsable.collectLatest { usable ->
        if (!usable) return@collectLatest
        syncClient.streamsToLookAt.collect {
            try {
                if (syncClient.lookAtStreams(::isWhole)) sync.poke()
            } catch (_: SQLException) {
                // Tried again the next time.
            }
        }
    }

    private suspend fun isWhole(fileId: String): Boolean? {
        val size = database.photos().find(fileId)?.size ?: return null
        return filesLook.isWholeCopy(fileId, size) { filesLook.open(fileId) }
    }

    /** In the transaction of a restore: sync writes down that the streams of [fileIds] may be others from now on. */
    private suspend fun streamsCome(fileIds: Set<String>) = syncClient.restoreBrings(fileIds)

    /**
     * After a restore: the sweep. Then sync looks again at the streams that
     * did not fit, also at those that the restore brought ([streamsCome]).
     * Then a poke, so the restored records and photos go.
     */
    private suspend fun afterRestore() {
        sweep()
        try {
            syncClient.lookAgainAfterRestore()
        } catch (_: SQLException) {
            // The restore is done. Each stream still counts as one that does not fit, so the next look settles it.
        }
        sync.poke()
    }

    /**
     * The sweep of every start, also after a restore. Then the bytes of a
     * fetch of a photo that is deleted go, also while sync is off (as
     * Notes' spec, "Sync", streams, point 3). What fails is tried again at
     * the next start.
     */
    private suspend fun sweep() {
        try {
            repository.sweep(snackbars)
            syncClient.dropFetchesOfDeleted()
        } catch (_: SQLException) {
            // Tried again at the next start (docs/apps/meals/spec.md, "A write fails").
        }
    }

    /**
     * Call from the `onStart` of each activity with true and from its
     * `onStop` with false. Meals is on the screen while any of them is
     * started, and photos are made only then.
     */
    fun onScreen(isShown: Boolean) {
        startedScreens.update { if (isShown) it + 1 else it - 1 }
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/meals/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("meals")

        /** The folder of the streams, in the no-backup files folder. */
        const val PHOTOS_FOLDER: String = "photos"

        /** The folder of the capture files, in the no-backup files folder. */
        const val CAMERA_FOLDER: String = "camera"

        /** What follows the package name in the authority of the camera provider, `app.shkriuss.meals.camera`, as in the manifest. */
        private const val CAMERA_AUTHORITY_END = ".camera"

        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only `Backups` uses it. */
        private const val STAGING_FOLDER = "shk-restore"

        /** The folder where sync writes a stream while it is fetched, until it moves in. */
        const val FETCH_FOLDER: String = "shk-sync-fetch"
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
