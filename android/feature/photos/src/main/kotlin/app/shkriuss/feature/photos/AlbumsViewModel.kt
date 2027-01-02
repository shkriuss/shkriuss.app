package app.shkriuss.feature.photos

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.feature.photos.data.AlbumSquare
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the destination **Albums** shows (docs/apps/photos/spec.md, "Albums"). */
data class AlbumsScreen(
    /** Whether [albums] can show. */
    val loading: Loading = Loading.WAITS,
    /** Every album, by name. */
    val albums: List<AlbumSquare> = emptyList(),
    /** The album that is open in place of the list, or null. */
    val open: AlbumScreen? = null,
)

/** An open album. */
data class AlbumScreen(
    /** Its `id`. */
    val id: String,
    /** Its name. Empty until it is read after Android stopped Photos. */
    val name: String,
    /** Its photos, and which of them are chosen. */
    val shown: PhotosShown = PhotosShown(),
    /** Counts the openings: the same album that opens again right after Back is read again. */
    internal val opening: Int = 0,
)

/**
 * The ViewModel of the destination **Albums**: every album, the open one,
 * and what is chosen in it. Names are in the order of the phone's language,
 * the last of [languages]. The lists are made on [work], since there can be
 * many photos. Android keeps which album is open in [saved].
 *
 * An open album that is deleted closes.
 */
class AlbumsViewModel(
    private val repository: PhotosRepository,
    private val languages: Flow<Locale>,
    private val saved: SavedStateHandle,
    work: CoroutineContext,
) : ViewModel(), PhotosChooser {
    private val screen = MutableStateFlow(AlbumsScreen(open = saved.get<String>(OPEN)?.let { AlbumScreen(it, name = "") }))

    /** What the screen shows. */
    val state: StateFlow<AlbumsScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) { followAlbums() }
        viewModelScope.launch(work) { followOpen() }
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch { screen.map { it.open?.id }.distinctUntilChanged().collect { saved[OPEN] = it } }
    }

    private suspend fun followAlbums() = combine(repository.albums(), languages.distinctUntilChanged()) { read, language ->
        read.map { AlbumOrder(language).inOrder(it) }
    }.collect { read ->
        screen.update { it.copy(loading = if (read.isSuccess) Loading.DONE else Loading.FAILED, albums = read.getOrDefault(emptyList())) }
    }

    /** Counts the taps that opened an album. Only the main thread uses it. */
    private var openings = 0

    private data class Opening(val number: Int, val id: String)

    /** What was read for [opening]. [album] is null if it is not there any more. */
    private class ReadAlbum(val opening: Opening, val album: Result<NamedDays?>)

    private class NamedDays(val name: String, val photos: PhotoDays)

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun followOpen() = screen.map { shown -> shown.open?.let { Opening(it.opening, it.id) } }.distinctUntilChanged().flatMapLatest { opening ->
        if (opening == null) return@flatMapLatest emptyFlow()
        repository.album(opening.id).map { read -> ReadAlbum(opening, read.map { album -> album?.let { NamedDays(it.name, PhotoDays(it.photos)) } }) }
    }.collect { read -> changeOpen { if (it.opening == read.opening.number) it.after(read.album) else it } }

    /** The same album after another [read], or null if it closes. */
    private fun AlbumScreen.after(read: Result<NamedDays?>): AlbumScreen? = read.fold(
        onSuccess = { album -> album?.let { copy(name = it.name, shown = shown.after(Result.success(it.photos))) } },
        onFailure = { copy(shown = shown.after(Result.failure(it))) },
    )

    private fun changeOpen(change: (AlbumScreen) -> AlbumScreen?) = screen.update { shown -> shown.copy(open = shown.open?.let(change)) }

    private fun changeShown(change: (PhotosShown) -> PhotosShown) = changeOpen { it.copy(shown = change(it.shown)) }

    /** A tap on [album]: it opens in place of the list. */
    fun open(album: AlbumSquare) {
        openings++
        screen.update { it.copy(open = AlbumScreen(album.id, album.name, opening = openings)) }
    }

    /** Back in an open album: the list shows again. */
    fun close() = screen.update { it.copy(open = null) }

    override fun choose(id: String) = changeShown { it.choosing(id) }

    override fun chooseDay(date: LocalDate) = changeShown { it.choosingDay(date) }

    override fun chooseAll() = changeShown { it.choosingAll() }

    override fun endChoosing() = changeShown { it.choosingNone() }

    override fun endChoosingAfter(done: Set<String>) = changeShown { it.choosingNoneAfter(done) }

    private companion object {
        const val OPEN = "openAlbum"
    }
}
