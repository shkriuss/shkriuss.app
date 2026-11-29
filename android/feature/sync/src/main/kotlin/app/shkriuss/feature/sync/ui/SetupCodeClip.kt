package app.shkriuss.feature.sync.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.first

/**
 * The setup code on Android's clipboard (docs/security/data-inventory.md,
 * Sync). **Copy** puts it there, and Sync takes it off again, so that an
 * app in front later cannot read a code that is still good. The clip
 * carries Sync's own mark, so a new process of Sync knows it too: nothing
 * about it is kept in memory or stored.
 */
object SetupCodeClip {
    /** The extra of the clip's description that marks Sync's setup code. It holds no part of the code. */
    private const val MARK = "app.shkriuss.sync.SETUP_CODE"

    /** Puts [code] on the clipboard, marked sensitive so that Android shows no preview of it, and marked as Sync's. */
    fun put(context: Context, label: String, code: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, code)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            putBoolean(MARK, true)
        }
        clipboard.setPrimaryClip(clip)
    }

    /**
     * Takes the setup code off the clipboard if it is the clip there now;
     * any other clip stays. Reads only the clip's description, never its
     * text, so Android shows no notice of a paste. Android answers only
     * while a window of Sync has focus.
     */
    fun takeBack(context: Context) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        if (clipboard.primaryClipDescription?.extras?.getBoolean(MARK) == true) clipboard.clearPrimaryClip()
    }
}

/**
 * Takes the setup code back each time the user comes back to Sync, on
 * any screen: [top] changes then, also for a return from an app beside
 * Sync in a split screen, and when Android ended Sync while the code was
 * pasted elsewhere. A window of the system that takes the focus for a
 * moment, such as Android's preview of what was copied, changes nothing.
 *
 * It waits for the focus of Sync's window, as Android shows the clipboard
 * to no app without it, and Sync's window gets it only after `onResume`.
 * A new configuration, such as a turn of the screen or a split screen,
 * starts Sync's screen again without the user leaving it: the copied code
 * then stays, unless the user had left Sync for another app before it
 * ([leftSinceTop]).
 */
@Composable
internal fun TakeSetupCodeBackEachReturn(top: Int, leftSinceTop: () -> Boolean, relaunch: RelaunchMark) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val window = LocalWindowInfo.current
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            // Only a new configuration while Sync was in front: once the user left for another app, as in a split
            // screen where both apps start again, the next return to Sync is a return like any other.
            if (event == Lifecycle.Event.ON_STOP) relaunch.newConfiguration = activity.isChangingConfigurations && !leftSinceTop()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(top) {
        // Not yet in front.
        if (top == 0) return@LaunchedEffect
        if (relaunch.newConfiguration) {
            relaunch.newConfiguration = false
            return@LaunchedEffect
        }
        snapshotFlow { window.isWindowFocused }.first { it }
        SetupCodeClip.takeBack(activity)
    }
}

/**
 * That the activity stopped for a new configuration while Sync was in
 * front: the next return is that same screen started again, not the user
 * coming back. A ViewModel, so that it lives through the new configuration
 * and no longer: a new process of Sync, after Android ended it, always
 * takes the code back.
 */
internal class RelaunchMark : ViewModel() {
    var newConfiguration = false
}

/** Takes the setup code back when the step that shows it is left, but not for a new configuration. */
@Composable
internal fun TakeSetupCodeBackWhenLeft() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        onDispose { if (!activity.isChangingConfigurations) SetupCodeClip.takeBack(activity) }
    }
}
