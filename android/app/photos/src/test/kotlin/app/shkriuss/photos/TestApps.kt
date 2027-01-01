package app.shkriuss.photos

import android.app.Application
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.security.AppGate
import app.shkriuss.core.security.SecurityHost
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/** What `PhotosApp` gives its activity, on a database in memory and with the keys and the app lock of [app]. */
class TestPhotos<T>(app: T) where T : Application, T : SecurityHost {
    val database: PhotosDatabase = inMemoryTestDatabaseBuilder<PhotosDatabase>(app).addCallback(SecureDelete).build()
    val services: PhotosServices =
        PhotosServices(app, PhotosDatabase.file(app), database, TestClock(), TestIdSource(), app.crypto, app.appLock.gate.map { it == AppGate.OPEN })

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

/** Photos with the app lock on, and locked from the start. */
class LockedPhotosApp : LockedAppForTests(PhotosServices.APP_NAME), PhotosHost {
    override val photos: PhotosServices by lazy { TestPhotos(this).services }
}

/** Photos with the app lock off. */
class UnlockedPhotosApp : UnlockedAppForTests(PhotosServices.APP_NAME), PhotosHost {
    val test: TestPhotos<UnlockedPhotosApp> by lazy { TestPhotos(this) }

    override val photos: PhotosServices
        get() = test.services
}
