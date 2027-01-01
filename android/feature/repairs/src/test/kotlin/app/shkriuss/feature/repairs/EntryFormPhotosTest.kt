package app.shkriuss.feature.repairs

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.photos.CapturedPhoto
import app.shkriuss.core.photos.FormPhoto
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.PhotoStep
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.TestTarget
import app.shkriuss.core.testing.capture
import app.shkriuss.core.testing.isWaiting
import app.shkriuss.feature.repairs.data.PhotoEntity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The photos of the entry form: from the camera and the picker, with real
 * keys and streams, until a Save or the end of the form
 * (docs/apps/repairs/spec.md, "Photos"). Each test runs with the work where
 * the press is, and with the work on other threads.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class EntryFormPhotosTest(onThreads: Boolean) {
    private val screens = TestScreens(onThreads)
    private val repairs = screens.repairs
    private val camera = screens.camera
    private val saved = SavedStateHandle()
    private val model = screens.form(saved)
    private val photos: FormPhotos get() = model.screen.value.photos

    @After
    fun close() = screens.close()

    private fun openNew(title: String = "Oil change", of: EntryFormViewModel = model) {
        of.openNew(OTHER)
        of.form.waitFor { it != null }
        of.onTitleChange(title)
        of.screen.waitFor { it.photos.canAdd }
    }

    private fun openEdit(id: String, count: Int) {
        model.openEdit(id)
        model.form.waitFor { it != null }
        waitForPhotos(count)
    }

    /** Waits until the form shows [count] photos, and nothing is on the way. */
    private fun waitForPhotos(count: Int, of: EntryFormViewModel = model): List<FormPhoto> =
        of.screen.waitFor { screen -> screen.photos.run { photos.size == count && !isAdding && photos.all { it.state != null } } }.photos.photos

    private fun waitForProblem(problem: PhotoProblem) {
        screens.snackbars.current.waitFor { it == RepairsMessage.PhotoNotAdded(problem) }
    }

    /** Waits until the form closed, and left the screen, which follows a moment later: the next form must not be taken for it. */
    private fun waitUntilClosed(form: EntryFormViewModel = model) {
        form.form.waitFor { it == null }
        form.screen.waitFor { it == EntryFormScreen() }
    }

    private fun save(): List<Photo> {
        model.save()
        waitUntilClosed()
        return runBlocking { repairs.repository.currentThing(OTHER) }.entries.first().let { checkNotNull(repairs.entry(it.id)) }.photos
    }

    /**
     * **Take a photo**. Right after another photo the screen can still say
     * what it said before that one, and a press then does nothing: so the
     * button shows first, and then it is pressed until the camera opens.
     */
    private fun openTheCamera() {
        model.screen.waitFor { it.photos.canAdd }
        waitUntil { model.takePhoto() }
    }

    private fun takeWith(content: ByteArray = byteArrayOf(1), tookPhoto: Boolean = true) {
        openTheCamera()
        camera.capture.writeBytes(content)
        model.cameraReturned(tookPhoto)
    }

    private fun pick(count: Int = 1) {
        model.screen.waitFor { it.photos.canAdd }
        // As in [openTheCamera].
        waitUntil({ "The picker may not open" }) { model.choosePhotos() != null }
        model.photosPicked(List(count) { TestSource(byteArrayOf(1)) })
    }

    private fun entryWith(count: Int): String {
        openNew()
        if (count > 0) pick(count)
        waitForPhotos(count)
        save()
        // It comes a moment after the form closed, and would take the place of a message of the test.
        screens.snackbars.current.waitFor { it == RepairsMessage.EntryAdded }
        return runBlocking { repairs.repository.currentThing(OTHER) }.entries.first().id
    }

    // The camera

    @Test
    fun aPhotoOfTheCameraIsEncryptedAndStoredWithTheSave() {
        openNew()
        assertTrue(model.takePhoto())
        assertTrue("The camera may write now", camera.isWaiting && camera.capture.isFile)
        assertTrue("Save is off", model.screen.waitFor { it.photos.isAdding }.photos.run { isAdding && !isMaking && !canAdd })
        assertFalse("One camera at a time", model.takePhoto())
        camera.capture.writeBytes(byteArrayOf(1, 2, 3))
        model.cameraReturned(true)
        assertFalse(camera.isWaiting)
        val photo = waitForPhotos(1).single()
        assertEquals(FileState.READY, photo.state)
        waitUntil { !camera.capture.exists() }
        assertEquals(setOf(photo.id), repairs.streams())
        assertFalse("It is not there in the clear", ByteArray(100) { 1 }.toList().let { plain -> repairs.store.stream(photo.id).readBytes().toList().windowed(100).any { it == plain } })
        assertNull(runBlocking { repairs.database.photos().find(photo.id) })
        assertEquals(listOf(Photo(photo.id, 3_000)), save())
        assertEquals(setOf(photo.id), repairs.streams())
    }

    /** The capture file of the camera that the form [of] opened. */
    private fun captureOf(of: EntryFormViewModel): File = camera.captures.single { it.uri == of.captureUri }.file

    /** Another app can open a second screen of Repairs over the first. */
    @Test
    fun twoOpenCamerasEachGiveTheirPhotoToTheirOwnForm() {
        // Each photo is as large as its file, so that one is not taken for the other.
        screens.maker = { Made.Photo(ByteArray((it as CapturedPhoto).capture.file.length().toInt())) }
        val other = screens.form()
        openNew()
        openNew(of = other)
        assertTrue(model.takePhoto() && other.takePhoto())
        captureOf(model).writeBytes(ByteArray(1_001))
        model.cameraReturned(true)
        assertEquals(1_001L, waitForPhotos(1).single().size)
        captureOf(other).writeBytes(ByteArray(1_002))
        other.cameraReturned(true)
        assertEquals(1_002L, waitForPhotos(1, of = other).single().size)
        waitUntil { camera.folder.list().isNullOrEmpty() }
    }

    @Test
    fun whatAFormLeavesNeverTakesTheFileOfAnotherCamera() {
        val other = screens.form()
        openNew()
        openNew(of = other)
        // The photo of a form that closed waits until Repairs is unlocked, and its file goes at once.
        assertTrue(model.takePhoto())
        val waiting = captureOf(model).apply { writeBytes(byteArrayOf(1)) }
        screens.isUnlocked.value = false
        model.cameraReturned(true)
        assertTrue(other.takePhoto())
        model.cancel()
        waitUntilClosed()
        waitUntil { !waiting.exists() }
        screens.isUnlocked.value = true
        openNew()
        // So do a camera that is left, one that cannot start, one whose form closes, and one of an earlier run.
        openTheCamera()
        model.cameraReturned(false)
        openTheCamera()
        model.noCameraApp()
        openTheCamera()
        model.cancel()
        waitUntilClosed()
        model.cameraReturned(true)
        waitUntil { camera.folder.list().orEmpty().size == 1 }
        assertTrue(camera.captures.single().isWaiting)
        captureOf(other).writeBytes(byteArrayOf(1))
        other.cameraReturned(true)
        waitForPhotos(1, of = other)
        waitUntil { camera.folder.list().isNullOrEmpty() }
    }

    @Test
    fun theFileOfTheCameraDecidesNotItsAnswer() {
        openNew()
        takeWith(tookPhoto = false)
        waitForPhotos(1)
        takeWith(ByteArray(0), tookPhoto = false)
        waitForPhotos(1)
        assertNull("The user left the camera without a photo", screens.snackbars.current.value)
        waitUntil { !camera.capture.exists() }
        takeWith(ByteArray(0), tookPhoto = true)
        waitForProblem(PhotoProblem.CameraGaveNoPhoto)
        waitForPhotos(1)
    }

    /** Its photos would go into another entry. */
    @Test
    fun whatIsPickedForAClosedFormGoesIntoNoOther() {
        val id = entryWith(0)
        openEdit(id, 0)
        checkNotNull(model.choosePhotos())
        runBlocking { repairs.repository.deleteEntry(id) }
        waitUntilClosed()
        openNew()
        model.photosPicked(listOf(TestSource(byteArrayOf(1))))
        staysSo { photos.photos.isEmpty() && !photos.isMaking }
    }

    /** A camera app may write until it returns. */
    @Test
    fun whatTheCameraWritesForAClosedFormGoes() {
        val id = entryWith(0)
        openEdit(id, 0)
        assertTrue(model.takePhoto())
        runBlocking { repairs.repository.deleteEntry(id) }
        waitUntilClosed()
        waitUntil { !camera.capture.exists() }
        camera.capture.writeBytes(byteArrayOf(1))
        model.cameraReturned(true)
        waitUntil { !camera.capture.exists() }
    }

    @Test
    fun aCameraThatCannotStartSaysSo() {
        openNew()
        val folder = camera.folder
        folder.writeText("A file where the folder of the camera belongs")
        assertFalse(model.takePhoto())
        waitForProblem(PhotoProblem.CameraNotStarted)
        assertFalse(camera.isWaiting)
        assertTrue(folder.delete())
        model.screen.waitFor { it.photos.canAdd }
        assertTrue(model.takePhoto())
        model.noCameraApp()
        waitForProblem(PhotoProblem.NoCameraApp)
        assertFalse(camera.isWaiting)
        waitUntil { !camera.capture.exists() }
        model.screen.waitFor { it.photos.canAdd }
    }

    @Test
    fun aCameraThatReturnsTwiceGivesOnePhoto() {
        openNew()
        takeWith()
        model.cameraReturned(true)
        waitForPhotos(1)
        model.cameraReturned(true)
        staysSo { photos.photos.size == 1 }
    }

    @Test
    fun aFormThatClosesWhileTheCameraIsOpenTakesNoPhoto() {
        openNew()
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(byteArrayOf(1))
        model.cancel()
        waitUntilClosed()
        assertFalse(camera.isWaiting)
        waitUntil { !camera.capture.exists() }
        // The next form is open when the camera returns.
        openNew()
        model.cameraReturned(true)
        staysSo { photos.photos.isEmpty() && !photos.isMaking }
        assertEquals(emptySet<String>(), repairs.streams())
    }

    // The picker

    @Test
    fun pickedPhotosComeInTheirOrderAndAtMostEight() {
        openNew()
        assertEquals(8, model.choosePhotos())
        assertNull("One picker at a time", model.choosePhotos())
        assertFalse(model.takePhoto())
        model.photosPicked(List(3) { size -> TestSource(ByteArray(size + 1)) }.also { screens.maker = { source -> Made.Photo(ByteArray(1_000 + (it.indexOf(source)))) } })
        assertEquals(listOf(1_000L, 1_001L, 1_002L), waitForPhotos(3).map { it.size })
        screens.maker = { Made.Photo(ByteArray(10)) }
        pick(5)
        waitForPhotos(8)
        assertFalse(photos.freePlaces > 0 || photos.canAdd)
        assertNull(model.choosePhotos())
        assertFalse(model.takePhoto())
        assertEquals(listOf(1_000L, 1_001L, 1_002L, 10L, 10L, 10L, 10L, 10L), save().map { it.size })
    }

    @Test
    fun thePickerCanBeLeftWithoutAPhoto() {
        openNew()
        assertEquals(8, model.choosePhotos())
        model.photosPicked(emptyList())
        model.screen.waitFor { it.photos.canAdd }
        model.photosPicked(listOf(TestSource()))
        staysSo { photos.photos.isEmpty() }
    }

    @Test
    fun aPhotoThatSyncAddsMeanwhileTakesAPlace() {
        val id = entryWith(6)
        openEdit(id, 6)
        assertEquals(2, model.choosePhotos())
        val make = screens.maker
        screens.maker = { source ->
            repairs.take(repairs.database.photos(), PhotoEntity(RecordFields(idNumber(900), NOON, NOON, null), 0, id, 0, 5, SOME_KEY))
            make(source)
        }
        // One more than Android was asked for: a picker need not keep to it.
        model.photosPicked(List(3) { TestSource(byteArrayOf(1)) })
        waitForProblem(PhotoProblem.NoPlaceLeft(notAdded = 2))
        waitForPhotos(8)
        assertEquals("Said once, for both", RepairsMessage.PhotoNotAdded(PhotoProblem.NoPlaceLeft(notAdded = 2)), screens.snackbars.current.value)
        assertEquals("Beside the seven streams of this phone", 7, repairs.streams().size)
    }

    @Test
    fun theStoredPhotosThatTheFormRemovedLeaveTheirPlaces() {
        val id = entryWith(8)
        openEdit(id, 8)
        assertFalse(photos.freePlaces > 0)
        photos.photos.take(2).forEach { model.removePhoto(it.id) }
        pick(2)
        waitForPhotos(8)
        assertFalse(screens.snackbars.current.value is RepairsMessage.PhotoNotAdded)
        assertEquals(8, save().size)
    }

    @Test
    fun aRefusedPhotoSaysWhyAndTheOthersGoOn() {
        openNew()
        val results = ArrayDeque(listOf(Made.CannotDecode, Made.Photo(ByteArray(10)), Made.TooLarge, Made.ReadFailed, Made.Photo(ByteArray(11))))
        screens.maker = { results.removeFirst() }
        pick(5)
        assertEquals(listOf(10L, 11L), waitForPhotos(2).map { it.size })
        assertEquals("The last one that failed", RepairsMessage.PhotoNotAdded(PhotoProblem.CouldNotRead), screens.snackbars.current.value)
    }

    @Test
    fun whenAllPhotosHaveNoRoomLeftNoneIsAdded() {
        screens.mostBytes = 7_000
        val model = screens.form()
        openNew(of = model)
        model.choosePhotos()
        model.photosPicked(List(3) { TestSource(byteArrayOf(1)) })
        waitForProblem(PhotoProblem.AllFull)
        assertEquals("Two of 3,000 bytes each", 2, model.screen.waitFor { !it.photos.isAdding && it.photos.photos.size == 2 }.photos.photos.size)
        model.removePhoto(model.screen.value.photos.photos.first().id)
        model.screen.waitFor { it.photos.canAdd }
        model.choosePhotos()
        model.photosPicked(listOf(TestSource(byteArrayOf(1))))
        model.screen.waitFor { !it.photos.isAdding && it.photos.photos.size == 2 }
    }

    @Test
    fun aPhotoThatIsRemovedInTheFormMakesRoom() {
        val id = entryWith(2)
        screens.mostBytes = 6_000
        val model = screens.form()
        model.openEdit(id)
        val first = model.screen.waitFor { it.photos.photos.size == 2 }.photos.photos.first()
        model.removePhoto(first.id)
        model.screen.waitFor { it.photos.photos.size == 1 && it.photos.canAdd }
        model.choosePhotos()
        model.photosPicked(listOf(TestSource(byteArrayOf(1))))
        model.screen.waitFor { !it.photos.isAdding && it.photos.photos.size == 2 }
    }

    @Test
    fun aPhotoWaitsUntilRepairsIsUnlocked() {
        openNew()
        screens.isUnlocked.value = false
        pick()
        model.screen.waitFor { it.photos.isMaking }
        staysSo { photos.photos.isEmpty() && photos.isMaking }
        assertEquals(emptySet<String>(), repairs.streams())
        screens.isUnlocked.value = true
        waitForPhotos(1)
    }

    // While a photo is made

    /** Holds the maker until [go]. */
    private class Maker : (PhotoSource) -> Made {
        private val turn = CountDownLatch(1)
        val begun = CountDownLatch(1)

        override fun invoke(source: PhotoSource): Made {
            begun.countDown()
            check(turn.await(10, TimeUnit.SECONDS))
            return Made.Photo(ByteArray(10))
        }

        fun go() = turn.countDown()
    }

    /** The two buttons would come and go for a moment. */
    @Test
    fun whileTheLastPhotoIsMadeThereIsNoPlaceForAnother() {
        openNew()
        if (!screens.work.onThreads) return
        pick(6)
        waitForPhotos(6)
        listOf(true, false).forEach { hasPlace ->
            val maker = Maker()
            screens.maker = maker
            pick()
            assertEquals(hasPlace, model.screen.waitFor { it.photos.isMaking }.photos.freePlaces > 0)
            maker.go()
            model.screen.waitFor { !it.photos.isAdding }
        }
        waitForPhotos(8)
    }

    /** Runs [test] while a photo is being made. Only on other threads: the press itself would make it otherwise. */
    private fun whileOneIsMade(count: Int = 1, test: (Maker) -> Unit) {
        openNew()
        if (!screens.work.onThreads) return
        val maker = Maker()
        screens.maker = maker
        pick(count)
        maker.begun.await()
        try {
            model.screen.waitFor { it.photos.isMaking }
            test(maker)
        } finally {
            maker.go()
        }
    }

    @Test
    fun saveWaitsWhileAPhotoIsMade() = whileOneIsMade { maker ->
        model.save()
        assertFalse(checkNotNull(model.form.value).isSaving)
        assertNull("The picker stays shut", model.choosePhotos())
        model.dismiss()
        assertTrue("The photo would be lost", checkNotNull(model.form.value).asksDiscard)
        model.keepEditing()
        maker.go()
        waitForPhotos(1)
        assertEquals(1, save().size)
    }

    /**
     * The photo is done on another thread, and the main thread has not
     * heard of that when the user types and saves. Android can stop Repairs
     * after any of its next steps. If it kept the form of before the Save,
     * the form would come back, and another Save would add the entry twice.
     */
    @Test
    fun aSaveRightAfterAPhotoIsKeptAsASaveAtEachMoment() = whileOneIsMade { maker ->
        maker.go()
        // Not waitFor, which lets the main thread go on.
        val end = System.nanoTime() + WAIT * 1_000_000
        while (photos.isAdding) check(System.nanoTime() < end) { "The photo was not made" }
        model.onTitleChange("Oil and filter")
        screens.work.stop()
        model.save()
        val made = checkNotNull(model.form.value?.makes)
        val main = shadowOf(Looper.getMainLooper())
        var steps = 0
        while (!main.isIdle) {
            main.runOneTask()
            assertEquals("After step ${++steps}", made, saved.keptForm?.form?.makes)
        }
        assertTrue(steps > 0)
        screens.work.go()
        waitUntilClosed()
        assertEquals(listOf(made), runBlocking { repairs.repository.currentThing(OTHER) }.entries.map { it.id })
    }

    @Test
    fun aPhotoMadeAfterItsFormClosedGoes() = whileOneIsMade(count = 3) { maker ->
        model.cancel()
        waitUntilClosed()
        openTheNextForm()
        maker.go()
        model.screen.waitFor { it.photos.canAdd }
        staysSo { photos.photos.isEmpty() && repairs.streams().isEmpty() }
        assertFalse(repairs.repository.files.hasNewFiles())
        assertNull(screens.snackbars.current.value)
    }

    /** Nothing asks for the form between the key and the end of the stream. */
    @Test
    fun aPhotoThatIsWrittenAsItsFormClosesGoes() {
        openNew()
        var looks = 0
        screens.whenPhotoLooks = { if (++looks == 2) model.cancel() }
        pick()
        waitUntilClosed()
        waitUntil { !repairs.repository.files.hasNewFiles() && repairs.streams().isEmpty() }
        // Once for the form, and once for its late photo: the move of the file keys can go on.
        waitUntil { screens.ends == 2 }
    }

    /** The next form, which can take no photo yet. */
    private fun openTheNextForm() {
        model.openNew(OTHER)
        model.form.waitFor { it != null }
        assertFalse("The one before is not done", model.screen.waitFor { it.photos.freePlaces > 0 }.photos.canAdd)
    }

    @Test
    fun theFormOfLogItHasNoPhotoOfTheOldEntry() {
        val id = repairs.add(content(next = NEXT_YEAR), List(2) { repairs.newPhoto() })
        openEdit(id, 2)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        waitForPhotos(0)
        staysSo { photos.photos.isEmpty() }
    }

    // Removing and closing

    @Test
    fun aRemovedNewPhotoGoesAtOnceAndAStoredOneWithTheSave() {
        val id = entryWith(2)
        openEdit(id, 2)
        val (first, second) = photos.photos
        pick()
        val new = waitForPhotos(3).last()
        model.removePhoto(new.id)
        model.removePhoto(new.id)
        model.removePhoto(first.id)
        waitForPhotos(1)
        waitUntil { repairs.streams() == setOf(first.id, second.id) }
        assertEquals("Not before the Save", 2, repairs.entry(id)?.photos?.size)
        assertEquals(listOf(second.id), save().map { it.id })
        waitUntil { repairs.streams() == setOf(second.id) }
    }

    @Test
    fun aFormThatClosesWithoutASaveDropsItsNewPhotosOnly() {
        val id = entryWith(1)
        openEdit(id, 1)
        val stored = photos.photos.single()
        pick()
        waitForPhotos(2)
        model.removePhoto(stored.id)
        waitForPhotos(1)
        model.dismiss()
        assertTrue(checkNotNull(model.form.value).asksDiscard)
        model.discard()
        waitUntilClosed()
        waitUntil { repairs.streams() == setOf(stored.id) }
        assertEquals(1, repairs.entry(id)?.photos?.size)
        waitUntil { !repairs.repository.files.hasNewFiles() }
    }

    @Test
    fun deletingTheEntryDropsTheNewPhotosAtOnce() {
        val id = entryWith(1)
        openEdit(id, 1)
        val stored = photos.photos.single()
        pick()
        waitForPhotos(2)
        model.delete()
        waitUntil { repairs.streams() == setOf(stored.id) }
        waitUntil { repairs.entry(id) == null }
    }

    @Test
    fun anEntryDeletedElsewhereDropsTheNewPhotos() {
        val id = entryWith(1)
        openEdit(id, 1)
        val stored = photos.photos.single()
        pick()
        waitForPhotos(2)
        runBlocking { repairs.repository.deleteEntry(id) }
        waitUntilClosed()
        waitUntil { repairs.streams() == setOf(stored.id) }
    }

    @Test
    fun anEntryDeletedAsItIsSavedDropsTheNewPhotos() {
        val id = entryWith(0)
        openEdit(id, 0)
        pick()
        waitForPhotos(1)
        screens.work.stop()
        model.save()
        runBlocking { repairs.repository.deleteEntry(id) }
        screens.work.go()
        waitUntilClosed()
        waitUntil { repairs.streams().isEmpty() }
        assertNull(repairs.entry(id))
    }

    @Test
    fun aRefusedSaveKeepsTheNewPhotosForTheNextOne() {
        openNew()
        pick(2)
        val made = waitForPhotos(2).map { it.id }
        repairs.refuseWrites("photo")
        model.save()
        model.form.waitFor { it?.saveProblem == SaveProblem.REFUSED }
        assertEquals(made, waitForPhotos(2).map { it.id })
        repairs.acceptWrites("photo")
        pick()
        waitForPhotos(3)
        assertEquals(made, save().map { it.id }.take(2))
        assertEquals(1, runBlocking { repairs.repository.currentThing(OTHER) }.entries.size)
    }

    @Test
    fun whileSaveWritesThePhotosStayAsTheyAre() {
        openNew()
        pick()
        val made = waitForPhotos(1).single()
        screens.work.stop()
        model.save()
        model.removePhoto(made.id)
        assertNull(model.choosePhotos())
        assertFalse(model.takePhoto())
        screens.work.go()
        waitUntilClosed()
        assertEquals(listOf(made.id), runBlocking { repairs.repository.currentThing(OTHER) }.photos.values.single().map { it.id })
        assertEquals(setOf(made.id), repairs.streams())
    }

    /** Opened now, the camera would lose its photo, because its form closes. */
    @Test
    fun whileLogItOpensTheNextFormNoPressOnPhotosCounts() {
        val id = entryWith(1)
        repairs.change(id, EntryChanges(next = To(NEXT_YEAR)))
        openEdit(id, 1)
        model.screen.waitFor { it.offersLogIt }
        val photo = photos.photos.single().id
        screens.work.stop()
        model.logIt()
        assertFalse(model.takePhoto())
        assertNull(model.choosePhotos())
        model.removePhoto(photo)
        assertFalse(camera.isWaiting || camera.capture.exists())
        repairs.hide("entry")
        screens.work.go()
        model.form.waitFor { it?.busyWith == null }
        repairs.bringBack("entry")
        assertEquals("The form that stays has its photo", photo, waitForPhotos(1).single().id)
    }

    @Test
    fun whileTheFormAsksToDiscardNoPressOnPhotosCounts() {
        openNew()
        pick()
        val photo = waitForPhotos(1).single().id
        model.dismiss()
        assertFalse(model.takePhoto())
        assertNull(model.choosePhotos())
        model.removePhoto(photo)
        model.keepEditing()
        assertEquals(listOf(photo), save().map { it.id })
    }

    @Test
    fun aRemovedPhotoAloneIsAChange() {
        val id = entryWith(1)
        repairs.change(id, EntryChanges(next = To(NEXT_YEAR)))
        openEdit(id, 1)
        model.screen.waitFor { it.offersLogIt }
        model.removePhoto(photos.photos.single().id)
        model.screen.waitFor { !it.offersLogIt }
        model.logIt()
        assertNull(checkNotNull(model.form.value).busyWith)
        assertEquals(emptyList<Photo>(), save())
        waitUntil { repairs.streams().isEmpty() }
    }

    /** Android's image code can throw anything at a broken picture. */
    @Test
    fun aPictureThatFailsInAnUnknownWayIsLeftOutAndTheNextOneIsAdded() {
        openNew()
        val make = screens.maker
        var calls = 0
        screens.maker = { source -> if (calls++ == 0) error("Broken") else make(source) }
        pick(2)
        waitForProblem(PhotoProblem.CouldNotAdd)
        waitForPhotos(1)
        assertEquals(1, save().size)
    }

    // After a stop

    /** What follows a state on this stops the thread that changes the state, in the middle of the change. */
    private object StopsWhoeverResumesIt : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            Thread.sleep(200)
            Dispatchers.IO.dispatch(context, block)
        }
    }

    /** The entry is read on another thread, and here before the form that comes back has its photos in place. */
    @Test
    fun aFormThatComesBackAfterItsSaveShowsItsStoredPhotosHoweverEarlyTheyAreRead() {
        val id = entryWith(2)
        openEdit(id, 2)
        pick()
        waitForPhotos(3)
        repairs.refuseWrites("photo")
        screens.work.stop()
        model.save()
        startAgain { again, form, _ ->
            repairs.acceptWrites("photo")
            val follows = CompletableDeferred<Unit>()
            again.scope.launch(StopsWhoeverResumesIt) { form.form.collect { follows.complete(Unit) } }
            runBlocking { follows.await() }
            val shown = form.screen.waitFor { it.photos.photos.size == 2 && it.photos.canAdd }.photos
            assertTrue(shown.areLost)
        }
    }

    @Test
    fun anEditWhosePhotosWereWrittenBeforeTheStopDoesNotComeBack() {
        val id = entryWith(1)
        openEdit(id, 1)
        pick()
        waitForPhotos(2)
        // Android wrote the form down while Save ran, and its process ended after the write.
        screens.work.stop()
        model.save()
        val kept = saved.afterAStop()
        screens.work.go()
        waitUntil { repairs.entry(id)?.photos?.size == 2 }
        screens.stop()
        val again = TestScreens(screens.work.onThreads, repairs.startedAgain(), screens.keys)
        val form = again.form(kept)
        staysSo { form.form.value == null }
        again.stop()
    }

    @Test
    fun afterAStopTheFormSaysThatItsNewPhotosAreLost() {
        val id = entryWith(2)
        openEdit(id, 2)
        val (first, second) = photos.photos
        model.removePhoto(first.id)
        pick()
        waitForPhotos(2)
        waitUntil { saved.keptForm?.photos?.run { areLost && removed == setOf(first.id) } == true }
        startAgain { again, form, _ ->
            val screen = form.screen.waitFor { it.photos.photos.size == 1 && it.photos.canAdd }
            assertEquals(second.id, screen.photos.photos.single().id)
            assertTrue(screen.photos.areLost)
            assertTrue(runBlocking { again.repository.sweep() })
            assertEquals("The start removes what is left of it", setOf(first.id, second.id), repairs.streams())
            form.choosePhotos()
            form.photosPicked(listOf(TestSource(byteArrayOf(1))))
            form.screen.waitFor { it.photos.run { photos.size == 2 && !areLost && !isAdding } }
            form.save()
            form.form.waitFor { it == null }
            assertEquals(2, repairs.entry(id)?.photos?.size)
            waitUntil { first.id !in repairs.streams() }
        }
    }

    /** Until then nobody knows how many places are left. */
    @Test
    fun aFormThatComesBackTakesPhotosOnceItsStoredOnesAreRead() {
        val id = entryWith(1)
        openEdit(id, 1)
        waitUntil { saved.keptForm?.form?.entryId == id }
        repairs.hide("photo")
        startAgain { _, form, _ ->
            form.form.waitFor { it != null }
            // The photos on the screen follow the form a moment later. Until then they are those of no form, with every place free.
            form.screen.waitFor { !it.photos.areKnown }
            staysSo { form.choosePhotos() == null && form.screen.value.photos.freePlaces == 0 }
            repairs.bringBack("photo")
            form.screen.waitFor { it.photos.canAdd }
            assertEquals(7, form.choosePhotos())
        }
    }

    @Test
    fun theFormSaysSoAlsoAfterASecondStop() {
        openNew()
        pick()
        waitForPhotos(1)
        waitUntil { saved.keptForm?.photos?.areLost == true }
        startAgain { _, form, kept ->
            form.form.waitFor { it != null }
            form.onTitleChange("Tyres")
            waitUntil { kept.keptForm?.form?.fields?.title == "Tyres" }
            assertEquals(true, kept.keptForm?.photos?.areLost)
        }
    }

    @Test
    fun theAnswerOfThePickerComesAfterAStopAndThatOfTheCameraDoesNot() {
        openNew()
        assertEquals(8, model.choosePhotos())
        waitUntil { saved.keptForm?.photos?.step == PhotoStep.PICKER }
        startAgain { _, form, _ ->
            assertFalse(form.screen.waitFor { it.photos.isAdding }.photos.areLost)
            form.photosPicked(listOf(TestSource(byteArrayOf(1))))
            form.screen.waitFor { it.photos.photos.size == 1 && !it.photos.isAdding }
        }
    }

    @Test
    fun aCameraThatWasOpenAtAStopGivesNoPhoto() {
        openNew()
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(byteArrayOf(1))
        waitUntil { saved.keptForm?.photos?.areLost == true }
        startAgain { again, form, _ ->
            assertTrue(form.screen.waitFor { it.photos.canAdd }.photos.areLost)
            again.camera.removeLeftCaptures()
            form.cameraReturned(true)
            staysSo { form.screen.value.photos.photos.isEmpty() }
        }
    }

    private fun startAgain(test: (TestScreens, EntryFormViewModel, SavedStateHandle) -> Unit) {
        val kept = saved.afterAStop()
        screens.stop()
        val again = TestScreens(screens.work.onThreads, repairs.startedAgain(), screens.keys)
        try {
            test(again, again.form(kept), kept)
        } finally {
            again.stop()
        }
    }

    @Test
    fun theNewPhotosOfAnOpenFormGoWithTheScreens() {
        openNew()
        pick(2)
        waitForPhotos(2)
        screens.leave()
        model.form.waitFor { it == null }
        waitUntil { repairs.streams().isEmpty() }
    }

    @Test
    fun aSaveKeepsItsNewPhotosAlsoWhenTheScreensEndBeforeItIsWritten() {
        openNew()
        pick(2)
        val photos = waitForPhotos(2).map { it.id }
        screens.work.stop()
        model.save()
        screens.leave()
        screens.work.go()
        model.form.waitFor { it == null }
        assertEquals(photos, runBlocking { repairs.repository.currentThing(OTHER) }.photos.values.single().map { it.id })
        staysSo { repairs.streams() == photos.toSet() }
    }

    @Test
    fun theNewPhotosOfARefusedSaveGoOnceNobodyCanSeeTheForm() {
        openNew()
        pick(2)
        waitForPhotos(2)
        repairs.refuseWrites("photo")
        screens.work.stop()
        model.save()
        screens.leave()
        screens.work.go()
        waitUntil { repairs.streams().isEmpty() }
        assertNull(model.form.value)
    }

    // The photo view

    /** Removed on another phone, and brought back there. */
    @Test
    fun theViewOfAPhotoThatGoesElsewhereClosesForGood() {
        val id = entryWith(2)
        openEdit(id, 2)
        val photo = photos.photos.first().id
        model.openPhoto(photo)
        model.screen.waitFor { it.photos.viewed == 0 }
        val row = repairs.photoRow(photo)
        repairs.take(repairs.database.photos(), row.copy(record = row.record.after(5, deleted = true)))
        waitForPhotos(1)
        repairs.take(repairs.database.photos(), row.copy(record = row.record.after(9)))
        waitForPhotos(2)
        assertNull(photos.viewed)
    }

    @Test
    fun thePhotoViewShowsOnePhotoOfTheForm() {
        val id = entryWith(3)
        openEdit(id, 3)
        val ids = photos.photos.map { it.id }
        assertNull(model.copyName())
        model.openPhoto(ids[1])
        assertEquals(1, model.screen.waitFor { it.photos.viewed != null }.photos.viewed)
        assertEquals("repair-2026-12-24-2.jpg", model.copyName())
        model.onDayChange(TODAY.minusDays(1))
        assertEquals("The date that the form shows", "repair-2026-12-23-2.jpg", model.copyName())
        model.removePhoto(ids[0])
        assertEquals("Its place now", 0, model.screen.waitFor { it.photos.photos.size == 2 }.photos.viewed)
        model.closePhoto()
        model.screen.waitFor { it.photos.viewed == null }
        model.openPhoto(ids[1])
        model.removePhoto(ids[1])
        assertNull("The view of a photo that goes closes", model.screen.waitFor { it.photos.photos.size == 1 }.photos.viewed)
        model.openPhoto("unknown")
        staysSo { photos.viewed == null }
    }

    @Test
    fun aPhotoOfAFormThatIsOpenGoesWhenAnotherPhoneDeletedIt() {
        val id = entryWith(2)
        openEdit(id, 2)
        val gone = photos.photos.first().id
        model.openPhoto(gone)
        repairs.photoRow(gone).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(9, deleted = true))) }
        repairs.addThing("Any write makes the form read again")
        assertNull(model.screen.waitFor { it.photos.photos.size == 1 }.photos.viewed)
    }

    @Test
    fun aCopyHoldsThePhotoAndSaysSo() {
        val id = entryWith(1)
        openEdit(id, 1)
        val target = TestTarget()
        model.saveCopyOf(photos.photos.single().id, target)
        screens.snackbars.current.waitFor { it == RepairsMessage.Copied(CopyResult.SAVED) }
        assertArrayEquals(ByteArray(TestScreens.PHOTO_SIZE) { 1 }, target.written.toByteArray())
        waitUntil { !model.isCopying }
        model.saveCopyOf(photos.photos.single().id, TestTarget(failWrite = true))
        screens.snackbars.current.waitFor { it == RepairsMessage.Copied(CopyResult.FAILED) || it == RepairsMessage.Copied(CopyResult.FAILED_PART_LEFT) }
    }

    /** After a stop, the answer of "create document" can come before the form has read its photos. */
    @Test
    fun aCopyThatWasAskedForBeforeAStopIsWritten() {
        val id = entryWith(1)
        openEdit(id, 1)
        val photo = photos.photos.single().id
        waitUntil { saved.keptForm?.form?.entryId == id }
        val kept = saved.afterAStop()
        screens.stop()
        val again = TestScreens(screens.work.onThreads, repairs.startedAgain(), screens.keys)
        again.work.stop()
        val form = again.form(kept)
        val target = TestTarget()
        form.saveCopyOf(photo, target)
        again.work.go()
        again.snackbars.current.waitFor { it == RepairsMessage.Copied(CopyResult.SAVED) }
        assertEquals(TestScreens.PHOTO_SIZE, target.written.size())
        again.stop()
    }

    @Test
    fun whenTheStatesCannotBeReadTheFormSaysSoAndReadsAgain() {
        val id = entryWith(1)
        openEdit(id, 1)
        repairs.hide("photo")
        model.checkPhotos()
        assertTrue(model.screen.waitFor { it.photos.areUnread }.couldNotRead)
        assertNull(photos.photos.single().state)
        repairs.bringBack("photo")
        waitForPhotos(1)
        model.screen.waitFor { !it.couldNotRead }
    }

    @Test
    fun oneCopyAtATime() {
        val id = entryWith(1)
        openEdit(id, 1)
        val (first, second) = List(2) { TestTarget() }
        screens.work.stop()
        model.saveCopyOf(photos.photos.single().id, first)
        assertTrue(model.isCopying)
        model.saveCopyOf(photos.photos.single().id, second)
        screens.work.go()
        waitUntil { !model.isCopying }
        assertEquals(listOf(3_000, 0), listOf(first, second).map { it.written.size() })
    }

    @Test
    fun aCopyOfAPhotoThatIsGoneFails() {
        openNew()
        model.saveCopyOf(idNumber(99), TestTarget(startsEmpty = false))
        screens.snackbars.current.waitFor { it is RepairsMessage.Copied && it.result != CopyResult.SAVED }
        waitUntil { !model.isCopying }
    }

    @Test
    fun aDamagedOrMissingPhotoIsMarked() {
        val id = entryWith(3)
        val ids = checkNotNull(repairs.entry(id)).photos.map { it.id }
        repairs.store.stream(ids[0]).delete()
        repairs.store.stream(ids[1]).let { stream -> stream.writeBytes(stream.readBytes().also { it[200] = (it[200] + 1).toByte() }) }
        openEdit(id, 3)
        // The length of the damaged one is right. Until the states are read, those of the form before can show.
        model.screen.waitFor { now -> now.photos.photos.map { it.state } == listOf(FileState.NOT_ON_PHONE, FileState.READY, FileState.READY) }
        model.saveCopyOf(ids[1], TestTarget())
        screens.snackbars.current.waitFor { it is RepairsMessage.Copied }
        assertEquals(FileState.DAMAGED, model.screen.waitFor { it.photos.photos[1].state != FileState.READY }.photos.photos[1].state)
        repairs.writeStream(ids[0], 3_000)
        model.checkPhotos()
        model.screen.waitFor { it.photos.photos[0].state == FileState.READY }
        assertEquals(3, save().size)
    }

    @Test
    fun theStatesWaitForTheKeys() {
        val id = repairs.add(photos = listOf(repairs.newPhoto()))
        screens.isUnlocked.value = false
        model.openEdit(id)
        assertNull(model.screen.waitFor { it.photos.photos.size == 1 }.photos.photos.single().state)
        staysSo { photos.photos.single().state == null }
        screens.isUnlocked.value = true
        waitForPhotos(1)
    }

    @Test
    fun theCaptureFileIsReadWithTheSharedCode() {
        // The queue gives the maker the capture file itself, marked as the camera's.
        openNew()
        var seen: PhotoSource? = null
        screens.maker = { source -> Made.Photo(ByteArray(10)).also { seen = source } }
        takeWith()
        waitForPhotos(1)
        assertTrue(seen is CapturedPhoto && checkNotNull(seen).fromCamera)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "onThreads={0}")
        fun ways(): List<Boolean> = listOf(false, true)
    }
}
