package app.shkriuss.shelf

import app.shkriuss.core.testing.LauncherCheck
import app.shkriuss.core.testing.MergedManifest
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Element

/**
 * The merged manifest of each variant against docs/security/permissions.md,
 * "Shelf": two permissions, no receiver, and four parts that another app
 * can reach, of which the three from the shared modules check their caller
 * themselves (ADR 0041, ADR 0044).
 */
@RunWith(Parameterized::class)
class ShelfManifestTest(private val variant: String) {
    private val file: File = MergedManifest.byVariant().getValue(variant)
    private val elements: List<Element> = readElements(file)
    private val root: Element = elements.first()
    private val applicationId: String = root.getAttribute("package")

    private fun of(vararg tags: String): List<Element> = elements.filter { it.tagName in tags }

    private operator fun Element.get(attribute: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", attribute)

    /** `name` of each of these, without the package that every screen of core/security shares. */
    private fun List<Element>.names(): Set<String> = map { it["name"].removePrefix("app.shkriuss.core.security.") }.toSet().also { assertEquals("Each once", size, it.size) }

    @Test
    fun theVariantsAreTheThreeThatAreBuilt() {
        assertEquals(setOf("debug", "preview", "release"), MergedManifest.byVariant().keys)
        assertEquals("app.shkriuss.shelf" + if (variant == "preview") ".preview" else "", applicationId)
    }

    @Test
    fun itAsksForTheTwoPermissionsOfCoreSecurityAndDefinesNone() {
        assertEquals(setOf("android.permission.USE_BIOMETRIC", "android.permission.HIDE_OVERLAY_WINDOWS"), of("uses-permission").names())
        assertTrue(of("permission", "permission-group", "permission-tree", "uses-permission-sdk-23").isEmpty())
    }

    @Test
    fun itsScreensAreItsOwnAndTheEightOfCoreSecurity() {
        val ofSecurity = setOf(
            "SecurityActivity",
            "CreateRecoveryKeyActivity",
            "EnterRecoveryKeyActivity",
            "ShowRecoveryKeyActivity",
            "AppLockActivity",
            "TurnOnAppLockActivity",
            "HandoverActivity",
            "GetKeysActivity",
        )
        assertEquals(ofSecurity + "app.shkriuss.shelf.ShelfActivity", of("activity", "activity-alias").names())
        LauncherCheck.check(ShelfActivity::class.java, file)
    }

    @Test
    fun anotherAppReachesFourPartsAndEachIsNamedAsItsCallersKnowIt() {
        assertTrue("No receiver at all", of("receiver").isEmpty())
        val exported = of("activity", "activity-alias", "service", "provider").filter { it["exported"] == "true" }
        assertEquals(
            setOf("app.shkriuss.shelf.ShelfActivity", "HandoverActivity", "KeeperStatusProvider", "app.shkriuss.core.sync.CourierProvider"),
            exported.names(),
        )
        assertEquals(setOf("$applicationId.keeper", "$applicationId.courier"), exported.map { it["authorities"] }.filter { it.isNotEmpty() }.toSet())
        exported.forEach { part ->
            // A permission would look like a check, and each of them checks its caller in code.
            listOf("permission", "readPermission", "writePermission", "grantUriPermissions").forEach { assertEquals("${part["name"]}: $it", "", part[it]) }
        }
    }

    /**
     * The camera app reaches the capture file only through the grant of its
     * one address (docs/apps/meals/spec.md, "Taking a photo", point 2). No
     * path rule widens the grant.
     */
    @Test
    fun theCameraProviderIsNotExportedAndGrantsOnlyWhatTheFormGrants() {
        val provider = of("provider").single { it["name"] == "app.shkriuss.core.photos.CameraProvider" }
        assertEquals("$applicationId.camera", provider["authorities"])
        assertEquals("false", provider["exported"])
        assertEquals("true", provider["grantUriPermissions"])
        listOf("permission", "readPermission", "writePermission").forEach { assertEquals(it, "", provider[it]) }
        assertTrue(elements.none { it.parentNode === provider })
    }

    @Test
    fun onlyTheLauncherAndTheOtherAppsOfTheSuiteAreAnswered() {
        val answered = of("activity", "activity-alias", "service", "provider", "receiver").associate { part ->
            part["name"].removePrefix("app.shkriuss.core.security.") to elements.filter { it.tagName == "action" && it.parentNode.parentNode === part }.map { it["name"] }
        }
        val expected = mapOf(
            "app.shkriuss.shelf.ShelfActivity" to listOf("android.intent.action.MAIN"),
            "HandoverActivity" to listOf("app.shkriuss.action.HANDOVER"),
        )
        assertEquals(expected, answered.filterValues { it.isNotEmpty() })
    }

    @Test
    fun itLooksForNoAppButThoseOfTheSuite() {
        val sought = of("queries").flatMap { queries -> elements.filter { it.parentNode === queries || it.parentNode.parentNode === queries } }
        assertEquals(setOf("app.shkriuss.action.HANDOVER"), sought.filter { it.tagName == "action" }.map { it["name"] }.toSet())
        assertEquals(
            setOf("app.shkriuss.sync.courier", "app.shkriuss.sync.preview.courier"),
            sought.filter { it.tagName == "provider" }.map { it["authorities"] }.toSet(),
        )
        assertTrue(sought.none { it.tagName == "package" })
    }

    @Test
    fun androidBacksNothingUpAndOnlyDebugCanBeDebugged() {
        val application = of("application").single()
        assertEquals("false", application["allowBackup"])
        assertEquals("@xml/data_extraction_rules", application["dataExtractionRules"])
        assertEquals(if (variant == "debug") "true" else "", application["debuggable"])
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun variants(): List<String> = MergedManifest.byVariant().keys.toList()

        /** Every element of [manifest], the root first. */
        private fun readElements(manifest: File): List<Element> {
            val builders = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            val all = builders.newDocumentBuilder().parse(manifest).getElementsByTagName("*")
            return List(all.length) { all.item(it) as Element }
        }
    }
}
