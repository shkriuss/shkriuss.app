package app.shkriuss.feature.notes

import android.app.Activity
import android.content.Context
import android.database.SQLException
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.PictureTries
import app.shkriuss.core.security.SettingsKeys
import app.shkriuss.core.security.UnreadKeys
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.core.sync.AndroidSyncApp
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.DataAppSync
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.feature.notes.data.NotesDatabase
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
 * Everything of Notes that lives as long as the app: its database, the
 * folder of streams, the repository on them, the adds of files, the reads
 * of files, the images, the one snackbar, the move of the file keys, the
 * clock of the screens, backup and restore, and sync. The app class builds one,
 * calls [start] when the app starts, and hands it out through [NotesHost].
 * Nothing here is found by a lookup: the ViewModels get what they need
 * through their constructors.
 *
 * [crypto] is the app's one `ShkCrypto`, made with [APP_NAME]: its file
 * keys seal the key of every file, its backup keys lock a backup, and its
 * record keys seal what syncs. `gateOpen` is true while the gate of
 * the app lock is open; with [onScreen] it makes [fileKeysUsable].
 * [work] runs the reads and writes and the calls of the Sync app off the
 * main thread, and [zone] is the phone's time zone for the screens.
 * [syncApp] is the Sync app on this phone. Tests pass their own, and an
 * `openStream` whose reads fail.
 */
class NotesServices(
    context: Context,
    /** The file of [database], for the question that shows when it is damaged. */
    val databaseFile: DatabaseFile,
    /** The app's one database. */
    val database: NotesDatabase,
    clock: Clock,
    ids: IdSource,
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    gateOpen: Flow<Boolean>,
    work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
    syncApp: SyncApp = AndroidSyncApp(context),
    /** Opens the stream of a file for reading. */
    openStream: (File) -> InputStream = ::FileInputStream,
) {
    /**
     * The scope of the work that outlives a screen, such as the save when
     * Notes leaves the screen, which an open note's ViewModel runs here.
     */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many screens of Notes are started. Another app can open a second
     * one over the first. Android then starts the screen that comes before
     * it stops the one that goes, also on Back, so one yes or no would end
     * at no with a screen still there.
     */
    private val startedScreens = MutableStateFlow(0)

    /**
     * True while Notes is on the screen and the gate of the app lock is
     * open. Only then may something new load the file keys: an add starts,
     * an open note reads the states of its files, or a file opens for its
     * image or a copy. Away from the screen nothing new starts, also while
     * the gate stays open, as it does with the app lock off
     * (docs/security/crypto-design.md, "Keys in memory", point 5).
     */
    val fileKeysUsable: Flow<Boolean> = combine(startedScreens, gateOpen) { started, open -> started > 0 && open }.distinctUntilChanged()

    /**
     * Held by each add of a file from its key to its record, and by the
     * move of the file keys while it finishes, so the move never ends while
     * a key is wrapped before its record exists.
     */
    private val fileKeys = Mutex()

    /**
     * The notes and the records of their files, and the folder of their
     * streams. After each write of its own but a save, the Sync app is
     * poked; an open note pokes when it closes (docs/apps/notes/spec.md,
     * "Sync", pokes).
     */
    val repository: NotesRepository = NotesRepository(
        database,
        clock,
        ids,
        NoteFileStore(File(context.noBackupFilesDir, ATTACHMENTS_FOLDER), openStream = openStream),
        background = scope,
        changed = { sync.poke() },
        streamMovedIn = { reader.streamMovedIn(it) },
    )

    /** The one snackbar of Notes. When its Undo ends, the move of the file keys goes on. */
    val snackbars: NotesSnackbars = NotesSnackbars(repository, { keyMove.run() }, scope, work, isAdding = { adds.isAddingTo(it) })

    /**
     * The move of the file keys to the recovery key, only while Notes may
     * use the file keys. Once it finished, the records of the files may go:
     * a poke.
     */
    val keyMove: FileKeyMove = FileKeyMove(
        repository,
        crypto,
        fileKeys,
        snackbars,
        work,
        fileKeysUsable,
        scope,
        databaseFile::mayHaveSetAside,
        moved = { sync.poke() },
    )

    /** The adds of files, one at a time, while Notes is on the screen and the gate is open. */
    val adds: FileAdds = FileAdds(
        repository,
        crypto.files,
        fileKeysUsable,
        fileKeys,
        { problem -> snackbars.tell(NotesMessage.NotAdded(problem)) },
        // Read at each add, so it follows the phone's language.
        unnamed = { context.getString(R.string.notes_unnamed_file) },
        scope,
        work,
        afterLastAdd = { noteId -> snackbars.lookAgain(noteId) },
    )

    /** The state of each file, the images and **Save a copy**. */
    val reader: FileReader = FileReader(repository, crypto.files, ::aKeysetIsDamaged, fileKeysUsable, work)

    /** The look through every file before a backup, and what was found of each stream. */
    internal val filesLook: FilesLook = FilesLook(repository, reader, fileKeysUsable, work)

    /** Which images end Notes, kept on this phone only. */
    private val tries = PictureTries(context.getSharedPreferences(PHONE_FILE, Context.MODE_PRIVATE))

    /** The images of files, decoded in memory for the screens. */
    val images: NoteImages = NoteImages(reader, tries, work)

    /** The phone's clock for the screens: a last change shows as a time today, else as a date. */
    val now: NotesNow = NotesNow(clock, scope, zone)

    /**
     * Backup and restore, as the shared dialogs show them. It puts a
     * restore aside in the no-backup files folder, on the same file system
     * as the streams, so a stream moves in by a rename.
     */
    val backups: BackupRunner = BackupRunner(
        context,
        crypto,
        APP_NAME,
        NotesBackup(repository, snackbars, keyMove, filesLook),
        databaseFile,
        // After a restore, the sweep of every start: deleted records are wiped, and the files of deleted and wiped
        // notes go with their note's time. Then the Sync app is poked: the restored records go.
        // A stream that moves in replaces one a read may have found damaged, and an open note reads its files again.
        NotesBackupContent(
            database,
            repository,
            clock,
            ids,
            filesLook,
            streamsCome = ::streamsCome,
            afterRestore = ::afterRestore,
        ),
        clock,
        zone,
        work,
    )

    /**
     * What Settings shows about the recovery key and the app lock. Notes
     * stores files, so only its own move ends a pending move of the file
     * keys, once every file key is sealed again.
     */
    val keys: SettingsKeys = SettingsKeys(crypto, work, UnreadKeys.SAY_SO, moveFileKeys = { keyMove.run() })

    /** Where sync writes a fetched stream: in the no-backup files folder, beside the streams, so it moves in by a rename. */
    internal val fetchFolder: File = File(context.noBackupFilesDir, FETCH_FOLDER)

    /**
     * Sync in Notes: its state in the `sync_` tables of [database], its
     * records sealed with the record keys of [crypto], its streams moved in
     * and out under the lock of the repository's streams. Every file's
     * record waits while the move of the file keys is pending, and a new
     * recovery key runs that move (docs/apps/notes/spec.md, "Sync").
     */
    internal val syncContent = NotesSyncContent(
        database,
        repository,
        clock,
        ids,
        files = NotesSyncFiles(
            database,
            repository,
            fileKeysPending = { crypto.setup.fileKeyMoveIsPending() },
            // Sync's own work: it pokes nothing.
            sealAgain = { keyMove.run(poke = false) },
            fetchFolder = fetchFolder,
        ),
        undoMayBringBack = snackbars::undoMayBringBack,
    )

    /** Sync's side in Notes, which the courier provider answers through. Tests call it as the Sync app would. */
    val syncClient: SyncClient = SyncClient(
        database,
        syncContent,
        SyncKeys.ofSealer(crypto.records),
        clock,
        fetchFolder,
    )

    /** The answers of Notes' courier provider to the Sync app. */
    val courier: CourierAnswers = CourierAnswers(syncClient)

    /** The Sync section of Settings, and the pokes. Notes stores files, so its line can say that they wait for Wi-Fi. */
    val sync: DataAppSync = DataAppSync(syncClient, syncApp, scope, work, clock, zone, hasFiles = true)

    /**
     * Call once in the app class's `onCreate`. Off the main thread, it
     * empties what a restore left behind when the app stopped in the middle
     * of it (`BackupRunner.start`). It sweeps (`NotesRepository.sweep`):
     * deleted records are wiped, the files of deleted and wiped notes go
     * with their note's time, streams that no record needs and every part
     * go, and the write-ahead file is checkpointed. The bytes of a fetch of
     * a deleted file go too, and what is remembered of an image that is not
     * there any more. The old file keys that were kept for a damaged
     * database go, once none is put aside. Then it goes on with a pending
     * move of the file keys. What fails is tried again at the next start.
     *
     * Returns the job that looks at the streams that sync cannot place
     * ([lookAtStreams]). Unlike the rest it has no end: a test that waits
     * for the work of the start leaves it out.
     */
    fun start(): Job {
        backups.start(scope)
        scope.launch {
            sweep()
            tries.forgetMissing(repository.store::has)
            deleteUnneededFileKeys(databaseFile, crypto)
            keyMove.run()
        }
        return scope.launch { lookAtStreams() }
    }

    /**
     * While Notes may use its file keys: reads each stream here that is
     * another one than sync knows for its file, and says whether it is
     * whole, so that sync replaces only a damaged one (docs/apps/notes/spec.md,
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
        val size = database.attachments().find(fileId)?.size ?: return null
        return filesLook.isWholeCopy(fileId, size) { repository.store.open(fileId) }
    }

    /** In the transaction of a restore: sync writes down that the streams of [fileIds] may be others from now on. */
    private suspend fun streamsCome(fileIds: Set<String>) = syncClient.restoreBrings(fileIds)

    /**
     * After a restore: the sweep. Then sync looks again at the streams that
     * did not fit, also at those that the restore brought ([streamsCome]).
     * Then a poke, so the restored records and files go.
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
     * fetch of a file that is deleted go, also while sync is off (spec,
     * "Sync", streams, point 3). What fails is tried again at the next
     * start.
     */
    private suspend fun sweep() {
        try {
            repository.sweep(snackbars)
            syncClient.dropFetchesOfDeleted()
        } catch (_: SQLException) {
            // Tried again at the next start (docs/apps/notes/spec.md, "A write fails").
        }
    }

    /**
     * Call from the `onStart` of each activity with true and from its
     * `onStop` with false. Notes is on the screen while any of them is
     * started, and adds start only then.
     */
    fun onScreen(isShown: Boolean) {
        startedScreens.update { if (isShown) it + 1 else it - 1 }
    }

    /** True if a keyset file that seals file keys, or one the words repair, is damaged: no file opens until it is put right. */
    private fun aKeysetIsDamaged(): Boolean = try {
        val status = crypto.status()
        status.needsRepair || status.filesCanBeGivenUp
    } catch (_: BlobException) {
        false
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/notes/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("notes")

        /** The folder of the streams, in the no-backup files folder. */
        const val ATTACHMENTS_FOLDER: String = "attachments"

        /** The folder where sync writes a stream while it is fetched, until it moves in. */
        const val FETCH_FOLDER: String = "shk-sync-fetch"

        /** The name of Notes' own preferences file. */
        const val PHONE_FILE: String = "app.shkriuss.notes"
    }
}

/**
 * The app class of Notes. Android creates the screens itself, so they
 * reach [NotesServices] through the app class, as the screens of
 * `core/security` reach its `SecurityHost`.
 */
interface NotesHost {
    /** The app's one [NotesServices]. */
    val notes: NotesServices
}

/** The [NotesServices] of the app this screen belongs to. */
val Activity.notesServices: NotesServices
    get() = (application as? NotesHost ?: error("The app class must implement NotesHost")).notes
