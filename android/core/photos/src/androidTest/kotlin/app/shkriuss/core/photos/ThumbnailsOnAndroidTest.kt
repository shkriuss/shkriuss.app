package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaDataSource
import android.media.MediaFormat
import android.media.MediaMuxer
import app.shkriuss.core.testing.TestDevice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the thumbnails need of a real Android ("Thumbnails" in
 * docs/architecture/large-files.md): its media service, which gives the
 * first image of a video, and its gain maps. The unit tests have neither.
 * Each video is made here, by the encoder of this Android: its left half is
 * white and its right half black.
 */
class ThumbnailsOnAndroidTest {
    private val whole = ThumbnailLook(pixels = 320, isSquare = false, mostBytesOfAPicture = 0)
    private val square = ThumbnailLook(pixels = 360, isSquare = true, mostBytesOfAPicture = 0)

    private fun thumbnail(video: ByteArray, look: ThumbnailLook): Bitmap? {
        val webp = ThumbnailMaker.ofImage(look) { ThumbnailMaker.firstImage(Bytes(video), look) }
        return webp?.let { ThumbnailMaker.shown(it, pixels = 1_000) }
    }

    private fun assertLooks(image: Bitmap?, width: Int, height: Int, white: Pair<Int, Int>, black: Pair<Int, Int>) {
        checkNotNull(image) { "There is none" }
        assertEquals(width to height, image.width to image.height)
        val bright = Color.green(image.getPixel(white.first, white.second))
        val dark = Color.green(image.getPixel(black.first, black.second))
        assertTrue("White is $bright and black is $dark", bright > 200 && dark < 55)
    }

    @Test
    fun theFirstImageOfAVideoIsShownWholeOrItsMiddleSquare() {
        val video = video(640, 480)
        assertLooks(thumbnail(video, whole), 320, 240, white = 40 to 120, black = 280 to 120)
        assertLooks(thumbnail(video, square), 360, 360, white = 40 to 180, black = 320 to 180)
    }

    /** A phone that is held upright films on its side, and writes down how to turn the video: its left side is at the top. */
    @Test
    fun aVideoThatWasFilmedUprightIsUpright() {
        val video = video(640, 480, turn = 90)
        assertLooks(thumbnail(video, whole), 240, 320, white = 120 to 40, black = 120 to 280)
        assertLooks(thumbnail(video, square), 360, 360, white = 180 to 40, black = 180 to 320)
    }

    @Test
    fun aSmallVideoIsNotEnlarged() {
        val video = video(176, 144)
        assertLooks(thumbnail(video, whole), 176, 144, white = 20 to 72, black = 156 to 72)
        assertLooks(thumbnail(video, square), 144, 144, white = 20 to 72, black = 124 to 72)
    }

    @Test
    fun whatIsNoVideoHasNone() {
        assertNull(thumbnail(ByteArray(5_000) { it.toByte() }, whole))
        assertNull(thumbnail(ByteArray(0), whole))
        assertNull("It is cut", thumbnail(video(176, 144).copyOf(200), whole))
    }

    /**
     * A small photo can hold a huge gain map, and Android does not say how
     * large it is. So no limit could count it, and Android must leave it out.
     */
    @Test
    fun theGainMapOfAnUltraHdrPhotoIsNotDecoded() {
        for ((width, height) in listOf(200 to 160, 1_600 to 1_200)) {
            val photo = UltraHdrPhotos.jpeg(width, height)
            assertTrue("Android reads the gain map of the photo", UltraHdrPhotos.decoded(photo).hasGainmap())

            assertFalse("It is not read for the thumbnail", ThumbnailMaker.decoded(photo, whole).hasGainmap())
            assertNotNull("The photo has a thumbnail", ThumbnailMaker.ofPicture(photo, whole))
        }
    }

    /** The bytes of a file, as the app gives them to the service. */
    private class Bytes(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            return count
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() = Unit
    }

    /** A video of [width] by [height] pixels and three images, to be turned by [turn] degrees when it is shown. */
    private fun video(width: Int, height: Int, turn: Int = 0): ByteArray {
        val target = File.createTempFile("video", null, TestDevice.context.cacheDir)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 25)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setOrientationHint(turn) }
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encode(encoder, muxer, width, height)
            encoder.stop()
            muxer.stop()
            return target.readBytes()
        } finally {
            encoder.release()
            muxer.release()
            target.delete()
        }
    }

    private fun encode(encoder: MediaCodec, muxer: MediaMuxer, width: Int, height: Int) {
        var given = 0
        var track = -1
        val info = MediaCodec.BufferInfo()
        val end = System.nanoTime() + 60_000_000_000
        while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
            check(System.nanoTime() < end) { "The encoder gives no end" }
            val input = if (given <= IMAGES) encoder.dequeueInputBuffer(WAIT_MICROS) else -1
            if (input >= 0) {
                val isEnd = given == IMAGES
                if (!isEnd) paint(checkNotNull(encoder.getInputImage(input)), width, height)
                val size = if (isEnd) 0 else width * height * 3 / 2
                encoder.queueInputBuffer(input, 0, size, given * 40_000L, if (isEnd) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                given++
            }
            val output = encoder.dequeueOutputBuffer(info, WAIT_MICROS)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
            } else if (output >= 0) {
                val isImage = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                if (isImage) muxer.writeSampleData(track, checkNotNull(encoder.getOutputBuffer(output)), info)
                encoder.releaseOutputBuffer(output, false)
            }
        }
    }

    /** White on the left, black on the right: the brightness first, then the two parts of the colour. */
    private fun paint(image: Image, width: Int, height: Int) {
        image.planes.forEachIndexed { index, plane ->
            val part = if (index == 0) 1 else 2
            for (y in 0 until height / part) {
                for (x in 0 until width / part) {
                    val value = if (index > 0) NO_COLOUR else if (x < width / 2) WHITE else BLACK
                    plane.buffer.put(y * plane.rowStride + x * plane.pixelStride, value)
                }
            }
        }
    }

    private companion object {
        const val IMAGES = 3
        const val WAIT_MICROS = 10_000L
        const val WHITE = 235.toByte()
        const val BLACK = 16.toByte()
        const val NO_COLOUR = 128.toByte()
    }
}
