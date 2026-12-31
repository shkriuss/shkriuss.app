package app.shkriuss.feature.reminders

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What Past shows (docs/apps/reminders/spec.md, "Past"). */
data class PastScreen(
    /** False until the database was read, and while it cannot be. */
    val loaded: Boolean,
    /** True while the database cannot be read: "Could not open your reminders." It is read again until that works. A question and a snackbar stay. */
    val failed: Boolean = false,
    /** Today, so that a row can leave out the year of this year. */
    val today: LocalDate,
    /** The past reminders, newest first. */
    val rows: List<PastRow> = emptyList(),
    /** The question "Delete all past reminders?", while it shows. */
    val question: DeleteAllQuestion? = null,
    /** The snackbar "12 reminders deleted", with Undo, or "Could not change your reminders. Try again.", while it shows. */
    val snackbar: PastSnackbar? = null,
) {
    /** True with no past reminder: "No past reminders. A one-time reminder moves here after it shows." */
    val isEmpty: Boolean
        get() = loaded && rows.isEmpty()

    /** True while **Delete all** shows in the top bar: the list is not empty. */
    val canDeleteAll: Boolean
        get() = rows.isNotEmpty()
}

/** The question of **Delete all**: "This deletes 12 reminders." It deletes the reminders [ids] that were past when it opened. */
data class DeleteAllQuestion(
    /** The past reminders it deletes. */
    val ids: List<String>,
) {
    /** How many it deletes, for "This deletes 12 reminders." */
    val count: Int
        get() = ids.size
}

/** The snackbars of Past (docs/apps/reminders/spec.md, "Past", point 4). */
sealed interface PastSnackbar {
    /** The snackbar after **Delete all**: "12 reminders deleted". Undo brings the reminders [ids] back. */
    data class AllDeleted(
        /** The reminders that were deleted. */
        val ids: List<String>,
    ) : PastSnackbar {
        /** How many were deleted, for "12 reminders deleted". */
        val count: Int
            get() = ids.size
    }

    /**
     * "Could not change your reminders. Try again.": **Delete all** or its
     * Undo that the database refused, as on a full disk. Nothing changed.
     * Each refusal is a snackbar of its own, equal only to itself, so a
     * second one shows again.
     */
    class CouldNotChange : PastSnackbar
}

/**
 * The ViewModel of Past. The list follows the database, the phone-only
 * entries and [now], the one source of the clock. **Delete all** asks
 * first, then marks every past reminder as deleted in one write, and the
 * snackbar offers Undo, which brings them back counting from now. A write
 * that the database refuses changes nothing, and the snackbar says so. The
 * form is the [ReminderFormViewModel].
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class PastViewModel(
    private val repository: RemindersRepository,
    now: RemindersNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val question = MutableStateFlow<DeleteAllQuestion?>(null)
    private val snackbar = MutableStateFlow<PastSnackbar?>(null)

    /** What the screen shows. */
    val state: StateFlow<PastScreen> = combine(
        repository.reminders(),
        repository.entries,
        now.reading,
        question,
        snackbar,
    ) { read, entries, reading, openQuestion, shownSnackbar ->
        val reminders = read.getOrNull()
        PastScreen(
            loaded = reminders != null,
            failed = reminders == null,
            today = reading.today,
            rows = reminders?.let { ReminderLists.of(it, entries, reading).past }.orEmpty(),
            question = openQuestion,
            snackbar = shownSnackbar,
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, PastScreen(loaded = false, today = now.reading.value.today))

    /** **Delete all** in the top bar: the question opens, for the reminders past now. With none, nothing opens. */
    fun askDeleteAll() {
        val rows = state.value.rows
        if (rows.isEmpty()) return
        question.value = DeleteAllQuestion(rows.map { it.reminder.id })
    }

    /** **Cancel** in the question: it closes and nothing is deleted. */
    fun cancelDeleteAll() {
        question.value = null
    }

    /**
     * **Delete** in the question: it closes, the reminders it named that
     * are still past are marked as deleted, and the snackbar offers Undo
     * and says how many went. One snoozed from its notification while the
     * question was open is upcoming again, and stays. A form open on a
     * deleted one closes by itself ([ReminderFormViewModel]); one open on
     * a reminder that stays keeps what it holds. A delete that the database
     * refuses changes nothing, and the snackbar says so.
     */
    fun confirmDeleteAll() {
        val asked = question.value ?: return
        question.value = null
        viewModelScope.launch(work) {
            val deleted = changing { repository.deletePast(asked.ids) } ?: return@launch
            if (deleted.isNotEmpty()) snackbar.value = PastSnackbar.AllDeleted(deleted.map { it.id })
        }
    }

    /**
     * Undo in [pressed], the snackbar that showed it: its own reminders
     * come back. It goes, unless a newer snackbar has taken its place
     * meanwhile: that one stays, with its Undo. An Undo that the database
     * refuses changes nothing, and the snackbar says so.
     */
    fun undo(pressed: PastSnackbar) {
        if (pressed !is PastSnackbar.AllDeleted) return
        snackbar.compareAndSet(pressed, null)
        viewModelScope.launch(work) { changing { repository.bringBack(pressed.ids) } }
    }

    /** [gone], the snackbar that showed, went away without Undo. A newer snackbar that took its place meanwhile stays. */
    fun snackbarDismissed(gone: PastSnackbar) {
        snackbar.compareAndSet(gone, null)
    }

    /** Runs [write]. If the database refuses it, nothing changed, and the snackbar says so. */
    private suspend fun <T> changing(write: suspend () -> T): T? = try {
        write()
    } catch (_: SQLException) {
        snackbar.value = PastSnackbar.CouldNotChange()
        null
    }
}
