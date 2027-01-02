package app.shkriuss.core.photos

import android.database.SQLException
import android.graphics.Bitmap
import android.os.CancellationSignal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.roundToIntSize
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.photos.files.StreamReader
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/** What shows of a picture that is open ([OpenPictures]). */
sealed interface OpenPicture {
    /** The picture. */
    class Shown(val picture: PictureOnScreen) : OpenPicture

    /** It has more bytes or more pixels than the app shows. */
    data object TooLarge : OpenPicture

    /** Android cannot decode it, or not in time, or it could not be read just now. */
    data object CannotShow : OpenPicture

    /** The app closed while it opened this picture, more than once. It is opened only if the user asks for it. */
    data object ClosedTheApp : OpenPicture

    /** The file does not open any more, and its state says why. [isFoundDamaged] if it opened, and the read met damage. */
    data class NotOpened(val isFoundDamaged: Boolean) : OpenPicture
}

/**
 * A decoded picture, for a [ZoomableImage] or another place on the screen.
 * A screen that Android stopped still holds what it drew last. So whoever
 * made the picture drops it once the file closes.
 */
class PictureOnScreen(bitmap: Bitmap) : Painter() {
    private var image: ImageBitmap? by mutableStateOf(bitmap.asImageBitmap())

    override val intrinsicSize: Size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())

    override fun DrawScope.onDraw() {
        image?.let { drawImage(it, dstSize = size.roundToIntSize()) }
    }

    /** Its pixels go. From now on it draws nothing, also where a screen still holds it. */
    fun drop() {
        image = null
    }
}

/**
 * Opens the picture of a stored file at the size it shows at ("Showing a
 * file without writing it out" in docs/architecture/large-files.md): the
 * whole file decrypted in memory, then decoded. Nothing of it is written
 * anywhere.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenPictures(
    private val reader: StreamReader,
    private val fileKeysUsable: Flow<Boolean>,
    private val decoder: PicturesInTurn,
    /** A picture with more bytes than this does not show: it is read into memory. */
    private val mostBytes: Long,
    private val work: CoroutineContext,
    /** The picture in these bytes, for this place. Tests pass one that hangs. */
    private val decoded: (ByteArray, IntSize) -> Bitmap = { bytes, place ->
        PicturesInTurn.decoded(bytes) { width, height -> ImageFit(width, height, place.width, place.height, cover = false) }
    },
) {
    /**
     * The picture of the file [id] of [size] bytes, scaled down to fit
     * [place] when it is larger, or null while it loads. It is dropped when
     * the app leaves the screen, when it locks and when nobody collects this
     * any more, and decoded again when the app is back. With [anyway], the
     * user asked for it after [OpenPicture.ClosedTheApp].
     */
    fun of(id: String, size: Long, place: IntSize, anyway: Boolean = false): Flow<OpenPicture?> = when {
        size > mostBytes -> flowOf(OpenPicture.TooLarge)
        place.width <= 0 || place.height <= 0 -> flowOf(null)
        else -> fileKeysUsable.transformLatest { usable ->
            emit(null)
            if (!usable) return@transformLatest
            val open = withContext(work) {
                // Outside its turn: if it hangs, the other pictures go on.
                decoder.awaitEndOf(id)
                decoder.inTurn { openInTurn(id, size, place, anyway) }
            }
            try {
                emit(open)
                awaitCancellation()
            } finally {
                (open as? OpenPicture.Shown)?.picture?.drop()
            }
        }
    }

    private suspend fun openInTurn(id: String, size: Long, place: IntSize, anyway: Boolean): OpenPicture {
        // The views that the user swipes past give their pictures up, and each can hold hundreds of megabytes.
        decoder.awaitLeftBehind()
        // Only now: while its own decoder of before still worked, it counted as one that ended the app.
        return if (anyway || decoder.mayTry(id)) opened(id, size, place) else OpenPicture.ClosedTheApp
    }

    private suspend fun opened(id: String, size: Long, place: IntSize): OpenPicture = try {
        val bytes = bytesOf(id, size)
        if (bytes == null) OpenPicture.NotOpened(isFoundDamaged = true) else decodedInTime(id, bytes, place)
    } catch (_: BlobException) {
        OpenPicture.NotOpened(isFoundDamaged = false)
    } catch (_: IOException) {
        OpenPicture.CannotShow
    } catch (_: SQLException) {
        OpenPicture.CannotShow
    } catch (_: OutOfMemoryError) {
        OpenPicture.CannotShow
    }

    /** The [size] bytes of the file [id], or null if the read met damage. Throws if it cannot be opened or read. */
    private suspend fun bytesOf(id: String, size: Long): ByteArray? = reader.open(id).use { file ->
        val bytes = ByteArray(size.toInt())
        var count = 0
        try {
            while (count < bytes.size) {
                currentCoroutineContext().ensureActive()
                val read = file.read(bytes, count, bytes.size - count)
                if (read < 0) break
                count += read
            }
            // Of another length than its record says, it is not the file that was stored.
            if (count == bytes.size && file.read() < 0) bytes else null.also { file.foundDamage() }
        } catch (_: BlobException) {
            null
        }
    }

    /** Decodes on a thread of its own. Nothing can end that, but the wait for it ends with the caller. */
    private suspend fun decodedInTime(id: String, bytes: ByteArray, place: IntSize): OpenPicture = coroutineScope {
        val stop = CancellationSignal()
        val answer = async { decoder.ask(id, stop, givenUp = CancellationSignal()) { shown(bytes, place) } }
        try {
            answer.await() ?: OpenPicture.CannotShow
        } finally {
            stop.cancel()
        }
    }

    private fun shown(bytes: ByteArray, place: IntSize): OpenPicture = try {
        OpenPicture.Shown(PictureOnScreen(decoded(bytes, place)))
    } catch (_: TooManyPixels) {
        OpenPicture.TooLarge
    } catch (_: IOException) {
        OpenPicture.CannotShow
    } catch (_: RuntimeException) {
        // ImageDecoder refuses some broken pictures with unchecked exceptions of its own.
        OpenPicture.CannotShow
    } catch (_: OutOfMemoryError) {
        OpenPicture.CannotShow
    }
}
