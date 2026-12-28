package app.shkriuss.feature.shelf

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.feature.shelf.data.PhotoTotals
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What a screen has of its data. */
enum class Loading {
    /** The first read is not in. */
    WAITS,

    /** What shows is what is stored. */
    DONE,

    /** The database cannot be read: "Could not open your items." It is tried again until it can. */
    FAILED,
}

/** What **Items** shows (docs/apps/shelf/spec.md, "Items" and "Search"). */
data class ItemsScreen(
    /** The field **Search items**, as typed. */
    val typed: String = "",
    /** Whether [rows] can show. */
    val loading: Loading = Loading.WAITS,
    /** What [rows] were searched for, or empty with no search. It is a moment behind [typed]. */
    val search: String = "",
    /** The items, by name. */
    val rows: List<ItemRow> = emptyList(),
) {
    /** True for "No items yet". */
    val hasNoItems: Boolean
        get() = loading == Loading.DONE && rows.isEmpty() && search.isEmpty()

    /** True for "No items match “drill”." */
    val hasNoMatch: Boolean
        get() = loading == Loading.DONE && rows.isEmpty() && search.isNotEmpty()
}

/**
 * The ViewModel of the destination **Items** and its search. What is typed
 * is in [state] at once. The rows are made on [work], since there can be
 * many, and follow. Nothing of a search is stored, also not by Android
 * ("Search", point 5).
 */
class ItemsViewModel(
    private val repository: ShelfRepository,
    private val language: PhoneLanguage,
    work: CoroutineContext,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : ViewModel() {
    private val screen = MutableStateFlow(ItemsScreen())

    /** What the screen shows. */
    val state: StateFlow<ItemsScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) { follow() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow() = screen.map { Search(it.typed) }.distinctUntilChanged()
        // A cleared field shows every item at once.
        .mapLatest { search -> search.also { if (!it.isEmpty) wait(PAUSE_MILLIS) } }
        // What was typed and taken back within the pause reads nothing again.
        .distinctUntilChanged()
        .flatMapLatest { search -> repository.shelf(search::isIn.takeUnless { search.isEmpty }).map { search to it } }
        .combine(language.current) { (search, read), locale -> search to read.map { ItemRows.of(it, search, locale) } }
        .collect { (search, read) ->
            val loading = if (read.isSuccess) Loading.DONE else Loading.FAILED
            screen.update { it.copy(loading = loading, search = search.words, rows = read.getOrDefault(emptyList())) }
        }

    /** The user typed in the field. It has one line, so a pasted line break becomes a space. */
    fun search(typed: String) = screen.update { it.copy(typed = ShelfText.oneLine(typed)) }

    /** Back with text in the field clears it. False if there was none, so that Back does something else. */
    fun clearSearch(): Boolean = screen.getAndUpdate { it.copy(typed = "") }.typed.isNotEmpty()

    private companion object {
        /** How long after the last key the list follows. */
        const val PAUSE_MILLIS = 300L
    }
}

/** What **Places** shows (docs/apps/shelf/spec.md, "Places"). */
data class PlacesScreen(
    /** Whether [rows] can show. */
    val loading: Loading = Loading.WAITS,
    /** The places, and No place. */
    val rows: PlacesRows = PlacesRows(),
)

/** The ViewModel of the destination **Places**, with the dialog for **New place** and for **Rename** in an open place. */
class PlacesViewModel(repository: ShelfRepository, language: PhoneLanguage, writes: CoroutineScope, work: CoroutineContext) : ViewModel() {
    /** What the list shows. */
    val state: StateFlow<PlacesScreen> = repository.placesAndCounts()
        .combine(language.current) { read, locale ->
            read.fold({ PlacesScreen(Loading.DONE, PlacesRows.of(it, locale)) }, { PlacesScreen(Loading.FAILED) })
        }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, PlacesScreen())

    /** The place dialog. */
    val dialog: PlaceDialog = PlaceDialog(repository, viewModelScope, writes, work)
}

/** What the open place shows (docs/apps/shelf/spec.md, "A place"). */
data class PlaceScreen(
    /** The `id` of the place, or [NO_PLACE], which has no menu. **Add an item** opens a form in it. */
    val id: String,
    /** Whether the rest can show. */
    val loading: Loading = Loading.WAITS,
    /** The place, once it is read. Null for No place. */
    val place: Place? = null,
    /** Its shown items, by name. */
    val rows: List<ItemRow> = emptyList(),
    /** True while the question "Delete the place Storage room?" shows. It counts [rows]. */
    val asksDelete: Boolean = false,
)

/**
 * The ViewModel of the open place. If the place is deleted anywhere, it
 * closes. No place stays open, also when its last item goes. Android keeps
 * which place is open in [saved]. The delete runs in [writes], which lives
 * as long as the app.
 */
class PlaceViewModel(
    private val repository: ShelfRepository,
    private val snackbars: ShelfSnackbars,
    language: PhoneLanguage,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    private val openId: StateFlow<String?> = saved.getStateFlow(OPEN, null)
    private val asksDelete = MutableStateFlow(false)
    private var opening: Job? = null

    /** What the last read gave for the open place, or null if it was read for none. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val read: StateFlow<ReadPlace?> = openId.flatMapLatest { id ->
        if (id == null) flowOf(null) else repository.shelf().combine(language.current) { read, locale -> readPlace(id, read, locale) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** [screen] is null if the place [id] is deleted. */
    private class ReadPlace(val id: String, val screen: PlaceScreen?)

    private fun readPlace(id: String, read: Result<Shelf>, locale: Locale): ReadPlace {
        val shelf = read.getOrNull() ?: return ReadPlace(id, PlaceScreen(id, Loading.FAILED))
        val place = shelf.places.firstOrNull { it.id == id }
        if (place == null && id != NO_PLACE) return ReadPlace(id, screen = null)
        return ReadPlace(id, PlaceScreen(id, Loading.DONE, place, ItemRows.inPlace(shelf, id, locale)))
    }

    /** The open place, or null: "Choose a place." on a wide screen. */
    val state: StateFlow<PlaceScreen?> = combine(openId, read, asksDelete) { id, read, asks ->
        when {
            id == null -> null
            read?.id != id -> PlaceScreen(id)
            else -> read.screen?.copy(asksDelete = asks)
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    init {
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            read.collect { if (it != null && it.screen == null) closeIfOpen(it.id) }
        }
    }

    /** A tap on the row of the place [id], or on No place with [NO_PLACE]. If the place was deleted in that moment, nothing opens. */
    fun open(id: String) {
        opening?.cancel()
        opening = viewModelScope.launch {
            val isThere = try {
                id == NO_PLACE || withContext(work) { repository.findPlace(id) } != null
            } catch (_: SQLException) {
                // It opens, and says that it cannot be read.
                true
            }
            if (isThere) show(id)
        }
    }

    /** Back, on a narrow screen. */
    fun close() {
        opening?.cancel()
        show(null)
    }

    /** The place [id] is deleted. An Undo that brings it back does not open it again. */
    private fun closeIfOpen(id: String) {
        if (openId.value == id) show(null)
    }

    private fun show(id: String?) {
        asksDelete.value = false
        saved[OPEN] = id
    }

    /** **Delete place** in the menu: it asks first. No place has no menu. */
    fun delete() {
        asksDelete.value = state.value?.place != null
    }

    /** **Cancel** in the question. */
    fun keep() {
        asksDelete.value = false
    }

    /** **Delete** in the question, which closes at once, so a second press finds none. The place closes, and the snackbar offers **Undo**. */
    fun confirmDelete() {
        val id = state.value?.place?.id ?: return
        if (!asksDelete.compareAndSet(expect = true, update = false)) return
        // Read at the press: if Shelf leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        writes.launch(work) {
            try {
                val deleted = snackbars.offer(leaves, deleting = id) { repository.deletePlace(id)?.let(ShelfMessage::Deleted) }
                // Also when an Undo comes so fast that no read sees the place gone.
                if (deleted != null) viewModelScope.launch { closeIfOpen(id) }
            } catch (_: SQLException) {
                snackbars.show(ShelfMessage.NotChanged)
            }
        }
    }

    private companion object {
        const val OPEN = "openPlace"
    }
}

/** What the section **Photos** of Settings shows: "310 photos, 160 MB of 2 GB", or "No photos". */
data class PhotosSetting(
    /** Whether [totals] can show. */
    val loading: Loading = Loading.WAITS,
    /** The shown photos. */
    val totals: PhotoTotals = PhotoTotals(count = 0, bytes = 0),
)

/** The ViewModel of the section **Photos** of Settings (docs/apps/shelf/spec.md, "Settings"). */
class SettingsViewModel(repository: ShelfRepository, work: CoroutineContext) : ViewModel() {
    /** What the section shows. */
    val photos: StateFlow<PhotosSetting> = repository.photoTotals()
        .map { read -> read.fold({ PhotosSetting(Loading.DONE, it) }, { PhotosSetting(Loading.FAILED) }) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, PhotosSetting())
}
