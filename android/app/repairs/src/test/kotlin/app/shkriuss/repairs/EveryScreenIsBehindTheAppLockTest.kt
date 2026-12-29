package app.shkriuss.repairs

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
 * While Repairs is locked, no activity in its merged manifest shows more
 * than the lock screen, except the screens of core/security that have to
 * (docs/architecture/security-screens.md, "Every screen is behind the
 * gate"). A sheet or a dialog that Repairs gets needs its own test here:
 * the lock screen must cover it too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedRepairsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun aLockedRepairsShowsTheLockScreenAndNothingElse() {
        val screens = AppLockCheck.checkEveryScreen(compose)
        assertTrue("$screens", RepairsActivity::class.java.name in screens)
    }
}
