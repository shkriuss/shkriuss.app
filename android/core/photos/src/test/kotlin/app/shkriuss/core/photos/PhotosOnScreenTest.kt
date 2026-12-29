package app.shkriuss.core.photos

import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.TestTarget
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What a form shows of its photos, and **Save a copy**. The tests of Meals show the same with its form and its database. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosOnScreenTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val app by lazy { FormOfATest(temporary.newFolder()) }
    private val photos by lazy { onScreen(app.keysUsable) }
    private val shown by lazy { photos.shown.stateIn(app.lasting, SharingStarted.Eagerly, FormPhotos()) }

    @After
    fun close() = app.close()

    private fun onScreen(keysUsable: Flow<Boolean>) =
        PhotosOnScreen(app.queue, app.records, app.reader, keysUsable, { app.copies += it }, app.lasting, Dispatchers.Unconfined)

    /** The place of a copy that is written only when the test says so. */
    private class SlowTarget : CopyTarget {
        val isOpen = CountDownLatch(1)
        val goesOn = CountDownLatch(1)

        override fun open(): OutputStream = TestTarget().open().also {
            isOpen.countDown()
            goesOn.await()
        }

        override fun isEmpty(): Boolean = true
    }

    private fun states(): List<FileState?> = shown.value.photos.map { it.state }

    private fun await(isRight: (FormPhotos) -> Boolean): FormPhotos = runBlocking { withTimeout(10_000) { shown.first(isRight) } }

    @Test
    fun theFormShowsItsPhotosWithTheirStatesAndTheNewOnesLast() {
        val stored = app.store("owner")
        val away = app.store("owner")
        assertTrue(app.files.store.stream(away.id).delete())
        app.open(opening = 7, ownerId = "owner")
        app.choose(TestSource())
        val new = app.form.new.single()

        val all = shown.value

        assertEquals(7, all.opening)
        assertEquals(listOf(stored.id, away.id, new.id), all.photos.map { it.id })
        assertEquals(listOf(stored.size, away.size, new.size), all.photos.map { it.size })
        assertEquals(listOf(false, false, true), all.photos.map { it.isNew })
        assertEquals(listOf(FileState.READY, FileState.NOT_ON_PHONE, FileState.READY), states())
        assertEquals(1, all.freePlaces)
        assertTrue(all.canAdd)
        assertFalse(all.isBusy)
        assertTrue(all.areKnown)
        assertFalse(all.areUnread)
    }

    @Test
    fun whileAPhotoIsOnTheWayTheFormSaysSo() {
        app.open()
        assertTrue(app.queue.takePhoto())
        assertEquals(listOf(true, false, true, false), shown.value.run { listOf(isAdding, isMaking, isBusy, canAdd) })
        app.queue.noCameraApp()

        app.keysUsable.value = false
        app.choose(TestSource())
        assertEquals(listOf(true, true, true, false), shown.value.run { listOf(isAdding, isMaking, isBusy, canAdd) })
        assertEquals(3, shown.value.freePlaces)

        app.queue.close(1)
        app.open(opening = 2)
        assertEquals("The photo of the closed form", listOf(false, false, true, false), shown.value.run { listOf(isAdding, isMaking, isBusy, canAdd) })
    }

    @Test
    fun theStatesAreReadOnlyWhileTheAppMayUseItsKeysAndAgainEachTimeItMay() {
        val photo = app.store("owner")
        app.keysUsable.value = false
        app.open(ownerId = "owner")
        assertEquals("The photo shows, and no image yet", listOf(null), states())

        app.keysUsable.value = true
        assertEquals(listOf(FileState.READY), states())

        app.keysUsable.value = false
        assertEquals(listOf(null), states())
        assertTrue(app.files.store.stream(photo.id).delete())
        app.keysUsable.value = true
        assertEquals(listOf(FileState.NOT_ON_PHONE), states())
    }

    /** The app can leave the screen after the photos to read are known, and before each of them. */
    @Test
    fun aStateIsNotReadIfTheAppLeftTheScreenInThatMoment() {
        app.store("owner")
        app.open(ownerId = "owner")
        val mayNow = MutableStateFlow(false)
        var asks = 0
        val left = flow {
            if (asks++ == 0) emit(true) else emitAll(mayNow)
        }
        val seen = onScreen(left).shown.stateIn(app.lasting, SharingStarted.Eagerly, null)

        assertNull("Nothing is read yet", seen.value)
        mayNow.value = true
        assertEquals(FileState.READY, seen.value?.photos?.single()?.state)
    }

    @Test
    fun theStatesAreReadAgainWhenAskedAndAfterAStreamMovedIn() {
        val photo = app.store("owner")
        val stream = app.files.store.stream(photo.id)
        val bytes = stream.readBytes()
        app.open(ownerId = "owner")
        assertEquals(listOf(FileState.READY), states())

        assertTrue(stream.delete())
        photos.check()
        assertEquals(listOf(FileState.NOT_ON_PHONE), states())

        stream.writeBytes(bytes)
        app.reader.streamMovedIn(photo.id)
        assertEquals(listOf(FileState.READY), states())
    }

    @Test
    fun statesThatCannotBeReadSaySoUntilTheyCan() {
        app.store("owner")
        app.files.isRefusing = true
        app.open(ownerId = "owner")

        assertTrue(shown.value.areUnread)
        assertEquals(listOf(null), states())

        app.files.isRefusing = false
        assertEquals(FileState.READY, await { !it.areUnread }.photos.single().state)
    }

    @Test
    fun storedPhotosThatCannotBeReadShowAsNotKnown() {
        app.store("owner")
        app.open(ownerId = "owner")

        app.queue.storedAre(1, null)

        assertFalse(shown.value.areKnown)
        assertEquals(emptyList<FormPhoto>(), shown.value.photos)
    }

    /** The fields of a form and its photos change one after the other: in that moment no photo of another form shows. */
    @Test
    fun thePhotosOfAnotherFormDoNotShow() {
        val mine = FormPhotos(opening = 3, photos = listOf(FormPhoto("a", 1, isNew = true, FileState.READY)), canAdd = true, isBusy = true, isCopying = true)

        assertEquals(mine, mine.of(3, mostPhotos = 4))
        val none = FormPhotos(freePlaces = 4, isBusy = true, isCopying = true)
        assertEquals(none.copy(opening = 4), mine.of(4, mostPhotos = 4))
        assertEquals(none, mine.of(null, mostPhotos = 4))
    }

    // Save a copy.

    @Test
    fun aCopyHoldsThePhotoAlsoOneThatIsNew() {
        val bytes = ByteArray(5_000) { it.toByte() }
        val stored = app.store("owner", bytes)
        app.open(ownerId = "owner")
        app.choose(TestSource())
        val target = TestTarget()

        photos.saveCopy(stored.id, target)
        photos.saveCopy(app.form.new.single().id, TestTarget())

        assertArrayEquals(bytes, target.written.toByteArray())
        assertEquals(listOf(CopyResult.SAVED, CopyResult.SAVED), app.copies)
        assertFalse(photos.isCopying)
    }

    /** After a stop, the answer of "create document" comes before the form has read its photos. */
    @Test
    fun aCopyFindsAStoredPhotoThatTheFormHasNotReadYetAndNoOther() {
        val photo = app.store("owner")
        app.queue.open(PhotosInForm(opening = 1, ownerId = "owner", stored = null))

        photos.saveCopy(photo.id, TestTarget())
        photos.saveCopy("a new photo, which the stop took", TestTarget())
        photos.saveCopy("the same, with a document that held something", TestTarget(startsEmpty = false))
        app.records.isRefusing = true
        photos.saveCopy(photo.id, TestTarget())

        assertEquals(
            "An empty document that Android made for the copy stays",
            listOf(CopyResult.SAVED, CopyResult.FAILED_PART_LEFT, CopyResult.FAILED, CopyResult.FAILED_PART_LEFT),
            app.copies,
        )
    }

    @Test
    fun afterACopyThatMetDamageThePhotoIsDamaged() {
        val photo = app.store("owner", ByteArray(5_000))
        app.open(ownerId = "owner")
        val stream = app.files.store.stream(photo.id)
        stream.writeBytes(stream.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertEquals("No read has met the damage yet", listOf(FileState.READY), states())

        photos.saveCopy(photo.id, TestTarget())

        assertEquals(listOf(CopyResult.DAMAGED_PART_LEFT), app.copies)
        assertEquals(listOf(FileState.DAMAGED), states())
    }

    @Test
    fun oneCopyIsWrittenAtATimeAlsoWhenItsFormCloses() {
        val photo = app.store("owner")
        app.open(ownerId = "owner")
        val slow = SlowTarget()
        val writes = thread { photos.saveCopy(photo.id, slow) }
        slow.isOpen.await()

        val second = TestTarget()
        photos.saveCopy(photo.id, second)
        app.queue.close(1)

        assertTrue(photos.isCopying)
        assertEquals("The second press does nothing", 0, second.written.size())
        assertTrue(await { it.opening == null }.isCopying)
        slow.goesOn.countDown()
        writes.join()
        assertFalse(photos.isCopying)
        assertEquals(listOf(CopyResult.SAVED), app.copies)
    }

    /** Android took the screen away and made it again, with a ViewModel of its own, while the copy was being written. */
    @Test
    fun aCopyPressedWhileOneOfAnEarlierScreenIsWrittenSaysThatNothingWasSaved() {
        val photo = app.store("owner")
        app.open(ownerId = "owner")
        val slow = SlowTarget()
        val writes = thread { photos.saveCopy(photo.id, slow) }
        slow.isOpen.await()

        onScreen(app.keysUsable).saveCopy(photo.id, TestTarget(startsEmpty = false))

        assertEquals(listOf(CopyResult.FAILED), app.copies)
        slow.goesOn.countDown()
        writes.join()
        assertEquals(listOf(CopyResult.FAILED, CopyResult.SAVED), app.copies)
    }

    @Test
    fun withNoFormOpenNothingShowsAndNoCopyIsWritten() {
        photos.saveCopy("unknown", TestTarget(startsEmpty = false))

        assertNull(shown.value.opening)
        assertEquals(4, shown.value.freePlaces)
        assertFalse(shown.value.canAdd)
        assertEquals(listOf(CopyResult.FAILED), app.copies)
    }
}
