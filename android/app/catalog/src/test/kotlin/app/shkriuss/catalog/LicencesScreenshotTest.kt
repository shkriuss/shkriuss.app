package app.shkriuss.catalog

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.tapAsTalkBack
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of the Licences screen of `core/design` with the sample
 * parts of the page "Licences screen", in the four standard
 * configurations: the list, and the notice of the part with the long name
 * and the long licence. On the tablet the notice is beside the list, so
 * both parts of the screen scroll, each to its end.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LicencesScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createAndroidComposeRule<CatalogActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    @Test
    fun theListAndANotice() {
        listOf(CatalogPage.LicencesScreen.title, R.string.sample_licences_open).forEach(::tap)
        capture("LicencesList")
        tap(R.string.sample_part_letters)
        capture("LicencesNotice")
    }

    private fun tap(id: Int) {
        compose.onNode(hasText(compose.activity.getString(id))).performScrollTo().tapAsTalkBack()
    }

    private fun capture(name: String) = compose.captureWholeScreen(name, config) { path -> compose.onRoot().captureRoboImage(path) }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<Array<Any>> = ScreenshotConfig.all().map { arrayOf(it) }
    }
}
