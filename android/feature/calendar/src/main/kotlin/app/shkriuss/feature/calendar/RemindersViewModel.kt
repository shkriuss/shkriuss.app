package app.shkriuss.feature.calendar

import android.content.Intent
import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.notify.NotifyState
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What Month and Upcoming show about reminders that cannot show (docs/apps/calendar/spec.md, "Month", point 2). */
data class RemindersScreen(
    /**
     * Why the reminders are silent, or null for no line: notifications can
     * show, or no reminder is to come.
     *
     * - [NotifyState.NotAsked]: "Calendar may not show notifications yet."
     *   with **Allow**.
     * - [NotifyState.Denied]: "Notifications are off for Calendar. Your
     *   reminders are silent." with **Open settings**.
     * - [NotifyState.ChannelOff]: "Event reminders are turned off in
     *   Android's settings. Your reminders are silent." with **Open
     *   settings**.
     */
    val silent: NotifyState? = null,
    /**
     * True while Calendar's own dialog shows, before Android's question:
     * "Calendar reminds you of an event with a notification. Android asks
     * next whether Calendar may show notifications."
     */
    val asks: Boolean = false,
)

/**
 * The ViewModel of what belongs to the reminders on every screen: the line
 * about notifications, the question for them, and a tap on a notification
 * (docs/apps/calendar/spec.md, "The notification", point 3).
 *
 * A tap starts Calendar anew. It moves [chosenDay], and the sheet of the
 * occurrence opens, as [repository] has it then ([unlocked]).
 */
class RemindersViewModel(
    private val reminders: EventReminders,
    private val repository: CalendarRepository,
    private val chosenDay: ChosenDay,
    private val now: CalendarNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val question = reminders.question()

    /** The item of the tapped notification, until [unlocked]. On the main thread only. */
    private var tapped: String? = null

    /** What the screens show. */
    val state: StateFlow<RemindersScreen> = combine(question.permission, question.asking, reminders.anyToCome) { permission, asks, anyToCome ->
        RemindersScreen(silent = permission.takeIf { anyToCome && it != NotifyState.Ready }, asks)
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, RemindersScreen())

    /** Calendar came to the front: the user may have changed Android's settings meanwhile. */
    fun check() = question.refresh()

    /**
     * An event was saved with a reminder ([EventFormViewModel]), or **Allow**
     * on the line was pressed. The dialog opens if Android has not asked
     * yet. The event is saved either way.
     */
    fun ask() = question.ask()

    /** **Continue** or **Not now** in the dialog. After **Continue** the screen starts Android's own question. */
    fun closeQuestion() = question.close()

    /** The user answered Android. Whatever they said, [ask] opens no dialog from now on. */
    fun answered() = question.answered()

    /** What **Open settings** on the line starts, for the reason that [RemindersScreen.silent] says. */
    fun settingsIntent(): Intent = question.settingsIntent()

    /** Calendar was started by a tap on the notification of the item [id]. Nothing is read before the screens show ([unlocked]). */
    fun tapped(id: String) {
        tapped = id
    }

    /**
     * The screens show, after the app lock. After a tap, the day of the
     * occurrence is chosen in Month and [openSheet] gets it,
     * [EventSheetViewModel.open]. If it is gone, or cannot be read, or if no
     * item has that `id`, Month is on today.
     *
     * Both wait [untilNoDialogShows] of a backup or a restore: the sheet
     * would lie over that dialog, and its **Delete** would change what the
     * backup reads. Which occurrence is meant is looked up before the wait,
     * because a restore forgets what the notification was about. What is
     * stored for it is read after the wait, because a restore can change it.
     */
    fun unlocked(untilNoDialogShows: suspend () -> Unit, openSheet: (Occurrence) -> Unit) {
        val id = tapped ?: return
        tapped = null
        chosenDay.today()
        viewModelScope.launch(work) {
            val opened = try {
                val ref = reminders.occurrenceOf(id)?.ref ?: return@launch
                untilNoDialogShows()
                repository.findOpened(ref)
            } catch (_: SQLException) {
                null
            } ?: return@launch
            val occurrence = Occurrences.of(opened.item, opened.originalDay, opened.calendar, now.reading.value.zone)
            chosenDay.choose(ShownDays.held(occurrence.firstDay))
            openSheet(occurrence)
        }
    }
}
