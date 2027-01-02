package app.shkriuss.photos

import android.app.Application
import android.database.SQLException
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.FilesOnPhone
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.photos.PhotosRepository
import app.shkriuss.feature.photos.PhotosServices
import app.shkriuss.feature.photos.PickedPhoto
import app.shkriuss.feature.photos.TakenFrom
import app.shkriuss.feature.photos.TakenTime
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.io.File
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real [PhotosApp], with its own file, folder and threads: that its start connects them, and harms nothing when the database is damaged or lost. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PhotosAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val files = File(context.noBackupFilesDir, PhotosDatabase.FILES_FOLDER)
    private var started: PhotosApp? = null

    @After
    fun close() = stop()

    /** Android starts Photos, and this waits until the work of the start is done. */
    private fun start(): PhotosApp {
        val app = instrumentation.newApplication(javaClass.classLoader, PhotosApp::class.java.name, context) as PhotosApp
        started = app
        instrumentation.callApplicationOnCreate(app)
        // Only this one: another job looks at the trash for as long as Photos runs, and a damaged database is tried again for 36 seconds.
        runBlocking { withTimeout(30_000) { checkNotNull(app.photos.workOfTheStart).join() } }
        return app
    }

    private fun stop() {
        started?.let { app ->
            runBlocking { app.photos.scope.coroutineContext.job.cancelAndJoin() }
            app.photos.database.close()
        }
        started = null
    }

    @Test
    fun itsStartKeepsEveryPhotoAndRemovesWhatAStopLeft() {
        val kept = leaveAPhoto()
        File(files, "22222222-2222-4222-8222-222222222222").writeBytes(byteArrayOf(1))
        File(files, "33333333-3333-4333-8333-333333333333.part").writeBytes(byteArrayOf(1))
        val phone = context.getSharedPreferences(PhotosServices.PHONE_FILE, 0)
        FilesOnPhone(phone).keepAdding(3)
        // Photos ended while it decoded these two.
        phone.edit(commit = true) { putInt("picture-$kept", 2).putInt("picture-22222222-2222-4222-8222-222222222222", 1) }
        val photos = start().photos
        assertEquals(listOf(kept), runBlocking { photos.database.photos().shown() }.map { it.id })
        assertEquals(listOf(kept), files.list()?.toList())
        assertEquals("Photos stopped while it added 3 photos and videos", 3, photos.adds.state.value?.interrupted)
        assertEquals(setOf("picture-$kept"), phone.all.keys.filter { it.startsWith("picture-") }.toSet())
    }

    /** A photo as an earlier run left it. */
    private fun leaveAPhoto(): String {
        val file = PhotosDatabase.file(context)
        val database = PhotosDatabase.open(file)
        val repository = PhotosRepository(database, Clock.System, IdSource.RandomUuid, StreamStore(file))
        val new = NewFile(repository.files.reserveFileId(), 5, WRAPPED_KEY)
        files.mkdirs()
        repository.files.store.stream(new.id).writeBytes(ByteArray(StreamLength.of(5).toInt()))
        runBlocking { repository.addPhoto(new, PickedPhoto(albumId = null, "a.jpg", "image/jpeg", TakenTime(0, TakenFrom.FILE))) }
        database.close()
        return new.id
    }

    /** An empty database in the place of the damaged one would make the sweep of the start delete every photo. */
    @Test
    fun aStartOnADamagedDatabaseChangesNeitherTheDatabaseNorAPhoto() {
        val bytes = writeDamaged(PhotosDatabase.file(context))
        val stream = File(files, "11111111-1111-4111-8111-111111111111")
        files.mkdirs()
        stream.writeBytes(byteArrayOf(1, 2, 3))
        val app = start()
        assertTrue(app.photos.databaseFile.isDamaged.value)
        assertArrayEquals(bytes, context.getDatabasePath(PhotosDatabase.FILE_NAME).readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), stream.readBytes())
        assertThrows(SQLException::class.java) { runBlocking { app.photos.repository.isFull() } }

        // "Start empty" is the answer to a question that the screens will ask. The next start puts the database aside, with the photos.
        assertTrue(runBlocking { app.photos.databaseFile.startEmpty() })
        stop()
        val next = start()
        assertEquals(emptyList<Any>(), runBlocking { next.photos.database.photos().shown() })
        assertEquals(1, runBlocking { next.photos.databaseFile.setAside() }.size)
        assertTrue("The photo went aside too, and was not deleted", context.noBackupFilesDir.walk().any { it.name == stream.name && files !in it.parents() })
    }

    private fun File.parents(): Sequence<File> = generateSequence(parentFile) { it.parentFile }

    @Test
    fun aStartWithoutTheDatabaseDeletesNoPhoto() {
        val stream = loseDatabase(context, PhotosDatabase.FILES_FOLDER)
        val bytes = stream.readBytes()
        start()
        assertArrayEquals(bytes, stream.readBytes())
    }
}
