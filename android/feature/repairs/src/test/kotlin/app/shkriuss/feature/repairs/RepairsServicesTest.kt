package app.shkriuss.feature.repairs

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.io.File
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What the app class makes and starts: the start mends what a stop left,
 * and the file keys are used only on the screen
 * (docs/apps/repairs/spec.md, "Stopped between two writes").
 */
@RunWith(RobolectricTestRunner::class)
class RepairsServicesTest {
    /** What the run before this one wrote. */
    private val before = TestRepairs()
    private val keyFolder = File(context.filesDir, "keys")
    private val keys = SoftwareKeysApp(keyFolder, RepairsServices.APP_NAME)
    private val gate = MutableStateFlow(true)
    private val file = RepairsDatabase.file(context)
    private var zone: ZoneId = ZoneOffset.UTC
    private val services =
        RepairsServices(context, file, before.database, before.clock, TestIdSource(), keys.crypto, gate, Intent(), { notify }, StoppableWork(), { zone })
    private val notify: Notify by lazy {
        val reminders = services.reminders
        Notify(context, listOf(RepairsReminders.CHANNEL), reminders, reminders, before.clock, hidesText = { false }, worker = { it.run() }, buttons = reminders)
    }
    private val repository = services.repository

    @After
    fun close() {
        services.scope.finish()
        before.close()
    }

    private fun usable(): Boolean = runBlocking { services.fileKeysUsable.first() }

    /** A photo that a file key of the app opens, as the form makes one. */
    private fun sealedPhoto(): NewFile = (runBlocking { services.adds.make(TestSource()) { 0 } } as PhotoAdded.Kept).photo

    /** Deletes the entry [id] as its form does, with **Undo** in the snackbar. */
    private fun delete(id: String): RepairsMessage.Deleted = runBlocking {
        val snackbars = services.snackbars
        snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEntry(id)?.let(RepairsMessage::Deleted) } as RepairsMessage.Deleted
    }

    private fun makeRecoveryKey() = keys.crypto.setup.run { storeDerivedKeys(createRecoveryKey()) }

    @Test
    fun theStartMendsWhatAStopLeft() {
        val car = before.addThing("Car")
        val inCar = before.add(content(car, "Oil change"), listOf(before.newPhoto()))
        val photo = before.newPhoto()
        val kept = before.add(content(title = "Boiler"), listOf(photo))
        runBlocking { before.repository.deleteThing(car, setOf(inCar)) }
        before.writeStream("no-photo-has-this")
        before.store.part("half-made").writeBytes(ByteArray(7))
        val capture = File(context.noBackupFilesDir, "camera/capture.jpg")
        check(checkNotNull(capture.parentFile).mkdirs())
        capture.writeBytes(ByteArray(7))

        services.start()
        waitUntil { before.streams() == setOf(photo.id) }
        waitUntil { !capture.exists() }
        assertEquals("" to "", before.thingRow(car).name to before.entryRow(inCar).title)
        assertEquals("Boiler", before.entry(kept)?.content?.title)
    }

    @Test
    fun theStartLeavesAPhotoThatTheCameraTakesNow() {
        val capture = services.camera.newCapture().file
        val deleted = before.add()
        runBlocking { before.repository.deleteEntry(deleted) }
        services.start()
        waitUntil { before.entryRow(deleted).title.isEmpty() }
        assertTrue("Android can start Repairs again behind the camera", capture.exists())
    }

    @Test
    fun theStartLeavesWhatAnOpenUndoBringsBack() {
        val id = before.add(photos = listOf(before.newPhoto()))
        val message = delete(id)
        services.start()
        staysSo { before.entryRow(id).title == "Oil change" && before.streams().size == 1 }
        services.snackbars.undo(message)
        waitUntil { before.entry(id)?.photos?.size == 1 }
        assertNull(services.snackbars.current.value)
    }

    @Test
    fun aWipeThatIsRefusedWaitsForTheNextStart() {
        val id = before.add()
        runBlocking { before.repository.deleteEntry(id) }
        before.refuseWrites("entry")
        services.start()
        staysSo { before.entryRow(id).title == "Oil change" }
        before.acceptWrites("entry")
        val other = before.add()
        delete(other)
        services.snackbars.endUndo()
        waitUntil { before.entryRow(other).title.isEmpty() }
        assertEquals("Not with the next Undo", "Oil change", before.entryRow(id).title)
        services.start()
        waitUntil { before.entryRow(id).title.isEmpty() }
    }

    @Test
    fun aRefusedUndoIsOfferedAgain() {
        val id = before.add()
        val message = delete(id)
        before.refuseWrites("entry")
        services.snackbars.undo(message)
        val again = services.snackbars.current.waitFor { it is RepairsMessage.UndoRefused } as RepairsMessage.UndoRefused
        assertEquals(message.undo, again.undo)
        before.acceptWrites("entry")
        services.snackbars.undo(again)
        waitUntil { before.entry(id) != null }
    }

    /** An update that keeps them elsewhere would forget what was dealt with. */
    @Test
    fun theRemindersFollowTheRepositoryAndAreRememberedInTheirFile() {
        zone = ZoneOffset.ofHours(4)
        val id = runBlocking { repository.newEntryId().also { repository.addEntry(it, content(next = NEXT_YEAR)) } }
        val nine = NEXT_YEAR.day.atTime(9, 0).toInstant(ZoneOffset.ofHours(4)).toEpochMilli()
        assertEquals(listOf(nine), NotifyTestDevice(context).waitingAlarms())
        val values = context.getSharedPreferences("app.shkriuss.repairs", Context.MODE_PRIVATE).all
        assertEquals(mapOf("for.$id" to 30_493_980L, "mark.$id" to NOON / 60_000 + 4 * 60), values)
    }

    @Test
    fun theFileKeysAreUsableOnlyOnTheScreenBehindAnOpenGate() {
        assertFalse(usable())
        services.onScreen(true)
        assertTrue(usable())
        // Another app starts a second activity over the first one.
        services.onScreen(true)
        services.onScreen(false)
        assertTrue(usable())
        gate.value = false
        assertFalse(usable())
        gate.value = true
        services.onScreen(false)
        assertFalse(usable())
    }

    @Test
    fun aScreenThatComesBackReadsTheClockAgain() {
        assertEquals(TODAY, services.now.reading.value.today)
        zone = ZoneOffset.ofHours(13)
        services.onScreen(true)
        assertEquals(TODAY.plusDays(1), services.now.reading.value.today)
        before.clock.advanceBy(24 * 3_600_000)
        services.onScreen(false)
        assertEquals("Nobody looks", TODAY.plusDays(1), services.now.reading.value.today)
        services.onScreen(true)
        assertEquals(TODAY.plusDays(2), services.now.reading.value.today)
    }

    /** An update with another folder, name or address would lose the photos or the camera, and no other test would notice. */
    @Test
    fun theFolderTheNameAndTheCameraStayTheSame() {
        assertEquals(File(context.noBackupFilesDir, "photos"), repository.files.store.folder)
        assertEquals("repairs", RepairsServices.APP_NAME.toString())
        val capture = services.camera.newCapture()
        assertEquals("content://${context.packageName}.camera/${capture.file.name}", capture.uri.toString())
        assertEquals(File(context.noBackupFilesDir, "camera"), capture.file.parentFile)
    }

    @Test
    fun atTwoGigabytesNoPhotoIsAdded() {
        services.onScreen(true)
        val refused = runBlocking { services.adds.make(TestSource()) { 2_000_000_000 } }
        assertEquals(PhotoProblem.AllFull, (refused as PhotoAdded.Refused).problem)
    }

    @Test
    fun theFileKeysMoveWhenNoUndoIsOpen() {
        services.onScreen(true)
        val photo = sealedPhoto()
        val id = runBlocking { repository.newEntryId().also { repository.addEntry(it, content(), listOf(photo), null) } }
        delete(id)
        makeRecoveryKey()
        val key = before.photoRow(photo.id).wrappedKey
        services.start()
        staysSo { keys.crypto.setup.fileKeyMoveIsPending() && before.photoRow(photo.id).wrappedKey.contentEquals(key) }
        services.snackbars.endUndo()
        waitUntil { !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** The database put aside holds photos whose keys only the old file keys open. */
    @Test
    fun theOldFileKeysStayAsLongAsADamagedDatabase() {
        services.onScreen(true)
        runBlocking { repository.files.drop(listOf(sealedPhoto())) }
        putDamagedAside(file.context, file.name, atMillis = 1)
        makeRecoveryKey()
        services.start()
        waitUntil { !keys.crypto.setup.fileKeyMoveIsPending() }
        val old = File(keyFolder, "file-key-kept")
        services.start()
        staysSo { old.exists() }
        runBlocking { check(file.delete(file.setAside().single())) }
        services.start()
        waitUntil { !old.exists() }
    }

    @Test
    fun anActivityOfAnotherAppFindsNoRepairs() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.repairsServices }
    }
}
