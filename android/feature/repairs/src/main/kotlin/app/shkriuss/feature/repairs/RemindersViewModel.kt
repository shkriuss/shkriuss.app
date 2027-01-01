package app.shkriuss.feature.repairs

import android.content.Intent
import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.notify.NotifyState
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * The ViewModel of what the screens show of the reminders: the line on
 * **Things** and **Next** while notifications cannot show, the question for
 * them, and a tap on one (docs/apps/repairs/spec.md, "Things", point 2,
 * "As in the other apps" and "The notification", point 3).
 */
class RemindersViewModel(
    private val reminders: RepairsReminders,
    private val repository: RepairsRepository,
    /** Opens a thing, or [OTHER]: [ThingViewModel.open]. */
    private val openThing: (String) -> Unit,
    /** Opens the form of an entry: [EntryFormViewModel.openEdit]. */
    private val openEntry: (String) -> Unit,
    private val work: CoroutineContext,
) : ViewModel() {
    private val permission = reminders.question()

    /** The entry whose notification was tapped, while the app lock is not open yet, or the dialog of a backup shows. */
    private var tapped: String? = null

    /**
     * Why the reminders are silent, for the line, or null for no line: they
     * can show, or none is still to come.
     *
     * - [NotifyState.NotAsked]: "Repairs may not show notifications yet.",
     *   with **Allow**.
     * - [NotifyState.Denied]: "Notifications are off for Repairs. Your
     *   reminders are silent.", with **Open settings**.
     * - [NotifyState.ChannelOff]: "Next repairs and services are turned off
     *   in Android's settings. Your reminders are silent.", with **Open
     *   settings**.
     */
    val silence: StateFlow<NotifyState?> = combine(permission.permission, reminders.isAnyToCome) { state, isAnyToCome ->
        state.takeIf { isAnyToCome && it != NotifyState.Ready }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /**
     * True while the dialog of Repairs shows, which comes before Android's
     * question: "Repairs reminds you of the next repair or service with a
     * notification. Android asks next whether Repairs may show
     * notifications."
     */
    val isAsking: StateFlow<Boolean> = permission.asking

    /** Repairs came to the front. The user can have changed Android's settings meanwhile. */
    fun check() = permission.refresh()

    /** An entry with a next one was saved, or **Allow** on the line was pressed. The dialog opens, unless Android has asked already. */
    fun ask() = permission.ask()

    /** **Continue** or **Not now** in the dialog. After **Continue**, the screen starts Android's question. */
    fun closeQuestion() = permission.close()

    /** The user answered Android's question. [ask] opens nothing from now on. */
    fun answered() = permission.answered()

    /** What **Open settings** on the line starts. */
    fun settingsIntent(): Intent = permission.settingsIntent()

    /** A tap on the notification of the entry [id] started Repairs. Nothing is read before the app lock is open ([unlocked]). */
    fun tapped(id: String) {
        tapped = id
    }

    /**
     * The app lock is open, and the screens show. After a tap, the thing of
     * the entry opens, with the form over it, where **Log it** is. If the
     * entry is deleted, not stored, or cannot be read, Repairs stays on
     * **Things**.
     */
    fun unlocked() {
        val id = tapped ?: return
        tapped = null
        viewModelScope.launch {
            val place = try {
                withContext(work) { repository.placeOf(id) }
            } catch (_: SQLException) {
                null
            } ?: return@launch
            openThing(place)
            openEntry(id)
        }
    }
}
