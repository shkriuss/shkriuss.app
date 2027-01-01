package app.shkriuss.feature.photos

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.photos.data.PhotoHead
import app.shkriuss.feature.photos.data.PhotoSquare
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The photos: what shows, their time, the trash and the erase (docs/apps/photos/spec.md). */
@RunWith(RobolectricTestRunner::class)
class PhotosRepositoryTest {
    private val photos = TestPhotos()
    private val repository = photos.repository

    @After
    fun close() = photos.close()

    private fun undo(undo: PhotosUndo) = runBlocking { repository.undo(undo) }

    private fun restore(vararg ids: String): Int = runBlocking { repository.restore(ids.toList()) }

    @Test
    fun theLatestShowsFirstThenTheLastAddedThenById() {
        photos.clock.nowMillis = 1_000
        val first = photos.photo(takenAt = 50)
        photos.clock.nowMillis = 2_000
        val sameTimeAddedLater = photos.photo(takenAt = 50)
        val before1970 = photos.photo(takenAt = -50)
        val latest = photos.photo(takenAt = 60)
        listOf(idOf(2), idOf(1)).forEach { photos.takePhoto(it, takenAt = -100) }
        assertEquals(listOf(latest, sameTimeAddedLater, first, before1970, idOf(1), idOf(2)), photos.timeline())
    }

    @Test
    fun aPhotoIsStoredAsItWasPicked() {
        photos.clock.nowMillis = 1_000
        val id = photos.photo(takenAt = 50, size = 7, type = "video/mp4", name = "b.mp4")
        assertEquals(listOf(PhotoSquare(id, "video/mp4", 7, 50)), repository.timeline().now())
        assertTrue(repository.timeline().now().single().isVideo)
        val open = checkNotNull(repository.photo(id).now())
        assertEquals(PhotoHead(id, 1_000, "b.mp4", "video/mp4", 7, 50, TakenFrom.FILE.stored, null), open.photo)
        assertTrue(photos.row(id).wrappedKey.contentEquals(WRAPPED_KEY))
        assertFalse("It is no new file any more", repository.files.hasNewFiles())
        assertNull(repository.photo(idOf(1)).now())
    }

    /** A value outside the limits never comes: this is the last line, and it says nothing of the photo. */
    @Test
    fun nothingOutsideTheLimitsIsStored() {
        val file = photos.newFile(size = 0)
        val refused = assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addPhoto(file, picked()) } }
        assertEquals("A photo outside its limits", refused.message)
        assertEquals(emptyList<String>(), photos.timeline())
        assertTrue("Its caller drops it", repository.files.hasNewFiles())
    }

    @Test
    fun aFullPhotosTakesNoOtherAndTheTrashCounts() {
        photos.database.sql(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 99999) " +
                "INSERT INTO photo (id, createdAt, updatedAt, deletedAt, changeNumber, name, mimeType, size, takenAt, takenFrom, trashedAt, wrappedKey) " +
                "SELECT printf('22222222-2222-4222-8222-%012d', i), 1, 1, NULL, -i, 'a.jpg', 'image/jpeg', 5, 0, 0, iif(i % 2, 1, NULL), " +
                "x'53484B0104' || zeroblob(50) FROM n",
        )
        assertFalse(runBlocking { repository.isFull() })
        val last = photos.photo()
        assertTrue(runBlocking { repository.isFull() })
        assertFalse(runBlocking { repository.addPhoto(photos.newFile(), picked()) })
        assertEquals(100_000, runBlocking { photos.database.photos().liveCount() })

        photos.trash(last)
        photos.erase(last)
        assertFalse("One that is erased counts no more", runBlocking { repository.isFull() })
    }

    @Test
    fun aRefusedWriteChangesNothing() {
        val id = photos.photo()
        photos.database.refuseWrites("photo")
        assertThrows(SQLException::class.java) { runBlocking { repository.moveToTrash(listOf(id)) } }
        assertThrows(SQLException::class.java) { runBlocking { repository.addPhoto(photos.newFile(), picked()) } }
        photos.database.acceptWrites("photo")
        assertEquals(listOf(id), photos.timeline())
    }

    /** The write waits for another one when its screen closes. */
    @Test
    fun aWriteThatBeganRunsToItsEndWhenItsCallerIsCancelled() = runBlocking {
        val id = photos.photo()
        val isWriting = CompletableDeferred<Unit>()
        val mayEnd = CompletableDeferred<Unit>()
        val other = launch(Dispatchers.IO) {
            photos.database.withWriteTransaction {
                isWriting.complete(Unit)
                mayEnd.await()
            }
        }
        isWriting.await()
        val press = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { repository.moveToTrash(listOf(id)) }
        press.cancel()
        mayEnd.complete(Unit)
        joinAll(other, press)
        assertEquals(listOf(id), photos.inTrash())
    }

    @Test
    fun onlyPhotosThatCanBeTheSameAreCompared() {
        fun photo(time: Long, from: TakenFrom, type: String = "image/jpeg") = photos.photo(time, type = type).also { id ->
            photos.database.sql("UPDATE photo SET takenFrom = ${from.stored} WHERE id = '$id'")
            // Each one was added before the one that comes before it here.
            photos.clock.advanceBy(-1)
        }
        val same = photo(1_000, TakenFrom.PHOTO)
        val other = photo(2_000, TakenFrom.PHOTO)
        val anyTime = listOf(TakenFrom.FILE, TakenFrom.ADDED, TakenFrom.USER).map { photo(2_000, it) }
        val video = photo(2_000, TakenFrom.PHOTO, "video/mp4")
        photos.photo(1_000, size = 6)
        photos.trash(photo(1_000, TakenFrom.PHOTO))
        fun like(time: Long?) = runBlocking { repository.shownLike(5, time) }
        assertEquals("The first that was added comes first", (listOf(same) + anyTime + video).reversed(), like(1_000))
        assertEquals((listOf(same, other) + anyTime + video).reversed(), like(null))
    }

    // The time

    @Test
    fun anotherTimeHasTheChosenMinuteAndSaysThatTheUserSetIt() {
        val id = photos.photo(takenAt = clockTime("2026-12-24T14:05:12.345"))
        fun change(to: String) = runBlocking { repository.changeTime(id, LocalDateTime.parse(to)) }
        val before = photos.row(id)
        change("2026-12-24T14:05:00")
        assertEquals("The same minute keeps its seconds, and nothing is written", before, photos.row(id))
        photos.clock.advanceBy(1)
        change("2026-12-24T14:06:00")
        val after = photos.row(id)
        assertEquals(before.copy(record = after.record, changeNumber = after.changeNumber, takenAt = clockTime("2026-12-24T14:06:00"), takenFrom = TakenFrom.USER.stored), after)
        change("1800-01-01T00:00:00")
        assertEquals(ClockTime.FIRST, photos.row(id).takenAt)
        assertThrows(IllegalArgumentException::class.java) { change("1799-12-31T23:59:00") }
    }

    /** The photos of one minute keep their order when the camera had a wrong date. */
    @Test
    fun theSameTimeOfAnotherDayKeepsItsSeconds() {
        fun changed(from: String, to: String): Long = photos.photo(takenAt = clockTime(from)).let { id ->
            runBlocking { repository.changeTime(id, LocalDateTime.parse(to)) }
            photos.row(id).takenAt
        }
        assertEquals(clockTime("2026-12-25T14:05:12.345"), changed("2026-12-24T14:05:12.345", to = "2026-12-25T14:05:00"))
        assertEquals(clockTime("1960-01-01T14:05:59.999"), changed("2026-12-24T14:05:59.999", to = "1960-01-01T14:05:00"))
        assertEquals(clockTime("2026-12-24T23:59:59.999"), changed("1969-12-31T23:59:59.999", to = "2026-12-24T23:59:00"))
        assertEquals(clockTime("2026-12-25T14:04:00"), changed("2026-12-24T14:05:12.345", to = "2026-12-25T14:04:00"))
        assertEquals(clockTime("2026-12-25T14:06:00"), changed("2026-12-24T14:05:12.345", to = "2026-12-25T14:06:00"))
        assertEquals(clockTime("1970-01-01T00:00:00"), changed("1969-12-31T23:59:59.999", to = "1970-01-01T00:00:00"))
    }

    @Test
    fun theTimeInThePhotoCountsAgain() {
        val id = photos.photo(takenAt = 50)
        runBlocking { repository.useTimeInPhoto(id, 12_345) }
        assertEquals(TakenTime(12_345, TakenFrom.PHOTO), photos.row(id).let { TakenTime(it.takenAt, TakenFrom.of(it.takenFrom)) })
    }

    @Test
    fun aTimeIsSavedInTheTrashTooAndNotForAnErasedPhoto() {
        val id = photos.photo()
        fun change() = runBlocking { repository.changeTime(id, LocalDateTime.parse("2026-12-24T14:06:00")) }
        photos.trash(id)
        change()
        assertEquals(clockTime("2026-12-24T14:06:00"), photos.row(id).takenAt)
        photos.erase(id)
        val wiped = photos.row(id)
        change()
        runBlocking { repository.useTimeInPhoto(id, 5) }
        assertEquals(wiped, photos.row(id))
    }

    // The trash

    @Test
    fun whatIsTrashedShowsNoMoreAndUndoBringsItBack() {
        val (a, b, c) = List(3) { photos.photo(takenAt = it.toLong()) }
        photos.clock.nowMillis = 5_000
        val undo = photos.trash(a, b, a)
        assertEquals(2, undo.count)
        assertEquals(listOf(c), photos.timeline())
        assertEquals(5_000L, photos.row(a).trashedAt)
        assertEquals(listOf(a, b).sorted(), photos.inTrash())
        assertTrue("Nothing is deleted", !photos.row(a).record.isDeleted)
        undo(undo)
        assertEquals(listOf(c, b, a), photos.timeline())
        assertNull(photos.row(a).trashedAt)
    }

    @Test
    fun theTrashShowsTheLatestFirst() {
        val (a, b) = List(2) { photos.photo() }
        photos.trash(b)
        photos.clock.advanceBy(1)
        photos.trash(a)
        assertEquals(listOf(a, b), photos.inTrash())
    }

    /** An Undo of an earlier move must not take out what was moved there again. */
    @Test
    fun undoPassesOverWhatChangedMeanwhile() {
        val (a, b) = List(2) { photos.photo() }
        val undo = photos.trash(a, b)
        restore(a)
        photos.trash(a)
        undo(undo)
        assertEquals(listOf(a), photos.inTrash())
        undo(undo)
        assertEquals("Once", listOf(a), photos.inTrash())
        photos.erase(a)
        undo(undo)
        assertTrue(photos.row(a).record.isDeleted)
    }

    @Test
    fun aPressThatComesLateFindsNothing() {
        val id = photos.photo()
        photos.trash(id)
        assertNull("It is there already", runBlocking { repository.moveToTrash(listOf(id, idOf(1))) })
        assertEquals(1, restore(id, idOf(1)))
        assertEquals(0, restore(id))
        photos.erase(id)
        assertEquals("It is shown again, so nothing erases it", listOf(id), photos.timeline())
    }

    @Test
    fun aClockBefore1970TrashesAt1970() {
        photos.clock.nowMillis = -5
        val id = photos.photo()
        photos.trash(id)
        assertEquals(0L, photos.row(id).trashedAt)
        photos.clock.nowMillis = Long.MAX_VALUE
        restore(id)
        photos.trash(id)
        assertEquals(RecordTimes.LAST_MILLIS, photos.row(id).trashedAt)
    }

    @Test
    fun anErasedPhotoIsWipedWithItsEntriesAndItsStreamGoes() {
        val trips = photos.album("Trips")
        val kept = photos.photo(album = trips)
        val gone = photos.photo(album = trips)
        photos.trash(gone)
        photos.cuts = 0
        photos.erase(gone, kept)
        val row = photos.row(gone)
        assertTrue(row.record.isDeleted && PhotosRules.mayBeTaken(row))
        val entries = photos.database.entries().all()
        assertEquals("One of the other photo is left", listOf(kept), entries.filter { !it.record.isDeleted }.map { it.photoId })
        assertTrue(entries.all(PhotosRules::mayBeTaken))
        assertEquals(setOf(kept), photos.streams())
        assertEquals("The write-ahead file was cut", 1, photos.cuts)
    }

    @Test
    fun aRefusedEraseKeepsThePhotoItsEntriesAndItsStream() {
        val trips = photos.album("Trips")
        val id = photos.photo(album = trips)
        photos.trash(id)
        // The last write of the erase, after that of the entry.
        photos.database.refuseWrites("photo")
        assertThrows(SQLException::class.java) { photos.erase(id) }
        photos.database.acceptWrites("photo")
        assertEquals(setOf(id), photos.streams())
        restore(id)
        assertEquals(listOf(id), photos.inAlbum(trips))
    }

    @Test
    fun whatIsErasedIsCountedFirstPicturesAndVideosByThemselves() {
        val picture = photos.photo(size = 5)
        val video = photos.photo(size = 7, type = "video/mp4")
        val shown = photos.photo(size = 11)
        photos.trash(picture, video)
        assertEquals(PhotosCount(pictures = 1, videos = 1, bytes = 12), runBlocking { repository.toErase(listOf(picture, video, shown, idOf(1))) })
        assertEquals(PhotosTotals(shown = PhotosCount(1, 0, 11), trash = PhotosCount(1, 1, 12)), repository.totals().now())
        assertEquals(2, repository.totals().now().trash.count)
    }

    @Test
    fun nothingIsCountedWithoutPhotos() = assertEquals(PhotosTotals(), repository.totals().now())

    @Test
    fun afterThirtyDaysWhatIsInTheTrashIsErased() {
        val now = 40 * DAY
        photos.takePhoto(idOf(1), trashedAt = 10 * DAY)
        photos.takePhoto(idOf(2), trashedAt = 10 * DAY + 1)
        photos.takePhoto(idOf(3), trashedAt = now + DAY)
        photos.takePhoto(idOf(4))
        runBlocking { repository.eraseOlder(now) }
        assertEquals(listOf(idOf(3), idOf(2)), photos.inTrash())
        assertEquals(listOf(idOf(4)), photos.timeline())
    }

    // The sweep

    @Test
    fun theSweepRemovesOnlyStreamsThatNoPhotoNeeds() {
        val shown = photos.photo()
        val trashed = photos.photo().also { photos.trash(it) }
        val adding = photos.newFile()
        photos.store.stream(idOf(1)).writeBytes(ByteArray(10))
        photos.store.part(idOf(2)).writeBytes(ByteArray(10))
        photos.cuts = 0
        assertTrue(runBlocking { repository.sweep() })
        assertEquals(setOf(shown, trashed, adding.id), photos.streams())
        assertEquals(1, photos.cuts)
        photos.isCut = { false }
        assertFalse("What was cleared can still be in the file", runBlocking { repository.sweep() })
    }

    /** What an earlier erase cleared can still be in the write-ahead file. */
    @Test
    fun aSweepThatCannotReadThePhotosRemovesNothingAndCutsTheFile() {
        val stray = photos.store.stream(idOf(1)).apply { parentFile?.mkdirs() }.also { it.writeBytes(ByteArray(10)) }
        photos.database.sql("ALTER TABLE photo RENAME TO gone")
        photos.cuts = 0
        assertThrows(SQLException::class.java) { runBlocking { repository.sweep() } }
        assertTrue(stray.exists())
        assertEquals(1, photos.cuts)
    }

    @Test
    fun whatIsWrittenIsFlushedWithACheckpoint() {
        assertTrue(runBlocking { repository.flush() })
        assertEquals(1, photos.cuts)
        photos.isCut = { false }
        assertFalse(runBlocking { repository.flush() })
    }

    /** A list that could not start to watch the tables is read again once all three can be read. */
    @Test
    fun theTablesCanBeReadOnlyIfAllThreeCan() {
        val dao = photos.database.photos()
        listOf("photo", "album", "album_photo").forEach { table ->
            runBlocking { dao.tryTables() }
            photos.database.sql("ALTER TABLE $table RENAME TO gone")
            assertThrows(table, SQLException::class.java) { runBlocking { dao.tryTables() } }
            photos.database.sql("ALTER TABLE gone RENAME TO $table")
        }
    }

    @Test
    fun aReadFollowsEachWrite() {
        val id = photos.photo()
        assertNotNull(repository.photo(id).now())
        photos.trash(id)
        assertNotNull("An open photo knows that it went to the trash", repository.photo(id).now()?.photo?.trashedAt)
        photos.erase(id)
        assertNull(repository.photo(id).now())
    }
}
