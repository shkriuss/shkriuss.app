package app.shkriuss.feature.photos

import android.app.Activity
import android.content.Context
import android.text.format.DateFormat
import android.webkit.MimeTypeMap
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.PictureTries
import app.shkriuss.core.photos.PicturesInTurn
import app.shkriuss.core.photos.Thumbnails
import app.shkriuss.core.photos.files.FileAdds
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesOnPhone
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TrashByAge
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.feature.photos.data.PhotosDatabase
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
 * What of Photos lives as long as the app: its database with the folder of
 * the photos, the repository on them, the one snackbar, the adding and the
 * reading of photos, the trash that empties itself, and the move of the file
 * keys. The app class builds one, calls [start] when the app starts, and
 * hands it to the screens through [PhotosHost].
 */
class PhotosServices(
    context: Context,
    /** The file of [database], with the folder of the photos. The same one opened [database]: a damaged database is put aside with its photos. */
    val databaseFile: DatabaseWithFiles,
    /** The app's one database. */
    val database: PhotosDatabase,
    clock: Clock,
    ids: IdSource,
    /** The app's one `ShkCrypto`, made with [APP_NAME]. Its file keys seal the key of each photo. */
    private val crypto: ShkCrypto,
    /** True while the gate of the app lock is open. */
    gateOpen: Flow<Boolean>,
    /** Where the reads and writes run, off the main thread. Tests pass their own. */
    val work: CoroutineContext = Dispatchers.IO,
    /** The zone of the phone, for "Today" and for the times that are moments. */
    zone: () -> ZoneId = ZoneId::systemDefault,
    /** Finds the time of a photo. Tests pass one that needs no media service. */
    times: PhotoTimes = PhotoTimes(clock, zone),
    /** Opens the stream of a photo. Tests pass one that fails. */
    openStream: (File) -> InputStream = ::FileInputStream,
    /** The bytes that are free now where a folder is, or 0 if Android cannot tell. */
    val freeBytes: (File) -> Long = File::getUsableSpace,
) {
    /** The scope of what outlives a screen: the adding of photos, an erase and an Undo. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /**
     * How many screens of Photos are started. Another app can open a second
     * one over the first, and Android starts the one that comes before it
     * stops the one that goes. So one yes or no would not do.
     */
    private val startedScreens = MutableStateFlow(0)

    private val isOnScreen: Flow<Boolean> = startedScreens.map { it > 0 }.distinctUntilChanged()

    /**
     * True while Photos is on the screen and its gate is open. Only then may
     * a file key be loaded (docs/security/crypto-design.md, "Keys in
     * memory", point 5). With the app lock off, the gate stays open also
     * while Photos is away.
     */
    val fileKeysUsable: Flow<Boolean> = combine(isOnScreen, gateOpen) { isShown, isOpen -> isShown && isOpen }.distinctUntilChanged()

    /** Held while a photo is added, from its key to its stream, and while the move of the file keys ends. */
    private val fileKeys = Mutex()

    /** What stays on this phone only: the numbers of the trash and of the adding, and whether the dialog about the originals was shown. */
    val phone: FilesOnPhone = FilesOnPhone(context.getSharedPreferences(PHONE_FILE, Context.MODE_PRIVATE))

    /** Which pictures ended the app while they were decoded. */
    private val pictureTries = PictureTries(context.getSharedPreferences(PHONE_FILE, Context.MODE_PRIVATE))

    private val store = StreamStore(databaseFile)

    /** The photos and the albums. */
    val repository: PhotosRepository = PhotosRepository(database, clock, ids, store, background = scope)

    /** The one snackbar, which every screen shares. When its Undo ends, the move of the file keys goes on. */
    val snackbars: PhotosSnackbars = PhotosSnackbars(repository, scope, work) { keyMove.run() }

    /** The move of the file keys to the recovery key. It runs at each start, after photos were added, after each Undo, and after a screen of `core/security`. */
    val keyMove: FileKeyMove = FileKeyMove(repository.files, crypto, fileKeys, snackbars, work, fileKeysUsable, scope, databaseFile)

    /** Whether a photo can be opened, and its content. */
    val reader: StreamReader = StreamReader(repository.files, crypto, fileKeysUsable, work, openStream)

    /** The thumbnails of the photos and videos. Each is made right after its photo is added, or when its square first shows. */
    val thumbnails: Thumbnails = Thumbnails(reader, store, crypto.files, fileKeysUsable, PhotosLimits.THUMBNAIL, PicturesInTurn(pictureTries), work)

    /** What each square that shows a photo shows of it. */
    val looks: SquareLooks = SquareLooks(reader, thumbnails)

    /** The time of the phone, for the screens. */
    val phoneClock: PhoneClock = PhoneClock(clock, zone, { DateFormat.is24HourFormat(context) }, scope)

    /** The adding of picked photos, with its line above the timeline. */
    val adds: FileAdds<String?, PickedPhoto> = FileAdds(
        PhotosAdds(
            repository,
            ExactCopies(repository, reader, fileKeysUsable),
            times,
            noName = { context.getString(R.string.photo_without_name) },
            typeOfEnding = MimeTypeMap.getSingleton()::getMimeTypeFromExtension,
            makeThumbnail = { file, photo -> thumbnails.make(file.id, file.size, photo.mimeType) },
        ),
        PickedFileWriter(
            repository.files,
            crypto.files,
            fileKeysUsable,
            fileKeys,
            work,
            mostBytes = PhotosLimits.MOST_BYTES,
            keepFree = PhotosLimits.KEEP_FREE_BYTES,
            freeBytes = freeBytes,
        ),
        phone,
        fileKeysUsable,
        scope,
        work,
        allAdded = { added, hereAlready -> snackbars.tell(PhotosMessage.Added(added, hereAlready)) },
        ended = {
            trash.look()
            keyMove.run()
        },
    )

    /** What empties the trash after 30 days. */
    val trash: TrashByAge = TrashByAge(phone, clock, isBusy = { adds.isBusy }, eraseOlder = repository::eraseOlder)

    /** The work of [start]. Unlike the look each hour it has an end: a test of the app class waits for it. */
    @Volatile
    var workOfTheStart: Job? = null
        private set

    /**
     * Call once in the app class's `onCreate`. Off the main thread it tells
     * the user if Photos stopped while it added photos, and removes every
     * stream that no photo needs, and the note of a picture that is gone. What
     * the database refuses is tried again at the next start
     * ([UndoSnackbars.sweep]). Then the old keys of a damaged
     * database go that is there no more, what is too old in the trash is
     * erased, and the move of the file keys goes on. While Photos shows, it
     * looks at the trash each hour.
     */
    fun start() {
        workOfTheStart = scope.launch {
            adds.lookForInterrupted()
            snackbars.sweep { repository.sweep() }
            pictureTries.forgetMissing(store::has)
            deleteUnneededFileKeys(databaseFile, crypto)
            trash.look()
            keyMove.run()
        }
        scope.launch { isOnScreen.collectLatest { if (it) trash.lookEachHour() } }
    }

    /** Call from the `onStart` of each activity with true, and from its `onStop` with false. */
    fun onScreen(isShown: Boolean) {
        startedScreens.update { if (isShown) it + 1 else it - 1 }
    }

    companion object {
        /** The name of the app in keys and backups. The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("photos")

        /** The name of the preferences file in the private storage of the app. */
        const val PHONE_FILE: String = "app.shkriuss.photos"
    }
}

/** The app class of Photos. Android makes the screens itself, so they reach [PhotosServices] through it. */
interface PhotosHost {
    /** The app's one [PhotosServices]. */
    val photos: PhotosServices
}

/** The [PhotosServices] of the app that this screen belongs to. */
val Activity.photosServices: PhotosServices
    get() = (application as? PhotosHost ?: error("The app class must implement PhotosHost")).photos
