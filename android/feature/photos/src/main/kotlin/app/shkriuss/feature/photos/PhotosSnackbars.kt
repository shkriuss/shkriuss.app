package app.shkriuss.feature.photos

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** What an **Undo** of Photos acts on. */
sealed interface PhotosUndo {
    /**
     * One **Move to trash**: its photos, each with the change number that it
     * gave them. A photo that changed since then has another one, and the
     * Undo passes over it.
     */
    class Trashing internal constructor(
        /** The change number of each photo, by its `id`. */
        internal val changes: Map<String, Long>,
    ) : PhotosUndo {
        /** How many photos went to the trash. */
        val count: Int get() = changes.size
    }

    /**
     * One **Remove from album**. Its entries are wiped already. So the Undo
     * makes new ones, for the photos and the album that are still there.
     */
    class Removal internal constructor(
        /** The `id` of the album. */
        internal val albumId: String,
        /** Its name: "3 removed from Trips". */
        val album: String,
        /** The `id`s of the photos. */
        internal val photos: Set<String>,
    ) : PhotosUndo {
        /** How many photos went out of the album. */
        val count: Int get() = photos.size
    }
}

/** What the one snackbar of Photos says. */
sealed interface PhotosMessage {
    /** A message that offers **Undo**. */
    sealed interface WithUndo : PhotosMessage {
        /** What the Undo acts on. */
        val undo: PhotosUndo
    }

    /** "3 photos moved to the trash". */
    data class Trashed(override val undo: PhotosUndo.Trashing) : WithUndo

    /** "3 removed from Trips". */
    data class Removed(override val undo: PhotosUndo.Removal) : WithUndo

    /** "Could not change your photos. Try again.", after an Undo that the database refused. It offers the same Undo again. */
    data class NotUndone(override val undo: PhotosUndo) : WithUndo

    /** "Could not change your photos. Try again." */
    data object NotChanged : PhotosMessage

    /** "3 added to Trips", or "2 added to Trips, 1 was there already". */
    data class InAlbum(val added: AddedToAlbum) : PhotosMessage

    /** "3 restored". */
    data class Restored(val count: Int) : PhotosMessage

    /**
     * "12 added", "9 added, 3 were here already" or "12 were here already".
     * It shows only once the database is flushed: the user may delete the
     * originals next.
     */
    data class Added(val added: Int, val hereAlready: Int) : PhotosMessage
}

/** The one snackbar of Photos, which every screen shares. When its **Undo** ends, and what follows, is in [UndoSnackbars]. */
typealias PhotosSnackbars = UndoSnackbars<PhotosMessage, PhotosUndo>

/** The [PhotosSnackbars] on [repository]. Its writes run in [scope], on [work]. [afterUndo] runs each time an Undo ended: the move of the file keys goes on. */
fun PhotosSnackbars(repository: PhotosRepository, scope: CoroutineScope, work: CoroutineContext, afterUndo: suspend () -> Unit): PhotosSnackbars =
    UndoSnackbars(UndoOfPhotos(repository, afterUndo), scope, work)

/** What Photos itself knows of its **Undo**. The end of it wipes nothing: photos stay in the trash, and the entries of an album are wiped already. */
private class UndoOfPhotos(private val repository: PhotosRepository, private val afterUndo: suspend () -> Unit) : AppUndo<PhotosMessage, PhotosUndo> {
    override fun undoOf(message: PhotosMessage): PhotosUndo? = (message as? PhotosMessage.WithUndo)?.undo

    /**
     * The move of the file keys leaves these alone while the Undo is open: a
     * new seal gives a photo another change number. The Undo of **Remove from
     * album** asks for no change number.
     */
    override fun idsOf(undo: PhotosUndo): Set<String> = when (undo) {
        is PhotosUndo.Trashing -> undo.changes.keys
        is PhotosUndo.Removal -> emptySet()
    }

    override fun couldNotUndo(undo: PhotosUndo): PhotosMessage = PhotosMessage.NotUndone(undo)

    override val couldNotChange: PhotosMessage get() = PhotosMessage.NotChanged

    override suspend fun undo(undo: PhotosUndo) = repository.undo(undo)

    /** The entries of a [PhotosUndo.Removal] were wiped with it. Now they also leave the files of the database. */
    override suspend fun wipe(undo: PhotosUndo, whenWiped: () -> Unit) {
        whenWiped()
        if (undo is PhotosUndo.Removal) repository.cutWriteAheadFile()
    }

    override suspend fun afterUndo(undo: PhotosUndo) = afterUndo.invoke()

    /** No wipe of an Undo of Photos can be refused, since there is none. */
    override val wipesAgainAtNextUndo: Boolean get() = false
}
