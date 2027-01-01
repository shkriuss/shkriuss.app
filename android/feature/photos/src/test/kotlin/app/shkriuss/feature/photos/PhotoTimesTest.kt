package app.shkriuss.feature.photos

import android.media.MediaDataSource
import android.os.CancellationSignal
import android.util.Log
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME_DIGITIZED
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL
import androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME
import androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_DIGITIZED
import androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL
import app.shkriuss.core.photos.files.ReaderThread
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.png
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** The time of a photo, and where it is looked for, in which order (docs/apps/photos/spec.md, "The time of a photo"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoTimesTest {
    private val photos = TestPhotos()
    private val streams = RealStreams(photos)
    private val clock = TestClock()

    /** What Android says of the time of a video. */
    private var ofVideo: (MediaDataSource) -> String? = { null }
    private val times = PhotoTimes(clock, zone = { ZoneId.of("Asia/Tokyo") }, dateOfVideo = { ofVideo(it) })

    @After
    fun close() = photos.close()

    private fun timeIn(content: ByteArray, type: String = "image/jpeg", stop: CancellationSignal = CancellationSignal()): Long? =
        streams.opened(content) { times.inPhoto(it, type, stop) }

    private fun timeIn(vararg tags: Pair<String, String>): Long? = timeIn(pictureWith(*tags))

    // What the file says

    @Test
    fun withoutATimeInThePhotoTheFileCountsAndThenTheClock() {
        clock.nowMillis = Instant.parse("2026-12-26T16:20:00Z").toEpochMilli()
        val changed = Instant.parse("2026-12-24T18:30:00Z").toEpochMilli()
        assertEquals("In the zone of the phone", TakenTime(clockTime("2026-12-25T03:30:00"), TakenFrom.FILE), times.without(changed))
        val now = TakenTime(clockTime("2026-12-27T01:20:00"), TakenFrom.ADDED)
        assertEquals(now, times.without(null))
        assertEquals("Past the year 9999 there", now, times.without(ClockTime.LAST))
    }

    @Test
    fun aClockOutsideTheLimitsGivesATimeThatCanBeStored() {
        clock.nowMillis = Long.MAX_VALUE
        assertEquals(TakenTime(ClockTime.LAST, TakenFrom.ADDED), times.without(null))
    }

    // Pictures

    @Test
    fun aPictureHasTheTimeWhenItWasTakenThenWhenItWasMadeDigitalThenWhenItWasChanged() {
        val original = TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12"
        val digitized = TAG_DATETIME_DIGITIZED to "2026:12:25 10:00:00"
        val changed = TAG_DATETIME to "2026:12:26 11:00:00"
        assertEquals(clockTime("2026-12-24T14:05:12"), timeIn(original, digitized, changed))
        assertEquals(clockTime("2026-12-25T10:00:00"), timeIn(digitized, changed))
        assertEquals(clockTime("2026-12-26T11:00:00"), timeIn(changed))
        assertNull(timeIn())
    }

    @Test
    fun eachTimeHasItsOwnPartOfASecond() {
        val parts = arrayOf(TAG_SUBSEC_TIME_ORIGINAL to "345", TAG_SUBSEC_TIME_DIGITIZED to "5", TAG_SUBSEC_TIME to "067891")
        assertEquals(clockTime("2026-12-24T14:05:12.345"), timeIn(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12", *parts))
        assertEquals(clockTime("2026-12-24T14:05:12.500"), timeIn(TAG_DATETIME_DIGITIZED to "2026:12:24 14:05:12", *parts))
        assertEquals(clockTime("2026-12-24T14:05:12.067"), timeIn(TAG_DATETIME to "2026:12:24 14:05:12", *parts))
        listOf("", "  ", "12a", "-5", "٣٤٥").forEach {
            assertEquals("“$it” is no part of a second", clockTime("2026-12-24T14:05:12"), timeIn(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12", TAG_SUBSEC_TIME_ORIGINAL to it))
        }
        assertEquals(clockTime("2026-12-24T14:05:12.123"), timeIn(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12", TAG_SUBSEC_TIME_ORIGINAL to "1234567890123"))
    }

    /** Written as the bytes of the file, since the library refuses some of these itself when it writes. */
    @Test
    fun whatIsNoTimeIsPassedOver() {
        fun withOriginal(text: String) = timeIn(tiff(TAG_NUMBER_ORIGINAL to text, TAG_NUMBER_DIGITIZED to "2026:12:25 10:00:00"), "image/x-adobe-dng")
        val next = clockTime("2026-12-25T10:00:00")
        listOf(
            "0000:00:00 00:00:00",
            "    :  :     :  :  ",
            "2026:13:01 10:00:00",
            "2026:02:30 10:00:00",
            "2026:12:24 24:00:00",
            "2026:12:24 14:05:60",
            "1799:12:31 23:59:59",
            "2026:12:24",
            "24.12.2026 14:05:12",
            "2026:12:24 14:05:12 and more",
            "",
        ).forEach { assertEquals("“$it”", next, withOriginal(it)) }
        mapOf(
            "2026:12:24 14:05:12" to "2026-12-24T14:05:12",
            "2026-12-24 14:05:12" to "2026-12-24T14:05:12",
            "2026-12-24T14:05:12" to "2026-12-24T14:05:12",
            " 2026:12:24 14:05:12 " to "2026-12-24T14:05:12",
            "1800:01:01 00:00:00" to "1800-01-01T00:00:00",
            "9999:12:31 23:59:59" to "9999-12-31T23:59:59",
        ).forEach { (text, time) -> assertEquals("“$text”", clockTime(time), withOriginal(text)) }
    }

    @Test
    fun aPngHoldsATimeToo() {
        val picture = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12", plain = png(8, 8, 0xFF00FF00.toInt()))
        assertEquals(clockTime("2026-12-24T14:05:12"), timeIn(picture, "image/png"))
    }

    /** The bytes say what a picture is, not the type that its storage app gave. */
    @Test
    fun aPictureOfAnotherTypeThanItSaysHasItsTime() =
        assertEquals(clockTime("2026-12-24T14:05:12"), timeIn(pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12"), "image/gif"))

    @Test
    fun aPictureThatIsTooLargeIsNotRead() {
        val picture = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12")
        assertEquals(clockTime("2026-12-24T14:05:12"), timeIn(picture.copyOf(100_000_000)))
        val larger = picture.copyOf(100_000_001)
        assertNull(timeIn(larger))
        ofVideo = { "20261224T183005.000Z" }
        assertEquals("Of a video only the needed parts are read", clockTime("2026-12-25T03:30:05"), timeIn(larger, "video/mp4"))
    }

    /** Some programs write other things before the time, such as the text of an editor. */
    @Test
    fun aTimeThatComesLateInAPictureIsFound() {
        val picture = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12")
        // Two parts of 65,535 bytes each, which hold a comment of the picture.
        val comment = byteArrayOf(-1, -2, -1, -1) + ByteArray(65_533) { 'a'.code.toByte() }
        assertEquals(clockTime("2026-12-24T14:05:12"), timeIn(picture.copyOf(2) + comment + comment + picture.copyOfRange(2, picture.size)))
    }

    @Test
    fun whatIsNoPictureHasNoTime() {
        listOf(byteArrayOf(1), ByteArray(5_000) { it.toByte() }, byteArrayOf(-1, -40, -1, -31, 0, 5), "II*\u0000".toByteArray()).forEach { assertNull(timeIn(it)) }
    }

    /** Someone can send a photo that is made to break what reads it. It is added all the same. */
    @Test
    fun aPictureThatIsMadeToBreakItsReaderHasNoTime() {
        // A list of tags that leads to the next one, 200,000 times: reading it goes as deep.
        val lists = 200_000
        val deep = ByteBuffer.allocate(8 + lists * LIST_BYTES).order(ByteOrder.LITTLE_ENDIAN).put(TIFF_START)
        repeat(lists) { deep.putShort(1).tag(SUB_LIST, LONG, 1, deep.position() + LIST_BYTES - 2).putInt(0) }
        assertNull(timeIn(deep.array(), "image/x-adobe-dng"))

        // A text of two thousand million bytes, in a file of a few.
        val large = ByteBuffer.allocate(100).order(ByteOrder.LITTLE_ENDIAN).put(TIFF_START)
        large.putShort(1).tag(TAG_NUMBER_CHANGED, TEXT, Int.MAX_VALUE - 8, 30).putInt(0)
        assertNull(timeIn(large.array(), "image/x-adobe-dng"))
    }

    // Videos

    @Test
    fun theTimeOfAVideoIsAMomentAndShowsInTheZoneOfThePhone() {
        fun timeOf(date: String?): Long? {
            ofVideo = { date }
            return timeIn(ByteArray(10), "video/mp4")
        }
        assertEquals(clockTime("2026-12-25T03:30:05"), timeOf("20261224T183005.000Z"))
        assertEquals(clockTime("2026-12-25T03:30:05.250"), timeOf("20261224T183005.250Z"))
        assertEquals(clockTime("2026-12-25T03:30:05"), timeOf("20261224T183005Z"))
        assertEquals(clockTime("1970-01-01T09:00:00"), timeOf("19700101T000000.000Z"))
        listOf(null, "", "19040101T000000.000Z", "19691231T235959.000Z", "20261324T183005.000Z", "2026-12-24T18:30:05Z", "20261224T183005.000", "2026").forEach {
            assertNull("“$it”", timeOf(it))
        }
    }

    /** The service reads the video from any place, and a file with no time in it has none. */
    @Test
    fun theVideoIsReadThroughTheMediaService() {
        val content = ByteArray(200_000) { (it % 251).toByte() }
        ofVideo = { video ->
            assertEquals(content.size.toLong(), video.size)
            val part = ByteArray(70_000)
            assertEquals(part.size, video.readAt(100_000, part, 0, part.size))
            assertArrayEquals(content.copyOfRange(100_000, 170_000), part)
            assertEquals("At its end", 10, video.readAt(199_990, part, 5, 100))
            assertEquals(-1, video.readAt(200_000, part, 0, 1))
            video.close()
            "20261224T183005.000Z"
        }
        assertEquals(clockTime("2026-12-25T03:30:05"), timeIn(content, "video/mp4"))
    }

    @Test
    fun aVideoThatAndroidCannotReadHasNoTime() {
        ofVideo = { throw IllegalArgumentException("setDataSource failed: status = 0x80000000") }
        assertNull(timeIn(ByteArray(10), "video/mp4"))
        // The service of Android as it is: it gives no time for what is no video.
        assertNull(streams.opened(ByteArray(10)) { PhotoTimes(clock).inPhoto(it, "video/mp4", CancellationSignal()) })
    }

    // The storage, a Stop, and what goes out

    /** The user may delete the original next. So a photo that the phone does not give back must not count as added. */
    @Test
    fun aPhotoThatTheStorageDoesNotGiveBackIsNotOneWithoutATime() {
        // Opening a file checks only its last part, so the damage is in the one before.
        val picture = pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12").copyOf(1_500_000)
        listOf("image/jpeg", "video/mp4").forEach { type ->
            ofVideo = { video -> "20261224T183005.000Z".takeIf { video.readAt(0, ByteArray(10), 0, 10) >= 0 } }
            val id = streams.photo(picture)
            runBlocking { streams.reader.openAtAnyPlace(id, picture.size.toLong()) }.use { assertNotNull(type, times.inPhoto(it, type, CancellationSignal())) }
            streams.damage(id, index = 1_400_000)
            runBlocking { streams.reader.openAtAnyPlace(id, picture.size.toLong()) }.use {
                assertThrows(type, IOException::class.java) { times.inPhoto(it, type, CancellationSignal()) }
            }
        }
    }

    /**
     * Lets the service of Android hang with a video, and does [meanwhile].
     * What the service gets of the video when it goes on, while the file is
     * still open: after the time, Photos looks for an exact copy in it.
     */
    private fun bytesAfterTheWait(times: PhotoTimes, stop: CancellationSignal, meanwhile: () -> Unit): Int {
        val asked = CountDownLatch(1)
        val goesOn = CountDownLatch(1)
        val given = CompletableFuture<Int>()
        ofVideo = { video ->
            asked.countDown()
            goesOn.await()
            given.complete(video.readAt(0, ByteArray(10), 0, 10))
            "20261224T183005.000Z"
        }
        val bytes = CompletableFuture.supplyAsync {
            streams.opened(ByteArray(10)) { file ->
                assertNull(times.inPhoto(file, "video/mp4", stop))
                goesOn.countDown()
                given.get(30, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(asked.await(30, TimeUnit.SECONDS))
            meanwhile()
            return bytes.get(60, TimeUnit.SECONDS)
        } finally {
            goesOn.countDown()
        }
    }

    /** Else a video with which the service of Android hangs could not be stopped, and every later file would wait. */
    @Test
    fun aStopEndsTheWaitForAReaderThatHangs() {
        val stop = CancellationSignal()
        val patient = PhotoTimes(clock, dateOfVideo = { ofVideo(it) }, mostMillis = 3_600_000)
        assertEquals("It gets no more bytes", -1, bytesAfterTheWait(patient, stop, meanwhile = stop::cancel))
        ofVideo = { throw AssertionError("It is not even asked") }
        assertNull(timeIn(ByteArray(10), "video/mp4", stop))
        assertNull(timeIn(pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12"), stop = stop))
    }

    @Test
    fun aVideoThatTakesTooLongHasNoTime() {
        val hasty = PhotoTimes(clock, dateOfVideo = { ofVideo(it) }, mostMillis = 200)
        assertEquals("It gets no more bytes", -1, bytesAfterTheWait(hasty, CancellationSignal()) {})
    }

    /**
     * Lists of tags that lie in each other, and each tag holds the same long
     * text: the reader copies it again and again, in memory, and asks for
     * nothing more. This one takes it some seconds. A larger one takes hours.
     */
    @Test
    fun aPictureThatKeepsItsReaderBusyHasNoTime() {
        val busy = pngWithExif(listsInEachOther(first = 3, second = 32_767))
        assertNull(streams.opened(busy) { PhotoTimes(clock, mostMillis = 100).inPhoto(it, "image/png", CancellationSignal()) })
        val readers = Thread.getAllStackTraces().keys.filter { it.name == ReaderThread.NAME && it.isAlive }
        assertEquals("It works on, behind everything else", setOf(Thread.MIN_PRIORITY), readers.map { it.priority }.toSet())
        readers.forEach { it.join(60_000) }
    }

    @Test
    fun aVideoThatTheStorageDoesNotGiveBackIsToldAlsoIfItsReaderIsGivenUp() {
        val stop = CancellationSignal()
        val goesOn = CountDownLatch(1)
        ofVideo = { video ->
            video.readAt(0, ByteArray(10), 0, 10)
            stop.cancel()
            goesOn.await()
            null
        }
        val content = ByteArray(1_500_000)
        val id = streams.photo(content)
        streams.damage(id, index = 1_400_000)
        runBlocking { streams.reader.openAtAnyPlace(id, content.size.toLong()) }.use {
            assertThrows(IOException::class.java) { times.inPhoto(it, "video/mp4", stop) }
        }
        goesOn.countDown()
    }

    /** Anyone with the phone's log could read there where a photo was taken. */
    @Test
    fun nothingOfAPhotoGoesIntoTheLog() {
        val place = arrayOf("GPSLatitude" to "41/1,42/1,5436/100", "GPSLatitudeRef" to "N", "GPSLongitude" to "44/1,49/1,3756/100", "GPSLongitudeRef" to "E")
        val pictures = listOf(
            pictureWith(TAG_DATETIME_ORIGINAL to "2026:12:24 14:05:12", "Model" to "Camerazebra", *place),
            tiff(TAG_NUMBER_ORIGINAL to "zebra", TAG_NUMBER_DIGITIZED to "0000:00:00 00:00:00"),
            byteArrayOf(-1, -40, -1, -31, 0, 5),
        )
        ShadowLog.reset()
        pictures.forEach { timeIn(it) }
        // The library writes a line about a picture with no small one in it. That says nothing of the photo.
        val said = ShadowLog.getLogs().map { "${it.tag} ${it.msg} ${it.throwable?.stackTraceToString()}" }
        assertEquals(emptyList<String>(), said.filter { line -> listOf("zebra", "2026", "14:05", "5436", "41/1", "41.7").any { it in line } })
        assertTrue("The library says more only on a phone that is told to", !Log.isLoggable("ExifInterface", Log.DEBUG))
    }

    private companion object {
        const val TAG_NUMBER_CHANGED = 0x132
        const val TAG_NUMBER_ORIGINAL = 0x9003
        const val TAG_NUMBER_DIGITIZED = 0x9004
        const val EXIF_LIST = 0x8769
        const val SUB_LIST = 0x14A
        const val COMMENT = 0x9286
        const val TEXT = 2
        const val LONG = 4
        const val UNDEFINED = 7

        /** A list of one tag: its count, the tag, and where the next list is. */
        const val LIST_BYTES = 2 + 12 + 4

        /** "II", 42, and where the first list of tags is. */
        val TIFF_START = byteArrayOf(0x49, 0x49, 0x2A, 0, 8, 0, 0, 0)

        fun ByteBuffer.tag(number: Int, type: Int, count: Int, value: Int): ByteBuffer = putShort(number.toShort()).putShort(type.toShort()).putInt(count).putInt(value)

        /**
         * [first] tags that each lead to a list of [second] tags. Those lists
         * start twelve bytes apart, so they lie in each other, and each tag of
         * them holds all that comes after the byte 32,767.
         */
        fun listsInEachOther(first: Int, second: Int): ByteArray {
            val start = 8 + 2 + first * 12 + 4
            val size = start + 2 + (first + second) * 12 + 4
            val bytes = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN).put("MM".toByteArray()).putShort(42).putInt(8)
            bytes.putShort(first.toShort())
            repeat(first) { bytes.tag(EXIF_LIST, LONG, 1, start + it * 12) }
            bytes.putInt(0).putShort(second.toShort())
            // The low half of its place is the count of the list that starts there.
            repeat(first + second) { bytes.tag(COMMENT, UNDEFINED, size - second, second) }
            return bytes.array()
        }

        fun pngWithExif(exif: ByteArray): ByteArray {
            fun chunk(type: String, data: ByteArray): ByteArray {
                val sum = CRC32().apply { update(type.toByteArray() + data) }.value.toInt()
                return ByteBuffer.allocate(data.size + 12).putInt(data.size).put(type.toByteArray()).put(data).putInt(sum).array()
            }
            val plain = png(1, 1, 0xFF00FF00.toInt())
            val afterHeader = 8 + 12 + 13
            return plain.copyOf(afterHeader) + chunk("eXIf", exif) + plain.copyOfRange(afterHeader, plain.size)
        }

        /** A raw picture, as a large camera writes it, with the [texts] in its Exif list and no pixels. */
        fun tiff(vararg texts: Pair<Int, String>): ByteArray {
            val bytes = ByteBuffer.allocate(1_000).order(ByteOrder.LITTLE_ENDIAN).put(TIFF_START)
            bytes.putShort(1).tag(EXIF_LIST, LONG, 1, 8 + LIST_BYTES).putInt(0)
            bytes.putShort(texts.size.toShort())
            var place = 8 + LIST_BYTES + 2 + 12 * texts.size + 4
            texts.forEach { (number, text) ->
                // Up to four bytes stand in the tag itself.
                bytes.tag(number, TEXT, text.length + 1, if (text.length < 4) 0 else place)
                text.toByteArray().copyInto(bytes.array(), place)
                place += text.length + 1
            }
            return bytes.array()
        }
    }
}
