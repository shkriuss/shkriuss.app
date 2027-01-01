package app.shkriuss.feature.photos

import android.os.CancellationSignal
import app.shkriuss.core.photos.files.OpenPlaces
import app.shkriuss.core.photos.files.StreamReader
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.StandardOpenOption
import java.util.Arrays
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.yield

/**
 * Finds the photo that is the same as a picked file, byte for byte
 * (docs/apps/photos/spec.md, "An exact copy"). It reads both, and stores no
 * hash. In doubt there is none, and the file is added.
 */
class ExactCopies(
    private val repository: PhotosRepository,
    private val reader: StreamReader,
    private val fileKeysUsable: Flow<Boolean>,
    /** Opens the stream of a stored photo. Tests pass one that fails. */
    private val openChannel: (File) -> SeekableByteChannel = { FileChannel.open(it.toPath(), StandardOpenOption.READ) },
) {
    /**
     * True if a shown photo has the same bytes as [content], and was taken in
     * its place: it is in the album [albumId] now, if one was open. The
     * caller deletes the new file only after that. [timeInFile] is the time
     * that [content] holds, or null: the same bytes hold the same time.
     * Throws an [IOException] if the storage does not give back [content],
     * and what [stop] throws.
     */
    suspend fun takeOneInstead(content: OpenPlaces, timeInFile: Long?, albumId: String?, stop: CancellationSignal): Boolean {
        for (id in repository.shownLike(content.size, timeInFile)) {
            when (isSame(id, content, stop)) {
                // It can have gone to the trash while it was read.
                true -> if (repository.takeInstead(id, albumId)) return true
                false -> continue
                // Photos locked: no other photo can be read either.
                null -> return false
            }
        }
        return false
    }

    /**
     * Whether the photo [id] has the bytes of [content]. Null if Photos
     * locks or leaves the screen before that is known: the read ends then,
     * and waits for no unlock.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun isSame(id: String, content: OpenPlaces, stop: CancellationSignal): Boolean? =
        fileKeysUsable.mapLatest { usable -> if (usable) compare(id, content, stop) else null }.first()

    /** A photo that is missing or damaged, or that cannot be opened or read now, is not the same. */
    private suspend fun compare(id: String, content: OpenPlaces, stop: CancellationSignal): Boolean {
        val photo = try {
            reader.openAtAnyPlace(id, content.size, openChannel)
        } catch (_: IOException) {
            return false
        }
        try {
            return hasBytesOf(photo, content, stop)
        } finally {
            try {
                photo.close()
            } catch (_: IOException) {
                // The reads gave the answer.
            }
        }
    }

    /** Both have the same size. */
    private suspend fun hasBytesOf(photo: OpenPlaces, content: OpenPlaces, stop: CancellationSignal): Boolean {
        val stored = ByteArray(BUFFER)
        val picked = ByteArray(BUFFER)
        var position = 0L
        while (position < content.size) {
            // A lock and a Stop end the read here, also of a long video.
            yield()
            stop.throwIfCanceled()
            val count = (content.size - position).coerceAtMost(BUFFER.toLong()).toInt()
            val isRead = try {
                photo.fill(stored, position, count)
            } catch (_: IOException) {
                false
            }
            if (!isRead || !content.fill(picked, position, count) || !Arrays.equals(stored, 0, count, picked, 0, count)) return false
            position += count
        }
        return true
    }

    /** Reads [count] bytes from [position] on into [target]. False if there are not as many. */
    private fun OpenPlaces.fill(target: ByteArray, position: Long, count: Int): Boolean {
        var filled = 0
        while (filled < count) {
            val read = readAt(position + filled, target, filled, count - filled)
            if (read < 0) return false
            filled += read
        }
        return true
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
