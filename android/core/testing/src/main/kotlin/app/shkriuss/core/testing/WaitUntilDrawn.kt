package app.shkriuss.core.testing

import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.junit4.ComposeTestRule

/**
 * Waits until every window has drawn what it shows now. Call it right
 * before a screenshot, in place of `waitForIdle`.
 *
 * A screenshot in a test is not drawn anew: it is the last frame of the
 * window. And Android skips a frame that comes less than about two
 * milliseconds after the one before it. A phone draws it a moment later,
 * Robolectric does not. The screenshot then shows the screen as it was one
 * frame before, for example without a line that came last. How quickly the
 * frames follow each other depends on the machine, so such a test fails
 * only now and then.
 *
 * So each window draws one more frame and says when it is done. If that
 * frame was skipped too, it draws again. Compose has nothing left to do by
 * then, so what the screen shows stays the same. It fails if a window is
 * not done after [limitMillis].
 */
fun ComposeTestRule.waitUntilDrawn(limitMillis: Long = 5_000L) {
    waitForIdle()
    val waiting = mutableSetOf<View>()
    runOnUiThread {
        waiting += WindowInspector.getGlobalWindowViews()
        waiting.toList().forEach { window -> window.viewTreeObserver.registerFrameCommitCallback { waiting -= window } }
    }
    val start = System.nanoTime()
    while (true) {
        runOnUiThread { waiting.forEach(View::invalidate) }
        waitForIdle()
        // A window that closed in the meantime draws nothing more.
        val left = waiting.count { it.isAttachedToWindow }
        if (left == 0) return
        check(System.nanoTime() - start < limitMillis * NANOS_PER_MILLI) {
            "$left of the windows did not draw within $limitMillis ms. " +
                "Is a window hidden, is its activity stopped, or does the test lack @GraphicsMode(NATIVE)?"
        }
        Thread.sleep(PAUSE_MILLIS)
    }
}

/** Longer than the time in which Android skips a second frame. */
private const val PAUSE_MILLIS = 3L

private const val NANOS_PER_MILLI = 1_000_000L
