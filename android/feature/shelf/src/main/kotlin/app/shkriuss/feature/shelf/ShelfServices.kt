package app.shkriuss.feature.shelf

import android.app.Activity
import android.content.Context
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.security.SettingsKeys
import app.shkriuss.core.security.UnreadKeys
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * What of Shelf lives as long as the app: its database with the folder of
 * the photos, the repository on them, the one snackbar, the camera, the
 * making and the reading of photos, the move of the file keys, backup and
 * restore, and what Settings shows about the keys. The app class builds one,
 * calls [start] when the app starts, and hands it to the screens through
 * [ShelfHost].
 */
class ShelfServices(
    context: Context,
    /** The file of [database], with the folder of the photos. The same one opened [database]: a damaged database is put aside with its photos. */
    val databaseFile: DatabaseWithFiles,
    /** The app's one database. */
    val database: ShelfDatabase,
    clock: Clock,
    ids: IdSource,
    /** The app's one `ShkCrypto`, made with [APP_NAME]. Its file keys seal the key of each photo, and its backup keys lock a backup. */
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    gateOpen: Flow<Boolean>,
    /** Where the reads and writes run, off the main thread. Tests pass their own. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
    /** Opens the stream of a photo. Tests pass one that fails. */
    openStream: (File) -> InputStream = ::FileInputStream,
) {
    /** The scope of what outlives a screen: a Save, the making of a photo, a delete, an Undo and the wipe after it. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many screens of Shelf are started. Another app can open a second
     * one over the first, and Android starts the one that comes before it
     * stops the one that goes. So one yes or no would not do.
     */
    private val startedScreens = MutableStateFlow(0)

    /**
     * True while Shelf is on the screen and its gate is open. Only then may
     * a file key be loaded (docs/security/crypto-design.md, "Keys in
     * memory", point 5). With the app lock off, the gate stays open also
     * while Shelf is away.
     */
    val fileKeysUsable: Flow<Boolean> = combine(startedScreens, gateOpen) { started, isOpen -> started > 0 && isOpen }.distinctUntilChanged()

    /** Held while a photo is made, from its key to its stream, and while the move of the file keys ends. */
    private val fileKeys = Mutex()

    /** The capture files of the camera. The authority is that of the provider in the app's manifest. */
    val camera: PhotoCamera = PhotoCamera(File(context.noBackupFilesDir, CAMERA_FOLDER), authority = context.packageName + CAMERA_AUTHORITY_END)

    /** The places, the items and their photos. */
    val repository: ShelfRepository = ShelfRepository(database, clock, ids, StreamStore(databaseFile), background = scope)

    /** The one snackbar, which every screen shares. When its Undo ends, the move of the file keys goes on. */
    val snackbars: ShelfSnackbars = ShelfSnackbars(repository, scope, work) { keyMove.run() }

    /** The move of the file keys to the recovery key. It runs at each start, after each form and each Undo, and after a screen of `core/security`. */
    val keyMove: FileKeyMove = FileKeyMove(repository.files, crypto, fileKeys, snackbars, work, fileKeysUsable, scope, databaseFile)

    /** The making of photos. */
    val adds: PhotoAdds = PhotoAdds(repository.files, crypto.files, fileKeysUsable, fileKeys, work, ShelfLimits.MOST_ALL_PHOTO_BYTES)

    /** Whether a photo can be opened, its content, and **Save a copy**. */
    val reader: StreamReader = StreamReader(repository.files, crypto, fileKeysUsable, work, openStream)

    /** The look through every photo before a backup, and what a restore asks about a photo that is here. */
    private val look: FilesLook = FilesLook(repository.files, reader, fileKeysUsable, work)

    /** Backup and restore. After a restore comes the sweep of every start. */
    val backups: BackupRunner = BackupRunner(
        context,
        crypto,
        APP_NAME,
        ShelfBackup(repository, snackbars, camera, keyMove, look),
        databaseFile,
        ShelfBackupContent(database, repository.files, clock, ids, look, afterRestore = ::sweep),
        clock,
        zone,
        work,
    )

    /**
     * What Settings shows about the recovery key and the app lock. Shelf
     * stores photos, so only [keyMove] ends a pending move of the file keys.
     * While it is pending, the app lock cannot be turned on and no backup is
     * made.
     */
    val keys: SettingsKeys = SettingsKeys(crypto, work, UnreadKeys.SAY_SO, moveFileKeys = { keyMove.run() })

    /** The images of the photos, decoded in memory. */
    val images: PhotoImages = PhotoImages(reader, work)

    /** The language that orders the names. */
    val language: PhoneLanguage = PhoneLanguage()

    /**
     * Call once in the app class's `onCreate`. Off the main thread it
     * empties what a stopped restore left behind. It removes the capture
     * files that an earlier run left, and sweeps. Then the old keys of a
     * damaged database go that is there no more, and the move of the file
     * keys goes on.
     */
    fun start() {
        backups.start(scope)
        scope.launch {
            camera.removeLeftCaptures()
            sweep()
            deleteUnneededFileKeys(databaseFile, crypto)
            keyMove.run()
        }
    }

    /**
     * Wipes what is deleted and not wiped, and removes every stream that no
     * photo needs (docs/apps/shelf/spec.md, "Deleting and the wipe", point
     * 4). What the database refuses is tried again at the next start
     * ([UndoSnackbars.sweep]).
     */
    private suspend fun sweep() = snackbars.sweep(repository::sweep)

    /** Call from the `onStart` of each activity with true, and from its `onStop` with false. */
    fun onScreen(isShown: Boolean) {
        startedScreens.update { if (isShown) it + 1 else it - 1 }
        if (isShown) language.check()
    }

    companion object {
        /** The name of the app in keys and backups. The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("shelf")

        /** The folder of the capture files, in the no-backup files folder. */
        private const val CAMERA_FOLDER = "camera"

        /** What follows the package name in the authority of the camera provider. */
        private const val CAMERA_AUTHORITY_END = ".camera"
    }
}

/** The app class of Shelf. Android makes the screens itself, so they reach [ShelfServices] through it. */
interface ShelfHost {
    /** The app's one [ShelfServices]. */
    val shelf: ShelfServices
}

/** The [ShelfServices] of the app that this screen belongs to. */
val Activity.shelfServices: ShelfServices
    get() = (application as? ShelfHost ?: error("The app class must implement ShelfHost")).shelf
