package app.shkriuss.feature.shelf

import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room3.withWriteTransaction
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.photos.CapturedPhoto
import app.shkriuss.core.photos.FormPhoto
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.TestTarget
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.capture
import app.shkriuss.core.testing.isWaiting
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The photos of the item form, the photo view and **Save a copy**
 * (docs/apps/shelf/spec.md, "Photos", "The item form", "The photo view" and
 * "A press twice or late"), with real keys and the work on threads of its
 * own as in the app. Making the JPEG itself is tested in `core/photos`.
 */
@RunWith(RobolectricTestRunner::class)
class ItemFormPhotosTest {
    private val parts = ShelfParts(Dispatchers.IO)
    private val shelf = parts.shelf
    private val database = parts.database
    private val repository = parts.repository
    private val snackbars = parts.snackbars

    @After
    fun close() = parts.close()

    private val ItemFormViewModel.photos: FormPhotos get() = state.value.photos

    private fun ItemFormViewModel.awaitPhotos(isRight: (FormPhotos) -> Boolean): FormPhotos = state.await { isRight(it.photos) }.photos

    /** Waits until [count] photos show, each with its state, and nothing is on the way. */
    private fun ItemFormViewModel.awaitShown(count: Int): List<FormPhoto> =
        awaitPhotos { shown -> !shown.isAdding && shown.photos.size == count && shown.photos.none { it.state == null } }.photos

    /** Waits until the form closed, and its photos left the screen, which follow a moment later: the next form must not be taken for it. */
    private fun ItemFormViewModel.awaitClosed() = state.await { it.form == null && it.itsPhotos.opening == null }

    /** The form of a new item, open and ready for a photo. */
    private fun newItem(saved: SavedStateHandle = SavedStateHandle()): ItemFormViewModel = parts.form(saved).also {
        it.openNew()
        it.state.await { shown -> shown.form != null && shown.photos.canAdd }
        it.onNameChange("Folding chair")
    }

    private fun edit(id: String): ItemFormViewModel = parts.form().also { form ->
        form.openEdit(id)
        form.state.await { it.form != null }
    }

    /** **Choose photos**, and the picker gives [sources]. */
    private fun ItemFormViewModel.pick(vararg sources: PhotoSource) {
        awaitPhotos { it.canAdd }
        // Right after another photo the screen can still say what it said before that one, and a press then does nothing.
        eventually({ "The picker may not open" }) { choosePhotos() != null }
        photosPicked(sources.toList())
    }

    /** **Take a photo**, pressed until the camera opens, as in [pick]. */
    private fun ItemFormViewModel.openTheCamera() {
        awaitPhotos { it.canAdd }
        eventually({ "The camera may not open" }) { takePhoto() }
    }

    private fun pickedPhotos(count: Int): Array<PhotoSource> = Array(count) { TestSource() }

    /** An item with [count] photos that were made in a form. */
    private fun itemWithPhotos(count: Int): String {
        val form = newItem()
        form.pick(*pickedPhotos(count))
        form.awaitShown(count)
        form.save()
        form.awaitClosed()
        // The snackbar of this Save goes, so that a test sees only its own.
        snackbars.gone(checkNotNull(snackbars.current.await { it == ShelfMessage.ItemAdded }))
        return database.items().all().last().record.id
    }

    /** The photo problem that the snackbar says. */
    private fun awaitProblem(): PhotoProblem = (snackbars.current.await { it is ShelfMessage.PhotoNotAdded } as ShelfMessage.PhotoNotAdded).problem

    /** Holds the making of each photo until the test lets it go on. */
    private class Pause {
        private val started = CountDownLatch(1)
        private val goesOn = CountDownLatch(1)

        fun make(source: PhotoSource): Made {
            started.countDown()
            check(goesOn.await(5, TimeUnit.SECONDS))
            return if (source.isEmpty()) Made.Nothing else Made.Photo(ByteArray(ShelfParts.PHOTO_BYTES))
        }

        fun awaitStart() = check(started.await(5, TimeUnit.SECONDS))

        fun end() = goesOn.countDown()
    }

    private fun pauseTheMaking(): Pause = Pause().also { parts.make = it::make }

    // Adding

    @Test
    fun pickedPhotosAreMadeInTheirOrderAndSavedWithTheItem() {
        var made = 0
        parts.make = { Made.Photo(ByteArray(1_000 + made++)) }
        val form = newItem()
        assertEquals(4, form.photos.freePlaces)
        assertEquals("The picker may give as many as there is room for", 4, form.choosePhotos())
        assertNull("One picker at a time", form.choosePhotos())
        assertFalse(form.takePhoto())
        form.awaitPhotos { it.isAdding && !it.canAdd && !it.isMaking }
        form.photosPicked(pickedPhotos(3).toList())
        val shown = form.awaitShown(3)
        assertEquals(listOf(1_000L, 1_001L, 1_002L), shown.map { it.size })
        assertTrue(shown.all { it.state == FileState.READY })
        assertEquals(1, form.photos.freePlaces)
        assertTrue("No record yet", database.photos().all().isEmpty())

        form.save()
        form.awaitClosed()
        val item = checkNotNull(shelf.find(database.items().all().single().record.id))
        assertEquals(shown.map { Photo(it.id, it.size) }, item.photos)
        assertFalse(repository.files.hasNewFiles())
        assertEquals(shown.map { it.id }.toSet(), shelf.streams())
    }

    @Test
    fun aPickerThatIsLeftAddsNothing() {
        val form = newItem()
        form.choosePhotos()
        form.photosPicked(emptyList())
        form.awaitPhotos { it.canAdd && it.photos.isEmpty() }
        assertNull(snackbars.current.value)
    }

    @Test
    fun aPhotoOfTheCameraIsAddedAndItsFileGoes() {
        val form = newItem()
        assertTrue(form.takePhoto())
        assertTrue(parts.camera.isWaiting)
        assertFalse("A second press finds the camera open", form.takePhoto())
        assertNull(form.choosePhotos())
        parts.camera.capture.writeBytes(byteArrayOf(1, 2, 3))
        // Android says "cancelled" also for a camera app that crashed after the photo.
        form.cameraReturned(tookPhoto = false)
        assertFalse(parts.camera.isWaiting)
        form.awaitShown(1)
        form.awaitPhotos { it.canAdd }
        assertFalse(parts.camera.capture.exists())
        assertNull(snackbars.current.value)
    }

    /** The capture file of the camera that the form [of] opened. */
    private fun captureOf(of: ItemFormViewModel): File = parts.camera.captures.single { it.uri == of.captureUri }.file

    /** Another app can open a second screen of Shelf over the first. */
    @Test
    fun twoOpenCamerasEachGiveTheirPhotoToTheirOwnForm() {
        // Each photo is as large as its file, so that one is not taken for the other.
        parts.make = { Made.Photo(ByteArray((it as CapturedPhoto).capture.file.length().toInt())) }
        val first = newItem()
        val second = newItem()
        assertTrue(first.takePhoto() && second.takePhoto())
        captureOf(first).writeBytes(ByteArray(1_001))
        first.cameraReturned(tookPhoto = true)
        assertEquals(1_001L, first.awaitShown(1).single().size)
        captureOf(second).writeBytes(ByteArray(1_002))
        second.cameraReturned(tookPhoto = true)
        assertEquals(1_002L, second.awaitShown(1).single().size)
        eventually { parts.camera.folder.list().isNullOrEmpty() }
    }

    @Test
    fun whatAFormLeavesNeverTakesTheFileOfAnotherCamera() {
        val first = newItem()
        val second = newItem()
        // The photo of a form that closed waits until Shelf is unlocked.
        assertTrue(first.takePhoto())
        captureOf(first).writeBytes(byteArrayOf(1))
        parts.isUsable.value = false
        first.cameraReturned(tookPhoto = true)
        assertTrue(second.takePhoto())
        first.cancel()
        first.awaitClosed()
        parts.isUsable.value = true
        first.openNew()
        first.state.await { it.form != null }
        // So do a camera that is left, one that cannot start, one whose form closes, and one of an earlier run.
        first.openTheCamera()
        first.cameraReturned(tookPhoto = false)
        first.openTheCamera()
        first.noCameraApp()
        first.openTheCamera()
        first.cancel()
        first.awaitClosed()
        first.cameraReturned(tookPhoto = true)
        eventually { parts.camera.folder.list().orEmpty().size == 1 }
        assertTrue(parts.camera.captures.single().isWaiting)
        captureOf(second).writeBytes(byteArrayOf(1))
        second.cameraReturned(tookPhoto = true)
        second.awaitShown(1)
        eventually { parts.camera.folder.list().isNullOrEmpty() }
    }

    @Test
    fun aCameraThatIsLeftAddsNothingAndSaysNothing() {
        val form = newItem()
        form.takePhoto()
        form.cameraReturned(tookPhoto = false)
        eventually { !parts.camera.capture.exists() }
        form.awaitPhotos { it.canAdd && it.photos.isEmpty() }
        assertNull(snackbars.current.value)
    }

    @Test
    fun aCameraThatSaysItTookAPhotoAndGaveNoneIsReported() {
        val form = newItem()
        form.takePhoto()
        form.cameraReturned(tookPhoto = true)
        assertEquals(PhotoProblem.CameraGaveNoPhoto, awaitProblem())
        eventually { !parts.camera.capture.exists() }
        form.awaitPhotos { it.canAdd && it.photos.isEmpty() }
    }

    @Test
    fun withNoCameraAppTheFormSaysSo() {
        val form = newItem()
        form.takePhoto()
        form.noCameraApp()
        assertEquals(PhotoProblem.NoCameraApp, awaitProblem())
        assertFalse(parts.camera.isWaiting)
        eventually { !parts.camera.capture.exists() }
        form.awaitPhotos { it.canAdd }
    }

    @Test
    fun aCaptureFileThatCannotBeMadeStartsNoCamera() {
        val folder = parts.camera.folder
        folder.writeText("no folder")
        val form = newItem()
        assertFalse(form.takePhoto())
        assertEquals(PhotoProblem.CameraNotStarted, awaitProblem())
        assertFalse(parts.camera.isWaiting)
        form.awaitPhotos { it.canAdd }
        folder.delete()
        assertTrue(form.takePhoto())
    }

    @Test
    fun aCameraOfAnEarlierRunAddsNothing() {
        parts.camera.folder.mkdirs()
        parts.camera.capture.writeBytes(byteArrayOf(1))
        val form = newItem()
        form.cameraReturned(tookPhoto = true)
        eventually { !parts.camera.capture.exists() }
        form.awaitPhotos { it.canAdd }
        stays { form.photos.photos.isEmpty() }
    }

    @Test
    fun aPhotoThatCannotBeAddedSaysWhyAndTheNextIsStillMade() {
        var number = 0
        parts.make = { if (number++ == 0) Made.CannotDecode else Made.Photo(ByteArray(5)) }
        val form = newItem()
        form.pick(*pickedPhotos(2))
        form.awaitShown(1)
        assertEquals(PhotoProblem.CannotDecode, awaitProblem())
    }

    @Test
    fun aFifthPhotoIsNotAdded() {
        val id = itemWithPhotos(2)
        val form = edit(id)
        form.awaitShown(2)
        assertEquals(2, form.choosePhotos())
        // Sync brings another photo while the picker is open. Then the picker gives two.
        val row = database.photos().all().first()
        shelf.putStream(idNumber(500))
        database.take(row.copy(record = row.record.copy(id = idNumber(500))))
        form.photosPicked(pickedPhotos(2).toList())
        assertEquals(PhotoProblem.NoPlaceLeft(notAdded = 1), awaitProblem())
        form.awaitPhotos { it.photos.size == 4 && !it.isAdding }
        assertEquals(0, form.photos.freePlaces)
        assertNull(form.choosePhotos())
        assertFalse(form.takePhoto())
        form.removePhoto(form.photos.photos.first().id)
        form.awaitPhotos { it.canAdd && it.freePlaces == 1 }
        form.pick(*pickedPhotos(1))
        form.awaitPhotos { it.photos.size == 4 && !it.isAdding }
    }

    @Test
    fun severalPhotosWithoutAPlaceAreCountedInOneSnackbar() {
        val form = edit(itemWithPhotos(1))
        form.awaitShown(1)
        form.choosePhotos()
        // More than the picker was asked for.
        form.photosPicked(pickedPhotos(5).toList())
        assertEquals(PhotoProblem.NoPlaceLeft(notAdded = 2), awaitProblem())
        form.awaitShown(4)
    }

    @Test
    fun atTwoGigabytesNoPhotoIsAddedAndTheRestIsDropped() {
        parts.mostBytes = 2L * ShelfParts.PHOTO_BYTES
        val id = itemWithPhotos(1)
        var made = 0
        parts.make = { Made.Photo(ByteArray(ShelfParts.PHOTO_BYTES)).also { made++ } }
        val form = edit(id)
        form.pick(*pickedPhotos(3))
        assertEquals(PhotoProblem.AllFull, awaitProblem())
        form.awaitShown(2)
        assertEquals("The new photo counts, and the third is not even read", 1, made)
        // A stored photo that is removed in the form makes room.
        form.removePhoto(form.photos.photos.first().id)
        form.pick(*pickedPhotos(1))
        form.awaitShown(2)
    }

    @Test
    fun aDatabaseThatRefusesTheCountAddsNoPhoto() {
        val form = edit(itemWithPhotos(1))
        form.awaitShown(1)
        form.choosePhotos()
        database.refuseReadsOfShown("photo")
        form.photosPicked(pickedPhotos(1).toList())
        assertEquals(PhotoProblem.CouldNotAdd, awaitProblem())
        database.acceptReadsOfShown("photo")
        form.awaitPhotos { it.canAdd && it.photos.size == 1 }
    }

    @Test
    fun whileShelfIsAwayAPhotoWaits() {
        val form = newItem()
        form.choosePhotos()
        parts.isUsable.value = false
        form.photosPicked(pickedPhotos(1).toList())
        form.awaitPhotos { it.isMaking }
        stays { form.photos.photos.isEmpty() && shelf.streams().isEmpty() }
        parts.isUsable.value = true
        form.awaitShown(1)
    }

    // Save, and closing with photos

    @Test
    fun saveWaitsForThePhotos() {
        val pause = pauseTheMaking()
        val form = newItem()
        form.choosePhotos()
        form.save()
        assertFalse("Not while the picker is open", checkNotNull(form.state.value.form).isSaving)
        form.photosPicked(pickedPhotos(2).toList())
        pause.awaitStart()
        form.save()
        assertFalse(checkNotNull(form.state.value.form).isSaving)
        assertTrue(form.awaitPhotos { it.isMaking }.isAdding)
        pause.end()
        form.awaitShown(2)
        form.save()
        form.awaitClosed()
        assertEquals(2, database.photos().all().size)
    }

    /** It would go with the form, and nobody would hear of it. */
    @Test
    fun aFormWithAPhotoOnTheWayAsksBeforeItCloses() {
        val pause = pauseTheMaking()
        val form = newItem()
        form.pick(*pickedPhotos(1))
        pause.awaitStart()
        form.dismiss()
        assertEquals(true, form.state.value.form?.asksDiscard)
        form.keepEditing()
        pause.end()
        form.awaitShown(1)
    }

    @Test
    fun whileSaveWritesItsPhotosStayAsTheyAre() {
        val form = newItem()
        form.pick(*pickedPhotos(1))
        val photo = form.awaitShown(1).single().id
        whileTheDatabaseIsBusy {
            form.save()
            form.awaitPhotos { !it.canAdd }
            assertNull(form.choosePhotos())
            assertFalse(form.takePhoto())
            form.removePhoto(photo)
            stays { form.photos.photos.size == 1 && shelf.streams() == setOf(photo) }
        }
        form.awaitClosed()
        assertEquals(listOf(photo), database.photos().all().map { it.record.id })
        assertEquals(setOf(photo), shelf.streams())
    }

    @Test
    fun aClosedFormDropsItsNewPhotos() {
        val form = newItem()
        form.pick(*pickedPhotos(2))
        form.awaitShown(2)
        form.dismiss()
        assertEquals("New photos are a change", true, form.state.value.form?.asksDiscard)
        form.discard()
        eventually { shelf.streams().isEmpty() }
        eventually { !repository.files.hasNewFiles() && parts.movesOfKeys > 0 }
        form.openNew()
        form.awaitPhotos { it.canAdd && it.photos.isEmpty() }
    }

    @Test
    fun aPhotoMadeAfterItsFormClosedIsNotAdded() {
        val pause = pauseTheMaking()
        val form = newItem()
        form.pick(*pickedPhotos(2))
        pause.awaitStart()
        form.awaitPhotos { it.isMaking }
        form.cancel()
        form.openNew()
        form.state.await { it.form != null }
        stays { !form.photos.canAdd }
        assertFalse("Nor is the other form busy", form.photos.isAdding)
        assertFalse(form.takePhoto())
        eventually { parts.movesOfKeys == 1 }
        pause.end()
        form.awaitPhotos { it.canAdd }
        eventually { !repository.files.hasNewFiles() && shelf.streams().isEmpty() }
        eventually({ "The move of the file keys waited for this photo" }) { parts.movesOfKeys == 2 }
        assertTrue(form.photos.photos.isEmpty())
        assertNull(snackbars.current.value)
    }

    @Test
    fun aFormThatClosesWithItsCameraOpenTakesTheFileAway() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.awaitPhotos { it.canAdd }
        assertTrue(form.takePhoto())
        runBlocking { repository.deleteItem(id) }
        form.awaitClosed()
        eventually { !parts.camera.capture.exists() && !parts.camera.isWaiting }
        form.cameraReturned(tookPhoto = true)
        form.openNew()
        form.awaitPhotos { it.canAdd }
        stays { form.photos.photos.isEmpty() }
        assertNull(snackbars.current.value)
    }

    @Test
    fun photosPickedForAnItemThatWasDeletedAreNotAdded() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.awaitPhotos { it.canAdd }
        form.choosePhotos()
        runBlocking { repository.deleteItem(id) }
        form.awaitClosed()
        form.photosPicked(pickedPhotos(2).toList())
        stays { !repository.files.hasNewFiles() }
        form.openNew()
        form.awaitPhotos { it.canAdd }
    }

    @Test
    fun aRemovedStoredPhotoGoesWithTheSaveAndANewOneAtOnce() {
        val id = itemWithPhotos(2)
        val form = edit(id)
        val stored = form.awaitShown(2).map { it.id }
        form.pick(*pickedPhotos(1))
        val new = form.awaitShown(3).last().id
        form.removePhoto(new)
        form.removePhoto(new)
        eventually { new !in shelf.streams() }
        form.removePhoto(stored[0])
        form.removePhoto(stored[0])
        form.removePhoto(idNumber(999))
        form.awaitShown(1)
        assertEquals("Not before the Save", stored.toSet(), shelf.streams())
        form.dismiss()
        assertEquals(true, form.state.value.form?.asksDiscard)
        form.keepEditing()
        form.save()
        form.awaitClosed()
        assertEquals(listOf(stored[1]), shelf.find(id)?.photos?.map { it.id })
        eventually { shelf.streams() == setOf(stored[1]) }
    }

    @Test
    fun aRefusedSaveKeepsTheNewPhotos() {
        val form = newItem()
        form.pick(*pickedPhotos(1))
        val photo = form.awaitShown(1).single()
        database.refuseWrites("photo")
        form.save()
        form.state.await { it.form?.saveProblem == SaveProblem.NOT_SAVED }
        assertEquals(listOf(photo.id), form.awaitShown(1).map { it.id })
        database.acceptWrites("photo")
        form.removePhoto(photo.id)
        form.awaitPhotos { it.photos.isEmpty() }
        form.pick(*pickedPhotos(1))
        val other = form.awaitShown(1).single()
        form.save()
        form.awaitClosed()
        assertEquals(listOf(other.id), database.photos().all().map { it.record.id })
    }

    @Test
    fun aSaveOfAnItemDeletedInThatMomentDropsTheNewPhotos() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.pick(*pickedPhotos(1))
        form.awaitShown(2)
        database.sql("DROP TRIGGER IF EXISTS room_table_modification_trigger_item_UPDATE")
        database.sql("DROP TRIGGER IF EXISTS room_table_modification_trigger_photo_UPDATE")
        val undo = runBlocking { checkNotNull(repository.deleteItem(id)) }
        form.save()
        form.awaitClosed()
        eventually { !repository.files.hasNewFiles() && shelf.streams().size == 1 }
        runBlocking { repository.undo(undo) }
        assertEquals(1, shelf.find(id)?.photos?.size)
    }

    @Test
    fun deleteDropsTheNewPhotosAndUndoBringsBackTheStoredOnes() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.pick(*pickedPhotos(1))
        val stored = form.awaitShown(2).first().id
        form.delete()
        snackbars.current.await { it is ShelfMessage.Deleted }
        eventually { shelf.streams() == setOf(stored) }
        snackbars.undo()
        eventually { shelf.find(id)?.photos?.map { it.id } == listOf(stored) }
        eventually { !repository.files.hasNewFiles() }
    }

    @Test
    fun aScreenThatGoesForGoodDropsTheNewPhotos() {
        val form = newItem()
        form.pick(*pickedPhotos(1))
        form.awaitShown(1)
        form.clear()
        eventually { shelf.streams().isEmpty() && !repository.files.hasNewFiles() }
    }

    @Test
    fun aRefusedSaveOfAScreenThatIsGoneDropsTheNewPhotos() {
        val form = newItem()
        form.pick(*pickedPhotos(1))
        form.awaitShown(1)
        database.refuseWrites("item")
        whileTheDatabaseIsBusy {
            form.save()
            assertEquals(true, form.state.value.form?.isSaving)
            form.clear()
            stays { shelf.streams().size == 1 }
        }
        eventually { !repository.files.hasNewFiles() && shelf.streams().isEmpty() }
        assertTrue(database.items().all().isEmpty())
    }

    @Test
    fun aSaveOfAScreenThatIsGoneIsStillWritten() {
        val form = newItem()
        form.pick(*pickedPhotos(1))
        form.awaitShown(1)
        whileTheDatabaseIsBusy {
            form.save()
            form.clear()
        }
        eventually { database.items().all().size == 1 && !repository.files.hasNewFiles() }
        assertEquals(1, shelf.find(database.items().all().single().record.id)?.photos?.size)
        assertEquals(1, shelf.streams().size)
    }

    /** Runs [press] while another write has its turn, so that what it writes comes after it. */
    private fun whileTheDatabaseIsBusy(press: () -> Unit) {
        val isBusy = CountDownLatch(1)
        val goesOn = CountDownLatch(1)
        val other = CoroutineScope(Dispatchers.IO).launch {
            database.withWriteTransaction {
                isBusy.countDown()
                check(goesOn.await(5, TimeUnit.SECONDS))
            }
        }
        check(isBusy.await(5, TimeUnit.SECONDS))
        press()
        goesOn.countDown()
        runBlocking { other.join() }
    }

    /** The activity of this form is gone for good. */
    private fun ItemFormViewModel.clear() = ViewModelStore().also { it.put("form", this) }.clear()

    // What the form shows of its photos

    @Test
    fun aPhotoThatSyncAddsOrDeletesShowsOrGoesAtOnce() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        val first = form.awaitShown(1).single().id
        val row = database.photo(first)
        shelf.putStream(idNumber(500), row.size)
        database.take(row.copy(record = row.record.copy(id = idNumber(500)), position = 1))
        assertEquals(listOf(first, idNumber(500)), form.awaitShown(2).map { it.id })
        database.take(row.copy(record = row.record.changed(deleted = true)))
        assertEquals(listOf(idNumber(500)), form.awaitShown(1).map { it.id })
        form.save()
        assertNull("The user changed nothing", form.state.value.form)
    }

    @Test
    fun eachPhotoSaysWhetherItCanBeOpened() {
        val id = itemWithPhotos(3)
        val (away, cut, _) = checkNotNull(shelf.find(id)).photos.map { it.id }
        shelf.store.stream(away).delete()
        shelf.store.stream(cut).writeBytes(byteArrayOf(1))
        val form = edit(id)
        assertEquals(listOf(FileState.NOT_ON_PHONE, FileState.DAMAGED, FileState.READY), form.awaitShown(3).map { it.state })
    }

    @Test
    fun theStatesAreReadOnlyWhileShelfMayUseItsKeys() {
        val id = itemWithPhotos(1)
        parts.isUsable.value = false
        val form = edit(id)
        form.awaitPhotos { it.photos.size == 1 }
        stays { form.photos.photos.single().state == null }
        parts.isUsable.value = true
        form.awaitShown(1)
    }

    @Test
    fun statesThatCannotBeReadAreReadAgain() {
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.awaitShown(1)
        database.sql("ALTER TABLE photo RENAME TO photo_away")
        form.checkPhotos()
        assertTrue(form.state.await { it.photos.areUnread }.couldNotRead)
        database.sql("ALTER TABLE photo_away RENAME TO photo")
        form.awaitShown(1)
        assertFalse(form.photos.areUnread)
    }

    @Test
    fun theViewShowsOnePhotoAndClosesWhenItGoes() {
        val form = edit(itemWithPhotos(3))
        val ids = form.awaitShown(3).map { it.id }
        assertNull(form.copyName())
        form.openPhoto(ids[1])
        assertEquals(1, form.awaitPhotos { it.viewed != null }.viewed)
        assertEquals("shelf-Folding chair-2.jpg", form.copyName())
        form.removePhoto(ids[1])
        form.awaitPhotos { it.viewed == null }
        assertNull(form.copyName())
        form.openPhoto(ids[2])
        // It is the second photo now. What shows can still have the removed one for a moment.
        form.awaitPhotos { it.viewed == 1 }
        form.closePhoto()
        form.awaitPhotos { it.viewed == null }
    }

    @Test
    fun aPhotoThatSyncBringsBackDoesNotComeBackIntoTheView() {
        val form = edit(itemWithPhotos(1))
        val photo = form.awaitShown(1).single().id
        form.openPhoto(photo)
        form.awaitPhotos { it.viewed == 0 }
        val row = database.photo(photo)
        database.take(row.copy(record = row.record.changed(deleted = true)))
        form.awaitShown(0)
        eventually { form.copyName() == null }
        stays { form.photos.viewed == null }
        database.take(row.copy(record = row.record.changed(later = 2)))
        form.awaitShown(1)
        stays { form.photos.viewed == null }
    }

    // Save a copy

    @Test
    fun aCopyHoldsThePhoto() {
        parts.make = { Made.Photo("The photo".toByteArray()) }
        val form = newItem()
        form.pick(*pickedPhotos(1))
        val target = TestTarget()
        form.saveCopyOf(form.awaitShown(1).single().id, target)
        assertEquals(ShelfMessage.Copied(CopyResult.SAVED), snackbars.current.await { it != null })
        assertArrayEquals("The photo".toByteArray(), target.written.toByteArray())
        eventually { !form.isCopying }
    }

    @Test
    fun aCopyOfADamagedPhotoSaysSoAndTheFormTooFromThenOn() {
        val id = itemWithPhotos(1)
        val photo = checkNotNull(shelf.find(id)).photos.single().id
        shelf.store.stream(photo).let { file -> file.writeBytes(file.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() }) }
        val form = edit(id)
        assertEquals("Only a read finds it", FileState.READY, form.awaitShown(1).single().state)
        form.saveCopyOf(photo, TestTarget())
        assertEquals(ShelfMessage.Copied(CopyResult.DAMAGED_PART_LEFT), snackbars.current.await { it != null })
        form.awaitPhotos { it.photos.single().state == FileState.DAMAGED }
    }

    @Test
    fun aCopyOfAPhotoThatIsGoneIsNotSaved() {
        val form = edit(itemWithPhotos(1))
        form.saveCopyOf(idNumber(999), TestTarget())
        assertEquals(ShelfMessage.Copied(CopyResult.FAILED_PART_LEFT), snackbars.current.await { it != null })
        eventually { !form.isCopying }
        parts.form().saveCopyOf(idNumber(999), TestTarget(startsEmpty = false))
        assertEquals(ShelfMessage.Copied(CopyResult.FAILED), snackbars.current.await { it != ShelfMessage.Copied(CopyResult.FAILED_PART_LEFT) })
    }

    // After a stop

    /** What Android gives the next run of Shelf. */
    private fun SavedStateHandle.afterAStop() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    /** Waits until Android has [key] of the open form as [value]. */
    private fun SavedStateHandle.awaitKept(key: String, value: Boolean) = eventually { get<Bundle>("itemForm")?.getBoolean(key) == value }

    @Test
    fun afterAStopTheFormSaysThatItsNewPhotosAreLost() {
        val saved = SavedStateHandle()
        val form = newItem(saved)
        saved.awaitKept("areLost", false)
        form.pick(*pickedPhotos(1))
        form.awaitShown(1)
        saved.awaitKept("areLost", true)
        val back = parts.form(saved.afterAStop())
        val shown = back.awaitPhotos { it.areLost }
        assertTrue(shown.photos.isEmpty())
        back.pick(*pickedPhotos(1))
        back.awaitShown(1)
        assertFalse("Added again", back.photos.areLost)
    }

    @Test
    fun aPhotoStillBeingMadeIsLostTooAndASecondStopForgetsNothing() {
        val pause = pauseTheMaking()
        val saved = SavedStateHandle()
        val form = newItem(saved)
        form.pick(*pickedPhotos(1))
        pause.awaitStart()
        saved.awaitKept("areLost", true)
        val again = saved.afterAStop()
        pause.end()
        val back = parts.form(again)
        back.awaitPhotos { it.areLost }
        back.onNameChange("Table")
        eventually { again.get<Bundle>("itemForm")?.getBundle("fields")?.getString("name") == "Table" }
        parts.form(again.afterAStop()).awaitPhotos { it.areLost }
    }

    @Test
    fun aFormThatComesBackTakesNoPhotoBeforeItsStoredOnesAreRead() {
        val id = itemWithPhotos(3)
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openEdit(id)
        form.awaitShown(3)
        eventually { saved.keys().isNotEmpty() }
        database.refuseReadsOfShown("photo")
        val back = parts.form(saved.afterAStop())
        back.state.await { it.form != null && it.couldNotRead }
        stays { !back.photos.canAdd }
        assertNull(back.choosePhotos())
        database.acceptReadsOfShown("photo")
        database.writeTo("photo")
        back.awaitShown(3)
        assertEquals(1, back.awaitPhotos { it.canAdd }.freePlaces)
    }

    /** Else the new photos of the closed form would stay on the phone until the next start. */
    @Test
    fun aFormThatOpensInTheMomentAnotherClosesLeavesItsPhotosAlone() {
        val other = itemWithPhotos(1)
        val id = itemWithPhotos(1)
        val form = edit(id)
        form.pick(*pickedPhotos(1))
        form.awaitShown(2)
        val opens = CoroutineScope(Dispatchers.Unconfined).launch {
            form.state.first { it.form == null }
            form.openEdit(other)
            // Here, on the thread that closes the form: the other one gets all the time it needs.
            val end = System.nanoTime() + 300_000_000
            while (form.state.value.form == null && System.nanoTime() < end) Thread.sleep(2)
        }
        runBlocking { repository.deleteItem(id) }
        eventually { opens.isCompleted && form.state.value.form?.itemId == other }
        eventually { !repository.files.hasNewFiles() }
        assertEquals(1, form.awaitShown(1).size)
    }

    /** Else its Save would add the same photo again, and say that it was lost. */
    @Test
    fun anEditWhoseSaveWasWrittenBeforeTheStopDoesNotComeBack() {
        val id = itemWithPhotos(1)
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openEdit(id)
        form.pick(*pickedPhotos(1))
        form.awaitShown(2)
        lateinit var kept: SavedStateHandle
        whileTheDatabaseIsBusy {
            form.save()
            // What Android has at the moment of the stop.
            kept = saved.afterAStop()
        }
        form.awaitClosed()
        val back = parts.form(kept)
        eventually { kept.keepsNoForm() }
        stays { back.state.value.form == null }
        assertEquals(2, shelf.find(id)?.photos?.size)
    }

    /**
     * The photo is done on another thread, and the main thread has not
     * heard of that when the user types and saves. Android can stop Shelf
     * after any of its next steps. If it kept the form of before the Save,
     * the form would come back, and another Save would add the item twice.
     */
    @Test
    fun aSaveRightAfterAPhotoIsKeptAsASaveAtEachMoment() {
        val pause = pauseTheMaking()
        val saved = SavedStateHandle()
        val form = newItem(saved)
        val main = shadowOf(Looper.getMainLooper())
        form.pick(*pickedPhotos(1))
        pause.awaitStart()
        form.awaitPhotos { it.isMaking }
        main.idle()
        pause.end()
        // Not await, which lets the main thread go on.
        val end = System.nanoTime() + 30_000_000_000
        while (form.photos.isAdding || form.photos.photos.isEmpty()) check(System.nanoTime() < end) { "The photo was not made" }
        form.onNameChange("Table")
        whileTheDatabaseIsBusy {
            form.save()
            val made = checkNotNull(form.state.value.form?.makes)
            var steps = 0
            while (!main.isIdle) {
                main.runOneTask()
                assertEquals("After step ${++steps}", made, saved.get<Bundle>("itemForm")?.getString("makes"))
            }
            assertTrue(steps > 0)
        }
        form.awaitClosed()
        assertEquals("Table", database.items().all().single().name)
    }

    @Test
    fun aStopWhileTheCameraIsOpenLosesItsPhoto() {
        val saved = SavedStateHandle()
        val form = newItem(saved)
        form.takePhoto()
        saved.awaitKept("areLost", true)
        parts.forgetTheCamera()
        val back = parts.form(saved.afterAStop())
        back.awaitPhotos { it.areLost }
        parts.camera.capture.writeBytes(byteArrayOf(1))
        back.cameraReturned(tookPhoto = true)
        eventually { !parts.camera.capture.exists() }
        back.awaitPhotos { it.canAdd && it.photos.isEmpty() }
    }

    @Test
    fun aStopWhileThePickerIsOpenKeepsItsAnswer() {
        val id = itemWithPhotos(2)
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openEdit(id)
        val stored = form.awaitShown(2).map { it.id }
        form.removePhoto(stored[0])
        form.pick()
        form.awaitPhotos { it.canAdd }
        form.choosePhotos()
        saved.awaitKept("isPicking", true)
        val back = parts.form(saved.afterAStop())
        back.photosPicked(pickedPhotos(1).toList())
        val shown = back.awaitShown(2)
        assertEquals("The removed photo stays removed", stored[1], shown.first().id)
        assertFalse(back.photos.areLost)
        back.save()
        back.awaitClosed()
        assertEquals(shown.map { it.id }, shelf.find(id)?.photos?.map { it.id })
    }

    @Test
    fun aCopyAfterAStopFindsTheStoredPhoto() {
        val id = itemWithPhotos(1)
        val saved = SavedStateHandle()
        val form = parts.form(saved)
        form.openEdit(id)
        val photo = form.awaitShown(1).single().id
        eventually { saved.keys().isNotEmpty() }
        parts.isUsable.value = false
        val back = parts.form(saved.afterAStop())
        val target = TestTarget()
        back.saveCopyOf(photo, target)
        parts.isUsable.value = true
        assertEquals(ShelfMessage.Copied(CopyResult.SAVED), snackbars.current.await { it != null })
        assertEquals(ShelfParts.PHOTO_BYTES, target.written.size())
    }

    // The move of the file keys

    /** Gives Shelf its keys from a new recovery key, after which the keys of the photos wait to be sealed again. */
    private fun ShkCrypto.getRecoveryKey() = setup.storeDerivedKeys(setup.createRecoveryKey())

    @Test
    fun aPhotoOpensAlsoAfterTheRecoveryKey() {
        val id = itemWithPhotos(1)
        parts.keys.crypto.getRecoveryKey()
        val form = edit(id)
        assertEquals(FileState.READY, form.awaitShown(1).single().state)
        form.pick(*pickedPhotos(1))
        assertEquals(listOf(FileState.READY, FileState.READY), form.awaitShown(2).map { it.state })
    }
}
