package app.shkriuss.feature.repairs

import android.database.SQLException
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.feature.repairs.data.PhotoEntity
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Repairs answers to `core/photos` about its photos, and when their streams go (docs/apps/repairs/spec.md, "Deleting and the wipe"). */
@RunWith(RobolectricTestRunner::class)
class PhotoFilesTest {
    private val repairs = TestRepairs()
    private val repository = repairs.repository
    private val files = repository.files

    @After
    fun close() = repairs.close()

    @Test
    fun theKeyOfAPhotoIsKnownFromWhenItIsMadeUntilItIsDeleted() = runBlocking {
        val photo = repairs.newPhoto()
        assertArrayEquals("A new photo of the form", SOME_KEY, files.wrappedKeyOf(photo.id))
        val id = repairs.add(photos = listOf(photo))
        assertArrayEquals("From its record", SOME_KEY, files.wrappedKeyOf(photo.id))
        repository.deleteEntry(id)
        assertNull(files.wrappedKeyOf(photo.id))
        assertNull(files.wrappedKeyOf(idNumber(99)))
    }

    @Test
    fun aDroppedPhotoLosesItsStreamItsKeyAndItsPlace() = runBlocking {
        val photo = repairs.newPhoto()
        assertTrue(files.hasNewFiles())
        files.drop(listOf(photo))
        assertEquals(emptySet<String>(), repairs.streams())
        assertNull(files.wrappedKeyOf(photo.id))
        assertFalse(files.hasNewFiles())
    }

    @Test
    fun aBackupHoldsEachPhotoWhoseEntryIsHereAndThatIsNotDeleted() = runBlocking {
        val photos = List(3) { repairs.newPhoto(size = 1_000L + it) }
        repairs.add(photos = photos.take(1))
        val deleted = repairs.add(photos = photos.subList(1, 2))
        repairs.newPhoto()
        // Its entry has not come yet.
        repairs.take(repairs.database.photos(), PhotoEntity(RecordFields(idNumber(700), NOON, NOON, null), 0, idNumber(701), 0, 5, SOME_KEY))
        repository.deleteEntry(deleted)
        // An entry that is deleted on another phone, and a photo of it that is not deleted yet.
        repairs.take(repairs.database.photos(), PhotoEntity(RecordFields(idNumber(702), NOON + 9, NOON + 9, null), 0, deleted, 0, 6, SOME_KEY))
        assertEquals(listOf(photos[0].id to 1_000L, idNumber(702) to 6L), files.filesOfABackup().map { it.id to it.size })
    }

    @Test
    fun theSweepKeepsWhatAnyPhotoNeeds() = runBlocking {
        val (stored, deleted, open) = List(3) { repairs.newPhoto() }
        repairs.add(photos = listOf(stored))
        val undo = checkNotNull(repository.deleteEntry(repairs.add(photos = listOf(deleted))))
        // A photo whose entry has not come yet, and what a stop left.
        repairs.take(repairs.database.photos(), PhotoEntity(RecordFields(idNumber(700), NOON, NOON, null), 0, idNumber(701), 0, 5, SOME_KEY))
        listOf(idNumber(700), idNumber(800)).forEach { repairs.writeStream(it, 5) }
        repairs.store.part(idNumber(801)).writeText("half")
        repairs.store.part(open.id).writeText("being made")
        assertTrue(repository.sweep(undo.ids))
        assertEquals(setOf(stored.id, deleted.id, open.id, "${open.id}.part", idNumber(700)), repairs.streams())
    }

    /** The clean-up has just read the records, and a Save is written before it goes on. The photo is reserved until then, and stored from then on. */
    @Test
    fun theCleanUpKeepsAPhotoThatIsStoredMeanwhile() = runBlocking {
        val photo = repairs.newPhoto()
        val work = StoppableWork().also { it.stop() }
        var cleanUp: Deferred<Boolean>
        do {
            // One that has its answer from the database before it waits goes on at once. Then another one follows.
            cleanUp = async(work, start = CoroutineStart.UNDISPATCHED) { files.removeUnneeded() }
            waitUntil { work.isHolding || cleanUp.isCompleted }
        } while (cleanUp.isCompleted)
        repairs.add(photos = listOf(photo))
        work.go()
        assertTrue(cleanUp.await())
        assertEquals(setOf(photo.id), repairs.streams())
    }

    @Test
    fun aFolderThatCannotBeReadIsSweptAtTheNextStart() = runBlocking {
        repairs.writeStream(idNumber(800))
        val folder = repairs.store.folder
        val away = File(folder.parentFile, "away")
        assertTrue(folder.renameTo(away) && folder.createNewFile())
        assertFalse("A file in the place of the folder has no list", repository.sweep())
        assertTrue(folder.delete() && away.renameTo(folder))
        assertTrue(repository.sweep())
        assertEquals(emptySet<String>(), repairs.streams())
    }

    @Test
    fun aStreamIsRemovedOnlyWhileItsPhotoIsDeleted() = runBlocking {
        val photo = repairs.newPhoto()
        repairs.add(photos = listOf(photo))
        repairs.writeStream(idNumber(800))
        files.removeStreams(listOf(photo.id, idNumber(800)))
        assertEquals(setOf(photo.id), repairs.streams())
    }

    @Test
    fun theKeysAreReadPageByPageWithThoseOfAnOpenUndo() = runBlocking {
        val photos = List(5) { repairs.newPhoto() }
        repairs.add(photos = photos.take(3))
        val undo = checkNotNull(repository.deleteEntry(repairs.add(photos = photos.subList(3, 4))))
        repository.wipe(checkNotNull(repository.deleteEntry(repairs.add(photos = photos.drop(4)))))
        val ids = photos.take(4).map { it.id }.sorted()
        assertEquals(ids.take(2), files.fileKeysAfter("", 2).map { it.id })
        assertEquals(ids.drop(2), files.fileKeysAfter(ids[1], 2).map { it.id })
        assertEquals(emptyList<String>(), files.fileKeysAfter(ids[3], 2).map { it.id })
        assertTrue(ids[3] in undo.ids || photos[3].id in undo.ids)
    }

    @Test
    fun aKeyIsSealedAgainWithoutANewTime() = runBlocking {
        val photo = repairs.newPhoto()
        repairs.add(photos = listOf(photo))
        val before = repairs.photoRow(photo.id)
        val other = SOME_KEY.copyOf().also { it[100]++ }
        repairs.clock.advanceBy(1_000)
        assertTrue(files.sealAgain(photo.id, { true }, { true }) { id, key -> other.also { assertEquals(photo.id, id); assertArrayEquals(SOME_KEY, key) } })
        val after = repairs.photoRow(photo.id)
        assertArrayEquals(other, after.wrappedKey)
        assertEquals("The time stays, and the change number is new", before.record to before.changeNumber + 1, after.record to after.changeNumber)

        assertTrue(files.sealAgain(photo.id, { true }, { false }) { _, _ -> error("It is sealed by the right key") })
        assertFalse("Repairs left the screen", files.sealAgain(photo.id, { false }, { true }) { _, _ -> error("Not now") })
        assertEquals(after, repairs.photoRow(photo.id))
        repository.wipe(checkNotNull(repository.deleteEntry(checkNotNull(before.entryId))))
        listOf(photo.id, idNumber(99)).forEach { gone ->
            assertTrue("A photo that is gone holds nothing up", files.sealAgain(gone, { true }, { true }) { _, _ -> error("No key") })
        }
    }

    @Test
    fun aRefusedSealThrowsAndLeavesTheKey() = runBlocking {
        val photo = repairs.newPhoto()
        repairs.add(photos = listOf(photo))
        repairs.refuseWrites("photo")
        assertThrows(SQLException::class.java) { runBlocking { files.sealAgain(photo.id, { true }, { true }) { _, _ -> SOME_KEY.copyOf().also { it[100]++ } } } }
        assertArrayEquals(SOME_KEY, repairs.photoRow(photo.id).wrappedKey)
    }

    @Test
    fun waitingForAPhotoEndsWithItsSave() = runBlocking {
        val photo = repairs.newPhoto()
        val written = async(start = CoroutineStart.UNDISPATCHED) { files.awaitWritten(photo.id) }
        assertFalse(written.isCompleted)
        repairs.add(photos = listOf(photo))
        withTimeout(5_000) { written.await() }
    }
}
