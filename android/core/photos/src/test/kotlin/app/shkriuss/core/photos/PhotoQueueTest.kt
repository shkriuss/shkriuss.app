package app.shkriuss.core.photos

import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.capture
import app.shkriuss.core.testing.isWaiting
import app.shkriuss.core.testing.jpeg
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The photos of a form until its Save writes them: none is lost, none is
 * added twice, and what no form needs goes. The tests of Meals show the
 * same with its form, its database and its screens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoQueueTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val app by lazy { FormOfATest(temporary.newFolder()) }
    private val queue get() = app.queue
    private val camera get() = app.camera

    @After
    fun close() = app.close()

    private fun shownIds(): List<String> = app.form.shown.map { it.id }

    /** Takes a photo of [bytes] with the camera, which answers [tookPhoto]. */
    private fun take(bytes: ByteArray = jpeg(), tookPhoto: Boolean = true) {
        assertTrue("The camera opens", queue.takePhoto())
        camera.capture.writeBytes(bytes)
        queue.cameraReturned(tookPhoto)
    }

    // The camera.

    @Test
    fun aPhotoOfTheCameraIsANewPhotoOfTheFormAndItsFileGoes() {
        app.open()

        assertTrue(queue.takePhoto())
        assertTrue("The camera provider may open the capture file", camera.isWaiting)
        assertEquals(PhotoStep.CAMERA, app.form.step)
        assertFalse("A second press finds the camera open", queue.takePhoto())
        assertNull("So does the picker", queue.choosePhotos())
        camera.capture.writeBytes(jpeg())
        queue.cameraReturned(tookPhoto = true)

        val photo = app.form.new.single()
        assertEquals(listOf(photo.id), shownIds())
        assertTrue(app.form.shown.single().isNew)
        assertTrue(app.hasStream(photo.id))
        assertFalse(camera.capture.exists())
        assertFalse(camera.isWaiting)
        assertTrue(queue.state.value.canAdd)
        assertEquals(3, queue.state.value.freePlaces)
    }

    /** Android answers "cancelled" for a camera app that crashed, also when it had written the photo. */
    @Test
    fun theFileOfTheCameraDecidesNotItsAnswer() {
        app.open()

        take(tookPhoto = false)
        assertEquals(1, app.form.new.size)

        take(ByteArray(0), tookPhoto = false)
        assertEquals("The user went back: nothing is said", emptyList<PhotoProblem>(), app.problems)

        take(ByteArray(0), tookPhoto = true)
        assertEquals(listOf<PhotoProblem>(PhotoProblem.CameraGaveNoPhoto), app.problems)
        assertEquals(1, app.form.new.size)
        assertFalse(camera.capture.exists())
        assertTrue(queue.state.value.canAdd)
    }

    @Test
    fun aCameraThatTheFormDidNotOpenAddsNothingAndItsFileGoes() {
        app.open()
        // Android stopped the app while the camera was open: this run did not start it.
        camera.folder.mkdirs()
        camera.capture.writeBytes(jpeg())

        queue.cameraReturned(tookPhoto = true)

        assertEquals(emptyList<String>(), shownIds())
        assertFalse(camera.capture.exists())
        assertEquals(emptyList<PhotoProblem>(), app.problems)
    }

    @Test
    fun aSecondAnswerOfTheCameraLeavesThePhotoThatIsBeingMade() {
        app.open()
        app.keysUsable.value = false
        take()

        queue.cameraReturned(tookPhoto = false)

        assertTrue(camera.capture.exists())
        assertFalse("The camera can write no more", camera.isWaiting)
        app.keysUsable.value = true
        assertEquals(1, app.form.new.size)
        assertFalse(camera.capture.exists())
        assertNull("The form has no capture file any more", queue.captureUri)
    }

    @Test
    fun withNoCameraAppTheAppSaysSoAndTheFileGoes() {
        app.open()
        assertTrue(queue.takePhoto())

        queue.noCameraApp()

        assertEquals(listOf<PhotoProblem>(PhotoProblem.NoCameraApp), app.problems)
        assertFalse(camera.isWaiting)
        assertFalse(camera.capture.exists())
        assertTrue(queue.state.value.canAdd)
    }

    /** A form has at most one capture file: the photo in it is not encrypted. */
    @Test
    fun noPhotoIsAddedBeforeTheFileOfTheLastCameraIsGone() {
        app.open()
        assertTrue(queue.takePhoto())
        app.work.isHeld = true

        queue.noCameraApp()

        assertTrue(camera.capture.exists())
        assertEquals(PhotoStep.NONE, app.form.step)
        assertFalse(queue.takePhoto())
        assertNull(queue.choosePhotos())
        app.work.isHeld = false
        assertFalse(camera.capture.exists())
        assertTrue(queue.takePhoto())
    }

    /** Looks each time the camera may open: before the photo, and in the moment when its making ends. */
    @Test
    fun whenTheCameraMayOpenAgainTheFileOfThePhotoBeforeIsGone() {
        app.open()
        val fileIsThere = mutableListOf<Boolean>()
        app.lasting.launch { queue.state.collect { if (it.canAdd) fileIsThere += camera.capture.exists() } }

        take()

        assertEquals(1, app.form.new.size)
        assertEquals(listOf(false, false), fileIsThere)
    }

    /** As after a photo: a camera that gave none, and one whose form closed, leave no file for the next camera. */
    @Test
    fun whenTheCameraMayOpenAgainTheFileOfACameraThatGaveNothingIsGone() {
        app.open(opening = 1)
        val fileIsThere = mutableListOf<Boolean>()
        app.lasting.launch { queue.state.collect { if (it.canAdd) fileIsThere += camera.capture.exists() } }

        assertTrue(queue.takePhoto())
        app.work.isHeld = true
        queue.noCameraApp()
        app.work.isHeld = false
        assertEquals(listOf(false, false), fileIsThere)

        assertTrue(queue.takePhoto())
        app.work.isHeld = true
        queue.close(1)
        app.open(opening = 2)
        app.work.isHeld = false
        assertEquals(listOf(false, false, false), fileIsThere)
    }

    @Test
    fun aLateAnswerOfTheCameraOrThePickerLeavesTheOtherOneOpen() {
        app.open()
        assertNotNull(queue.choosePhotos())
        queue.cameraReturned(tookPhoto = true)
        assertEquals(PhotoStep.PICKER, app.form.step)
        queue.photosPicked(listOf(TestSource()))
        assertEquals(1, app.form.new.size)

        assertTrue(queue.takePhoto())
        queue.photosPicked(emptyList())
        queue.photosPicked(listOf(TestSource()))
        assertEquals(PhotoStep.CAMERA, app.form.step)
        camera.capture.writeBytes(jpeg())
        queue.cameraReturned(tookPhoto = true)
        assertEquals(2, app.form.new.size)
        assertEquals(0, queue.state.value.jobs)
    }

    @Test
    fun aCaptureFileThatCannotBeMadeStartsNoCameraAndTheNextPressTriesAgain() {
        app.open()
        val inTheWay = camera.folder
        inTheWay.writeText("A file where the folder should be")

        assertFalse(queue.takePhoto())

        assertEquals(listOf<PhotoProblem>(PhotoProblem.CameraNotStarted), app.problems)
        assertFalse(camera.isWaiting)
        assertTrue(inTheWay.delete())
        assertTrue(queue.takePhoto())
    }

    /** Nothing else knows the file then: it would stay until the next start of the app. */
    @Test
    fun aFormThatClosesWhileItsCaptureFileIsMadeStartsNoCameraAndLeavesNoFile() {
        app.open()
        app.lasting.launch { queue.state.collect { if (it.form?.step == PhotoStep.CAMERA) queue.close(1) } }

        assertFalse(queue.takePhoto())

        assertNull(queue.state.value.form)
        assertNull(queue.captureUri)
        assertEquals(emptyList<CaptureFile>(), camera.captures)
        assertFalse(camera.capture.exists())
        assertEquals(0, queue.state.value.jobs)
    }

    // Two windows of the app, each with a form and a camera.

    private val otherQueue get() = app.otherQueue

    /** Opens the camera of the form of [from], and returns the file that it writes into. */
    private fun openCamera(from: PhotoQueue): CaptureFile {
        assertTrue("The camera opens", from.takePhoto())
        return camera.captures.single { it.uri == from.captureUri }
    }

    private fun openTwoForms() = listOf(queue, otherQueue).forEach { it.open(PhotosInForm(opening = 1, ownerId = null, stored = emptyList())) }

    private fun newPhotosOf(from: PhotoQueue) = checkNotNull(from.state.value.form).new

    private fun assertNoCaptureFileIsLeft() {
        assertEquals(emptyList<CaptureFile>(), camera.captures)
        assertEquals(emptyList<String>(), camera.folder.list().orEmpty().toList())
    }

    @Test
    fun ofTwoOpenCamerasEachGivesItsPhotoToItsOwnFormInEitherOrder() {
        openTwoForms()
        for ((first, second) in listOf(queue to otherQueue, otherQueue to queue)) {
            val before = newPhotosOf(first).size
            val ofFirst = openCamera(first)
            ofFirst.file.writeBytes(jpeg(64, 64))
            val ofSecond = openCamera(second)

            first.cameraReturned(tookPhoto = true)
            assertTrue("The camera of the other window may still write", ofSecond.isWaiting && ofSecond.file.isFile)
            ofSecond.file.writeBytes(jpeg(640, 640))
            second.cameraReturned(tookPhoto = true)

            assertEquals(before + 1, newPhotosOf(first).size)
            assertEquals(before + 1, newPhotosOf(second).size)
            assertTrue("The small photo is in the first form", newPhotosOf(first).last().size < newPhotosOf(second).last().size)
            assertNoCaptureFileIsLeft()
        }
        assertEquals(emptyList<PhotoProblem>(), app.problems)
    }

    /** One capture file for both would show the photo in the form whose camera gave none. */
    @Test
    fun aCameraThatGaveNothingLeavesThePhotoOfTheOtherWindow() {
        openTwoForms()
        openCamera(queue)
        val taken = openCamera(otherQueue).apply { file.writeBytes(jpeg()) }

        queue.cameraReturned(tookPhoto = false)

        assertEquals(0, newPhotosOf(queue).size)
        assertTrue(taken.isWaiting && !CapturedPhoto(taken).isEmpty())
        otherQueue.cameraReturned(tookPhoto = true)
        assertEquals(1, newPhotosOf(otherQueue).size)
        assertNoCaptureFileIsLeft()
    }

    @Test
    fun aCameraThatDidNotStartAndAFormThatClosesLeaveTheCameraOfTheOtherWindow() {
        openTwoForms()
        val open = openCamera(otherQueue)

        openCamera(queue)
        queue.noCameraApp()
        openCamera(queue)
        queue.close(1)
        // This window opened no camera now: an answer of an earlier run.
        queue.cameraReturned(tookPhoto = true)

        assertEquals(listOf(open), camera.captures)
        assertTrue(open.isWaiting && open.file.isFile)
        open.file.writeBytes(jpeg())
        otherQueue.cameraReturned(tookPhoto = true)
        assertEquals(1, newPhotosOf(otherQueue).size)
        assertNoCaptureFileIsLeft()
    }

    /** Its window is gone, and its photo waits until the app is unlocked: another window opens its camera meanwhile. */
    @Test
    fun aPhotoThatIsMadeAfterItsWindowClosedLeavesTheCameraOfTheNextWindow() {
        openTwoForms()
        app.keysUsable.value = false
        take()
        queue.close(1)
        val open = openCamera(otherQueue)

        app.keysUsable.value = true

        assertTrue(open.isWaiting && open.file.isFile)
        open.file.writeBytes(jpeg())
        otherQueue.cameraReturned(tookPhoto = true)
        assertEquals(1, newPhotosOf(otherQueue).size)
        assertNoCaptureFileIsLeft()
    }

    // The picker, and the making.

    @Test
    fun chosenPhotosAreAddedInTheirOrder() {
        app.open()

        app.choose(TestSource(jpeg(64, 64)), TestSource(jpeg(320, 320)), TestSource(jpeg(128, 128)))

        val sizes = app.form.new.map { it.size }
        assertEquals(3, sizes.size)
        assertTrue("Smallest, largest, middle: $sizes", sizes[0] < sizes[2] && sizes[2] < sizes[1])
        assertEquals(app.form.new.map { it.id }, shownIds())
    }

    @Test
    fun aPickerThatGivesNothingLeavesTheFormAsItWas() {
        app.open()
        assertEquals(4, queue.choosePhotos())
        assertFalse(queue.takePhoto())

        queue.photosPicked(emptyList())

        assertEquals(PhotoStep.NONE, app.form.step)
        assertEquals(4, queue.choosePhotos())
    }

    @Test
    fun photosThatNoPickerOfTheFormGaveAreNotAdded() {
        app.open()

        queue.photosPicked(listOf(TestSource()))

        assertEquals(emptyList<String>(), shownIds())
    }

    @Test
    fun aPhotoWithoutAPlaceIsNotAddedAndTheAppIsToldOnceOfHowMany() {
        app.store("owner")
        app.store("owner")
        app.open(ownerId = "owner")
        assertEquals(2, queue.choosePhotos())
        // Another phone adds a photo, by sync, while the picker is open: only one place is left.
        app.store("owner")

        queue.photosPicked(listOf(TestSource(), TestSource(), TestSource()))

        assertEquals(1, app.form.new.size)
        assertEquals(listOf<PhotoProblem>(PhotoProblem.NoPlaceLeft(notAdded = 2)), app.problems)
    }

    @Test
    fun aPhotoRemovedInTheFormLeavesItsPlace() {
        repeat(4) { app.store("owner") }
        app.open(ownerId = "owner")
        assertNull("The owner is full", queue.choosePhotos())
        queue.remove(shownIds().first())

        assertEquals(1, queue.choosePhotos())
        queue.photosPicked(listOf(TestSource()))

        assertEquals(4, shownIds().size)
        assertFalse(queue.state.value.canAdd)
    }

    /** Two phones each add photos to the same owner, and sync brings them together. */
    @Test
    fun anOwnerWithMorePhotosThanItsPlacesShowsThemAllAndTakesNone() {
        repeat(5) { app.store("owner") }
        app.open(ownerId = "owner")

        assertEquals(5, shownIds().size)
        assertEquals(0, queue.state.value.freePlaces)
        assertNull(queue.choosePhotos())
    }

    @Test
    fun aPhotoThatCannotBeAddedSaysWhyAndTheNextStillIs() {
        app.open()

        app.choose(TestSource("no photo".toByteArray()), TestSource(fails = true), TestSource())

        assertEquals(listOf(PhotoProblem.CannotDecode, PhotoProblem.CouldNotRead), app.problems)
        assertEquals(1, app.form.new.size)
    }

    @Test
    fun whenTheAppIsFullTheRestOfTheChoiceIsNotTried() {
        app.open()
        app.records.otherBytes = FormOfATest.MOST_BYTES

        app.choose(TestSource(), TestSource(), TestSource())

        assertEquals(listOf<PhotoProblem>(PhotoProblem.AllFull), app.problems)
        assertEquals(PhotoStep.NONE, app.form.step)
    }

    @Test
    fun theBytesOfTheNewPhotosCountAndThoseOfARemovedOneDoNot() {
        val stored = app.store("owner", ByteArray(200_000))
        app.open(ownerId = "owner")
        app.choose(TestSource())
        val one = app.form.new.single().size
        // Room for one more photo and a half, but only if the removed one no longer counts.
        app.records.otherBytes = FormOfATest.MOST_BYTES - one * 5 / 2

        app.choose(TestSource())
        assertEquals(listOf<PhotoProblem>(PhotoProblem.AllFull), app.problems)

        queue.remove(stored.id)
        app.choose(TestSource(), TestSource())
        assertEquals("One fits, the next does not", listOf(PhotoProblem.AllFull, PhotoProblem.AllFull), app.problems)
        assertEquals(2, app.form.new.size)
    }

    @Test
    fun aDatabaseThatRefusesTheCountAddsNoPhotoAndSaysSoForEach() {
        app.store("owner")
        app.open(ownerId = "owner")
        app.records.isRefusing = true

        app.choose(TestSource(), TestSource())

        assertEquals(listOf(PhotoProblem.CouldNotAdd, PhotoProblem.CouldNotAdd), app.problems)
        app.records.isRefusing = false
        app.choose(TestSource())
        assertEquals(1, app.form.new.size)
    }

    @Test
    fun forAnOwnerThatWasDeletedNoPhotoIsMade() {
        app.store("owner")
        app.open(ownerId = "owner")
        assertNotNull(queue.choosePhotos())
        app.records.owners -= "owner"

        queue.photosPicked(listOf(TestSource()))

        assertEquals(0, app.form.new.size)
        assertEquals("The form closes by itself: nothing is said", emptyList<PhotoProblem>(), app.problems)
        assertFalse(app.files.hasNewFiles())
    }

    @Test
    fun aPhotoWaitsWhileTheAppMayNotUseItsKeysAndNoOtherIsAddedMeanwhile() {
        app.open()
        app.keysUsable.value = false

        app.choose(TestSource(), TestSource())

        assertEquals(PhotoStep.MAKING_CHOSEN, app.form.step)
        assertEquals("The one that is being made has a place", 3, queue.state.value.freePlaces)
        assertFalse(queue.state.value.canAdd)
        assertNull("No Save starts", queue.freeze(1))
        app.keysUsable.value = true
        assertEquals(2, app.form.new.size)
        assertEquals(PhotoStep.NONE, app.form.step)
        assertEquals(0, queue.state.value.jobs)
    }

    // The end of a form.

    @Test
    fun aFormThatClosesDropsItsNewPhotosAndLeavesTheStoredOnes() {
        val stored = app.store("owner")
        app.open(ownerId = "owner")
        app.choose(TestSource(), TestSource())
        val new = app.form.new.map { it.id }

        queue.close(1)

        assertNull(queue.state.value.form)
        new.forEach { assertFalse(app.hasStream(it)) }
        assertTrue(app.hasStream(stored.id))
        assertFalse(app.files.hasNewFiles())
        assertEquals(1, app.closes)
    }

    @Test
    fun aFormThatIsNotOpenCannotCloseOrChangeTheOneThatIs() {
        app.open(opening = 2)
        app.choose(TestSource())
        val photo = app.form.new.single()

        queue.close(1)
        queue.letGo(1)
        queue.storedAre(1, listOf(FileSize("other", 1)))
        assertNull(queue.freeze(1))

        assertEquals(listOf(photo.id), shownIds())
        assertTrue(app.hasStream(photo.id))
        assertEquals(0, app.closes)
    }

    @Test
    fun aFormThatClosesWithItsCameraOpenTakesTheFileAwayAndTheLatePhotoIsNotAdded() {
        app.open(opening = 1)
        assertTrue(queue.takePhoto())
        camera.capture.writeBytes(jpeg())

        queue.close(1)
        assertFalse("The camera app can write no more", camera.isWaiting)
        assertFalse(camera.capture.exists())
        app.open(opening = 2)
        queue.cameraReturned(tookPhoto = true)

        assertEquals(emptyList<String>(), shownIds())
        assertFalse(camera.capture.exists())
    }

    /** The capture file is not encrypted: the camera app may write it no longer than the form is open. */
    @Test
    fun aFormThatClosesEndsItsCameraBeforeAnyOtherWork() {
        app.open()
        assertTrue(queue.takePhoto())
        app.work.isHeld = true

        queue.close(1)

        assertFalse(camera.isWaiting)
        assertTrue("The rest waits", camera.capture.exists())
        app.work.isHeld = false
        assertFalse(camera.capture.exists())
    }

    @Test
    fun aPhotoMadeAfterItsFormClosedGoesAndTheNextFormWaitsForIt() {
        app.open(opening = 1)
        app.keysUsable.value = false
        take()
        assertEquals(PhotoStep.MAKING_TAKEN, app.form.step)

        queue.close(1)
        assertFalse("Its file goes at once", camera.capture.exists())
        app.open(opening = 2)
        assertFalse(queue.takePhoto())
        assertNull(queue.choosePhotos())
        assertTrue(queue.state.value.isBusy)
        app.keysUsable.value = true

        assertEquals(emptyList<String>(), shownIds())
        assertFalse(app.files.hasNewFiles())
        assertEquals(emptyList<File>(), app.files.store.list())
        assertTrue(queue.takePhoto())
    }

    @Test
    fun aChosenPhotoMadeAfterItsFormClosedGoesAndTheRestIsNotMade() {
        app.open(opening = 1)
        app.keysUsable.value = false
        app.choose(TestSource(), TestSource(), TestSource())

        queue.close(1)
        app.open(opening = 2)
        app.keysUsable.value = true

        assertEquals(emptyList<String>(), shownIds())
        assertEquals(emptyList<File>(), app.files.store.list())
        assertFalse(app.files.hasNewFiles())
        assertEquals("After the form, and after its photo", 2, app.closes)
        assertEquals(emptyList<PhotoProblem>(), app.problems)
    }

    @Test
    fun whatAPhotoOfAClosedFormMeetsIsNotSaidAndLeavesTheNextFormAsItIs() {
        app.open(opening = 1)
        app.keysUsable.value = false
        app.choose(TestSource("no photo".toByteArray()))

        queue.close(1)
        queue.open(PhotosInForm(opening = 2, ownerId = null, stored = emptyList(), step = PhotoStep.PICKER))
        app.keysUsable.value = true

        assertEquals(emptyList<PhotoProblem>(), app.problems)
        assertEquals("Its own picker is still open", PhotoStep.PICKER, app.form.step)
        assertEquals(0, queue.state.value.jobs)
    }

    @Test
    fun noPhotoIsAddedBeforeTheNewPhotosOfTheLastFormAreGone() {
        app.open(opening = 1)
        app.choose(TestSource())
        app.drops = CompletableDeferred()

        queue.close(1)
        app.open(opening = 2)

        assertNull(queue.choosePhotos())
        assertEquals(0, app.closes)
        app.drops.complete(Unit)
        assertEquals(1, app.closes)
        assertNotNull(queue.choosePhotos())
    }

    // Save.

    @Test
    fun aSaveGetsTheNewPhotosAndTheRemovedOnesAndNothingChangesWhileItWrites() {
        val (first, second) = List(2) { app.store("owner") }
        app.open(ownerId = "owner")
        app.choose(TestSource())
        queue.remove(first.id)
        val new = app.form.new.single()

        val saving = checkNotNull(queue.freeze(1))

        assertEquals(listOf(new), saving.new)
        assertEquals(setOf(first.id), saving.removed)
        queue.remove(new.id)
        queue.remove(second.id)
        assertFalse(queue.takePhoto())
        assertNull(queue.choosePhotos())
        assertNull("A second press finds the Save writing", queue.freeze(1))
        assertEquals(listOf(second.id, new.id), shownIds())
        assertTrue(app.hasStream(new.id))
    }

    @Test
    fun aRefusedSaveGivesTheFormItsPhotosBack() {
        app.open()
        app.choose(TestSource())
        val new = app.form.new.single()
        queue.freeze(1)

        queue.thaw(1)

        assertEquals(listOf(new.id), shownIds())
        assertTrue(app.hasStream(new.id))
        queue.remove(new.id)
        assertFalse(app.hasStream(new.id))
    }

    @Test
    fun thePhotosOfAFormThatIsLetGoStayAndItCanOpenAgainWithThem() {
        app.open(opening = 1)
        app.choose(TestSource())
        val new = app.form.new.single()
        assertTrue(app.form.isChanged)
        queue.view(new.id)
        val saving = checkNotNull(queue.freeze(1))

        queue.letGo(1)
        assertNull(queue.state.value.form)
        assertTrue("The Save has it", app.hasStream(new.id))
        assertEquals(0, app.closes)

        queue.open(saving.copy(opening = 2))
        assertEquals(listOf(new.id), shownIds())
        assertNull("With its photo view closed", app.form.viewed)
        assertTrue(queue.state.value.canAdd)
        queue.close(2)
        assertFalse(app.hasStream(new.id))
    }

    /** An app opens one form at a time. If it ever opened one over another, a photo that a Save writes must not go. */
    @Test
    fun aFormThatOpensOverOneWhoseSaveWritesLeavesThatOnesPhotosAlone() {
        app.open(opening = 1)
        app.choose(TestSource())
        val saved = app.form.new.single()
        queue.freeze(1)

        app.open(opening = 2)
        assertTrue(app.hasStream(saved.id))
        assertEquals(emptyList<String>(), shownIds())

        app.choose(TestSource())
        val dropped = app.form.new.single()
        app.open(opening = 3)
        assertFalse("No Save writes this one", app.hasStream(dropped.id))
        assertEquals(0, queue.state.value.jobs)
    }

    @Test
    fun aPhotoWhoseRecordASaveHasJustWrittenShowsOnce() {
        app.store("owner")
        app.open(ownerId = "owner")
        app.choose(TestSource())
        val new = app.form.new.single()

        queue.storedAre(1, app.records.owners.getValue("owner") + FileSize(new.id, new.size))

        assertEquals(2, shownIds().size)
        assertEquals(2, queue.state.value.freePlaces)
    }

    // Remove, and the photo view.

    @Test
    fun aRemovedNewPhotoGoesAtOnceAndAStoredOneOnlyWithTheSave() {
        val stored = app.store("owner")
        app.open(ownerId = "owner")
        app.choose(TestSource())
        val new = app.form.new.single()

        queue.remove(new.id)
        queue.remove(new.id)
        assertFalse(app.hasStream(new.id))
        assertFalse("Nothing is left to save", app.form.isChanged)

        queue.remove(stored.id)
        queue.remove(stored.id)
        assertEquals(emptyList<String>(), shownIds())
        assertEquals(setOf(stored.id), app.form.removed)
        assertTrue(app.hasStream(stored.id))
        assertTrue(app.form.isChanged)

        queue.remove("unknown")
        assertEquals(setOf(stored.id), app.form.removed)
    }

    @Test
    fun whileTheStoredPhotosAreNotKnownNoneShowsAndANewOneIsNotTakenAway() {
        app.store("owner")
        app.open(ownerId = "owner")
        app.choose(TestSource())
        val new = app.form.new.single()

        queue.storedAre(1, null)

        assertEquals(emptyList<String>(), shownIds())
        assertEquals("Each photo is counted when it is made", 4, queue.state.value.freePlaces)
        queue.remove(new.id)
        assertTrue(app.hasStream(new.id))
        queue.storedAre(1, app.records.owners.getValue("owner"))
        assertEquals(2, shownIds().size)
    }

    @Test
    fun thePhotoViewClosesWhenItsPhotoGoesAndDoesNotOpenAgainByItself() {
        val stored = app.store("owner")
        app.open(ownerId = "owner")
        app.choose(TestSource())
        queue.view(shownIds().last())
        assertEquals(1, app.form.viewedIndex)

        queue.remove(shownIds().last())
        assertNull(app.form.viewed)

        queue.view("unknown")
        assertNull(app.form.viewed)

        queue.view(stored.id)
        queue.storedAre(1, null)
        assertNull("The photos cannot be read now", app.form.viewedIndex)
        queue.storedAre(1, listOf(stored))
        assertEquals("It is still there", 0, app.form.viewedIndex)

        // Another phone deletes the photo, and brings it back.
        queue.storedAre(1, emptyList())
        queue.storedAre(1, listOf(stored))
        assertNull(app.form.viewedIndex)

        queue.view(stored.id)
        queue.view(null)
        assertNull(app.form.viewedIndex)
    }

    // A stop of the app.

    @Test
    fun aFormThatComesBackTakesTheAnswerOfItsPickerAndSaysThatItsPhotosAreLostUntilOneIsAdded() {
        queue.open(PhotosInForm(opening = 1, ownerId = null, stored = emptyList(), areLost = true, step = PhotoStep.PICKER))
        assertNull("The picker is still open", queue.choosePhotos())
        assertNull("No Save starts", queue.freeze(1))

        queue.photosPicked(listOf(TestSource("no photo".toByteArray())))
        assertTrue(app.form.areLost)

        app.choose(TestSource())
        assertFalse(app.form.areLost)
        assertEquals(1, app.form.new.size)
    }

    // Two at the same moment.

    /** On a phone, presses come one after the other. The ends of photos and of removals come from other threads. */
    @Test
    fun ofManyPressesInTheSameInstantOneOpensTheCameraOrThePicker() {
        repeat(200) { round ->
            app.open(opening = round + 1)
            val start = CountDownLatch(1)
            val passed = AtomicInteger()
            val presses = List(4) { number ->
                thread {
                    start.await()
                    if (if (number % 2 == 0) queue.takePhoto() else queue.choosePhotos() != null) passed.incrementAndGet()
                }
            }
            start.countDown()
            presses.forEach { it.join() }

            assertEquals("Round $round", 1, passed.get())
            queue.close(round + 1)
            assertEquals(0, queue.state.value.jobs)
        }
    }
}
