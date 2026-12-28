package app.shkriuss.shelf

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.AppLockCheck
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * With the app lock on and Shelf locked, every activity of its merged
 * manifest shows the lock screen and nothing of its own, but for the
 * screens of core/security (docs/architecture/security-screens.md, "Every
 * screen is behind the gate").
 *
 * Shelf has no sheet and no dialog yet. Each one that comes gets a test
 * here too: open it, let the app lock, and only the lock screen may show,
 * in every window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedShelfApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun everyScreenShowsOnlyTheLockScreen() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("Shelf's own screen is among those checked: $checked", ShelfActivity::class.java.name in checked)
    }
}
