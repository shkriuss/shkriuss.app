package app.shkriuss.core.testing

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The four screenshot configurations. The name of each is part of the file
 * name of every screenshot, and its rule makes Robolectric's screen the one
 * that the name says.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenshotConfigTest {
    /** What an app would read on the screen that [ScreenshotConfig.rule] set up. */
    private data class Screen(val width: Int, val height: Int, val density: Int, val portrait: Boolean, val dark: Boolean, val fontScale: Float)

    private fun screenOf(config: ScreenshotConfig): Screen {
        var screen: Screen? = null
        val read = object : Statement() {
            override fun evaluate() {
                val now = RuntimeEnvironment.getApplication().resources.configuration
                screen = Screen(
                    width = now.screenWidthDp,
                    height = now.screenHeightDp,
                    density = now.densityDpi,
                    portrait = now.orientation == Configuration.ORIENTATION_PORTRAIT,
                    dark = now.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
                    fontScale = now.fontScale,
                )
            }
        }
        config.rule().apply(read, Description.EMPTY).evaluate()
        return checkNotNull(screen)
    }

    @Test
    fun theFourKeepTheirNamesAndTheirOrder() {
        assertEquals(
            listOf("phone_light_font1.0", "phone_dark_font2.0", "tablet_light_font2.0", "tablet_dark_font1.0"),
            ScreenshotConfig.all().map { it.name },
        )
    }

    @Test
    fun eachPairOfDeviceThemeAndFontScaleIsInExactlyOne() {
        val all = ScreenshotConfig.all()
        assertEquals("device and theme", 4, all.map { it.device to it.dark }.toSet().size)
        assertEquals("device and font scale", 4, all.map { it.device to it.fontScale }.toSet().size)
        assertEquals("theme and font scale", 4, all.map { it.dark to it.fontScale }.toSet().size)
        assertEquals(4, all.size)
    }

    @Test
    fun theRuleMakesTheScreenThatTheNameSays() {
        assertEquals(
            listOf(
                Screen(411, 914, 420, portrait = true, dark = false, fontScale = 1.0f),
                Screen(411, 914, 420, portrait = true, dark = true, fontScale = 2.0f),
                Screen(1280, 800, 320, portrait = false, dark = false, fontScale = 2.0f),
                Screen(1280, 800, 320, portrait = false, dark = true, fontScale = 1.0f),
            ),
            ScreenshotConfig.all().map(::screenOf),
        )
    }
}
