package app.shkriuss.photos

import android.app.Application
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.photos.PhotosHost
import app.shkriuss.feature.photos.PhotosServices
import app.shkriuss.feature.photos.PickedPhoto
import app.shkriuss.feature.photos.TakenFrom
import app.shkriuss.feature.photos.TakenTime
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/**
 * What `PhotosApp` gives its activity, on a database in memory and with the
 * keys and the app lock of [app]. What the database and the services do
 * goes through [databaseWork] and [work], which a test can close and wait
 * for.
 */
class TestPhotos(
    app: Application,
    val databaseWork: DatabaseGate = DatabaseGate(),
    val work: DatabaseGate = DatabaseGate(),
    val database: PhotosDatabase = inMemoryTestDatabaseBuilder<PhotosDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseWithFiles = PhotosDatabase.file(app),
) {
    /** Noon on Saturday 26 December 2026, for "Today" and for the days left in the trash. */
    val clock: TestClock = TestClock(LocalDate.of(2026, 12, 26).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())

    /** The free bytes of the phone. */
    @Volatile var free: Long = 48_200_000_000

    private val host = app as SecurityHost

    val services: PhotosServices = PhotosServices(
        app,
        databaseFile,
        database,
        clock,
        TestIdSource(),
        host.crypto,
        gateOpen = host.appLock.gate.map { it == AppGate.OPEN },
        work = work,
        zone = { ZoneOffset.UTC },
        freeBytes = { free },
    )

    /** Adds a photo whose stream nothing can open, and returns its `id`. */
    fun addPhoto(): String = runBlocking {
        val files = services.repository.files
        val photo = NewFile(files.reserveFileId(), 5, WRAPPED_KEY).also(files::keepNewFile)
        check(services.repository.addPhoto(photo, PickedPhoto(albumId = null, "a.jpg", "image/jpeg", TakenTime(0, TakenFrom.FILE))))
        photo.id
    }
}

/** A wrapped key of the right shape. Nothing opens it. */
internal val WRAPPED_KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04) + ByteArray(60)

/** The app class of every test of the screens. */
interface PhotosTestApp : PhotosHost {
    /** The database, the clock and the services of the test. */
    val test: TestPhotos

    override val photos: PhotosServices
        get() = test.services
}

/** Photos with the app lock on, and locked from the start. */
class LockedPhotosApp : LockedAppForTests(PhotosServices.APP_NAME), PhotosTestApp {
    override val test: TestPhotos by lazy { TestPhotos(this) }
}

/** Photos with the app lock on and the app open, so that a test can open a dialog or a menu and lock the app then. */
class AppLockOnPhotosApp : AppLockOnForTests(PhotosServices.APP_NAME), PhotosTestApp {
    override val test: TestPhotos by lazy { TestPhotos(this) }
}

/** Photos with the app lock off, for the screenshots and the tests of the screens. */
class UnlockedPhotosApp : UnlockedAppForTests(PhotosServices.APP_NAME), PhotosTestApp {
    override val test: TestPhotos by lazy { TestPhotos(this) }
}
