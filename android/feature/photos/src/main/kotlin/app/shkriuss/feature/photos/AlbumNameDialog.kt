package app.shkriuss.feature.photos

import android.database.SQLException
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.photos.data.NameOfAlbum
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the dialog of an album's name did not save: the words under its field (docs/apps/photos/spec.md, "Albums", point 4). */
enum class AlbumProblem {
    /** "Enter a name." */
    EMPTY,

    /** "Use at most 100 characters." */
    TOO_LONG,

    /** "There is already an album with this name." */
    TAKEN,

    /** "Photos keeps 1,000 albums." */
    TOO_MANY,

    /** "Could not save the name. Try again." */
    NOT_SAVED,
    ;

    /** True if it goes as soon as the name is another one. */
    internal val isAboutTheName: Boolean get() = this in EMPTY..TAKEN
}

/** What the dialog of an album's name shows: "New album" or "Rename". */
data class AlbumNameScreen(
    /** The album as it was when the dialog opened, or null for a new one. */
    val album: NameOfAlbum?,
    /** The photos that go into the new album, after **New album** in the sheet of **Add to album**, or null. */
    val photos: ChosenPhotos?,
    /** **Name**, as typed. */
    val name: String,
    /** The words under the field, once a Save was refused. */
    val problem: AlbumProblem? = null,
    /** True while Save writes. The dialog then takes no other press and no change. */
    val isSaving: Boolean = false,
)

/**
 * The dialog for **New album** and **Rename**, over whatever shows. The
 * writes run in [writes], which lives as long as the app, so that a press
 * counts also when the screen goes at once. [onMade] puts the photos that
 * wait for a new album into it. If the album went away while its dialog was
 * open, [onGone] says so.
 */
class AlbumNameDialog internal constructor(
    private val repository: PhotosRepository,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val onMade: suspend (albumId: String, photos: ChosenPhotos) -> Unit,
    private val onGone: () -> Unit,
) {
    private val dialog = MutableStateFlow<AlbumNameScreen?>(null)

    /** The dialog, or null while it is not open. */
    val state: StateFlow<AlbumNameScreen?> = dialog.asStateFlow()

    /** **New album**, which gets [photos] if there are any. A second press opens no other dialog. */
    fun openNew(photos: ChosenPhotos? = null) {
        dialog.compareAndSet(null, AlbumNameScreen(album = null, photos = photos, name = ""))
    }

    /** **Rename** of [album], as the screen shows it. */
    fun openRename(album: NameOfAlbum) {
        dialog.compareAndSet(null, AlbumNameScreen(album, photos = null, name = album.name))
    }

    /** The user typed in **Name**. What was wrong with the name before says nothing of this one. */
    fun onNameChange(typed: String) = dialog.update { open ->
        if (open == null || open.isSaving) return@update open
        val name = NameText.oneLine(typed)
        open.copy(name = name, problem = if (open.problem?.isAboutTheName == true) problemOf(name) else open.problem)
    }

    /** **Save**. With a wrong name, or if the write is refused, the dialog stays and says why. */
    fun save() {
        val open = dialog.value?.takeUnless { it.isSaving } ?: return
        val problem = problemOf(open.name)
        val next = if (problem == null) open.copy(problem = null, isSaving = true) else open.copy(problem = problem)
        if (!dialog.compareAndSet(open, next) || !next.isSaving) return
        writes.launch(work) {
            val saved = write(open, NameText.toStore(open.name))
            dialog.value = saved.problem()?.let { open.copy(problem = it) }
            if (saved is AlbumSaved.Done && open.photos != null) onMade(saved.albumId, open.photos)
            if (saved == AlbumSaved.IsGone) onGone()
        }
    }

    /** What the write did, or null if the database refused it. */
    private suspend fun write(open: AlbumNameScreen, name: String): AlbumSaved? = try {
        if (open.album == null) repository.addAlbum(name) else repository.renameAlbum(open.album.id, name)
    } catch (_: SQLException) {
        null
    }

    /** Without one the dialog closes. */
    private fun AlbumSaved?.problem(): AlbumProblem? = when (this) {
        null -> AlbumProblem.NOT_SAVED
        AlbumSaved.Taken -> AlbumProblem.TAKEN
        AlbumSaved.TooMany -> AlbumProblem.TOO_MANY
        is AlbumSaved.Done, AlbumSaved.IsGone -> null
    }

    /** **Cancel**, Back or a tap outside: the dialog closes, and nothing is written. While Save writes, the answer of the write decides. */
    fun cancel() = dialog.update { open -> open?.takeIf { it.isSaving } }

    private fun problemOf(name: String): AlbumProblem? = when (AlbumNames.problemOf(name)) {
        AlbumNameProblem.EMPTY -> AlbumProblem.EMPTY
        AlbumNameProblem.TOO_LONG -> AlbumProblem.TOO_LONG
        null -> null
    }
}
