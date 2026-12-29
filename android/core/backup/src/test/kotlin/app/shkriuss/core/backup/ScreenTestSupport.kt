package app.shkriuss.core.backup

import android.app.Application
import android.content.ComponentName
import android.content.res.Resources
import android.icu.text.PluralRules
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.UnlockedAppForTests
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The app class of the tests of the screens: an app with a recovery key, which the first-need dialog reads. */
class AppWithKeys : UnlockedAppForTests(WATER)

/** The same without a recovery key, as right after the app was installed. */
class AppWithoutKeys : NewAppForTests(WATER)

/** The plain activity of the tests is in no manifest, so it is added to Robolectric's package manager first. */
internal class PlainActivity : ExternalResource() {
    override fun before() {
        val app: Application = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }
}

/**
 * The words of a made-up app, "Lists", whose backups hold lists. A library
 * module has no resources of its own for its unit tests, so [WithLists]
 * gives the three.
 */
internal val LISTS: BackupWords = BackupWords(appName = 0x7e000001, counted = 0x7e000002, notWiped = 0x7e000003)

/** Android's resources, with the words of [LISTS] as an app would have them in its `strings.xml`. */
@Suppress("DEPRECATION") // The one way to add words to the resources of a unit test.
internal class ListsResources(app: Resources) : Resources(app.assets, app.displayMetrics, app.configuration) {
    override fun getText(id: Int): CharSequence = when (id) {
        LISTS.appName -> "Lists"
        LISTS.notWiped -> "Lists could not finish deleting some lists first."
        else -> super.getText(id)
    }

    override fun getQuantityText(id: Int, quantity: Int): CharSequence {
        if (id != LISTS.counted) return super.getQuantityText(id, quantity)
        return if (PluralRules.forLocale(configuration.locales[0]).select(quantity.toDouble()) == PluralRules.KEYWORD_ONE) "%s list" else "%s lists"
    }
}

/** [content] in the theme of the suite, in the app Lists. */
@Composable
internal fun WithLists(content: @Composable () -> Unit) {
    val resources = LocalResources.current
    CompositionLocalProvider(LocalResources provides ListsResources(resources)) { ShkTheme(content = content) }
}
