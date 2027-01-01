package app.shkriuss.feature.photos

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.OpenPlaces
import app.shkriuss.core.photos.files.StreamReader
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

/** The streams of [photos], encrypted with real keys, and a reader of them. */
internal class RealStreams(private val photos: TestPhotos) {
    val keys = SoftwareKeysApp(File(context.filesDir, "keys"), PhotosServices.APP_NAME)

    /** True while Photos is on the screen and not locked. */
    val isUsable = MutableStateFlow(true)

    val reader = StreamReader(photos.repository.files, keys.crypto, isUsable, Dispatchers.IO)

    private val writer = NewFileWriter(photos.repository.files, keys.crypto.files, isUsable, Mutex())

    /** Adds a photo with [content], and returns its `id`. */
    fun photo(content: ByteArray, record: PickedPhoto = picked()): String = runBlocking {
        val written = writer.write { output -> output.write(content) } as FileWritten.Kept
        check(photos.repository.addPhoto(written.file, record))
        written.file.id
    }

    /** What the stored photo [id] holds. */
    fun contentOf(id: String): ByteArray = runBlocking { reader.open(id).use { it.readBytes() } }

    /** Opens a file of Photos with [content], and gives it to [use]. */
    fun <T> opened(content: ByteArray, use: (OpenPlaces) -> T): T {
        val id = photo(content)
        return runBlocking { reader.openAtAnyPlace(id, content.size.toLong()) }.use(use)
    }

    /** Changes one byte of the stream of the photo [id], the one at [index] from its end. */
    fun damage(id: String, index: Int = 1) = photos.store.stream(id).let { file ->
        file.writeBytes(file.readBytes().also { it[it.size - index] = (it[it.size - index] + 1).toByte() })
    }
}
