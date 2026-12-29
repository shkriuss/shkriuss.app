package app.shkriuss.core.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import app.shkriuss.core.data.Clock

/**
 * One notification to show.
 *
 * [key] names it inside the app, usually the `id` of its record. Showing
 * a notification with a key that is already on screen replaces that one.
 * [title] and [text] are user content: they go to Android to be shown and
 * nowhere else. [smallIcon] is a drawable resource of the app, in one
 * colour. [open] is the screen of this app that a tap opens, as an
 * explicit intent. [atMillis] is the time the notification shows, usually
 * the time of the alarm.
 *
 * [buttons] are at most three buttons (ADR 0034). They show only while
 * the text is shown. [endsAtMillis], if set, is the moment Android
 * removes the notification by itself, such as the next midnight, so that
 * yesterday's numbers never show as today's. A [quiet] one makes no new
 * sound or vibration when it replaces one with the same key: it is the
 * same notification shown again, for example with a new end.
 */
class ShkNotification(
    val key: String,
    val channel: NotifyChannel,
    val title: String,
    val text: String?,
    val smallIcon: Int,
    val open: Intent,
    val atMillis: Long,
    val buttons: List<ShkNotificationButton> = emptyList(),
    val endsAtMillis: Long? = null,
    val quiet: Boolean = false,
)

/**
 * One notification of the app that is on screen: its [key], its time
 * [atMillis], its end [endsAtMillis] if it has one, and the value each of
 * its buttons carries, by the button's action, in [buttonValues]. It is
 * [hidden] while it shows the hidden form, which has no buttons, so
 * none. A hidden one stays hidden: the app does not show it again with
 * its text. Never its text: `core/notify` does not read it back.
 */
data class OnScreen(
    val key: String,
    val atMillis: Long,
    val endsAtMillis: Long?,
    val buttonValues: Map<String, Long> = emptyMap(),
    val hidden: Boolean = false,
)

/**
 * Shows and removes the notifications of an app. The only place in the
 * suite that talks to Android's `NotificationManager` (CLAUDE.md).
 *
 * Nothing here checks whether the user allows notifications. Android
 * drops a notification that is not allowed without an error. A screen
 * finds out with `Notify.state`.
 *
 * While [hidesText] says yes, a notification shows only the name of its
 * channel and a fixed text, never the title and text the app gave it, and
 * no buttons (docs/architecture/notifications.md, ADR 0034). If
 * [hidesText] fails, the text is hidden too. [takesPresses] is true when
 * the app gave `Notify` a [ButtonHandler]: only then may a notification
 * have buttons. [later] runs a step of [hideShown] after a number of
 * milliseconds, on the worker of `core/notify`, which does not wait in
 * between. With [showsNothing], [show] changes nothing on screen
 * ([showingNothing]).
 */
class Notifications internal constructor(
    private val context: Context,
    private val hidesText: () -> Boolean,
    private val clock: Clock,
    private val takesPresses: Boolean = false,
    internal val showsNothing: Boolean = false,
    private val later: (millis: Long, step: () -> Unit) -> Unit,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /**
     * Shows [notification], or replaces the one with the same key.
     *
     * On a locked screen Android shows its text only if the user lets
     * the lock screen show all notification content. While the app lock
     * hides the text, the notification shows the channel's name and
     * "The app lock hides this notification" instead, everywhere, with no
     * buttons. Each button asks Android for the phone's unlock before it
     * runs (ADR 0034, point 2).
     *
     * A notification whose [ShkNotification.endsAtMillis] has passed is
     * not shown, and one with the same key is removed.
     *
     * In the handler of an alarm that fired before, this shows nothing and
     * leaves what is on screen as it is ([AlarmHandler.onAlarm]).
     */
    fun show(notification: ShkNotification) {
        require(notification.open.component?.packageName == context.packageName) {
            "A notification opens a screen of this app, named by an explicit intent"
        }
        require(notification.buttons.size <= MOST_BUTTONS) { "A notification has at most $MOST_BUTTONS buttons" }
        require(notification.buttons.map { it.action }.toSet().size == notification.buttons.size) {
            "Each button of a notification has its own action"
        }
        require(notification.buttons.isEmpty() || takesPresses) {
            "An app that puts buttons on its notifications passes a ButtonHandler to Notify"
        }
        if (showsNothing) return
        val endsAt = notification.endsAtMillis
        val end = endsAt?.let(::endOf)
        if (endsAt != null && end == null) {
            cancel(notification.key)
            return
        }
        // The identifier makes Android keep one tap target for each key.
        val tap = PendingIntent.getActivity(
            context,
            0,
            Intent(notification.open).setIdentifier(notification.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hidden = mustHide()
        val builder = builder(notification.channel.id, notification.atMillis, tap, end)
            .setSmallIcon(notification.smallIcon)
            .setContentTitle(if (hidden) context.getString(notification.channel.name) else notification.title)
            .setContentText(if (hidden) context.getString(R.string.notify_text_hidden) else notification.text)
        if (hidden) builder.addExtras(Bundle().apply { putBoolean(EXTRA_HIDDEN, true) })
        if (notification.quiet) builder.setOnlyAlertOnce(true)
        // No buttons while the text is hidden: a label such as "Drank 250 ml" can show what the app lock hides.
        if (!hidden) notification.buttons.forEach { builder.addAction(action(notification, it)) }
        if (!hidden && notification.buttons.isNotEmpty()) {
            // Kept for onScreen, so that the app can show it again with the same buttons.
            builder.addExtras(
                Bundle().apply {
                    putStringArray(EXTRA_BUTTON_ACTIONS, notification.buttons.map { it.action }.toTypedArray())
                    putLongArray(EXTRA_BUTTON_VALUES, notification.buttons.map { it.value }.toLongArray())
                },
            )
        }
        manager.notify(notification.key, NOTIFICATION_ID, builder.build())
    }

    /**
     * The same notifications, but [show] shows nothing. For the handler of
     * an alarm that fired before: the user had that reminder.
     */
    internal fun showingNothing(): Notifications =
        Notifications(context, hidesText, clock, takesPresses, showsNothing = true, later)

    /**
     * Posts every notification of [channels] that is on screen again, in
     * the hidden form: the same key, tap target, icon, time and end, no
     * buttons, and no new sound or vibration. One that is in the hidden
     * form already stays as it is. Does nothing if the text is not to be
     * hidden.
     *
     * Android drops an update of a notification that comes when an app
     * posts more than about five a second, and the old text stays. So the
     * posts come [PACE_MILLIS] apart, each as a step of its own through
     * [later]: alarms and presses run on the worker in between. Each is
     * read again just before it is posted: meanwhile the app may have
     * removed it, for example for a deleted reminder, and it must not come
     * back. Then, after [SETTLE_MILLIS], any of them that still shows the
     * old form is removed: the text must leave the notification shade,
     * also at the cost of the notification. A post that fails counts as
     * one that Android dropped: the run goes on, and that check removes
     * it. A removal that fails does not stop the others. If a step fails,
     * or [later] cannot take the next one, the check runs at once and the
     * run ends. A step finds nothing more to do once
     * the text is no longer to be hidden.
     */
    internal fun hideShown(channels: List<NotifyChannel>) {
        hidingRuns++
        step(channels) { hideFrom(manager.activeNotifications.map { it.tag to it.id }, channels, anyPosted = false) }
    }

    /**
     * Runs [whenDone] once no run of [hideShown] has a step still to
     * come: at once, or after the last step. A receiver of `core/notify`
     * ends its broadcast with it, so that Android keeps the app running
     * until the text has left the notification shade. On the worker only.
     */
    internal fun whenHidden(whenDone: () -> Unit) {
        if (hidingRuns == 0) whenDone() else waitingForHiding += whenDone
    }

    /** How many runs of [hideShown] have a step still to come. Read and changed on the worker only. */
    private var hidingRuns = 0

    /** What [whenHidden] holds back until [hidingRuns] is 0 again. */
    private val waitingForHiding = mutableListOf<() -> Unit>()

    /** One step of [hideShown] that comes [millis] after the last: [work] gives the next one, or null. */
    private class HidingStep(val millis: Long, val work: () -> HidingStep?)

    /**
     * Runs [work] and asks for the step it gives. A step that fails, or a
     * next step that [later] cannot take, ends the run, so nothing waits
     * forever. Before that, every notification of [channels] that still
     * shows its old form is removed, as at the end of a run.
     */
    private fun step(channels: List<NotifyChannel>, work: () -> HidingStep?) {
        val next = try {
            work()
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
            removeOldFormsNow(channels)
            null
        }
        if (next == null) {
            hidingEnded()
            return
        }
        try {
            later(next.millis) { step(channels, next.work) }
        } catch (_: Exception) {
            // No later step: the posts still to come never come, so their old forms go now.
            removeOldFormsNow(channels)
            hidingEnded()
        }
    }

    /** [removeOldForms] at once, for a run that cannot go on. If that fails too, nothing more can be done. */
    private fun removeOldFormsNow(channels: List<NotifyChannel>) {
        try {
            removeOldForms(channels)
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        }
    }

    /** One run of [hideShown] is over. Once none is left, what waited runs. */
    private fun hidingEnded() {
        hidingRuns--
        if (hidingRuns > 0) return
        val waiting = waitingForHiding.toList()
        waitingForHiding.clear()
        waiting.forEach { it() }
    }

    /** The step of [hideShown] that goes on from the first of [keys]. It gives the next step, or null. */
    private fun hideFrom(keys: List<Pair<String?, Int>>, channels: List<NotifyChannel>, anyPosted: Boolean): HidingStep? {
        if (!mustHide()) return null
        keys.forEachIndexed { index, (tag, id) ->
            val posted = try {
                hideOne(tag, id, channels)
            } catch (_: Exception) {
                // As if Android dropped it: the check after the last step removes its old form.
                true
            }
            if (!posted) return@forEachIndexed
            val rest = keys.drop(index + 1)
            return if (rest.isEmpty()) {
                HidingStep(SETTLE_MILLIS) { removeOldForms(channels); null }
            } else {
                HidingStep(PACE_MILLIS) { hideFrom(rest, channels, anyPosted = true) }
            }
        }
        return if (anyPosted) HidingStep(SETTLE_MILLIS) { removeOldForms(channels); null } else null
    }

    /** Posts the notification [tag] again in the hidden form, as it is now. True if it was posted. */
    private fun hideOne(tag: String?, id: Int, channels: List<NotifyChannel>): Boolean {
        val shown = manager.activeNotifications.firstOrNull { it.tag == tag && it.id == id } ?: return false
        val old = shown.notification
        val channel = channels.firstOrNull { it.id == old.channelId } ?: return false
        val endsAt = old.extras.getLong(EXTRA_ENDS_AT, 0L).takeIf { it > 0L }
        val end = endsAt?.let(::endOf)
        if (endsAt != null && end == null) {
            manager.cancel(shown.tag, shown.id)
            return false
        }
        // Already hidden: nothing to post, and nothing to wait for. A start while the text is hidden waits for none.
        if (old.extras.getBoolean(EXTRA_HIDDEN, false)) return false
        // A new builder carries no button of the old notification.
        val built = builder(channel.id, old.`when`, old.contentIntent, end)
            .setSmallIcon(old.smallIcon)
            .setContentTitle(context.getString(channel.name))
            .setContentText(context.getString(R.string.notify_text_hidden))
            .setOnlyAlertOnce(true)
            .addExtras(Bundle().apply { putBoolean(EXTRA_HIDDEN, true) })
            .build()
        manager.notify(shown.tag, shown.id, built)
        return true
    }

    /**
     * Removes every notification of [channels] that still shows its old
     * form, while the text is to be hidden. A removal that Android refuses
     * does not stop the others.
     */
    private fun removeOldForms(channels: List<NotifyChannel>) {
        // Only while the text is still to be hidden: a notification shown since, with its text, stays.
        if (!mustHide()) return
        manager.activeNotifications
            .filter { shown -> channels.any { it.id == shown.notification.channelId } }
            .filterNot { it.notification.extras.getBoolean(EXTRA_HIDDEN, false) }
            .forEach { shown ->
                try {
                    manager.cancel(shown.tag, shown.id)
                } catch (_: Exception) {
                    // Nothing is logged in core/notify (hard rule 10). The next one is still removed.
                }
            }
    }

    /** The notifications of [channels] that are on screen now, without their text. */
    internal fun onScreen(channels: List<NotifyChannel>): List<OnScreen> = manager.activeNotifications
        .filter { shown -> shown.tag != null && channels.any { it.id == shown.notification.channelId } }
        .map { shown ->
            val extras = shown.notification.extras
            OnScreen(
                key = shown.tag,
                atMillis = shown.notification.`when`,
                endsAtMillis = extras.getLong(EXTRA_ENDS_AT, 0L).takeIf { it > 0L },
                buttonValues = buttonValuesOf(extras),
                hidden = extras.getBoolean(EXTRA_HIDDEN, false),
            )
        }

    /**
     * True if a notification with [key] is on screen now. Not once the
     * user swiped it away, or the app or Android removed it.
     */
    internal fun isOnScreen(key: String): Boolean =
        manager.activeNotifications.any { it.tag == key && it.id == NOTIFICATION_ID }

    /** The value of each button, by its action, as [show] kept them. None in the hidden form. */
    private fun buttonValuesOf(extras: Bundle): Map<String, Long> {
        val actions = extras.getStringArray(EXTRA_BUTTON_ACTIONS) ?: return emptyMap()
        val values = extras.getLongArray(EXTRA_BUTTON_VALUES) ?: return emptyMap()
        return actions.zip(values.toList()).toMap()
    }

    /**
     * Shows that the app could not show the reminder of [alarm], in its
     * place: the name of [channel] and the fixed text "A reminder could
     * not be shown. Open the app to see it.", with no buttons and nothing
     * of the app's own. Its key is the alarm's id, so the app's next
     * notification for that alarm replaces it. A tap starts the app anew
     * on its start screen, with the alarm's id as the intent's identifier,
     * as a tap on a reminder of the apps does: a screen of the app that is
     * open closes, so no second one opens on top of it. This is the
     * owner's decision (docs/architecture/notifications.md, "How alarms
     * are kept right").
     */
    internal fun showFailure(channel: NotifyChannel, alarm: Alarm) {
        val start = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val tap = start?.let {
            PendingIntent.getActivity(
                context,
                0,
                Intent(it).setIdentifier(alarm.id.value).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val built = builder(channel.id, alarm.atMillis, tap, end = null)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(channel.name))
            .setContentText(context.getString(R.string.notify_reminder_failed))
            .build()
        manager.notify(alarm.id.value, NOTIFICATION_ID, built)
    }

    /** True if the text must be hidden now. An answer that cannot be had counts as yes. */
    internal fun mustHide(): Boolean = try {
        hidesText()
    } catch (_: Exception) {
        true
    }

    /** The end of a notification, [atMillis], and how long it is from now, [inMillis]: always more than 0. */
    private class End(val atMillis: Long, val inMillis: Long)

    /**
     * The end at [endsAt], or null if it has come. One reading of the
     * clock decides both: to Android, a timeout of 0 or less means no end
     * at all, so a second reading at the end would keep the notification.
     */
    private fun endOf(endsAt: Long): End? = (endsAt - clock.nowMillis()).takeIf { it > 0L }?.let { End(endsAt, it) }

    /** The parts every notification of the suite shares. */
    private fun builder(channelId: String, atMillis: Long, tap: PendingIntent?, end: End?): Notification.Builder {
        val builder = Notification.Builder(context, channelId)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setWhen(atMillis)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (end != null) {
            // Android counts the timeout from the moment it is posted, so the end is kept, to post it again with the same end.
            builder.setTimeoutAfter(end.inMillis)
            builder.addExtras(Bundle().apply { putLong(EXTRA_ENDS_AT, end.atMillis) })
        }
        return builder
    }

    /**
     * One button: a broadcast to [ButtonReceiver] of this app, which no
     * other app can make. Android's own notification list sends it after
     * the phone's unlock. Its identifier keeps one pending intent for each
     * key, action and time, so the button of an older notification keeps
     * its own time and value. It carries the key, the action, the time
     * and the value, and no text (ADR 0034, point 7).
     */
    private fun action(notification: ShkNotification, button: ShkNotificationButton): Notification.Action {
        val press = PendingIntent.getBroadcast(
            context,
            0,
            ButtonReceiver.intentFor(context, ButtonPress(notification.key, button.action, notification.atMillis, button.value)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(Icon.createWithResource(context, notification.smallIcon), button.label, press)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Removes the notification with this key. Nothing happens if there is none. */
    fun cancel(key: String) = manager.cancel(key, NOTIFICATION_ID)

    /**
     * Tells Android about [channels]. Safe to repeat: a channel that
     * exists keeps the user's choices and only takes the new name and
     * description, for example after a change of language.
     */
    internal fun createChannels(channels: List<NotifyChannel>) {
        manager.createNotificationChannels(
            channels.map { channel ->
                NotificationChannel(channel.id, context.getString(channel.name), channel.importance.level).apply {
                    description = context.getString(channel.description)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            },
        )
    }

    /** True if the user allows this app to show notifications at all. */
    internal fun allowed(): Boolean = manager.areNotificationsEnabled()

    /** True if the user turned this one channel off. */
    internal fun isOff(channel: NotifyChannel): Boolean =
        manager.getNotificationChannel(channel.id)?.importance == NotificationManager.IMPORTANCE_NONE

    internal companion object {
        /** Notifications are told apart by their key, the tag, alone. */
        const val NOTIFICATION_ID = 0

        /** Android shows three buttons at most. */
        const val MOST_BUTTONS = 3

        /** The end of a notification, kept in it, in milliseconds since 1970. A time, never content. */
        const val EXTRA_ENDS_AT = "app.shkriuss.core.notify.ENDS_AT"

        /** Set on a notification posted in the hidden form. A mark, never content. */
        const val EXTRA_HIDDEN = "app.shkriuss.core.notify.HIDDEN"

        /** The actions of a notification's buttons, in order, kept with [EXTRA_BUTTON_VALUES]. Never labels. */
        const val EXTRA_BUTTON_ACTIONS = "app.shkriuss.core.notify.BUTTON_ACTIONS"

        /** The values the buttons carry, in the order of [EXTRA_BUTTON_ACTIONS]. */
        const val EXTRA_BUTTON_VALUES = "app.shkriuss.core.notify.BUTTON_VALUES"

        /** How far apart [hideShown] posts its notifications: four a second, below Android's limit of about five. */
        const val PACE_MILLIS = 250L

        /** How long [hideShown] waits for Android to take its posts, before it looks at the shade again. */
        const val SETTLE_MILLIS = 1_000L
    }
}
