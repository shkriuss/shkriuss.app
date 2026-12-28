package app.shkriuss.repairs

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

/** `RepairsActivity` with the one line it shows until Repairs has screens. They delete this test with the line. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsPlaceholderScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createAndroidComposeRule<RepairsActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    @Test
    fun theOneLine() {
        compose.onNodeWithText(compose.activity.getString(R.string.placeholder_line)).assertExists()
        compose.waitUntilDrawn()
        compose.onRoot().captureRoboImage("src/test/screenshots/RepairsPlaceholder_${config.name}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
