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
import app.shkriuss.core.crypto.FileKey
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.sync.mayBeStored
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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

/**
 * What became of a photo that was to be shown ([PhotoReader.imageOf]). A
 * read that failed for a moment is never taken for damage: the words for
 * a damaged photo ask the user to remove it.
 */
sealed interface PhotoImage {
    /** The photo, decoded in memory. */
    data class Shown(val bitmap: Bitmap) : PhotoImage

    /** It cannot be opened, and [state] says why. */
    data class CannotOpen(val state: PhotoState) : PhotoImage

    /** It could not be read or decoded just now, for example because the storage failed or the memory was short. Another try may show it. */
    data object NotNow : PhotoImage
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
 *
 * A key is opened only while [fileKeysUsable] is true: while Meals is on
 * the screen and its gate is open. A read that comes to its turn later,
 * as an image after the ones before it, waits until then
 * (docs/security/crypto-design.md, "Keys in memory", point 5).
 */
class PhotoReader(
    private val repository: MealsRepository,
    private val files: FileCrypto,
    /** True if a keyset file is damaged: then no photo opens until the recovery key repairs it or the files are given up. */
    private val keysetIsDamaged: () -> Boolean,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
    /** Opens the stream file of a photo for reading. Tests pass one that fails. */
    private val openStream: (File) -> InputStream = ::FileInputStream,
) {
    private val copying = Mutex()

    /** One image at a time, so that a form full of photos never holds several large ones in memory at once. */
    private val decoding = Mutex()

    private val damaged = DamagedStreams()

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
        damaged.streamMovedIn(id)
        movedIn.update { it + 1 }
    }

    /**
     * The state of the photo [id] of [size] bytes, from its stream on the
     * phone and from what `FileCrypto` answers for its key. A look at the
     * storage that fails says nothing against the photo: the read of it
     * fails too, and says so. A read of the database that fails throws its
     * `SQLException`. Once a read, an image or a copy, met damage, the
     * photo is damaged from then on.
     */
    suspend fun stateOf(id: String, size: Long): PhotoState = withContext(work) {
        val store = repository.store
        // Before the look at its length: a stream that moves in between the two is whole, not damaged.
        val isHere = store.has(id)
        val mayBeWhole = mayBeStored(store.stream(id), StreamLength.of(size))
        when {
            !mayBeWhole && !isHere -> PhotoState.NOT_ON_PHONE
            !mayBeWhole || id in damaged -> PhotoState.DAMAGED
            else -> try {
                if (keyOf(id) == null) PhotoState.NOT_ON_PHONE else PhotoState.READY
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
    suspend fun open(id: String): InputStream = openPhoto(id)

    private suspend fun openPhoto(id: String): OpenPhoto = withContext(work) {
        val key = keyOf(id) ?: throw FileNotFoundException("The photo is deleted")
        // Before the file is opened: a stream that moves in from now on is not the one that is read.
        val stream = damaged.streamOf(id)
        val input = openStream(repository.store.stream(id))
        val decrypting = try {
            key.decryptingStream(id, input)
        } catch (failed: Exception) {
            input.close()
            // Its key is open, so what is refused is the stream itself: its first bytes are damaged.
            if (failed is BlobException) damaged.found(id, stream)
            throw failed
        }
        OpenPhoto(decrypting) { damaged.found(id, stream) }
    }

    /**
     * The file key of the photo [id], or null if the photo is deleted. It
     * waits until Meals may use its file keys, and asks again right before
     * it opens the key.
     */
    private suspend fun keyOf(id: String): FileKey? {
        while (true) {
            fileKeysUsable.first { it }
            val wrapped = repository.wrappedKeyOf(id) ?: return null
            // Meals can leave the screen during the read. When it is back, the key may be sealed anew: it is read again.
            if (fileKeysUsable.first()) return files.unwrap(id, wrapped)
        }
    }

    /**
     * The photo [id] of [size] bytes, decoded in memory, scaled down to
     * fit a place of [width] by [height] pixels when it is larger, as the
     * photo view shows it; with [cover], scaled down to cover that place
     * and cut to its middle, as a row or a square of the form shows it.
     * One image is decoded at a time. The screens hold it only while they
     * show it (spec, "The photo view", point 3).
     */
    suspend fun imageOf(id: String, size: Long, width: Int, height: Int = width, cover: Boolean = false): PhotoImage = withContext(work) {
        when {
            size !in 1..MealLimits.MOST_PHOTO_BYTES -> PhotoImage.CannotOpen(PhotoState.DAMAGED)
            width <= 0 || height <= 0 -> PhotoImage.NotNow
            else -> decoding.withLock { decodeNow(id, size.toInt(), width, height, cover) }
        }
    }

    /** The image of [imageOf], or null when there is none, for a row and a square of the form: they show no words for it. */
    suspend fun decode(id: String, size: Long, width: Int, height: Int = width, cover: Boolean = false): Bitmap? =
        (imageOf(id, size, width, height, cover) as? PhotoImage.Shown)?.bitmap

    private suspend fun decodeNow(id: String, size: Int, placeWidth: Int, placeHeight: Int, cover: Boolean): PhotoImage {
        val bytes = try {
            openPhoto(id).use { photo -> readExactly(photo, size) ?: null.also { photo.foundDamage() } }
        } catch (_: IOException) {
            // Also a BlobException, which is one.
            null
        } catch (_: SQLException) {
            return PhotoImage.NotNow
        } catch (_: OutOfMemoryError) {
            return PhotoImage.NotNow
        } ?: return notRead(id, size)
        return try {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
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
            PhotoImage.Shown(bitmap)
        } catch (_: IOException) {
            // The bytes are all there and as they were stored: what the decoder refuses is the photo itself.
            PhotoImage.CannotOpen(PhotoState.DAMAGED)
        } catch (_: RuntimeException) {
            // ImageDecoder refuses some broken images with an unchecked exception of its own.
            PhotoImage.CannotOpen(PhotoState.DAMAGED)
        } catch (_: OutOfMemoryError) {
            PhotoImage.NotNow
        }
    }

    /** A read of the photo [id] did not give it: its state says why, or, if it can be opened, that the read only failed for a moment. */
    private suspend fun notRead(id: String, size: Int): PhotoImage = try {
        val state = stateOf(id, size.toLong())
        if (state == PhotoState.READY) PhotoImage.NotNow else PhotoImage.CannotOpen(state)
    } catch (_: SQLException) {
        PhotoImage.NotNow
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
            openPhoto(id)
        } catch (refused: BlobException) {
            return if (id in damaged || stateOf(refused.answer) == PhotoState.DAMAGED) Outcome.DAMAGED else Outcome.FAILED
        } catch (_: IOException) {
            return Outcome.FAILED
        } catch (_: SQLException) {
            return Outcome.FAILED
        }
        try {
            return writeCopy(source, size, target, opened)
        } finally {
            try {
                source.close()
            } catch (_: IOException) {
                // The reads and writes gave the copy its outcome: a close that fails after them changes nothing.
            }
        }
    }

    /** Writes [photo], of [size] bytes, into [target], and marks [opened] once the document is open. */
    private fun writeCopy(photo: OpenPhoto, size: Long, target: CopyTarget, opened: Opened): Outcome {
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
                    photo.read(buffer)
                } catch (_: BlobException) {
                    return Outcome.DAMAGED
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
                photo.foundDamage()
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

    /**
     * The photos whose stream a read found damaged while Meals runs. A
     * photo's stream changes only when sync or a restore moves in a new
     * one: until then it stays damaged. A read that began before that move
     * read the stream of before, and says nothing of the new one.
     */
    private class DamagedStreams {
        private val photoIds = HashSet<String>()

        /** How many streams of a photo moved in while Meals runs. A photo that is not here had none. */
        private val movedIn = HashMap<String, Int>()

        /** Which stream of the photo [id] is on the phone now: a read asks before it opens the file. */
        @Synchronized
        fun streamOf(id: String): Int = movedIn[id] ?: 0

        /** A read found [stream] of the photo [id] damaged. */
        @Synchronized
        fun found(id: String, stream: Int) {
            if (streamOf(id) == stream) photoIds += id
        }

        /** Another stream of the photo [id] moved in. */
        @Synchronized
        fun streamMovedIn(id: String) {
            photoIds -= id
            movedIn[id] = streamOf(id) + 1
        }

        @Synchronized
        operator fun contains(id: String): Boolean = id in photoIds
    }

    /** The decrypted stream of a photo. It tells [onDamage] when a read meets a damaged segment. */
    private class OpenPhoto(input: InputStream, private val onDamage: () -> Unit) : FilterInputStream(input) {
        /** Whoever read this stream found that it does not hold the photo. */
        fun foundDamage() = onDamage()

        override fun read(): Int = noticing { super.read() }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = noticing { super.read(buffer, offset, length) }

        override fun skip(count: Long): Long = noticing { super.skip(count) }

        private inline fun <T> noticing(read: () -> T): T {
            try {
                return read()
            } catch (damaged: BlobException) {
                onDamage()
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
