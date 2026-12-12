package app.shkriuss.core.security

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.shkriuss.core.crypto.AppLockRead
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.ShkCrypto
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the gate of every screen of an app shows ([AppLockGate]). */
enum class AppGate {
    /** The state of the app lock is not read yet. The gate shows nothing. */
    CHECKING,

    /** The app lock is off, or the app is unlocked. The screen shows. */
    OPEN,

    /**
     * The app lock is on and the app is locked, or the state of the app
     * lock cannot be read. Nothing of the screen shows until the system
     * prompt.
     */
    LOCKED,
}

/** What the gate tells the user once, in a dialog over the screen. */
enum class AppLockNotice {
    /** The screen lock was removed while the app lock was on. The app's files stay closed until the words are entered. */
    RESET,

    /** The app lock went off without the user turning it off: the screen lock was removed while the app was unlocked. */
    TURNED_OFF,
}

/**
 * Decides when the optional app lock locks the app, and what every window
 * of the app hides (docs/architecture/security-screens.md, "When the app
 * locks"). While the app is locked, every window of the app hides other
 * apps' windows ("Overlays and accessibility services"). The app class
 * builds one and calls [start] in its `onCreate`, and hands it out
 * through [SecurityHost.appLock]. Every screen of the app puts its
 * content in [AppLockGate], which shows what [gate] says.
 *
 * It locks:
 *
 * 1. When the app leaves the screen, if the user chose "When it leaves
 *    the screen", or if the phone's screen turned off with the app on it.
 * 2. When the app comes back after it was away for the chosen time. The
 *    time is counted with [elapsed], a clock the user cannot change. The
 *    lock comes before Android draws the window again.
 * 3. After Android stopped the app: the file keys are then not in memory.
 *
 * The screen-off broadcast is a help only. Android holds it back while
 * the app waits in the background. One that comes after the screen is on
 * again is ignored, because a lock then would show the content first and
 * lock after.
 *
 * With the app lock off it drops the file keys whenever the app leaves
 * the screen. They load again without a prompt.
 *
 * While the first bytes of the `file-key` keyset file cannot be read, the
 * app cannot tell whether its app lock is on (`AppLock.isStateCertain`).
 * If the phone has a screen lock, it may be on, and it counts as on: the
 * gate needs a system prompt, which has no key then, the app locks when
 * it leaves the screen, and Android keeps no picture of it. The file keys
 * stay closed until the words repair the file.
 *
 * [onTextHidden] runs on the main thread when notifications must hide
 * their text from now on: the app passes `{ notify.hideShownText() }`,
 * or null if it shows no notifications. Then the app lock screen leaves
 * out the choice "Show the text in notifications", which would do
 * nothing. It has no default, so that no app can forget it. Everything
 * else runs on the main thread, except the reads of the keys, which run
 * on [background].
 */
class AppLockWatcher(
    private val app: Application,
    private val crypto: ShkCrypto,
    private val onTextHidden: (() -> Unit)?,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val background: Executor = Executors.newSingleThreadExecutor { Thread(it, "core-security") },
    private val main: Executor = app.mainExecutor,
) {
    private val settings = AppLockSettings(app)
    private val power = app.getSystemService(PowerManager::class.java)

    private val gateFlow = MutableStateFlow(AppGate.CHECKING)

    /** What the gate shows now. A screen's ViewModel can wait for [AppGate.OPEN] to go on with work that needs the file keys. */
    val gate: StateFlow<AppGate> = gateFlow.asStateFlow()

    /** [gate] as Compose state, so that a change made in an activity callback is drawn in the next frame. */
    internal var gateNow by mutableStateOf(AppGate.CHECKING)
        private set

    /** The notice the gate shows, or null. */
    internal var notice by mutableStateOf<AppLockNotice?>(null)
        private set

    /** Counts the locks, so that the gate shows the system prompt by itself once for each. */
    internal var locks by mutableIntStateOf(0)
        private set

    /** True while the state of the app lock cannot be read for certain. The lock screen then says so. */
    internal var unsureNow by mutableStateOf(false)
        private set

    // All of this is read and written on the main thread only.
    private var known: AppLockState? = null
    private var readFailed = false
    private var textHiddenForUncertainty = false
    private var locked = true

    /** Counts every lock, also one with the app lock off. An unlock counts only if no lock came after its prompt. */
    private var lockings = 0

    /**
     * True from a lock until a prompt unlocks the app or the app lock is turned on. Until then a read of the keys
     * cannot open the gate: the file keys of a prompt that came too late can be in memory for a moment.
     */
    private var onlyAPromptUnlocks = false
    private var generation = 0
    private var resetAnnounced = false
    private val activities = mutableSetOf<Activity>()
    private var startedActivities = 0
    private var changingConfigurations = false
    private var leftAt: Long? = null
    private var isStarted = false

    /**
     * Call once, in the app class's `onCreate`, before any screen starts.
     * The gate of a screen that started before refuses to show anything.
     *
     * It also turns off Compose's smart selection for the whole app: a
     * long press in a text field would otherwise hand the field's text to
     * Android's text classifier, and in the field of a recovery word that
     * text is a word ("Screens that show or take the words" in
     * crypto-design.md). It is set before any screen is drawn.
     */
    @OptIn(ExperimentalFoundationApi::class)
    fun start() {
        check(!isStarted) { "AppLockWatcher.start() runs once" }
        isStarted = true
        ComposeFoundationFlags.isSmartSelectionEnabled = false
        app.registerActivityLifecycleCallbacks(callbacks)
        app.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    /**
     * True if notifications must hide their title and text now: the app
     * lock is on, and the user did not ask to show the text. Also true if
     * the state of the app lock cannot be read, or is not certain because
     * the first bytes of the `file-key` keyset file cannot be read. Any
     * thread may call it; `core/notify` calls it on its worker thread.
     */
    fun hidesNotificationText(): Boolean = try {
        // One read decides: a read that fails between two would make the state look certainly off.
        val appLock = crypto.appLock.read()
        !appLock.isCertain || (appLock.state == AppLockState.ON && !settings.notificationText)
    } catch (_: Exception) {
        true
    }

    /** True if [activity] started after [start]. The gate checks it. */
    internal fun knows(activity: Activity): Boolean = activity in activities

    /** Reads the state of the app lock again, on [background]. With [announce] false, a change shows no notice. */
    internal fun refresh(announce: Boolean = true) {
        val asked = generation
        background.execute {
            val read = try {
                val appLock = crypto.appLock.read()
                Read(appLock.state, appLock.isLocked, appLock.isCertain, crypto.appLockMayBeOnUnseen(appLock))
            } catch (_: Exception) {
                null
            }
            main.execute { take(read, asked, announce) }
        }
    }

    /**
     * The mark of a system prompt that unlocks the app. A lock screen
     * takes it on the main thread before its prompt shows, and hands it
     * to [unlocked] when the prompt's file keys are in memory.
     */
    internal fun unlockMark(): Int = lockings

    /**
     * A system prompt unlocked the app: the file keys are in memory.
     * [mark] is what [unlockMark] gave before the prompt showed.
     *
     * The unlock counts only if the app has not locked since. Otherwise
     * the file keys leave memory again, the gate stays locked, and the
     * lock screen shows its prompt again as after any lock. It runs on the
     * main thread, where every lock runs, so no lock can come between the
     * check and the answer. Returns true if the unlock counts.
     */
    internal fun unlocked(mark: Int): Boolean {
        if (mark != lockings) {
            // A newer prompt may have unlocked the app meanwhile. The keys in memory are then its keys, and they stay.
            if (locked) dropFileKeys()
            return false
        }
        generation++
        locked = false
        onlyAPromptUnlocks = false
        publish()
        refresh()
        return true
    }

    /**
     * The app lock was turned on. The app is unlocked, unless it locked
     * after the last prompt was asked for: [mark] is what [unlockMark]
     * gave on the main thread before that prompt showed. Then the file
     * keys that turning it on put in memory leave it again, and the gate
     * stays locked, as after any lock.
     */
    internal fun turnedOn(mark: Int) {
        generation++
        known = AppLockState.ON
        if (mark == lockings) {
            locked = false
            onlyAPromptUnlocks = false
            publish()
        } else {
            dropFileKeys()
        }
        applyFlagsToAll()
        if (!settings.notificationText) onTextHidden?.invoke()
        refresh()
    }

    /** The user turned the app lock off. */
    internal fun turnedOff() {
        generation++
        known = AppLockState.OFF
        publish()
        applyFlagsToAll()
        refresh()
    }

    /** The user closed the notice. */
    internal fun dismissNotice() {
        notice = null
    }

    /** When the app locks after it left the screen. */
    internal var lockAfter: LockAfter
        get() = settings.lockAfter
        set(value) {
            settings.lockAfter = value
        }

    /** True if every window of the app blocks screenshots and shows blank in the recent apps. */
    internal var blocksScreenshots: Boolean
        get() = settings.blockScreenshots
        set(value) {
            settings.blockScreenshots = value
            applyFlagsToAll()
        }

    /** True if notifications show their text while the app lock is on. */
    internal var showsNotificationText: Boolean
        get() = settings.notificationText
        set(value) {
            settings.notificationText = value
            if (!value && known == AppLockState.ON) onTextHidden?.invoke()
        }

    /** False for an app that shows no notifications: the app lock screen then offers no choice about their text. */
    internal val showsNotifications: Boolean
        get() = onTextHidden != null

    private class Read(val state: AppLockState, val isLocked: Boolean, val isCertain: Boolean, val unsure: Boolean)

    private fun take(read: Read?, asked: Int, announce: Boolean) {
        // A read that started before a lock, an unlock or a turn of the app lock on or off by this thread is older than what
        // the watcher knows now. Its "off" could open the gate of an app that just locked. So it counts for nothing, and the
        // keys are read again.
        if (asked != generation) {
            refresh(announce)
            return
        }
        // While the state is not certain, or cannot be read at all, notifications hide their text (hidesNotificationText).
        // Those shown before lose it too, once: also those of an earlier run of the app.
        val certain = read?.isCertain ?: false
        val hideShownText = !certain && !textHiddenForUncertainty
        textHiddenForUncertainty = !certain
        if (read == null) {
            // Unknown at the start counts as locked: nothing shows, and the lock screen offers to try again.
            if (known == null) readFailed = true
            publish()
            if (hideShownText) onTextHidden?.invoke()
            return
        }
        readFailed = false
        val before = known
        val wasUnsure = unsureNow
        known = read.state
        unsureNow = read.unsure
        // A state that cannot be read counts as on. Only a prompt opens the gate then, or a lock shuts it: a read changes
        // nothing. At the start the app is locked.
        locked = if (unsureNow) locked || onlyAPromptUnlocks else read.isLocked || onlyAPromptUnlocks
        // "Off" read from a file whose first bytes cannot be read says nothing about the app lock.
        val turnedOff = before == AppLockState.ON && read.state == AppLockState.OFF && !unsureNow
        if (announce && turnedOff) notice = AppLockNotice.TURNED_OFF
        if (announce && read.state == AppLockState.RESET && !resetAnnounced) {
            resetAnnounced = true
            notice = AppLockNotice.RESET
        }
        publish()
        if (before != read.state || wasUnsure != unsureNow) applyFlagsToAll()
        if (hideShownText) onTextHidden?.invoke()
    }

    private fun publish() {
        val next = when {
            known == null -> if (readFailed) AppGate.LOCKED else AppGate.CHECKING
            (known == AppLockState.ON || unsureNow) && locked -> AppGate.LOCKED
            else -> AppGate.OPEN
        }
        val lockChanged = (gateNow == AppGate.LOCKED) != (next == AppGate.LOCKED)
        gateNow = next
        gateFlow.value = next
        // The lock screen hides other apps' windows, so it is set before the lock screen is drawn.
        if (lockChanged) applyFlagsToAll()
    }

    /** Locks the app at once. A prompt that showed before this lock no longer unlocks it ([unlocked]). */
    private fun lockNow() {
        lockings++
        dropFileKeys()
    }

    /** Drops the file keys at once. With the app lock on, the gate shows the lock screen. */
    private fun dropFileKeys() {
        // With the app lock off this is what the design asks when the screen turns off: the keys load again without a prompt.
        crypto.appLock.lock()
        generation++
        locked = true
        onlyAPromptUnlocks = true
        if (known == AppLockState.ON || unsureNow) locks++
        publish()
    }

    /** The last started screen of the app stopped: the app left the screen. */
    private fun left() {
        if (known == AppLockState.ON && settings.lockAfter != LockAfter.LEAVING && power.isInteractive) {
            leftAt = elapsed()
        } else {
            // The app lock is off, or it locks on leaving, or the phone's screen turned off with the app on it.
            lockNow()
        }
    }

    /** The first screen of the app starts again, before Android draws it. */
    private fun cameBack() {
        if (changingConfigurations) {
            changingConfigurations = false
            return
        }
        val left = leftAt ?: return
        leftAt = null
        if (known == AppLockState.ON && elapsed() - left >= settings.lockAfter.millis) lockNow()
    }

    private fun applyFlags(activity: Activity) {
        // While the lock screen shows, no other app may draw over it, for example a fake system prompt. The screens
        // of this module hide other apps' windows themselves, always.
        if (activity !is ShieldedScreen) hideOtherAppsWindows(activity, hide = gateNow == AppGate.LOCKED)
        // The recovery key screens block everything themselves (secureWindow).
        if (activity is WordsScreen) return
        val block = settings.blockScreenshots
        if (block) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        activity.setRecentsScreenshotEnabled(allowsRecentsPicture())
    }

    /**
     * True if Android may keep a picture of the app, which it shows in the
     * recent apps and on the way back. Never while the app lock is on, while
     * its state cannot be read, or while the user blocks screenshots.
     */
    internal fun allowsRecentsPicture(): Boolean =
        !settings.blockScreenshots && known != null && known != AppLockState.ON && !unsureNow

    private fun applyFlagsToAll() = activities.forEach(::applyFlags)

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
            activities += activity
            applyFlags(activity)
        }

        override fun onActivityPreStarted(activity: Activity) {
            if (startedActivities++ == 0) cameBack()
        }

        override fun onActivityStarted(activity: Activity) = refresh()

        override fun onActivityStopped(activity: Activity) {
            if (--startedActivities > 0) return
            if (activity.isChangingConfigurations) changingConfigurations = true else left()
        }

        override fun onActivityDestroyed(activity: Activity) {
            activities -= activity
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && !power.isInteractive) lockNow()
        }
    }
}

/** A screen of this module that shows or takes the recovery words and blocks everything itself with [secureWindow]. */
internal interface WordsScreen : ShieldedScreen

/**
 * True if the app lock may be on though its key file cannot say so
 * (`AppLock.isStateCertain`). It can be on only while the phone has a
 * screen lock: removing it deletes the Lock key. Without one, the gate
 * has nothing to wait for, and no prompt could open it. The watcher and
 * the app lock screen ask it, with the [read] their decision comes from.
 */
internal fun ShkCrypto.appLockMayBeOnUnseen(read: AppLockRead = appLock.read()): Boolean = !read.isCertain && status().hasScreenLock

/**
 * True if the app lock is on, was reset, or may be on ([appLockMayBeOnUnseen]).
 * The words and the handover ask it before they store keys: storing repairs a
 * damaged key file, and the app lock is off afterwards ([appLockIsSurelyOff]).
 */
internal fun ShkCrypto.appLockMayBeOn(): Boolean = appLock.read().let { it.state != AppLockState.OFF || appLockMayBeOnUnseen(it) }

/** True if the app lock is off, and its key file says so. */
internal fun ShkCrypto.appLockIsSurelyOff(): Boolean = appLock.read().let { it.state == AppLockState.OFF && it.isCertain }
