package app.shkriuss.feature.repairs

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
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
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Everything of Repairs that lives as long as the app: the records, the
 * reminders, the photos and their keys, the snackbar, the phone's clock,
 * backup and restore, and what Settings shows about the keys. The app class
 * makes one, calls [start] when the app starts, and gives it to the screens
 * through [RepairsHost].
 */
class RepairsServices(
    context: Context,
    /** The file that [database] was opened from, with the folder of the photos: a damaged database goes aside together with its photos. */
    val databaseFile: DatabaseWithFiles,
    /** The one database. */
    val database: RepairsDatabase,
    clock: Clock,
    ids: IdSource,
    /** The one `ShkCrypto` of the app, made with [APP_NAME]. */
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    gateIsOpen: Flow<Boolean>,
    /** The screen that a tap on a reminder opens, anew and behind the app lock. */
    open: Intent,
    /** The one `Notify` of the app. It is made with [reminders], so it is asked for only once it is needed. */
    notify: () -> Notify,
    /** Where reads and writes run, off the main thread. Tests pass their own, as they do for what follows. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
    openStream: (File) -> InputStream = ::FileInputStream,
) {
    /** The scope of what a closed screen must not cut off: a Save, a photo being made, a delete, an Undo and the wipe after it. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many activities of Repairs are started. It is a count, because
     * another app can start a second one over the first, and then Android
     * starts the new one before it stops the old one.
     */
    private val startedActivities = MutableStateFlow(0)

    /**
     * True while Repairs is on the screen and its gate is open. No file key
     * is loaded otherwise (docs/security/crypto-design.md, "Keys in memory",
     * point 5): with the app lock off, the gate alone is open also while
     * Repairs is away.
     */
    val fileKeysUsable: Flow<Boolean> = combine(startedActivities, gateIsOpen) { started, isOpen -> started > 0 && isOpen }.distinctUntilChanged()

    /** Held while a new photo gets its key and its stream, and while the move of the file keys ends. */
    private val fileKeys = Mutex()

    /** The reminders. The app class gives them to its `Notify`. */
    val reminders: RepairsReminders =
        RepairsReminders(context, database.entries(), ReminderFile.of(context), { PhoneReading(clock.nowMillis(), zone(), Locale.getDefault()) }, open, notify)

    /** The things, the entries and their photos. */
    val repository: RepairsRepository = RepairsRepository(database, clock, ids, StreamStore(databaseFile), reminders, background = scope)

    /** The one snackbar. */
    val snackbars: RepairsSnackbars = RepairsSnackbars(repository, scope, work) { keyMove.run() }

    /** The phone's clock and language for the screens. */
    val now: PhoneNow = PhoneNow(clock, scope, zone)

    /** The capture files of the camera, and the provider that gives each to its camera app. */
    val camera: PhotoCamera = PhotoCamera(File(context.noBackupFilesDir, "camera"), authority = "${context.packageName}.camera")

    /** Makes the photos. */
    val adds: PhotoAdds = PhotoAdds(repository.files, crypto.files, fileKeysUsable, fileKeys, work, RepairsLimits.MOST_PHOTO_BYTES)

    /** Reads the photos, and saves a copy of one. */
    val reader: StreamReader = StreamReader(repository.files, crypto, fileKeysUsable, work, openStream)

    /** Reads every photo before a backup, and says whether a restore may replace one. */
    private val look: FilesLook = FilesLook(repository.files, reader, fileKeysUsable, work)

    /** Decodes the photos for the screens, in memory only. */
    val images: PhotoImages = PhotoImages(reader, work)

    /**
     * Moves the file keys to the recovery key once there is one. It runs at
     * each start, after each form and each Undo, and after a screen of
     * `core/security`.
     */
    val keyMove: FileKeyMove = FileKeyMove(repository.files, crypto, fileKeys, snackbars, work, fileKeysUsable, scope, databaseFile)

    /**
     * Backup and restore. A restore is put aside in the no-backup files
     * folder, on the same file system as the photos, so that each stream
     * moves in by a rename. After it comes the sweep of every start.
     */
    val backups: BackupRunner = BackupRunner(
        context,
        crypto,
        APP_NAME,
        RepairsBackup(repository, snackbars, camera, keyMove, look),
        databaseFile,
        RepairsBackupContent(database, repository.files, clock, ids, look, reminders, afterRestore = ::sweep),
        clock,
        zone,
        work,
    )

    /**
     * What Settings shows about the recovery key and the app lock. Repairs
     * stores photos, so only [keyMove] ends a pending move of the file keys.
     * While it is pending, the app lock cannot be turned on and no backup is
     * made.
     */
    val keys: SettingsKeys = SettingsKeys(crypto, work, UnreadKeys.SAY_SO, moveFileKeys = { keyMove.run() })

    /**
     * Call once, in the `onCreate` of the app class. It mends what a stop
     * left, off the main thread (docs/apps/repairs/spec.md, "Stopped between
     * two writes"): what a restore had put aside and the capture files go,
     * deleted records are wiped, and the streams that no photo needs go. If
     * the database refuses that, the next start tries again. Then the file
     * keys go that only a damaged database needed which is gone, and the
     * move of the file keys goes on. What a stop left of the reminders, the
     * start of `Notify` mends.
     *
     * Gives this work, but for what a restore had put aside, for whoever has
     * to know when it is done.
     */
    fun start(): Job {
        backups.start(scope)
        return scope.launch {
            camera.removeLeftCaptures()
            sweep()
            deleteUnneededFileKeys(databaseFile, crypto)
            keyMove.run()
        }
    }

    /** Wipes what is deleted, and removes what no photo needs. If the database refuses it, the next start tries again. */
    private suspend fun sweep() = snackbars.sweep(repository::sweep)

    /** Call with true from the `onStart` of each activity, and with false from its `onStop`. */
    fun onScreen(isStarted: Boolean) {
        startedActivities.update { if (isStarted) it + 1 else it - 1 }
        // The date, the time zone or the language can have changed while Repairs was away.
        if (isStarted) now.check()
    }

    /** What the app class needs before it has the services. */
    companion object {
        /** The name of Repairs in keys and backups. The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("repairs")
    }
}

/** The app class of Repairs. Android makes the activities itself, so they find the [RepairsServices] through it. */
interface RepairsHost {
    /** The one [RepairsServices] of the app. */
    val repairs: RepairsServices
}

/** The [RepairsServices] of the app that this activity belongs to. */
val Activity.repairsServices: RepairsServices
    get() = (application as? RepairsHost ?: error("The app class must implement RepairsHost")).repairs
