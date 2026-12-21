package app.shkriuss.feature.meals

import android.content.ContentResolver
import android.database.SQLException
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.Collections
import kotlin.coroutines.CoroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where **Save a copy** writes: the document that Android's "create
 * document" screen made. Meals never deletes it, also after a copy that
 * failed, as Notes does not (docs/apps/notes/spec.md, "A write fails").
 */
interface CopyTarget {
    /** Opens the document to write, in the mode that cuts off old content. */
    fun open(): OutputStream

    /** True only if the provider says the document holds no bytes. A provider that cannot tell gives false. */
    fun isEmpty(): Boolean
}

/**
 * True if a copy that failed left this document as it was: Meals never
 * [opened] it to write, and its provider did not say it is empty. Then the
 * message says nothing of it, so that it never asks the user to delete a
 * file that may be theirs.
 */
internal fun CopyTarget.keptAsItWas(opened: Boolean): Boolean = !opened && !isEmpty()

/** A document the "create document" screen made, written through [resolver]. */
class ChosenDocument(private val resolver: ContentResolver, private val uri: Uri) : CopyTarget {
    override fun open(): OutputStream = resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("No document to write")

    override fun isEmpty(): Boolean = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            index >= 0 && cursor.moveToFirst() && !cursor.isNull(index) && cursor.getLong(index) == 0L
        } ?: false
    } catch (_: RuntimeException) {
        // A provider that cannot answer may hold something: the document stays.
        false
    }
}

/** What a photo shows when it cannot be opened (docs/apps/meals/spec.md, "Photos that cannot be opened"). */
enum class PhotoState {
    /** It can be opened. */
    READY,

    /** "Not on this phone": its stream is not here. */
    NOT_ON_PHONE,

    /** "Meals cannot open its photos now. Open Recovery key in Settings.": the app lock was reset, or a keyset file is damaged. */
    KEYS_NOT_USABLE,

    /** "This photo can no longer be opened": its key was given up, or needs another recovery key. */
    NO_LONGER_OPENS,

    /** "This photo is damaged": its wrapped key or its stream is damaged, cut, or of the wrong length. */
    DAMAGED,
}

/** What **Save a copy** did (docs/apps/meals/spec.md, "Saving a copy", as in Notes). */
enum class CopyResult {
    /** "Copy saved". */
    SAVED,

    /** "This photo is damaged. No copy was saved.": the document stays as it was. */
    DAMAGED,

    /** "This photo is damaged. Part of it may be in the place you chose. Delete it there.": part of the copy, or an empty document, stays. */
    DAMAGED_PART_LEFT,

    /** "Could not save the copy.": the document stays as it was. */
    FAILED,

    /** "Could not save the copy. Part of it may be in the place you chose. Delete it there.": part of the copy, or an empty document, stays. */
    FAILED_PART_LEFT,

    /** Another copy is being saved: one copy at a time. Nothing was written. */
    BUSY,
}

/**
 * Reads the photos: the state of each, its JPEG decrypted in memory to
 * show it, and **Save a copy**, the one way a photo leaves Meals
 * (docs/apps/meals/spec.md, "Saving a copy"). A photo is a stored one or
 * a new photo of the open form: both have an `id`, a size and a stream,
 * and the repository gives the wrapped key of either. A stream is checked
 * segment by segment as it is read, and is whole only when it has ended
 * without an error. Nothing Meals decrypts is written anywhere but into
 * the document the user chose.
 */
class PhotoReader(
    private val repository: MealsRepository,
    private val files: FileCrypto,
    /** True if a keyset file is damaged: then no photo opens until the recovery key repairs it or the files are given up. */
    private val keysetIsDamaged: () -> Boolean,
    private val work: CoroutineContext,
    /** Opens the stream file of a photo for reading. Tests pass one that fails. */
    private val openStream: (File) -> InputStream = ::FileInputStream,
) {
    private val copying = Mutex()

    /** One image at a time, so that a form full of photos never holds several large ones in memory at once. */
    private val decoding = Mutex()

    /**
     * The photos whose stream a read found damaged while Meals runs. A
     * photo's stream changes only when sync or a restore moves in a new
     * one ([streamMovedIn]): until then it stays damaged.
     */
    private val foundDamaged: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private val movedIn = MutableStateFlow(0L)

    /**
     * Counts the streams that sync or a restore moved in while Meals runs.
     * An open form reads the states of its photos again after each, and a
     * row with no image decodes its photo again, so a photo that said "Not
     * on this phone" shows once its stream is here
     * (docs/apps/meals/spec.md, "Sync", point 5).
     */
    val streamsMovedIn: StateFlow<Long> = movedIn.asStateFlow()

    /** Sync or a restore moved in a new stream of the photo [id]: what a read found in the one before no longer counts. */
    fun streamMovedIn(id: String) {
        foundDamaged -= id
        movedIn.update { it + 1 }
    }

    /**
     * The state of the photo [id] of [size] bytes, from its stream on the
     * phone and from what `FileCrypto` answers for its key. A read of the
     * database that fails throws its `SQLException`. Once a read, an image
     * or a copy, met damage, the photo is damaged from then on.
     */
    suspend fun stateOf(id: String, size: Long): PhotoState = withContext(work) {
        val store = repository.store
        when {
            !store.has(id) -> PhotoState.NOT_ON_PHONE
            !store.isWhole(id, size) || id in foundDamaged -> PhotoState.DAMAGED
            else -> try {
                val wrapped = repository.wrappedKeyOf(id) ?: return@withContext PhotoState.NOT_ON_PHONE
                files.unwrap(id, wrapped)
                PhotoState.READY
            } catch (refused: BlobException) {
                stateOf(refused.answer)
            }
        }
    }

    /**
     * Opens the stream of the photo [id], decrypted. A read throws
     * [BlobException] at the first segment that is damaged. Throws
     * [BlobException] or [IOException] if it cannot be opened. Close it
     * after use.
     */
    suspend fun open(id: String): InputStream = withContext(work) {
        val wrapped = repository.wrappedKeyOf(id) ?: throw FileNotFoundException("The photo is deleted")
        val key = files.unwrap(id, wrapped)
        val input = openStream(repository.store.stream(id))
        val decrypting = try {
            key.decryptingStream(id, input)
        } catch (failed: Exception) {
            input.close()
            if (failed is BlobException && failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) foundDamaged += id
            throw failed
        }
        Noticing(decrypting) { foundDamaged += id }
    }

    /**
     * The photo [id] of [size] bytes, decoded in memory, scaled down to
     * fit a place of [width] by [height] pixels when it is larger, as the
     * photo view shows it; with [cover], scaled down to cover that place
     * and cut to its middle, as a row or a square of the form shows it.
     * Null when it cannot be shown. One image is decoded at a time. The
     * screens hold it only while they show it (spec, "The photo view",
     * point 3).
     */
    suspend fun decode(id: String, size: Long, width: Int, height: Int = width, cover: Boolean = false): Bitmap? = withContext(work) {
        if (width <= 0 || height <= 0 || size !in 1..MealLimits.MOST_PHOTO_BYTES) return@withContext null
        decoding.withLock { decodeNow(id, size.toInt(), width, height, cover) }
    }

    private suspend fun decodeNow(id: String, size: Int, placeWidth: Int, placeHeight: Int, cover: Boolean): Bitmap? {
        val bytes = try {
            open(id).use { input -> readExactly(input, size) } ?: run {
                foundDamaged += id
                return null
            }
        } catch (_: IOException) {
            return null
        } catch (_: BlobException) {
            return null
        } catch (_: SQLException) {
            return null
        } catch (_: OutOfMemoryError) {
            return null
        }
        return try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val across = placeWidth.toFloat() / width
                val down = placeHeight.toFloat() / height
                val scale = if (cover) max(across, down) else min(across, down)
                val shownWidth = if (scale < 1f) (width * scale).roundToInt().coerceAtLeast(1) else width
                val shownHeight = if (scale < 1f) (height * scale).roundToInt().coerceAtLeast(1) else height
                if (scale < 1f) decoder.setTargetSize(shownWidth, shownHeight)
                if (cover) decoder.crop = middleOf(shownWidth, shownHeight, placeWidth, placeHeight)
            }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // ImageDecoder refuses some broken images with an unchecked exception of its own.
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /**
     * **Save a copy** of the photo [id] of [size] bytes into [target]: its
     * stored JPEG, decrypted. One copy at a time. A copy that meets damage
     * or a failed write stops. The document stays: Meals never deletes it,
     * and the result says whether it was kept as it was.
     */
    suspend fun saveCopy(id: String, size: Long, target: CopyTarget): CopyResult {
        if (!copying.tryLock()) return CopyResult.BUSY
        try {
            return withContext(work) {
                val opened = Opened()
                val outcome = copy(id, size, target, opened)
                val asItWas = { target.keptAsItWas(opened.document) }
                when (outcome) {
                    Outcome.SAVED -> CopyResult.SAVED
                    Outcome.DAMAGED -> if (asItWas()) CopyResult.DAMAGED else CopyResult.DAMAGED_PART_LEFT
                    Outcome.FAILED -> if (asItWas()) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT
                }
            }
        } finally {
            copying.unlock()
        }
    }

    private enum class Outcome { SAVED, DAMAGED, FAILED }

    /** Whether a copy opened its document to write: from then on, what the document held is cut off. */
    private class Opened {
        var document = false
    }

    private suspend fun copy(id: String, size: Long, target: CopyTarget, opened: Opened): Outcome {
        val source = try {
            open(id)
        } catch (refused: BlobException) {
            return if (refused.answer == BlobAnswer.DAMAGED_OR_CHANGED && !keysetIsDamaged()) Outcome.DAMAGED else Outcome.FAILED
        } catch (_: IOException) {
            return Outcome.FAILED
        } catch (_: SQLException) {
            return Outcome.FAILED
        }
        try {
            return writeCopy(source, id, size, target, opened)
        } finally {
            try {
                source.close()
            } catch (_: IOException) {
                // The reads and writes gave the copy its outcome: a close that fails after them changes nothing.
            }
        }
    }

    /** Writes [input], the decrypted stream of the photo [id], into [target], and marks [opened] once the document is open. */
    private fun writeCopy(input: InputStream, id: String, size: Long, target: CopyTarget, opened: Opened): Outcome {
        val output = try {
            target.open()
        } catch (_: Exception) {
            // A provider that refuses to write fails the copy as a full disk does.
            return Outcome.FAILED
        }
        opened.document = true
        return try {
            var written = 0L
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = try {
                    input.read(buffer)
                } catch (damaged: BlobException) {
                    return if (damaged.answer == BlobAnswer.DAMAGED_OR_CHANGED) Outcome.DAMAGED else Outcome.FAILED
                } catch (_: IOException) {
                    return Outcome.FAILED
                }
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
            }
            output.close()
            // A stream that decrypts to another length than its record says is not the photo that was stored.
            if (written == size) {
                Outcome.SAVED
            } else {
                foundDamaged += id
                Outcome.DAMAGED
            }
        } catch (_: IOException) {
            Outcome.FAILED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A provider that fails in its own way while it is written, such as with a SecurityException.
            Outcome.FAILED
        } finally {
            try {
                output.close()
            } catch (_: Exception) {
                // Closed already, or the failure is reported: the copy has its outcome already.
            }
        }
    }

    /** The state a refusal of `core/crypto` gives. A damaged keyset file makes every photo wait for the recovery key. */
    private fun stateOf(answer: BlobAnswer): PhotoState = when (answer) {
        BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW -> PhotoState.KEYS_NOT_USABLE
        BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY -> if (keysetIsDamaged()) PhotoState.KEYS_NOT_USABLE else PhotoState.NO_LONGER_OPENS
        BlobAnswer.DAMAGED_OR_CHANGED -> if (keysetIsDamaged()) PhotoState.KEYS_NOT_USABLE else PhotoState.DAMAGED
        BlobAnswer.NOT_ONE_OF_OURS, BlobAnswer.MADE_BY_A_NEWER_VERSION, BlobAnswer.WRONG_KIND -> PhotoState.DAMAGED
    }

    /** A decrypted stream that tells [onDamage] when a read meets a damaged segment. */
    private class Noticing(input: InputStream, private val onDamage: () -> Unit) : FilterInputStream(input) {
        override fun read(): Int = noticing { super.read() }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = noticing { super.read(buffer, offset, length) }

        override fun skip(count: Long): Long = noticing { super.skip(count) }

        private inline fun <T> noticing(read: () -> T): T {
            try {
                return read()
            } catch (damaged: BlobException) {
                if (damaged.answer == BlobAnswer.DAMAGED_OR_CHANGED) onDamage()
                throw damaged
            }
        }
    }

    private companion object {
        const val BUFFER = 64 * 1024

        /**
         * The largest part in the middle of an image of [width] by [height]
         * pixels that has the shape of a place of [placeWidth] by
         * [placeHeight]: what a place that the image covers shows of it.
         */
        fun middleOf(width: Int, height: Int, placeWidth: Int, placeHeight: Int): Rect {
            val partWidth = min(width, (height.toLong() * placeWidth / placeHeight).toInt()).coerceAtLeast(1)
            val partHeight = min(height, (width.toLong() * placeHeight / placeWidth).toInt()).coerceAtLeast(1)
            val left = (width - partWidth) / 2
            val top = (height - partHeight) / 2
            return Rect(left, top, left + partWidth, top + partHeight)
        }

        /** The [size] bytes of [input], in one array of that size, or null when it holds fewer or more: such a photo is damaged. */
        fun readExactly(input: InputStream, size: Int): ByteArray? {
            val bytes = ByteArray(size)
            var read = 0
            while (read < size) {
                val count = input.read(bytes, read, size - read)
                if (count < 0) return null
                read += count
            }
            return if (input.read() < 0) bytes else null
        }
    }
}
