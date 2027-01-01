package app.shkriuss.drive

import android.app.Application
import android.database.SQLException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.drive.DriveOnPhone
import app.shkriuss.feature.drive.DriveRepository
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.PickedRecord
import app.shkriuss.feature.drive.data.DriveDatabase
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

/** The real [DriveApp], with its own file, folder and threads: that its start connects them, and harms nothing when the database is damaged or lost. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DriveAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val files = File(context.noBackupFilesDir, DriveDatabase.FILES_FOLDER)
    private var started: DriveApp? = null

    @After
    fun close() = stop()

    /** Android starts Drive, and this waits until the work of the start is done. */
    private fun start(): DriveApp {
        val app = instrumentation.newApplication(javaClass.classLoader, DriveApp::class.java.name, context) as DriveApp
        started = app
        val jobs = app.drive.scope.coroutineContext.job
        val before = jobs.children.toSet()
        instrumentation.callApplicationOnCreate(app)
        // Only the first: the next one looks at the trash for as long as Drive runs, and a damaged database is tried again for 36 seconds.
        val ofTheStart = jobs.children.first { it !in before }
        runBlocking { withTimeout(30_000) { ofTheStart.join() } }
        return app
    }

    private fun stop() {
        started?.let { app ->
            runBlocking { app.drive.scope.coroutineContext.job.cancelAndJoin() }
            app.drive.database.close()
        }
        started = null
    }

    @Test
    fun itsStartKeepsEveryFileAndRemovesWhatAStopLeft() {
        val kept = leaveAFile()
        File(files, "22222222-2222-4222-8222-222222222222").writeBytes(byteArrayOf(1))
        File(files, "33333333-3333-4333-8333-333333333333.part").writeBytes(byteArrayOf(1))
        DriveOnPhone.of(context).keepAdding(3)
        val drive = start().drive
        assertEquals(listOf("ticket.pdf"), runBlocking { drive.database.files().heads() }.map { it.name })
        assertEquals(listOf(kept), files.list()?.toList())
        assertEquals("Drive stopped while it added 3 files", 3, drive.adds.state.value?.interrupted)
    }

    /** A file as an earlier run left it. */
    private fun leaveAFile(): String {
        val file = DriveDatabase.file(context)
        val database = DriveDatabase.open(file)
        val repository = DriveRepository(database, Clock.System, IdSource.RandomUuid, StreamStore(file))
        val new = NewFile(repository.files.reserveFileId(), 5, ByteArray(65) { byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04).getOrElse(it) { 1 } })
        files.mkdirs()
        repository.files.store.stream(new.id).writeBytes(ByteArray(StreamLength.of(5).toInt()))
        runBlocking { repository.addFile(new, PickedRecord(FIRST_LEVEL, "ticket.pdf", "application/pdf", modifiedAt = null)) }
        database.close()
        return new.id
    }

    /** An empty database in the place of the damaged one would make the sweep of the start delete every file. */
    @Test
    fun aStartOnADamagedDatabaseChangesNeitherTheDatabaseNorAFile() {
        val bytes = writeDamaged(DriveDatabase.file(context))
        val stream = File(files, "11111111-1111-4111-8111-111111111111")
        files.mkdirs()
        stream.writeBytes(byteArrayOf(1, 2, 3))
        val app = start()
        assertTrue(app.drive.databaseFile.isDamaged.value)
        assertArrayEquals(bytes, context.getDatabasePath(DriveDatabase.FILE_NAME).readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), stream.readBytes())
        assertThrows(SQLException::class.java) { runBlocking { app.drive.repository.isFull() } }

        // "Start empty" is the answer to a question that the screens will ask. The next start puts the database aside, with the files.
        assertTrue(runBlocking { app.drive.databaseFile.startEmpty() })
        stop()
        val next = start()
        assertEquals(emptyList<Any>(), runBlocking { next.drive.database.files().heads() })
        assertEquals(1, runBlocking { next.drive.databaseFile.setAside() }.size)
        assertTrue("The file went aside too, and was not deleted", context.noBackupFilesDir.walk().any { it.name == stream.name && files !in it.parents() })
    }

    private fun File.parents(): Sequence<File> = generateSequence(parentFile) { it.parentFile }

    @Test
    fun aStartWithoutTheDatabaseDeletesNoFile() {
        val stream = loseDatabase(context, DriveDatabase.FILES_FOLDER)
        val bytes = stream.readBytes()
        start()
        assertArrayEquals(bytes, stream.readBytes())
    }
}
