package app.shkriuss.calendar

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

/**
 * The line that stands in for Calendar's screens until they are built, in
 * the four standard configurations, with the app lock off. It starts the
 * real activity, so the pictures show the window's theme and insets too.
 * The screens delete this test with its pictures.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarPlaceholderScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createAndroidComposeRule<CalendarActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    @Test
    fun placeholder() {
        compose.onNodeWithText("Calendar's screens are not built yet.").assertExists()
        compose.waitUntilDrawn()
        compose.onRoot().captureRoboImage("src/test/screenshots/CalendarPlaceholder_${config.name}.png")
    }

    /** The configurations. */
    companion object {
        /** One run for each. */
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
