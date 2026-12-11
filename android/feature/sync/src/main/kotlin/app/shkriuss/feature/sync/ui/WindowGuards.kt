package app.shkriuss.feature.sync.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalView

/**
 * While it is in the composition, the screen's window blocks screenshots,
 * screen recording and the recent-apps preview (docs/apps/sync/spec.md,
 * join steps 4 and 5 and "Devices", point 3): it shows a code. A dialog drawn
 * after it takes the block over from the window, as Compose's dialogs do
 * by default. Call it before such a dialog.
 */
@Composable
internal fun BlockScreenshots() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        activity.setRecentsScreenshotEnabled(false)
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            activity.setRecentsScreenshotEnabled(true)
        }
    }
}

/**
 * While it is in the composition, the screen's window ignores a tap that
 * comes through another app's window (`filterTouchesWhenObscured`), for
 * the buttons of the two code steps (docs/apps/sync/spec.md, "Settings").
 */
@Composable
internal fun IgnoreObscuredTaps() {
    val root = LocalView.current.rootView
    DisposableEffect(root) {
        root.filterTouchesWhenObscured = true
        onDispose { root.filterTouchesWhenObscured = false }
    }
}

/**
 * Makes the window this element is drawn in ignore a tap that comes
 * through another app's window, for the dialogs whose buttons remove,
 * leave, close or show a code. Pass it as the dialog's modifier: a dialog
 * is a window of its own.
 */
internal fun Modifier.ignoresObscuredTaps(): Modifier = this then IgnoresObscuredTapsElement

private object IgnoresObscuredTapsElement : ModifierNodeElement<IgnoresObscuredTapsNode>() {
    override fun create() = IgnoresObscuredTapsNode()

    override fun update(node: IgnoresObscuredTapsNode) = Unit

    override fun equals(other: Any?) = other === this

    override fun hashCode() = 0
}

/** Sets the filter on the window it is drawn in, and again if that window's view changes. */
private class IgnoresObscuredTapsNode : Modifier.Node(), CompositionLocalConsumerModifierNode, ObserverModifierNode {
    override fun onAttach() = onObservedReadsChanged()

    override fun onObservedReadsChanged() {
        observeReads { currentValueOf(LocalView).rootView.filterTouchesWhenObscured = true }
    }
}
