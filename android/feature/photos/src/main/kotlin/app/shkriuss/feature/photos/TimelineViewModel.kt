package app.shkriuss.feature.photos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a screen has of its data. */
enum class Loading {
    /** The first read is not in. */
    WAITS,

    /** What shows is what is stored. */
    DONE,

    /** The database cannot be read: "Could not open your photos." It is tried again until it can. */
    FAILED,
}

/** What the timeline shows (docs/apps/photos/spec.md, "Photos, the timeline"). */
data class TimelineScreen(
    /** Whether [photos] can show. */
    val loading: Loading = Loading.WAITS,
    /** The shown photos, by day. */
    val photos: PhotoDays = PhotoDays(emptyList()),
    /** The `id`s of the photos that are chosen. Something is chosen while it is not empty. */
    val chosen: Set<String> = emptySet(),
) {
    /** True while a tap on a photo chooses it or leaves it out. */
    val isChoosing: Boolean get() = chosen.isNotEmpty()

    /** True if all photos of [day] are chosen. */
    fun isChosen(day: PhotoDay): Boolean = day.photos.all { it.id in chosen }
}

/** The ViewModel of the destination **Photos**: the timeline, and what is chosen in it. The days are made on [work], since there can be many. */
class TimelineViewModel(repository: PhotosRepository, work: CoroutineContext) : ViewModel() {
    private val screen = MutableStateFlow(TimelineScreen())

    /** What the screen shows. */
    val state: StateFlow<TimelineScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) { repository.timeline().map { read -> read.map(::PhotoDays) }.collect(::show) }
    }

    private fun show(read: Result<PhotoDays>) = screen.update { before ->
        val photos = read.getOrElse { return@update TimelineScreen(Loading.FAILED) }
        // What went away is chosen no more, also if an Undo brings it back.
        val chosen = if (before.isChoosing) photos.ids().filterTo(HashSet()) { it in before.chosen } else emptySet()
        TimelineScreen(Loading.DONE, photos, chosen)
    }

    /** A long press on the photo [id], or a tap on it while something is chosen: it is chosen, or left out if it was. */
    fun choose(id: String) = screen.update { shown ->
        when (id) {
            in shown.chosen -> shown.copy(chosen = shown.chosen - id)
            in shown.photos.ids() -> shown.copy(chosen = shown.chosen + id)
            else -> shown
        }
    }

    /** The check of a day: all photos of [date] are chosen, or left out if they all were. */
    fun chooseDay(date: LocalDate) = screen.update { shown ->
        val day = shown.photos.days.find { it.date == date } ?: return@update shown
        val ids = day.photos.mapTo(HashSet()) { it.id }
        shown.copy(chosen = if (shown.isChosen(day)) shown.chosen - ids else shown.chosen + ids)
    }

    /** **Choose all**. */
    fun chooseAll() = screen.update { it.copy(chosen = it.photos.ids().toHashSet()) }

    /** **Cancel** of the choosing, Back, and the end of it after **Move to trash**. */
    fun endChoosing() = screen.update { it.copy(chosen = emptySet()) }

    private fun PhotoDays.ids(): Sequence<String> = days.asSequence().flatMap { it.photos }.map { it.id }
}
