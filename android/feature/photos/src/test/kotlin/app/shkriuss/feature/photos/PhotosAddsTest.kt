package app.shkriuss.feature.photos

import android.os.CancellationSignal
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileAdds
import app.shkriuss.core.photos.files.FilesOnPhone
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.PickedFileWriter
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The adding of picked photos with real keys (docs/apps/photos/spec.md,
 * "Adding photos and videos" and "An exact copy"). The user may delete the
 * originals once Photos says that they were added or are here already. How
 * the line of adding goes on is tested in core/photos.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosAddsTest {
    private val photos = TestPhotos()
    private val streams = RealStreams(photos)
    private val repository = photos.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val told = CopyOnWriteArrayList<Pair<Int, Int>>()

    /** How often the search for a copy was told that Photos locked. */
    private val locksSeen = Semaphore(0)

    /** The streams of stored photos that were opened to be compared. */
    private val compared = CopyOnWriteArrayList<Channel>()

    /** Runs before each read of such a stream, with the number of the read. A test can do something there, or fail. */
    @Volatile
    private var beforeRead: (Int) -> Unit = {}

    private inner class Channel(private val stream: FileChannel) : SeekableByteChannel by stream {
        private var reads = 0

        override fun read(target: ByteBuffer): Int {
            beforeRead(++reads)
            return stream.read(target)
        }
    }

    /** Each photo that got a thumbnail: its `id` and its name. */
    private val heardOf = CopyOnWriteArrayList<Pair<String, String>>()

    private val adds: FileAdds<String?, PickedPhoto> = FileAdds(
        PhotosAdds(
            repository,
            ExactCopies(repository, streams.reader, streams.isUsable.onEach { if (!it) locksSeen.release() }) { file -> Channel(FileChannel.open(file.toPath(), StandardOpenOption.READ)).also(compared::add) },
            PhotoTimes(photos.clock, zone = { ZoneOffset.UTC }, dateOfVideo = { null }),
            noName = { "Photo" },
            typeOfEnding = { ending -> "image/png".takeIf { ending == "png" } },
            makeThumbnail = { file, photo -> heardOf += file.id to photo.name },
        ),
        PickedFileWriter(repository.files, streams.keys.crypto.files, streams.isUsable, Mutex(), Dispatchers.IO, mostBytes = 10_000_000, keepFree = 0),
        FilesOnPhone(context.getSharedPreferences("test", 0)),
        streams.isUsable,
        scope,
        Dispatchers.IO,
        allAdded = { added, hereAlready -> told += added to hereAlready },
        ended = {},
        wait = {},
    )

    /** Three pieces of an encrypted stream, so that a read can fail in its middle. */
    private val content = ByteArray(2_500_000) { (it % 251).toByte() }

    @After
    fun close() {
        scope.end()
        photos.close()
    }

    /** Adds [files] to the open [album], and returns the line as it ended. */
    private fun add(vararg files: PickedFile, album: String? = null): Adding? {
        adds.add(FilesPicked(files.toList()), album)
        eventually({ "${adds.state.value}" }) { !adds.isBusy }
        return adds.state.value
    }

    /** Adds [files] and expects that [added] of them were, and that [hereAlready] were here. */
    private fun addAll(vararg files: PickedFile, album: String? = null, added: Int = files.size, hereAlready: Int = 0) {
        told.clear()
        assertNull(add(*files, album = album))
        eventually { told.isNotEmpty() }
        assertEquals(listOf(added to hereAlready), told)
        assertOneStreamForEachPhoto()
    }

    private fun assertOneStreamForEachPhoto() {
        assertFalse(repository.files.hasNewFiles())
        assertEquals(runBlocking { photos.database.photos().unwipedIds() }.toSet(), photos.streams())
    }

    private fun problemOf(vararg files: PickedFile): AddProblem? = add(*files)?.notAdded?.single()?.problem.also {
        adds.close()
        assertOneStreamForEachPhoto()
    }

    private fun timeOf(id: String) = photos.row(id).let { TakenTime(it.takenAt, TakenFrom.of(it.takenFrom)) }

    /** What the picked file [name] says that no byte may be read of it. */
    private fun unread(facts: PickedFacts) = Picked(facts, open = { throw AssertionError("It was read") })

    @Test
    fun aPhotoIsKeptByteForByteWithItsTimeAndGoesIntoTheOpenAlbum() {
        val trips = photos.album("Trips")
        photos.clock.nowMillis = Instant.parse("2026-12-26T16:20:00Z").toEpochMilli()
        val taken = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12")
        val changedAt = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        addAll(
            Picked(PickedFacts("IMG_0042.jpg", "image/jpeg", taken.size.toLong(), changedAt), taken),
            Picked(PickedFacts("b.mp4", "video/mp4", content.size.toLong(), changedAt), content),
            Picked(PickedFacts(mimeType = "image/gif"), byteArrayOf(1, 2, 3)),
            album = trips,
        )
        val inAlbum = checkNotNull(photos.inAlbum(trips))
        assertEquals(inAlbum, photos.timeline())
        val (last, first, second) = inAlbum
        assertEquals(TakenTime(clockTime("2026-12-24T14:05:12"), TakenFrom.PHOTO), timeOf(first))
        assertEquals(TakenTime(clockTime("2026-12-20T10:00:00"), TakenFrom.FILE), timeOf(second))
        assertEquals(TakenTime(clockTime("2026-12-26T16:20:00"), TakenFrom.ADDED), timeOf(last))
        assertEquals(listOf("IMG_0042.jpg", "b.mp4", "Photo"), listOf(first, second, last).map { photos.row(it).name })
        assertEquals(listOf("image/jpeg", "video/mp4", "image/gif"), listOf(first, second, last).map { photos.row(it).mimeType })
        assertArrayEquals(taken, streams.contentOf(first))
        assertArrayEquals(content, streams.contentOf(second))
    }

    @Test
    fun onlyPhotosAndVideosAreAdded() {
        listOf(PickedFacts("a.pdf", "application/pdf"), PickedFacts("a.png", "text/plain"), PickedFacts("a.mp3", "audio/mpeg"), PickedFacts("a.zip"), PickedFacts()).forEach {
            assertEquals("${it.name}", AddProblem.WRONG_TYPE, problemOf(unread(it)))
        }
        addAll(Picked(PickedFacts("a.PNG"), byteArrayOf(1)), Picked(PickedFacts("a", "Image/HEIC"), byteArrayOf(2)))
        assertEquals(setOf("image/png", "image/heic"), photos.timeline().map { photos.row(it).mimeType }.toSet())
    }

    @Test
    fun aFileWithoutBytesIsNotAdded() {
        assertEquals(AddProblem.EMPTY, problemOf(Picked(PickedFacts("a.jpg", "image/jpeg"), ByteArray(0))))
        assertEquals("Its storage app says so too", AddProblem.EMPTY, problemOf(Picked("a.jpg", ByteArray(0))))
    }

    @Test
    fun aFullPhotosReadsNothing() {
        photos.database.sql(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 100000) " +
                "INSERT INTO photo (id, createdAt, updatedAt, deletedAt, changeNumber, name, mimeType, size, takenAt, takenFrom, trashedAt, wrappedKey) " +
                "SELECT printf('22222222-2222-4222-8222-%012d', i), 1, 1, NULL, -i, 'a.jpg', 'image/jpeg', 5, 0, 0, NULL, x'53484B0104' || zeroblob(50) FROM n",
        )
        assertEquals(AddProblem.TOO_MANY, add(unread(PickedFacts("a.jpg", "image/jpeg")))?.notAdded?.single()?.problem)
    }

    // An exact copy

    @Test
    fun anExactCopyIsNotAddedAgainAndGoesIntoTheOpenAlbum() {
        addAll(Picked("first.jpg", content))
        val id = photos.timeline().single()
        val trips = photos.album("Trips")
        addAll(Picked("second.jpg", content, type = "image/png"), album = trips, added = 0, hereAlready = 1)
        assertEquals(listOf(id), photos.inAlbum(trips))
        assertEquals("It keeps its own name", "first.jpg", photos.row(id).name)
        addAll(Picked("a.jpg", content), Picked("b.jpg", byteArrayOf(1)), Picked("c.jpg", byteArrayOf(1)), album = trips, added = 1, hereAlready = 2)
        assertEquals(2, photos.inAlbum(trips)?.size)
        assertEquals(2, photos.timeline().size)
        assertEquals("Only what was added gets a thumbnail", photos.timeline().map { it to photos.row(it).name }.toSet(), heardOf.toSet())
        assertEquals(2, heardOf.size)
    }

    @Test
    fun oneByteMakesAnotherPhoto() {
        addAll(Picked("a.jpg", content))
        val others = listOf(0, content.size / 2, content.lastIndex).map { index -> content.copyOf().also { it[index]++ } } + content.copyOf(content.size - 1)
        addAll(*others.map { Picked("a.jpg", it) }.toTypedArray())
        assertEquals(5, photos.timeline().size)
        addAll(Picked("a.jpg", others[2]), added = 0, hereAlready = 1)
    }

    /** Raw pictures of one camera can all have the same size. To read each of them for each new one would take hours. */
    @Test
    fun aPictureWithAnotherTimeIsNotCompared() {
        val first = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12")
        val second = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:13")
        assertEquals(first.size, second.size)
        addAll(Picked("1.jpg", first), Picked("2.jpg", second))
        assertEquals(0, compared.size)
        addAll(Picked("1.jpg", first), added = 0, hereAlready = 1)
        assertEquals(1, compared.size)
        // The user gave it another time: its bytes are still the same.
        runBlocking { repository.changeTime(photos.timeline().last(), LocalDateTime.parse("2020-01-01T10:00:00")) }
        addAll(Picked("1.jpg", first), added = 0, hereAlready = 1)
    }

    /** Picking a lost photo again brings it back, as a new one. */
    @Test
    fun aPhotoInTheTrashOrALostOrADamagedOneIsNoCopy() {
        addAll(Picked("a.jpg", content))
        val trashed = photos.timeline().single()
        photos.trash(trashed)
        addAll(Picked("a.jpg", content))
        val lost = photos.timeline().single()
        assertTrue(photos.store.stream(lost).delete())
        assertNull(add(Picked("a.jpg", content)))
        val damaged = photos.timeline().single { it != lost }
        // In its last piece: all before it is the same.
        streams.damage(damaged)
        assertNull(add(Picked("a.jpg", content)))
        val whole = photos.timeline().single { it != lost && it != damaged }
        assertArrayEquals(content, streams.contentOf(whole))
        assertNull(add(Picked("a.jpg", content)))
        assertEquals("The whole one is found behind the others", 3, photos.timeline().size)
    }

    /** What the record says of the size is not the last word. */
    @Test
    fun aPhotoWhoseContentIsShorterThanItsRecordSaysIsNoCopy() {
        val id = streams.photo(content.copyOf(1_000_000))
        photos.database.sql("UPDATE photo SET size = ${content.size} WHERE id = '$id'")
        addAll(Picked("a.jpg", content))
        assertEquals(2, photos.timeline().size)
    }

    /** Does [then] before the read with this [number] of the stream of a stored photo. Its opening reads a few times. */
    private fun beforeRead(number: Int, then: () -> Unit) {
        beforeRead = { if (it == number) then() }
    }

    @Test
    fun aPhotoThatGoesToTheTrashMeanwhileIsNoCopy() {
        addAll(Picked("a.jpg", content))
        val id = photos.timeline().single()
        beforeRead(1) { photos.trash(id) }
        addAll(Picked("a.jpg", content))
        assertEquals(1, photos.timeline().size)
        assertEquals(listOf(id), photos.inTrash())
    }

    /** In doubt it is added. It must not wait for an unlock: the move of the file keys and every other file wait for it. */
    @Test
    fun aPhotoIsAddedIfPhotosLocksBeforeItIsCompared() {
        addAll(Picked("a.jpg", content))
        // While its stream is opened, and while it is read.
        listOf(1, READS_OF_AN_OPENING + 1).forEachIndexed { count, read ->
            locksSeen.drainPermits()
            beforeRead = { number ->
                if (number == read) streams.isUsable.value = false
                // The lock arrives only once the stream is open. Without this wait a fast read could end before it.
                if (number == READS_OF_AN_OPENING + 1) {
                    check(locksSeen.tryAcquire(20, TimeUnit.SECONDS)) { "The search does not look for a lock" }
                    Thread.sleep(100)
                }
            }
            addAll(Picked("a.jpg", content))
            assertFalse("Photos did not lock", streams.isUsable.value)
            assertEquals(2 + count, photos.timeline().size)
            streams.isUsable.value = true
        }
        assertEquals("An open one would hold its key", 0, compared.count { it.isOpen })
    }

    @Test
    fun aStopEndsTheSearchForACopyAndNothingIsAdded() {
        addAll(Picked("a.jpg", content))
        beforeRead(1) { adds.stop() }
        val line = add(Picked("b.jpg", content), Picked("c.jpg", byteArrayOf(1)))
        assertEquals(listOf(true, 0, 0), listOf(line?.isStopped, line?.added, line?.hereAlready))
        assertEquals(emptyList<Any>(), line?.notAdded)
        assertEquals(1, photos.timeline().size)
        assertOneStreamForEachPhoto()
    }

    /** The phone does not give back what it was just given: the original must not go. */
    @Test
    fun aPhotoThatCannotBeReadBackIsNotAdded() {
        addAll(Picked("a.jpg", content))
        beforeRead(1) {
            val part = checkNotNull(photos.store.folder.listFiles()).single { it.name.endsWith(".part") }
            part.writeBytes(part.readBytes().also { it[it.size / 2]++ })
        }
        assertEquals(AddProblem.NOT_STORED, problemOf(Picked("b.jpg", content)))
        assertEquals(1, photos.timeline().size)
    }

    @Test
    fun aStoredPhotoThatTheStorageFailsToReadIsNoCopy() {
        addAll(Picked("a.jpg", content))
        listOf(1, READS_OF_AN_OPENING + 1).forEach { number ->
            beforeRead(number) { throw IOException("It fails now") }
            addAll(Picked("a.jpg", content))
        }
        assertEquals(3, photos.timeline().size)
    }

    /** What is not written on the storage for good is not told: a loss of power could take it. */
    @Test
    fun anExactCopyIsToldOnlyOnceItsAlbumIsFlushed() {
        addAll(Picked("a.jpg", content))
        photos.isCut = { false }
        val line = add(Picked("a.jpg", content), album = photos.album("Trips"))
        assertEquals(listOf(true, 1, 0), listOf(line?.isNotConfirmed, line?.hereAlready, line?.added))
        assertEquals(1, told.size)
    }

    @Test
    fun aDatabaseThatRefusesTheRecordKeepsNothingOfThePhoto() {
        photos.database.refuseWrites("photo")
        assertEquals(AddProblem.NOT_STORED, problemOf(Picked("a.jpg", content)))
        photos.database.acceptWrites("photo")
        val trips = photos.album("Trips")
        photos.database.refuseWrites("album_photo")
        assertEquals("Not without its album either", AddProblem.NOT_STORED, add(Picked("a.jpg", content), album = trips)?.notAdded?.single()?.problem)
        assertEquals(emptyList<String>(), photos.timeline())
        assertOneStreamForEachPhoto()
    }

    private companion object {
        /** How often the stream of a small photo is read until it is open. */
        const val READS_OF_AN_OPENING = 3
    }
}
