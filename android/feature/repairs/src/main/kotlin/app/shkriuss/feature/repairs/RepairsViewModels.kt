package app.shkriuss.feature.repairs

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.feature.repairs.data.PhotoTotals
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What a screen has of its data. */
sealed interface Loaded<out T> {
    /** Nothing yet: the first read runs. */
    data object Waiting : Loaded<Nothing>

    /** "Could not open your repairs." It is read again until it can be. */
    data object Failed : Loaded<Nothing>

    /** The [value] that shows. */
    data class Ready<out T>(val value: T) : Loaded<T>
}

/** What [rows] makes of each read. */
private fun <T, R> Flow<Result<T>>.loaded(rows: (T) -> R): Flow<Loaded<R>> =
    map { read -> read.fold({ Loaded.Ready(rows(it)) }, { Loaded.Failed }) }

/** What [rows] makes of each read and of what the phone says then: again on a new day, in another time zone and in another language. */
private fun <T, R> Flow<Result<T>>.loadedAt(now: PhoneNow, rows: (T, PhoneReading) -> R): Flow<Loaded<R>> =
    combine(now.reading.distinctUntilChangedBy { it.today to it.language }) { read, phone -> read.fold({ Loaded.Ready(rows(it, phone)) }, { Loaded.Failed }) }

/** The ViewModel of the destination **Things**. */
class ThingsViewModel(repository: RepairsRepository, now: PhoneNow, work: CoroutineContext) : ViewModel() {
    /** What shows. */
    val screen: StateFlow<Loaded<ThingsScreen>> = repository.things()
        .loadedAt(now) { stored, phone -> ThingsScreen(stored.rowsAt(phone), phone.today) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, Loaded.Waiting)
}

/** The ViewModel of the destination **Next**. */
class NextViewModel(repository: RepairsRepository, now: PhoneNow, work: CoroutineContext) : ViewModel() {
    /** What shows. */
    val screen: StateFlow<Loaded<NextScreen>> = repository.things()
        .loadedAt(now, StoredThings::nextAt)
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, Loaded.Waiting)
}

/** The ViewModel of the section **Photos** of Settings: "85 photos, 42 MB of 2 GB" ([RepairsLimits.MOST_PHOTO_BYTES]), or "No photos". */
class SettingsViewModel(repository: RepairsRepository, work: CoroutineContext) : ViewModel() {
    /** What the section shows. */
    val photos: StateFlow<Loaded<PhotoTotals>> = repository.photoTotals().loaded { it }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, Loaded.Waiting)
}

/** What an open thing shows (docs/apps/repairs/spec.md, "A thing"). */
data class ThingScreen(
    /** The thing, or null for Other, which has no menu. */
    val thing: Thing?,
    /** The card "Total": one line for each currency, by code. With none, there is no card. */
    val totals: List<Total>,
    /** The entries, the latest first. */
    val rows: List<EntryRow>,
    /** Today: a date shows its year only if that is not this year. */
    val today: LocalDate,
)

/** The question "Delete the thing Car?", with what it counted when **Delete thing** was pressed. */
class DeleteThingQuestion internal constructor(
    /** The thing. */
    val thing: Thing,
    /** The `id`s of its entries. Only these are deleted. */
    internal val entryIds: Set<String>,
    /** How many photos they have. */
    val photos: Int,
) {
    /** How many entries it counted: "This deletes its 23 entries and their 40 photos.", or "It has no entries." */
    val entries: Int
        get() = entryIds.size
}

/**
 * The ViewModel of the open thing, or of the open group Other. A thing that
 * is deleted anywhere closes, with a question about it. Other stays open
 * also without an entry. Android keeps in [saved] which one is open. The
 * delete runs in [writes], which lives as long as the app.
 */
class ThingViewModel(
    private val repository: RepairsRepository,
    private val snackbars: RepairsSnackbars,
    now: PhoneNow,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    /** The `id` of the open thing, [OTHER], or null while none is open: "Choose a thing." */
    val openId: StateFlow<String?> = saved.getStateFlow(OPEN, null)

    private val asked = MutableStateFlow<DeleteThingQuestion?>(null)
    private var opening: Job? = null

    /** What the reads gave for the thing [id]. Null in it: the thing is deleted. */
    private class ReadThing(val id: String, val screen: Loaded<ThingScreen?>)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val read: StateFlow<ReadThing?> = openId.flatMapLatest { id ->
        if (id == null) return@flatMapLatest flowOf(null)
        repository.thing(id)
            .loadedAt(now) { stored, phone -> stored?.let { ThingScreen(it.thing, it.totals(), it.rows(), phone.today) } }
            .map { ReadThing(id, it) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** What the open thing shows. It waits while none is open, too. */
    val screen: StateFlow<Loaded<ThingScreen>> = combine(openId, read) { id, read ->
        when (val now = read?.takeIf { it.id == id }?.screen) {
            null, Loaded.Waiting -> Loaded.Waiting
            Loaded.Failed -> Loaded.Failed
            // Deleted: it closes in a moment.
            is Loaded.Ready -> now.value?.let { Loaded.Ready(it) } ?: Loaded.Waiting
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, Loaded.Waiting)

    /** The open question of **Delete thing**, or null. */
    val question: StateFlow<DeleteThingQuestion?> = asked

    init {
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            read.collect { if (it != null && it.screen == Loaded.Ready(null)) closeIfOpen(it.id) }
        }
    }

    /** A tap on the thing [id], or on **Other** with [OTHER]. If the thing was deleted in that moment, nothing opens. */
    fun open(id: String) {
        opening?.cancel()
        opening = viewModelScope.launch {
            val isThere = try {
                withContext(work) { repository.isThing(id) }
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

    private fun closeIfOpen(id: String) {
        if (openId.value == id) show(null)
    }

    private fun show(id: String?) {
        asked.value = null
        saved[OPEN] = id
    }

    /** **Delete thing** in the menu asks first. It counts what shows now. */
    fun delete() {
        val now = (screen.value as? Loaded.Ready)?.value ?: return
        val thing = now.thing?.takeIf { it.id == openId.value } ?: return
        asked.value = DeleteThingQuestion(thing, now.rows.mapTo(HashSet()) { it.id }, now.rows.sumOf { it.photos })
    }

    /** **Cancel** in the question. */
    fun keep() {
        asked.value = null
    }

    /** **Delete** in the question, which closes at once, so that a second press finds none. The thing closes, and the snackbar offers **Undo**. */
    fun confirmDelete() {
        val question = asked.value ?: return
        asked.value = null
        // Read at the press: if Repairs leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        val id = question.thing.id
        writes.launch(work) {
            try {
                val deleted = snackbars.offer(leaves, deleting = id) { repository.deleteThing(id, question.entryIds)?.let(RepairsMessage::Deleted) }
                // Also if an Undo comes so soon that no read sees the thing deleted.
                if (deleted != null) viewModelScope.launch { closeIfOpen(id) }
            } catch (_: SQLException) {
                snackbars.show(RepairsMessage.NotChanged)
            }
        }
    }

    private companion object {
        /** Where Android keeps which thing is open. */
        const val OPEN = "openThing"
    }
}
