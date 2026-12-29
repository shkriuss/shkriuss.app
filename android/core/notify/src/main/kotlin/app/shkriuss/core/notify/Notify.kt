package app.shkriuss.core.notify

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.shkriuss.core.data.Clock
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The app class of an app that uses `core/notify` implements this.
 * Android creates the receivers of `core/notify` itself, so nothing can
 * be passed to them through a constructor. They reach the app's one
 * [Notify] through the app class instead.
 */
interface NotifyHost {
    /** The app's one [Notify], built when the app starts. */
    val notify: Notify
}

/**
 * Alarms and notifications of one app. An app builds one when it starts,
 * in its app class, and calls [start]. Nothing else in the suite talks to
 * Android's `AlarmManager` or `NotificationManager` (CLAUDE.md).
 *
 * - The app names its alarms through [AlarmSource] and calls [sync]
 *   after every change to them. `core/notify` registers them again by
 *   itself after a reboot, an app update and a change of the time or the
 *   time zone.
 * - When an alarm fires, the app's [AlarmHandler] runs and shows a
 *   notification through [notifications].
 * - A screen learns from [state] whether the user allows that
 *   notification.
 *
 * [channels] are all channels of the app. [hidesText] answers whether a
 * notification must hide its title and text now, because the app lock
 * is on. It has no default, so that no app can forget it: an app with
 * the app lock passes `AppLockWatcher.hidesNotificationText`, an app
 * without one passes `{ false }` and says so. [worker] runs everything
 * that reads the app's records, one piece at a time. The default is one
 * background thread. [buttons] gets the presses of the buttons on the
 * app's notifications (ADR 0034). An app without buttons leaves it out.
 * [review] looks at the app's notifications on screen at every start and
 * after a change of the time (see [ShownReview]). An app that needs no
 * such look leaves it out. [later] runs a step on [worker] after a
 * number of milliseconds, as the posts of [hideShownText] are spaced:
 * one timer thread waits, so [worker] runs alarms and presses in between.
 * Tests pass one that does not wait.
 * The design is in docs/architecture/notifications.md.
 *
 * The first of [channels] is also where `core/notify` shows that the app
 * could not show a reminder, when the app's handler fails.
 */
class Notify(
    context: Context,
    private val channels: List<NotifyChannel>,
    source: AlarmSource,
    handler: AlarmHandler,
    clock: Clock,
    hidesText: () -> Boolean,
    scheduler: AlarmScheduler = AlarmManagerScheduler(context.applicationContext),
    private val worker: Executor = Executors.newSingleThreadExecutor { Thread(it, "core-notify") },
    private val buttons: ButtonHandler? = null,
    private val review: ShownReview? = null,
    later: (millis: Long, step: () -> Unit) -> Unit = laterOn(worker),
) {
    init {
        require(channels.isNotEmpty()) { "An app with notifications has at least one channel" }
    }

    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    /** Shows and removes notifications. */
    val notifications = Notifications(app, hidesText, clock, takesPresses = buttons != null, later = later)

    private val alarms = AlarmSync(source, handler, notifications, scheduler, AlarmRegistry(preferences), clock) { alarm ->
        notifications.showFailure(channels.first(), alarm)
    }

    /**
     * Call once when the app starts. It tells Android the channels and
     * registers the alarms. The alarms are read on [worker], so this
     * returns at once.
     *
     * First, on [worker], the notifications already shown are posted again
     * in the hidden form if `hidesText` says so now, as [hideShownText]
     * does. The app may have stopped after the app lock was turned on and
     * before it hid them: their text must not stay in the notification
     * shade. An alarm that fired without the app's knowing comes next
     * ([AlarmHandler.onAlarm]), so that the app's [ShownReview], which then
     * looks at what is on screen, keeps its notification.
     *
     * It fails if the app class is no [NotifyHost]: the receivers could
     * not find this object then.
     */
    fun start() {
        check(app is NotifyHost) { "The app class must implement NotifyHost" }
        notifications.createChannels(channels)
        worker.execute {
            notifications.hideShown(channels)
            alarms.catchUp()
            reviewShown(timeChanged = false)
            // Android may have dropped the alarms since the app last ran.
            alarms.sync(setAll = true)
        }
    }

    /** Lets the app look at its notifications on screen. A review that fails changes nothing more. */
    private fun reviewShown(timeChanged: Boolean) {
        val look = review ?: return
        try {
            look.review(notifications.onScreen(channels), notifications, timeChanged)
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        }
    }

    /**
     * Call after every change to the app's alarms: a reminder was added,
     * changed, done or deleted, or a backup was restored. It asks the
     * [AlarmSource] and makes Android's alarms match, on [worker].
     */
    fun sync() = worker.execute { alarms.sync(setAll = false) }

    /**
     * Call when the notifications must hide their text from now on: the
     * app lock was turned on, or the user turned its notification text
     * off. The notifications already shown are posted again in the hidden
     * form, so no old text stays in the notification shade. It runs on
     * [worker], after any alarm handler that is running, and does nothing
     * if `hidesText` says no by then.
     */
    fun hideShownText() = worker.execute { notifications.hideShown(channels) }

    /** What a screen shows about notifications of [channel]. See [NotifyState]. */
    fun state(channel: NotifyChannel): NotifyState = when {
        !notifications.allowed() -> if (preferences.getBoolean(ASKED, false)) NotifyState.Denied else NotifyState.NotAsked
        notifications.isOff(channel) -> NotifyState.ChannelOff
        else -> NotifyState.Ready
    }

    /**
     * Call when Android's question for [PERMISSION] is answered, with yes
     * or with no. From then on a missing permission is
     * [NotifyState.Denied], and the app does not ask again.
     */
    fun permissionAnswered() = preferences.edit().putBoolean(ASKED, true).apply()

    /**
     * The page of Android's settings where the user allows what [state]
     * says is off: the channel's page for [NotifyState.ChannelOff], the
     * app's notification page otherwise. Start it as an activity.
     */
    fun settingsIntent(channel: NotifyChannel): Intent =
        if (state(channel) == NotifyState.ChannelOff) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }.putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)

    /**
     * An alarm fired. [done] runs when the app has handled it, and once
     * the text of shown notifications is hidden, if that is under way:
     * the receiver ends its broadcast then, so that Android keeps the app
     * running until no text the app lock hides is left in the shade.
     */
    internal fun alarmFired(id: AlarmId, done: () -> Unit) = worker.execute {
        try {
            alarms.fired(id)
        } finally {
            notifications.whenHidden(done)
        }
    }

    /**
     * A button on a notification was pressed. [done] runs when the app
     * has handled it, and once hiding is over, as for [alarmFired]. A
     * press that fails changes nothing more: the notification stays, so
     * the user can open the app.
     *
     * While the app lock hides the text there are no buttons (ADR 0034,
     * point 1). A press that comes then, from a button that an app with
     * notification access kept, does nothing: the handler is not called
     * and the notification stays. The same holds if the state of the app
     * lock cannot be read.
     *
     * A button works only while its notification is on screen (ADR 0034,
     * point 5). A press that comes once no notification with its key is
     * there, because the user swiped it away or the app or Android
     * removed it, does nothing. Only an app with notification access can
     * send one then.
     */
    internal fun buttonPressed(press: ButtonPress, done: () -> Unit) = worker.execute {
        try {
            if (notifications.mustHide()) return@execute
            if (!notifications.isOnScreen(press.key)) return@execute
            val handler = buttons
            if (handler == null) notifications.cancel(press.key) else handler.onButton(press, notifications)
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        } finally {
            notifications.whenHidden(done)
        }
    }

    /**
     * Android forgot the alarms, or the time moved. [done] runs when they
     * are registered again and the app's [ShownReview] has looked at what
     * is on screen, and once hiding is over, as for [alarmFired].
     */
    internal fun systemEvent(done: () -> Unit) = worker.execute {
        try {
            alarms.sync(setAll = true)
            reviewShown(timeChanged = true)
        } finally {
            notifications.whenHidden(done)
        }
    }

    companion object {
        /**
         * The permission a screen asks the user for before reminders can
         * show. It is the only one of this module's three that Android
         * asks the user about (docs/security/permissions.md).
         */
        const val PERMISSION: String = Manifest.permission.POST_NOTIFICATIONS

        /** The file of `core/notify` in the app's private storage. */
        private const val STORE = "app.shkriuss.core.notify"
        private const val ASKED = "permission-asked"
    }
}

/**
 * Runs a step on [worker] after a number of milliseconds. One timer thread
 * of its own waits; [worker] never does.
 */
private fun laterOn(worker: Executor): (Long, () -> Unit) -> Unit {
    val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "core-notify-timer").apply { isDaemon = true } }
    return { millis, step -> timer.schedule({ worker.execute(step) }, millis, TimeUnit.MILLISECONDS) }
}
