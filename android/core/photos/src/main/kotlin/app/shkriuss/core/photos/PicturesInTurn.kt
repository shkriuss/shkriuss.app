package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.os.CancellationSignal
import app.shkriuss.core.photos.files.ReaderThread
import java.nio.ByteBuffer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decodes the pictures of an app's files in the app itself ("Showing a file
 * without writing it out" in docs/architecture/large-files.md): one at a
 * time, and each for a limited time. An app makes one and gives it to its
 * [Thumbnails] and its [OpenPictures].
 */
class PicturesInTurn(
    private val tries: PictureTries,
    /** How long one may take. Long enough for the largest picture on a slow phone. */
    private val mostMillis: Long = 20_000,
    /** How long an opened picture waits for one that was given up. Long enough for most photos, and short if that one hangs. */
    private val mostMillisLeftBehind: Long = 5_000,
) {
    private val reader = ReaderThread(mostMillis)
    private val turn = Mutex()

    /** True while a picture that was given up still works, and can hold more than a gigabyte until it ends. */
    internal val isOneLeftBehind: Boolean get() = reader.isOneLeftBehind

    /** False if the picture [id] ended the app, so that only the user may ask for it again ([PictureTries.mayTry]). */
    internal fun mayTry(id: String): Boolean = tries.mayTry(id)

    /**
     * Runs [read], which reads and decodes one picture, once no other one
     * does: two large ones together can fill the memory. One that was given
     * up has left its turn and can still work: ask [isOneLeftBehind], or
     * wait with [awaitLeftBehind].
     */
    internal suspend fun <T> inTurn(read: suspend () -> T): T = turn.withLock { read() }

    /**
     * Waits until no picture that was given up works any more, but for each
     * only a short time in all: one that hangs holds up the next picture
     * once, and not every one.
     */
    internal suspend fun awaitLeftBehind() = reader.awaitLeftBehind(mostMillisLeftBehind)

    /**
     * Waits until the picture [id] is not decoded any more, but not longer
     * than for a picture: its view can close, and open again, while nothing
     * can end its decoder.
     */
    internal suspend fun awaitEndOf(id: String) {
        withTimeoutOrNull(mostMillis) { while (tries.isDecoding(id)) delay(WAIT_MILLIS) }
    }

    /** What [decode] gives for the picture [id], as [ReaderThread.ask] says. */
    internal fun <T : Any> ask(id: String, stop: CancellationSignal, givenUp: CancellationSignal, decode: () -> T?): T? =
        reader.ask(stop, givenUp) { tries.decode(id, decode) }

    /**
     * Gives [use] the picture [id] for something that does not show, such as
     * a copy: the bytes that [read] gives, as [decode] decodes them. It waits
     * its turn like every other picture. [use] gets null if [decode] gives
     * none, if it takes too long, and for a picture that ended the app
     * ([PictureTries.mayTry]): the user asked for many, not for that one.
     * The picture goes once [use] is done. When the caller is cancelled, it
     * gives its turn back at once, and [use] is not called.
     */
    suspend fun <T> forCopy(id: String, read: suspend () -> ByteArray, decode: (ByteArray) -> Bitmap?, use: (Bitmap?) -> T): T {
        // In the order of OpenPictures: what hangs holds up no other, and a decoder that still works counts as none that ended the app.
        awaitEndOf(id)
        return inTurn {
            awaitLeftBehind()
            val picture = if (mayTry(id)) read().let { bytes -> askUntilCancelled(id) { decode(bytes) } } else null
            try {
                use(picture)
            } finally {
                picture?.recycle()
            }
        }
    }

    /** As [ask], but the wait also ends with the caller. Nothing can end the decoder itself. */
    internal suspend fun <T : Any> askUntilCancelled(id: String, decode: () -> T?): T? = coroutineScope {
        val stop = CancellationSignal()
        val answer = async { ask(id, stop, givenUp = CancellationSignal(), decode) }
        try {
            answer.await()
        } finally {
            stop.cancel()
        }
    }

    internal companion object {
        private const val WAIT_MILLIS = 20L

        /**
         * The picture in [bytes], upright, in sRGB, on white where it is
         * transparent, as [fit] says for its size. Of an animation it is the
         * first image. Throws what [decodePicture] throws.
         */
        fun decoded(bytes: ByteArray, fit: (width: Int, height: Int) -> ImageFit): Bitmap =
            decodePicture(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, width, height ->
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                fit(width, height).applyTo(decoder)
                // A black drawing on nothing would not be seen in the dark theme. Like every last step, it also keeps
                // Android from decoding a gain map.
                decoder.setPostProcessor { canvas ->
                    canvas.drawColor(Color.WHITE, BlendMode.DST_OVER)
                    PixelFormat.OPAQUE
                }
            }
    }
}
