package app.shkriuss.core.testing

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * The merged manifest of the app whose unit tests run now: the manifest
 * of the app and of every library it uses, as it goes into the APK. The
 * unit-test convention plugin of build-logic names the file in the system
 * property [PROPERTY], for app modules only.
 *
 * Robolectric's own package manager is no substitute: it also lists the
 * screens of the test libraries, which never reach the APK.
 */
object MergedManifest {
    /**
     * Set by `MergedManifestArgument` in build-logic. It names the debug
     * manifest only, so it stays private: a test of the manifest reads
     * every variant through [byVariant].
     */
    private const val PROPERTY: String = "shkriuss.mergedManifest"

    /** Set by `MergedManifestsArgument` in build-logic: one property per variant, such as `shkriuss.mergedManifest.release`. */
    const val VARIANT_PREFIX: String = "shkriuss.mergedManifest."

    /**
     * The merged manifest of every variant of the app whose unit tests run
     * now, by the variant's name: debug, preview and release. The unit tests
     * run for debug only, so a test that reads these also checks the
     * manifests that ship.
     */
    fun byVariant(): Map<String, File> {
        val names = System.getProperties().stringPropertyNames().filter { it.startsWith(VARIANT_PREFIX) }
        if (names.isEmpty()) {
            throw AssertionError("No system property starts with $VARIANT_PREFIX. The build sets them for the unit tests of an app module only.")
        }
        return names.associate { it.removePrefix(VARIANT_PREFIX) to File(checkNotNull(System.getProperty(it))) }.toSortedMap()
    }

    /** The `android:name` of every `<activity>` of the app's merged manifest. */
    fun activities(): List<String> {
        val path = System.getProperty(PROPERTY)
            ?: throw AssertionError("The system property $PROPERTY is not set. The build sets it for the unit tests of an app module only.")
        return activitiesOf(File(path))
    }

    /** The `android:name` of every `<activity>` in [manifest]. The manifest merger writes the names in full. */
    fun activitiesOf(manifest: File): List<String> =
        rootOf(manifest).elements("activity").map { it.getAttributeNS(ANDROID_NAMESPACE, "name") }

    /** The `<manifest>` of [manifest]. A document type is refused, as the APK rules check refuses one. */
    internal fun rootOf(manifest: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(manifest).documentElement
    }

    /** Every element named [tag] below this one, at any depth. */
    internal fun Element.elements(tag: String): List<Element> =
        getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    internal const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
}
