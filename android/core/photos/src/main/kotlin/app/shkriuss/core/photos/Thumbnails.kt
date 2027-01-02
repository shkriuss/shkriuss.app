package app.shkriuss.core.photos

import android.database.SQLException
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.os.CancellationSignal
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.photos.files.FileBytes
import app.shkriuss.core.photos.files.FilesToAdd
import app.shkriuss.core.photos.files.OpenPlaces
import app.shkriuss.core.photos.files.ReaderThread
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The thumbnails of the pictures and videos of an app ("Thumbnails" in
 * docs/architecture/large-files.md): made from the file the first time that
 * one is needed, kept encrypted in the [StreamStore], and decrypted and
 * decoded in memory for the row that shows it.
 *
 * It opens a file, and a thumbnail, only while [fileKeysUsable] is true:
 * while the app is on the screen and its gate is open. A thumbnail that is
 * being made when that ends is given up.
 */
class Thumbnails(
    private val reader: StreamReader,
    private val store: StreamStore,
    private val files: FileCrypto,
    private val fileKeysUsable: Flow<Boolean>,
    private val look: ThumbnailLook,
    /** Decodes the pictures. The app shares it with what opens them. */
    private val pictures: PicturesInTurn,
    private val work: CoroutineContext,
    /** How long a video may take. */
    mostMillis: Long = 20_000,
    /** The first image of a video, or null if it has none. Tests have no media service and pass their own. */
    private val firstImage: (MediaDataSource, ThumbnailLook) -> Bitmap? = ThumbnailMaker::firstImage,
    /** The thumbnail of the picture in these bytes, or null if it gives none. Tests pass one that hangs. */
    private val ofPicture: (ByteArray, ThumbnailLook) -> ByteArray? = ThumbnailMaker::ofPicture,
) {
    /**
     * A file can be made to keep Android busy for hours. A video is decoded
     * outside the app: one that hangs there must not keep the pictures
     * waiting.
     */
    private val videos = ReaderThread(mostMillis)

    /** Held while one is made: a list full of large pictures never holds several of them in memory. */
    private val making = Mutex()

    /** The files that give none, in memory only: each is tried again after the next start of the app, and if another stream of it moves in. */
    private val givingNone: MutableSet<Pair<String, Int>> = ConcurrentHashMap.newKeySet()

    /**
     * The thumbnail of the file [id], of [size] bytes and the type
     * [mimeType], at most [pixels] wide and high. If there is none yet, it is
     * made now. Null if the file gives none, or not now: the app shows its
     * icon.
     *
     * Call it for a row that shows, and cancel it when the row goes. It waits
     * while the app may not use its file keys, while another thumbnail is
     * made, and for a picture also while one that was given up still works.
     */
    suspend fun of(id: String, size: Long, mimeType: String, pixels: Int): Bitmap? = withContext(work) {
        if (pixels <= 0) return@withContext null
        val source = Source(id, size, mimeType)
        var made: Made
        do {
            fileKeysUsable.first { it }
            made = quietly { find(source) }
            if (made == Made.Busy) delay(BUSY_MILLIS)
        } while (made == Made.Locked || made == Made.Busy)
        (made as? Made.Thumbnail)?.let { ThumbnailMaker.shown(it.webp, pixels) }
    }

    /**
     * Makes the thumbnail of a file that was just added, so that it is there
     * when its row shows. It does nothing while the app may not use its file
     * keys, or while a picture that was given up still works: the row makes
     * it then. Call it from [FilesToAdd.added], so that
     * the next file is read only after it.
     */
    suspend fun make(id: String, size: Long, mimeType: String): Unit = withContext(work) {
        if (fileKeysUsable.first()) quietly { find(Source(id, size, mimeType)) }
    }

    /** A file that is to have a thumbnail. */
    private class Source(val id: String, val size: Long, val mimeType: String) {
        val isPicture = mimeType.startsWith("image/")
        val isVideo = mimeType.startsWith("video/")
    }

    private sealed interface Made {
        class Thumbnail(val webp: ByteArray) : Made

        /** The file gives none, or none now. */
        data object None : Made

        /** The app may not use its file keys any more. */
        data object Locked : Made

        /** A picture that was given up still works, and can hold more than a gigabyte until it ends: never two of them. */
        data object Busy : Made
    }

    /** A thumbnail is no reason for an error: whatever fails, the row shows an icon. */
    private inline fun quietly(find: () -> Made): Made = try {
        find()
    } catch (_: IOException) {
        // Also a BlobException, which is one.
        Made.None
    } catch (_: SQLException) {
        Made.None
    }

    /** The stored thumbnail of [source], or one that is made in its turn. */
    private suspend fun find(source: Source): Made {
        if (!mayGive(source)) return Made.None
        stored(source)?.let { return it }
        return making.withLock {
            // The app may have locked while it waited, and another row may have made it.
            if (fileKeysUsable.first()) stored(source) ?: makeNow(source) else Made.Locked
        }
    }

    private fun mayGive(source: Source): Boolean =
        source.isVideo || (source.isPicture && source.size in 1..look.mostBytesOfAPicture)

    private suspend fun stored(source: Source): Made? {
        val stored = store.thumbnails.stored(source.id) ?: return null
        // The app can leave the screen during the read, and opening it would bring the file keys back into memory.
        if (!fileKeysUsable.first()) return Made.Locked
        return store.thumbnails.open(source.id, stored, files)?.let(Made::Thumbnail)
    }

    /** Makes the thumbnail of [source], a picture once no other picture is decoded. */
    private suspend fun makeNow(source: Source): Made {
        val stream = source.id to reader.streamOf(source.id)
        if (stream in givingNone || reader.isFoundDamaged(source.id)) return Made.None
        if (!source.isPicture) return make(source, stream)
        return pictures.inTurn {
            when {
                // First: it can be this picture, and while it is decoded it counts as one that ended the app.
                pictures.isOneLeftBehind -> Made.Busy
                // The user can still open it, and once it showed it gets its thumbnail.
                !pictures.mayTry(source.id) -> Made.None
                else -> make(source, stream)
            }
        }
    }

    /** Makes the thumbnail of [source] and stores it. Once begun it is finished also if its row goes, but not if the app locks. */
    private suspend fun make(source: Source, stream: Pair<String, Int>): Made {
        return withContext(NonCancellable) {
            untilLocked { stop ->
                val webp = reader.openAtAnyPlace(source.id, source.size).use { webpOf(source, it, stop) }
                when {
                    // The key of a new thumbnail would bring the file keys back into memory.
                    !fileKeysUsable.first() -> Made.Locked
                    webp != null -> {
                        keep(source, webp)
                        Made.Thumbnail(webp)
                    }
                    stop.isCanceled -> Made.Locked
                    else -> {
                        givingNone += stream
                        Made.None
                    }
                }
            }
        }
    }

    /** The thumbnail of [source], whose content is [file], or null if it gives none or takes too long, or once [stop] is cancelled. */
    private fun webpOf(source: Source, file: OpenPlaces, stop: CancellationSignal): ByteArray? {
        val givenUp = CancellationSignal()
        val bytes = FileBytes(file, givenUp)
        val webp = if (source.isVideo) {
            videos.ask(stop, givenUp) { ThumbnailMaker.ofImage(look) { firstImage(bytes.asMedia(), look) } }
        } else {
            pictures.ask(source.id, stop, givenUp) { ThumbnailMaker.allOf(bytes, source.size)?.let { ofPicture(it, look) } }
        }
        bytes.throwWhatFailed()
        return webp
    }

    private suspend fun keep(source: Source, webp: ByteArray) {
        try {
            store.thumbnails.write(source.id, webp, files) { store.has(source.id) }
        } catch (keys: BlobException) {
            throw keys
        } catch (_: IOException) {
            // The phone may be full. The row shows this one, and the next one makes it again.
        }
    }

    /**
     * Runs [make] until the app may not use its file keys any more: then the
     * signal that [make] got is cancelled, and every wait in it ends.
     */
    private suspend fun untilLocked(make: suspend (stop: CancellationSignal) -> Made): Made = coroutineScope {
        val stop = CancellationSignal()
        val made = async {
            try {
                make(stop)
            } catch (failed: IOException) {
                if (stop.isCanceled) Made.Locked else throw failed
            }
        }
        val lock = launch {
            fileKeysUsable.first { !it }
            stop.cancel()
            made.cancel()
        }
        try {
            made.await()
        } catch (_: CancellationException) {
            if (stop.isCanceled) Made.Locked else Made.None
        } finally {
            lock.cancel()
        }
    }

    private companion object {
        /** How long a row waits before it looks again whether the picture that was given up has ended. */
        const val BUSY_MILLIS = 500L
    }
}
