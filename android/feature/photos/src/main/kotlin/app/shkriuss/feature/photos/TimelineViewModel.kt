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

/** The ViewModel of the destination **Photos**: the timeline, and what is chosen in it. The days are made on [work], since there can be many. */
class TimelineViewModel(repository: PhotosRepository, work: CoroutineContext) : ViewModel(), PhotosChooser {
    private val screen = MutableStateFlow(PhotosShown())

    /** What the screen shows. */
    val state: StateFlow<PhotosShown> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) { repository.timeline().map { read -> read.map(::PhotoDays) }.collect { read -> screen.update { it.after(read) } } }
    }

    override fun choose(id: String) = screen.update { it.choosing(id) }

    override fun chooseDay(date: LocalDate) = screen.update { it.choosingDay(date) }

    override fun chooseAll() = screen.update { it.choosingAll() }

    override fun endChoosing() = screen.update { it.choosingNone() }

    override fun endChoosingAfter(done: Set<String>) = screen.update { it.choosingNoneAfter(done) }
}
