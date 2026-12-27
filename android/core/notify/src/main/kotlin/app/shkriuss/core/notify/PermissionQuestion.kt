package app.shkriuss.core.notify

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The state of the question for notifications of [channel], once for every
 * app that asks it (docs/architecture/notifications.md, "The permission
 * and the states"): what Android allows now, and whether the app's own
 * dialog, which comes before Android's question, is open.
 *
 * It keeps the one rule that no app may break: the dialog opens only while
 * Android has not asked yet. After one answer, yes or no, it never opens
 * again. The way back is the page of [settingsIntent].
 *
 * It has no screen and no words. The app decides when it asks, and draws
 * the dialog and the line for each [NotifyState]. The ViewModel of those
 * screens holds one of these, so an open dialog stays open while the phone
 * is turned. Call it on the main thread, as a screen does.
 */
class PermissionQuestion(private val notify: Notify, private val channel: NotifyChannel) {
    private val current = MutableStateFlow(notify.state(channel))
    private val open = MutableStateFlow(false)

    /** What a screen shows about notifications, as last read from Android. */
    val permission: StateFlow<NotifyState> = current.asStateFlow()

    /** True while the app's dialog before Android's question is open. */
    val asking: StateFlow<Boolean> = open.asStateFlow()

    /**
     * Reads [permission] from Android again. The user can change it in
     * Android's settings at any moment, so call this each time the screen
     * comes to the front.
     */
    fun refresh() {
        current.value = notify.state(channel)
    }

    /**
     * Opens the app's dialog, if Android has not asked yet. Call it when
     * the app needs notifications, such as after a reminder is saved, and
     * from the button **Allow** of the app's line. It reads [permission]
     * again first, so it never asks on an old answer.
     */
    fun ask() {
        refresh()
        if (permission.value == NotifyState.NotAsked) open.value = true
    }

    /**
     * Closes the app's dialog, for each of its buttons. After "Continue"
     * the screen then starts Android's question for [Notify.PERMISSION],
     * and calls [answered] when that is over. After "Not now" nothing
     * follows, and the next [ask] opens the dialog again.
     */
    fun close() {
        open.value = false
    }

    /** Android's question was answered, yes or no. From now on [ask] opens nothing. */
    fun answered() {
        notify.permissionAnswered()
        refresh()
    }

    /** The page of Android's settings where the user allows what [permission] says is off. */
    fun settingsIntent(): Intent = notify.settingsIntent(channel)
}
