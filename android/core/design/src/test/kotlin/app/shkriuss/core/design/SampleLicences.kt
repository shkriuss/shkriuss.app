package app.shkriuss.core.design

import android.content.res.Resources
import java.io.InputStream
import org.robolectric.RuntimeEnvironment

/**
 * Parts with texts of a test's own, for the Licences screen and the check
 * of an app's list. An app gives resources for them. A library cannot have
 * resources for its unit tests alone, so [resources] adds these texts to
 * the module's own.
 */
internal class SampleLicences {
    private val texts = mutableListOf<String>()

    /** The module's resources, with the texts of the parts made so far. */
    val resources: Resources = RuntimeEnvironment.getApplication().resources.let { own ->
        @Suppress("DEPRECATION") // No other way to add to an app's resources in a test.
        object : Resources(own.assets, own.displayMetrics, own.configuration) {
            override fun getText(id: Int): CharSequence = texts.getOrNull(id - 1) ?: super.getText(id)

            override fun openRawResource(id: Int): InputStream = texts.getOrNull(id - 1)?.byteInputStream() ?: super.openRawResource(id)
        }
    }

    /** A part with these texts. The defaults are those of a part that is as it must be, in the app "Water". */
    fun part(
        id: String,
        name: String = "Part $id",
        licence: String = "Sample License",
        notice: String = "$name\n\nCopyright its author\n\nSource: https://example.org/$id\n\nIn Water: all of it.\n",
        text: String = "The text of the licence of $id.\n",
    ) = ShkLicensedPart(id, added(name), added(licence), added(notice), added(text))

    /** The IDs start at 1, far below those of real resources. */
    private fun added(text: String): Int {
        texts += text
        return texts.size
    }
}
