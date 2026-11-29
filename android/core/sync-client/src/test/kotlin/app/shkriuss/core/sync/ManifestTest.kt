package app.shkriuss.core.sync

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/**
 * What this module's manifest adds to every data app that syncs, as
 * docs/security/permissions.md says: the courier provider, exported with
 * no permission because its own check of the caller is the gate
 * (docs/architecture/sync-protocol.md, "No permission of our own"), and
 * the queries that let a data app see the Sync app. No permission, and
 * lint is told to ignore only that one check on that one provider
 * (docs/development/build.md, "Lint").
 *
 * The test reads `src/main/AndroidManifest.xml` itself.
 */
class ManifestTest {
    /** The folder `android/`, found from wherever Gradle runs the test. */
    private val androidFolder: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile && File(it, "build-logic").isDirectory }

    private val manifest: Element = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(File(androidFolder, "core/sync-client/src/main/AndroidManifest.xml")).documentElement

    private fun elements(tag: String, under: Element = manifest): List<Element> =
        under.getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    @Test
    fun theModuleAsksForNoPermissionAndDefinesNone() {
        val tags = listOf("uses-permission", "uses-permission-sdk-23", "permission", "permission-group", "permission-tree")
        assertEquals(emptyList<String>(), tags.filter { elements(it).isNotEmpty() })
    }

    @Test
    fun theCourierProviderIsTheOnePartAndItsOwnCheckIsTheGate() {
        // The parts of the app, not the entries of <queries>, which name providers of the Sync app.
        val application = elements("application").single()
        val parts = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { elements(it, application) }
        assertEquals(listOf(CourierProvider::class.java.name), parts.map { it.android("name") })
        val provider = parts.single()
        assertEquals("\${applicationId}.courier", provider.android("authorities"))
        assertEquals("true", provider.android("exported"))
        listOf("permission", "readPermission", "writePermission", "grantUriPermissions", "process").forEach {
            assertEquals("$it: its own check is the gate", "", provider.android(it))
        }
    }

    @Test
    fun aDataAppSeesTheSyncAppsCourierOfBothBuildKindsAndNothingElse() {
        val queries = elements("queries").single()
        val children = queries.childNodes.let { nodes -> List(nodes.length) { nodes.item(it) } }.filterIsInstance<Element>()
        assertEquals(listOf("provider", "provider"), children.map { it.tagName })
        assertEquals(listOf("app.shkriuss.sync.courier", "app.shkriuss.sync.preview.courier"), children.map { it.android("authorities") })
    }

    @Test
    fun lintIsToldToIgnoreOnlyThatTheProviderIsExportedWithNoPermission() {
        val ignoring = elements("*").filter { it.hasAttributeNS(TOOLS, "ignore") }
            .map { "${it.android("name")} ${it.getAttributeNS(TOOLS, "ignore")}" }
        assertEquals(listOf("${CourierProvider::class.java.name} ExportedContentProvider"), ignoring)
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val TOOLS = "http://schemas.android.com/tools"
    }
}
