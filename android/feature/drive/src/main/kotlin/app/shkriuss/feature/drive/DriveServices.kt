package app.shkriuss.feature.drive

import android.app.Activity
import android.content.Context
import android.webkit.MimeTypeMap
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.files.FileAdds
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TrashByAge
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.feature.drive.data.DriveDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * What of Drive lives as long as the app: its database with the folder of
 * the files, the repository on them, the one snackbar, the adding and the
 * reading of files, the trash that empties itself, and the move of the file
 * keys. The app class builds one, calls [start] when the app starts, and
 * hands it to the screens through [DriveHost].
 */
class DriveServices(
    context: Context,
    /** The file of [database], with the folder of the files. The same one opened [database]: a damaged database is put aside with its files. */
    val databaseFile: DatabaseWithFiles,
    /** The app's one database. */
    val database: DriveDatabase,
    /** The app's clock, which the days left in the trash follow. */
    val clock: Clock,
    ids: IdSource,
    /** The app's one `ShkCrypto`, made with [APP_NAME]. Its file keys seal the key of each file. */
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    val gateOpen: Flow<Boolean>,
    /** Where the reads and writes run, off the main thread. Tests pass their own. */
    val work: CoroutineContext = Dispatchers.IO,
    /** Opens the stream of a file. Tests pass one that fails. */
    openStream: (File) -> InputStream = ::FileInputStream,
    /** The bytes that are free now where a folder is, or 0 if Android cannot tell. */
    val freeBytes: (File) -> Long = File::getUsableSpace,
    /** The phone's time zone, in which days and times show. */
    val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** The scope of what outlives a screen: the adding of files, a move, an erase and an Undo. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many screens of Drive are started. Another app can open a second
     * one over the first, and Android starts the one that comes before it
     * stops the one that goes. So one yes or no would not do.
     */
    private val startedScreens = MutableStateFlow(0)

    private val isOnScreen: Flow<Boolean> = startedScreens.map { it > 0 }.distinctUntilChanged()

    /**
     * True while Drive is on the screen and its gate is open. Only then may
     * a file key be loaded (docs/security/crypto-design.md, "Keys in
     * memory", point 5). With the app lock off, the gate stays open also
     * while Drive is away.
     */
    val fileKeysUsable: Flow<Boolean> = combine(isOnScreen, gateOpen) { isShown, isOpen -> isShown && isOpen }.distinctUntilChanged()

    /** Held while a file is added, from its key to its stream, and while the move of the file keys ends. */
    private val fileKeys = Mutex()

    /** What stays on this phone only: the order of the lists, and the numbers of the trash and of the adding. */
    val phone: DriveOnPhone = DriveOnPhone.of(context)

    /** The folders and the files. */
    val repository: DriveRepository = DriveRepository(database, clock, ids, StreamStore(databaseFile), background = scope)

    /** The one snackbar, which every screen shares. When its Undo ends, the move of the file keys goes on. */
    val snackbars: DriveSnackbars = DriveSnackbars(repository, scope, work) { keyMove.run() }

    /** The move of the file keys to the recovery key. It runs at each start, after files were added, after each Undo, and after a screen of `core/security`. */
    val keyMove: FileKeyMove = FileKeyMove(repository.files, crypto, fileKeys, snackbars, work, fileKeysUsable, scope, databaseFile)

    /** The adding of picked files, with its line above the lists. */
    val adds: FileAdds<String, PickedRecord> = FileAdds(
        DriveAdds(repository, noName = { context.getString(R.string.file_without_name) }, typeOfEnding = MimeTypeMap.getSingleton()::getMimeTypeFromExtension),
        PickedFileWriter(
            repository.files,
            crypto.files,
            fileKeysUsable,
            fileKeys,
            work,
            mostBytes = DriveLimits.MOST_BYTES,
            keepFree = DriveLimits.KEEP_FREE_BYTES,
            freeBytes = freeBytes,
        ),
        phone.files,
        fileKeysUsable,
        scope,
        work,
        allAdded = { added, _ -> snackbars.tell(DriveMessage.FilesAdded(added)) },
        ended = {
            trash.look()
            keyMove.run()
        },
    )

    /** What empties the trash after 30 days. */
    val trash: TrashByAge = TrashByAge(phone.files, clock, isBusy = { adds.isBusy }, eraseOlder = repository::eraseOlder)

    /** Whether a file can be opened, its content, and **Save a copy**. */
    val reader: StreamReader = StreamReader(repository.files, crypto, fileKeysUsable, work, openStream)

    /** Whether each file that shows can be opened. */
    val states: FileStates = FileStates(reader)

    /** The text of a file, for its view. */
    val texts: TextFiles = TextFiles(reader, states, fileKeysUsable, work)

    /** **Save a copy**. */
    val copies: DriveCopies = DriveCopies(reader, states, snackbars, scope, work)

    /** The language that orders the names. */
    val language: PhoneLanguage = PhoneLanguage()

    /** The work of [start]. Unlike the look each hour it has an end: a test of the app class waits for it. */
    @Volatile
    var workOfTheStart: Job? = null
        private set

    /**
     * Call once in the app class's `onCreate`. Off the main thread it tells
     * the user if Drive stopped while it added files, and removes every
     * stream that no file needs (docs/apps/drive/spec.md, "The trash", point
     * 7). What the database refuses is tried again at the next start
     * ([UndoSnackbars.sweep]). Then the old keys of a damaged database go
     * that is there no more, what is too old in the trash is erased, and the
     * move of the file keys goes on. While Drive shows, it looks at the
     * trash each hour.
     */
    fun start() {
        workOfTheStart = scope.launch {
            adds.lookForInterrupted()
            snackbars.sweep { repository.sweep() }
            deleteUnneededFileKeys(databaseFile, crypto)
            trash.look()
            keyMove.run()
        }
        scope.launch { isOnScreen.collectLatest { if (it) trash.lookEachHour() } }
    }

    /** Call from the `onStart` of each activity with true, and from its `onStop` with false. */
    fun onScreen(isShown: Boolean) {
        startedScreens.update { if (isShown) it + 1 else it - 1 }
        if (isShown) language.check()
    }

    companion object {
        /** The name of the app in keys and backups. The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("drive")
    }
}

/** The app class of Drive. Android makes the screens itself, so they reach [DriveServices] through it. */
interface DriveHost {
    /** The app's one [DriveServices]. */
    val drive: DriveServices
}

/** The [DriveServices] of the app that this screen belongs to. */
val Activity.driveServices: DriveServices
    get() = (application as? DriveHost ?: error("The app class must implement DriveHost")).drive
