package app.shkriuss.feature.photos

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.CancellationSignal
import android.util.Base64
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The times that only the media service of a real Android can read: of a
 * video, and of a HEIC picture (docs/apps/photos/spec.md, "The time of a
 * photo"). The service runs in another process and asks for the bytes of
 * the photo one piece at a time, while Photos decrypts them. The unit tests
 * have no such service. Each photo is stored first, with the keys of this
 * Android, as Photos does it before it looks for the time.
 */
class PhotoTimesOnAndroidTest {
    private val context = TestDevice.context
    private val crypto = ShkCrypto.create(context, PhotosServices.APP_NAME)
    private val file = PhotosDatabase.file(context)
    private val isUsable = flowOf(true)
    private val times = PhotoTimes(Clock.System, zone = { TOKYO })
    private lateinit var database: PhotosDatabase
    private lateinit var repository: PhotosRepository
    private lateinit var store: StreamStore

    @Before
    fun emptyPhotos() {
        forgetDatabase(context, PhotosDatabase.FILE_NAME)
        store = StreamStore(file)
        database = PhotosDatabase.open(file)
        repository = PhotosRepository(database, Clock.System, IdSource.RandomUuid, store)
    }

    @After
    fun deletePhotos() {
        database.close()
        forgetDatabase(context, PhotosDatabase.FILE_NAME)
        store.folder.deleteRecursively()
    }

    /** Stores [content] as Photos does, and returns the `id` of the photo. */
    private fun stored(content: ByteArray, type: String): String = runBlocking {
        val writer = NewFileWriter(repository.files, crypto.files, isUsable, Mutex())
        val written = writer.write { output -> output.write(content) } as FileWritten.Kept
        check(repository.addPhoto(written.file, PickedPhoto(albumId = null, "a", type, times.without(changedAt = null))))
        written.file.id
    }

    private fun timeOf(id: String, size: Int, type: String): Long? = runBlocking {
        StreamReader(repository.files, crypto, isUsable, Dispatchers.IO).openAtAnyPlace(id, size.toLong())
    }.use { times.inPhoto(it, type, CancellationSignal()) }

    private fun timeIn(content: ByteArray, type: String): Long? = timeOf(stored(content, type), content.size, type)

    @Test
    fun aVideoHasTheMomentWhenItWasRecorded() {
        val before = System.currentTimeMillis() / SECOND * SECOND
        val video = video()
        val after = System.currentTimeMillis()
        val time = checkNotNull(timeIn(video, "video/mp4")) { "No time was found in a video that Android just wrote" }
        assertTrue("$time", time in checkNotNull(ClockTime.at(before, TOKYO))..checkNotNull(ClockTime.at(after, TOKYO)))

        recordedAt(video, Instant.parse("2026-12-24T18:30:05Z").epochSecond + FROM_1904_TO_1970)
        assertEquals(clockTime("2026-12-25T03:30:05"), timeIn(video, "video/mp4"))
    }

    /** Programs that don't know the time write none, which reads as 1904. */
    @Test
    fun aVideoWithoutATimeHasNone() {
        assertNull(timeIn(video().also { recordedAt(it, 0) }, "video/mp4"))
        assertNull("Nor has what is no video", timeIn(ByteArray(5_000) { it.toByte() }, "video/mp4"))
    }

    @Test
    fun aHeicPictureHasTheTimeWhenItWasTaken() {
        assertEquals(clockTime("2026-12-24T14:05:12.345"), timeIn(Base64.decode(HEIC, Base64.DEFAULT), "image/heic"))
    }

    /** The service takes a read that fails for the end of the video. Photos must not: the user may delete the original next. */
    @Test
    fun aVideoThatTheStorageDoesNotGiveBackIsNotOneWithoutATime() {
        val video = video()
        val id = stored(video, "video/mp4")
        store.stream(id).let { stream -> stream.writeBytes(stream.readBytes().also { it[it.size / 2]++ }) }
        assertThrows(IOException::class.java) { timeOf(id, video.size, "video/mp4") }
    }

    /** A video as the camera of a phone writes it, by the same code of Android. Its two pictures are no real ones: nothing here shows them. */
    private fun video(): ByteArray {
        val target = File.createTempFile("video", null, context.cacheDir)
        try {
            val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 64, 64).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(START_CODE + SEQUENCE))
                setByteBuffer("csd-1", ByteBuffer.wrap(START_CODE + PICTURE))
            }
            val track = muxer.addTrack(format)
            muxer.start()
            val frame = START_CODE + byteArrayOf(0x65) + ByteArray(1_000) { 0x55 }
            repeat(2) { number ->
                val info = MediaCodec.BufferInfo().apply { set(0, frame.size, number * 40_000L, MediaCodec.BUFFER_FLAG_KEY_FRAME) }
                muxer.writeSampleData(track, ByteBuffer.wrap(frame), info)
            }
            muxer.stop()
            muxer.release()
            return target.readBytes()
        } finally {
            target.delete()
        }
    }

    /** Writes the moment [seconds] after the start of 1904 into the header of [video]. */
    private fun recordedAt(video: ByteArray, seconds: Long) {
        val header = String(video, Charsets.ISO_8859_1).indexOf("mvhd")
        check(header > 0 && video[header + 4] == 0.toByte()) { "The header is another one than this test knows" }
        ByteBuffer.wrap(video).putInt(header + 8, seconds.toInt())
    }

    private fun clockTime(text: String): Long? = ClockTime.of(LocalDateTime.parse(text))

    private companion object {
        val TOKYO: ZoneId = ZoneId.of("Asia/Tokyo")
        const val SECOND = 1_000L

        /** The seconds from the start of 1904, from which a video counts, to the start of 1970. */
        const val FROM_1904_TO_1970 = 2_082_844_800L

        val START_CODE = byteArrayOf(0, 0, 0, 1)

        /** What H.264 says of a video of 64 by 64 pixels before its first picture. */
        val SEQUENCE = byteArrayOf(103, 66, -64, 10, -39, 4, 38, -124, 0, 0, 3, 0, 4, 0, 0, 3, 0, -56, 60, 72, -103, 32)
        val PICTURE = byteArrayOf(104, -53, -125, -53, 32)

        /** A HEIC picture of 64 by 64 pixels in one colour, made for this test, whose Exif part says 2026:12:24 14:05:12 and 345. */
        const val HEIC =
            "AAAAHGZ0eXBoZWljAAAAAG1pZjFoZWljbWlhZgAAAZdtZXRhAAAAAAAAACFoZGxyAAAAAAAAAABwaWN0AAAAAAAAAAAAAAAAAAAAADRpbG9jAAAAAERAAAIA" +
            "AQAAAAABuwABAAAAAAAAABcAAgAAAAAB0gABAAAAAAAAAFIAAAA4aWluZgAAAAAAAgAAABVpbmZlAgAAAAABAABodmMxAAAAABVpbmZlAgAAAQACAABFeGlm" +
            "AAAAAA5waXRtAAAAAAABAAAA1mlwcnAAAAC3aXBjbwAAAHhodmNDAQNwAAAAkAAAAAAAHvAA/P34+AAADwNgAAEAGEABDAH//wNwAAADAJAAAAMAAAMAHroC" +
            "QGEAAQArQgEBA3AAAAMAkAAAAwAAAwAeoCCBBZbqSSmubgIaDAgAAAMAyAAAAwAIQGIAAQAHRAHBcrAiQAAAABNjb2xybmNseAABAA0ABoAAAAAUaXNwZQAA" +
            "AAAAAABAAAAAQAAAABBwaXhpAAAAAAMICAgAAAAXaXBtYQAAAAAAAAABAAEEgQIDBAAAABppcmVmAAAAAAAAAA5jZHNjAAIAAQABAAAAcW1kYXQAAAATKAGv" +
            "BBj8eTjr7YgD+bQFjKEdDgAAAAZFeGlmAABNTQAqAAAACAABh2kABAAAAAEAAAAaAAAAAAACkAMAAgAAABQAAAA0kpEAAgAAAAQzNDUAMjAyNjoxMjoyNCAx" +
            "NDowNToxMgA="
    }
}
