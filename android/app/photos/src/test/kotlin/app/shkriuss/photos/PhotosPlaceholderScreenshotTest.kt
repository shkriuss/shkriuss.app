package app.shkriuss.photos

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.waitUntilDrawn
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The line that stands in for the screens of Photos, on the real activity, in the four standard configurations. The screens delete it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosPlaceholderScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createAndroidComposeRule<PhotosActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    @Test
    fun placeholder() {
        compose.onNodeWithText("The screens of Photos are not built yet.").assertExists()
        compose.waitUntilDrawn()
        compose.onRoot().captureRoboImage("src/test/screenshots/PhotosPlaceholder_${config.name}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
