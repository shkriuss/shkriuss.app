package app.shkriuss.feature.photos

import android.database.SQLException
import android.graphics.Bitmap
import app.shkriuss.core.photos.Thumbnails
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** What the square of a photo shows, as far as it is known. */
data class SquareLook(
    /** Its thumbnail, or null while there is none. */
    val image: Bitmap? = null,
    /** Why the photo cannot be opened, or that it can. Null while that is not known, and while the database cannot be read. */
    val state: FileState? = null,
    /** True once it is known that there is no thumbnail now: then a sign stands for the photo. */
    val hasNoImage: Boolean = false,
)

/**
 * The thumbnail and the state of each photo whose square shows
 * (docs/apps/photos/spec.md, "Thumbnails" and "Photos that cannot be
 * opened"). Both are looked up when the square shows, and again after a
 * stream came to the phone and each time Photos comes to the screen
 * ([lookAgain]): the keys may have changed meanwhile.
 */
class SquareLooks(private val reader: StreamReader, private val thumbnails: Thumbnails) {
    private val looks = MutableStateFlow(0L)

    /**
     * What the square of the photo [id] shows, and each change of it. Both
     * wait until the keys may be used. Collect it for a square that shows,
     * and cancel it when the square goes.
     */
    fun of(id: String, size: Long, mimeType: String): Flow<SquareLook> = channelFlow {
        var shown = SquareLook()
        suspend fun show(look: SquareLook) {
            shown = look
            send(look)
        }
        combine(reader.streamsMovedIn, looks) { moved, look -> moved to look }.distinctUntilChanged().collectLatest {
            show(shown.copy(state = stateOf(id, size)))
            // One that shows stays: the content of a photo never changes.
            if (shown.image != null) return@collectLatest
            val image = thumbnails.of(id, size, mimeType, PhotosLimits.THUMBNAIL.pixels)
            // The look for a thumbnail can have met damage.
            show(SquareLook(image, if (image == null) stateOf(id, size) else shown.state, hasNoImage = image == null))
        }
    }.distinctUntilChanged()

    private suspend fun stateOf(id: String, size: Long): FileState? = try {
        reader.stateOf(id, size)
    } catch (_: SQLException) {
        // The screen itself says that the database cannot be read.
        null
    }

    /** The keys or the streams may have changed: what every square shows is looked up again. */
    fun lookAgain() = looks.update { it + 1 }
}
