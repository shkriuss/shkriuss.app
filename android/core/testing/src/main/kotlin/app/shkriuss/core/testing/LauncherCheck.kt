package app.shkriuss.core.testing

import android.app.Activity
import app.shkriuss.core.testing.MergedManifest.ANDROID_NAMESPACE
import app.shkriuss.core.testing.MergedManifest.elements
import java.io.File
import org.w3c.dom.Element

/**
 * The check that the launcher finds an app's screen and that no other
 * intent does. The manifest test of each app calls it for every variant
 * ([MergedManifest.byVariant]).
 *
 * The screen is exported, because the launcher is another app. So any app
 * can still start it by its name. That it is one of the few exported parts
 * is for the app's own manifest test.
 */
object LauncherCheck {
    /**
     * Fails unless [screen] is in [manifest] once, exported, with the
     * launcher's intent filter and no other. A second filter, or a word
     * more in the first one, such as a `<data>`, fails too.
     */
    fun check(screen: Class<out Activity>, manifest: File) {
        val declared = MergedManifest.rootOf(manifest).elements("activity").filter { it.androidName() == screen.name }
        if (declared.size != 1) throw AssertionError("${screen.name} is in the merged manifest ${declared.size} times, not once")
        val activity = declared.single()
        val exported = activity.getAttributeNS(ANDROID_NAMESPACE, "exported")
        if (exported != "true") throw AssertionError("The launcher cannot start ${screen.name}: exported is \"$exported\"")
        val filters = activity.elements("intent-filter").map { filter -> filter.elements("*").map { "<${it.tagName}> ${it.androidName()}" } }
        if (filters != listOf(LAUNCHER_FILTER)) {
            throw AssertionError("${screen.name} must have the launcher's intent filter $LAUNCHER_FILTER and no other, but has $filters")
        }
    }

    private fun Element.androidName(): String = getAttributeNS(ANDROID_NAMESPACE, "name")

    private val LAUNCHER_FILTER = listOf("<action> android.intent.action.MAIN", "<category> android.intent.category.LAUNCHER")
}
