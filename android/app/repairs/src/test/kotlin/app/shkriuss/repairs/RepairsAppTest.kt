package app.shkriuss.repairs

import android.app.Application
import android.database.SQLException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyHost
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.RepairsRepository
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Android calls the app in [RepairsAppTest], where one test starts [RepairsApp] more than once. */
class PhoneWithRepairs : Application(), NotifyHost {
    /** The [RepairsApp] that runs. */
    lateinit var app: RepairsApp

    override val notify: Notify
        get() = app.notify
}

/**
 * The app class that ships, on a database file, a folder and threads of
 * its own: its start connects them, and no fault of the database costs a
 * photo (docs/apps/repairs/spec.md, "Stopped between two writes").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = PhoneWithRepairs::class)
class RepairsAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val photos = File(context.noBackupFilesDir, "photos")
    private var running: RepairsServices? = null

    @After
    fun stop() {
        val services = running ?: return
        running = null
        waitForTheRemindersOf(context.applicationContext as Application)
        runBlocking { services.scope.coroutineContext.job.cancelAndJoin() }
        services.database.close()
    }

    /** Android starts Repairs. What the start does off the main thread is done when this returns. */
    private fun start(): RepairsServices {
        val app = instrumentation.newApplication(javaClass.classLoader, RepairsApp::class.java.name, context) as RepairsApp
        (context.applicationContext as PhoneWithRepairs).app = app
        val services = app.repairs.also { running = it }
        instrumentation.callApplicationOnCreate(app)
        // Only this work. With a damaged or lost database it leaves another job behind, which nobody waits for: the
        // write-ahead file is to be cut again after 1, 5 and 30 seconds.
        runBlocking { withTimeout(60_000) { app.starting.join() } }
        return services
    }

    /** One run of Repairs before this one, whose files alone are left after it. */
    private fun <T> earlier(run: suspend (RepairsRepository) -> T): T {
        val file = RepairsDatabase.file(context)
        val database = RepairsDatabase.open(file)
        return runBlocking {
            coroutineScope {
                run(RepairsRepository(database, Clock.System, IdSource.RandomUuid, StreamStore(file), NoReminders, background = this))
            }
        }.also { database.close() }
    }

    private suspend fun RepairsRepository.addWithPhoto(thing: String): String {
        val photo = NewFile(files.reserveFileId(), size = 9, wrappedKey = ByteArray(65).also { byteArrayOf(0x53, 0x48, 0x4B, 1, 4).copyInto(it) })
        photos.mkdirs()
        files.store.stream(photo.id).writeBytes(ByteArray(StreamLength.of(photo.size).toInt()))
        files.keepNewFile(photo)
        val content = EntryContent(thing, EntryKind.REPAIR, "Oil change", LocalDate.of(2026, 12, 24), cost = null, note = "", next = null)
        return newEntryId().also { check(addEntry(it, content, listOf(photo), logged = null)) }
    }

    /** A photo in the folder, whose record only the damaged or lost database knows. */
    private fun aPhoto(): File = File(photos.apply { mkdirs() }, "2c1f6c4e-6f0b-4f8e-9a53-0f3f1c9f7d11").apply { writeText("a photo") }

    @Test
    fun itsStartWipesWhatWasDeletedAndKeepsWhatWasNot() {
        val (car, wiped, kept) = earlier { repairs ->
            val car = checkNotNull(repairs.addThing("Car"))
            val inCar = repairs.addWithPhoto(car)
            val kept = repairs.addWithPhoto(checkNotNull(repairs.addThing("Boiler")))
            checkNotNull(repairs.deleteThing(car, setOf(inCar)))
            Triple(car, inCar, kept)
        }
        assertEquals("Nothing is wiped while the Undo is open", 2, photos.list()?.size)
        val database = start().database
        runBlocking {
            assertEquals("", database.things().find(car)?.name)
            assertEquals("", database.entries().find(wiped)?.title)
            assertEquals("Oil change", database.entries().find(kept)?.title)
        }
        assertEquals(1, photos.list()?.size)
    }

    /** A new, empty database would know no photo, and the start would remove them all. */
    @Test
    fun aDamagedDatabaseStaysAsItIsUntilStartEmptyAndThenGoesAsideWithItsPhotos() {
        val damaged = writeDamaged(RepairsDatabase.file(context))
        val photo = aPhoto()
        val services = start()
        assertTrue(services.databaseFile.isDamaged.value)
        assertThrows(SQLException::class.java) { runBlocking { services.repository.findEntry("any") } }
        assertArrayEquals(damaged, context.getDatabasePath(RepairsDatabase.FILE_NAME).readBytes())
        assertEquals("a photo", photo.readText())

        check(runBlocking { services.databaseFile.startEmpty() })
        stop()
        val next = start()
        assertFalse(next.databaseFile.isDamaged.value)
        assertEquals(0, runBlocking { next.database.entries().shownCount() })
        assertFalse(photo.exists())
        val aside = File(context.noBackupFilesDir, "shk-damaged").walk().filter { it.name == photo.name }.toList()
        assertEquals(listOf("a photo"), aside.map(File::readText))
    }

    @Test
    fun withoutItsDatabaseFileTheStartRemovesNoPhoto() {
        val photo = loseDatabase(context, "photos")
        val bytes = photo.readBytes()
        start()
        assertArrayEquals(bytes, photo.readBytes())
    }
}
