package app.shkriuss.feature.drive

import android.app.Activity
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.TrashTimes
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.feature.drive.data.DriveDatabase
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What the app class starts, and how the parts of Drive work together: the adding, the one snackbar, the trash and the file key move. */
@RunWith(RobolectricTestRunner::class)
class DriveServicesTest {
    /** An earlier run of Drive, on the same database and the same folder. */
    private val earlier = TestDrive()
    private val database = earlier.database
    private val clock = TestClock()
    private val keyFolder = File(context.filesDir, "keys")
    private val keys = SoftwareKeysApp(keyFolder, DriveServices.APP_NAME)
    private val isGateOpen = MutableStateFlow(true)
    private val databaseFile = DriveDatabase.file(context)
    private val services = DriveServices(context, databaseFile, database, clock, NewIds(), keys.crypto, isGateOpen, Dispatchers.IO)
    private val repository = services.repository
    private val snackbars = services.snackbars

    /** Other `id`s than those of the earlier run. */
    private class NewIds : IdSource {
        private var count = 0

        @Synchronized
        override fun newId(): String = idOf(1_000 + ++count)
    }

    @After
    fun close() {
        services.scope.end()
        earlier.close()
    }

    /** Moves the item [id] to the trash as its row does. */
    private fun trash(id: String): DriveMessage? = runBlocking {
        snackbars.offer(snackbars.leaveCount(), deleting = null) { repository.moveToTrash(listOf(id))?.let(DriveMessage::Trashed) }
    }

    private fun isUsable(): Boolean = runBlocking { services.fileKeysUsable.first() }

    /** Adds a file for each of [names], and waits until all is over that follows: a look at the trash, and the move of the file keys. */
    private fun add(vararg names: String) {
        val jobs = services.scope.coroutineContext.job.children
        val before = jobs.toSet()
        services.adds.add(FilesPicked(names.map { Picked(it) }), FIRST_LEVEL)
        eventually { jobs.all { it in before } }
    }

    @Test
    fun aStartRemovesWhatNoRecordNeedsAndTellsOfAStopWhileFilesWereAdded() {
        val kept = earlier.file("kept.pdf")
        earlier.store.part(idOf(1)).writeBytes(ByteArray(10))
        earlier.store.stream(idOf(2)).writeBytes(ByteArray(10))
        services.phone.files.keepAdding(12)
        services.start()
        eventually { earlier.streams() == setOf(kept) }
        assertEquals(12, services.adds.state.value?.interrupted)
    }

    @Test
    fun filesAreAddedAndTheSnackbarSaysSoOnceTheLineIsGone() {
        services.onScreen(true)
        add("a.pdf", "a.pdf")
        assertEquals(DriveMessage.FilesAdded(2), snackbars.current.await { it != null })
        assertNull(services.adds.state.value)
        assertEquals(listOf("a (2).pdf", "a.pdf"), earlier.names())
        val first = repository.folder(FIRST_LEVEL).now()!!.files.first()
        assertArrayEquals(ByteArray(5) { 1 }, runBlocking { services.reader.open(first.id).use { it.readBytes() } })
    }

    /** What the app gives for a name and for a type that the picker does not say: both are in resources and lists of Android. */
    @Test
    fun aFileOfWhichNothingIsSaidGetsItsNameAndItsType() {
        services.onScreen(true)
        services.adds.add(FilesPicked(listOf(Picked(PickedFacts()), Picked(PickedFacts("a.PDF")))), FIRST_LEVEL)
        eventually { earlier.names() == listOf("File", "a.PDF") }
        assertEquals(mapOf("File" to FileTypes.ANY, "a.PDF" to "application/pdf"), repository.folder(FIRST_LEVEL).now()!!.files.associate { it.name to it.mimeType })
    }

    @Test
    fun aFileLargerThanTheLimitIsRefusedByWhatItsStorageAppSays() {
        services.onScreen(true)
        services.adds.add(FilesPicked(listOf(Picked(PickedFacts("a.iso", size = 4_000_000_001)))), FIRST_LEVEL)
        assertEquals(AddProblem.TOO_LARGE, services.adds.state.await { it?.isRunning == false }?.notAdded?.single()?.problem)
    }

    @Test
    fun undoBringsItemsBackOnceAndOnlyWhileItShows() {
        val id = earlier.file("a.pdf")
        val message = trash(id) as DriveMessage.Trashed
        assertEquals(message, snackbars.current.value)
        snackbars.undo()
        eventually { earlier.names() == listOf("a.pdf") }
        assertNull(snackbars.current.value)

        trash(id)
        snackbars.endUndo()
        assertNull(snackbars.current.value)
        snackbars.undo()
        stays { earlier.trash() == listOf("a.pdf") }
        assertFalse("It stays in the trash", earlier.fileRow(id).record.deletedAt != null)
    }

    @Test
    fun aRefusedUndoOffersTheSameAgain() {
        val id = earlier.file("a.pdf")
        val message = trash(id) as DriveMessage.Trashed
        database.refuseWrites("file")
        snackbars.undo()
        val again = snackbars.current.await { it is DriveMessage.NotUndone } as DriveMessage.NotUndone
        assertEquals(message.undo, again.undo)
        database.acceptWrites("file")
        snackbars.undo()
        eventually { earlier.names() == listOf("a.pdf") }
    }

    @Test
    fun theFileKeysMayBeUsedOnlyOnTheScreenAndWithTheGateOpen() {
        assertFalse("Not before a screen", isUsable())
        services.onScreen(true)
        assertTrue(isUsable())
        // Android starts the next screen before it stops the one that goes.
        services.onScreen(true)
        services.onScreen(false)
        assertTrue(isUsable())
        isGateOpen.value = false
        assertFalse(isUsable())
        isGateOpen.value = true
        services.onScreen(false)
        assertFalse(isUsable())
    }

    @Test
    fun aScreenThatStartsReadsTheLanguageOfThePhone() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            services.onScreen(true)
            assertEquals(Locale.GERMANY, services.language.current.value)
        } finally {
            Locale.setDefault(before)
        }
    }

    /** A start, a screen that comes, and the end of the adding each look. */
    @Test
    fun whatIsTooOldInTheTrashIsErased() {
        services.phone.files.keepTrash(TrashTimes(seen = clock.nowMillis, from = 0))
        fun old(number: Int) = earlier.takeFile(idOf(number), "$number.pdf", trashedAt = 0)
        old(1)
        services.start()
        eventually { earlier.trash().isEmpty() }
        old(2)
        stays { earlier.trash() == listOf("2.pdf") }
        services.onScreen(true)
        eventually { earlier.trash().isEmpty() }
        old(3)
        add("a.pdf")
        eventually { earlier.trash().isEmpty() }
    }

    @Test
    fun theKeyMoveRunsAtAStartAndWaitsForAnUndo() {
        services.onScreen(true)
        add("a.pdf")
        trash(repository.folder(FIRST_LEVEL).now()!!.files.single().id)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        stays { keys.crypto.setup.fileKeyMoveIsPending() }
        snackbars.endUndo()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** What was picked last is stored before anything is erased or sealed again, and then both go on by themselves. */
    @Test
    fun theTrashAndTheKeyMoveWaitWhileFilesAreAdded() {
        services.onScreen(true)
        add("old.pdf", "a.pdf")
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.phone.files.keepTrash(TrashTimes(seen = clock.nowMillis, from = 0))
        database.sql("UPDATE file SET trashedAt = 0 WHERE name = 'old.pdf'")
        val reading = CountDownLatch(1)
        val going = CountDownLatch(1)
        val held = Picked(PickedFacts("held.pdf"), open = {
            reading.countDown()
            check(going.await(60, TimeUnit.SECONDS))
            ByteArrayInputStream(ByteArray(5))
        })
        services.adds.add(FilesPicked(listOf(held)), FIRST_LEVEL)
        assertTrue(reading.await(30, TimeUnit.SECONDS))

        runBlocking { services.trash.look() }
        assertEquals(listOf("old.pdf"), earlier.trash())
        // Its key is sealed by the old keys, and its record is not written yet: with them it would be lost.
        val move = services.scope.launch { services.keyMove.run() }
        stays { move.isActive && keys.crypto.setup.fileKeyMoveIsPending() }

        going.countDown()
        eventually { earlier.trash().isEmpty() && !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** The rows of a damaged database hold keys that only the old file keys open. */
    @Test
    fun theOldFileKeysStayWhileADamagedDatabaseIsPutAside() {
        val kept = File(keyFolder, "file-key-kept")
        services.onScreen(true)
        add("a.pdf")
        putDamagedAside(databaseFile.context, databaseFile.name, atMillis = 1)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
        assertTrue(kept.exists())
        assertTrue(runBlocking { databaseFile.delete(databaseFile.setAside().single()) })
        services.start()
        eventually { !kept.exists() }
    }

    /** An update that named another folder would find none of the files on the phone. */
    @Test
    fun theServicesKnowTheirNameAndTheFolderOfTheFiles() {
        assertEquals("drive", DriveServices.APP_NAME.toString())
        assertEquals(File(context.noBackupFilesDir, "files"), repository.files.store.folder)
    }

    @Test
    fun aScreenOfAnotherAppHasNoDrive() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.driveServices }
    }
}
