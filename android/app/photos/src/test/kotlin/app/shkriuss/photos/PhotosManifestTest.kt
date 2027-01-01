package app.shkriuss.photos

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
 * "Photos": two permissions, no receiver, and three parts that another app
 * can reach, of which the two from core/security check their caller
 * themselves (ADR 0041). No part for sync: Photos does not sync.
 */
@RunWith(Parameterized::class)
class PhotosManifestTest(private val variant: String) {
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
        assertEquals("app.shkriuss.photos" + if (variant == "preview") ".preview" else "", applicationId)
    }

    @Test
    fun itAsksForTheTwoPermissionsOfCoreSecurityAndDefinesNone() {
        assertEquals(setOf("android.permission.USE_BIOMETRIC", "android.permission.HIDE_OVERLAY_WINDOWS"), of("uses-permission").names())
        assertTrue(of("permission", "permission-group", "permission-tree", "uses-permission-sdk-23").isEmpty())
    }

    @Test
    fun itNamesTheKindsOfVideoThatAndroidNeverConvertsForIt() {
        val named = of("property").filter { it["name"] == "android.media.PROPERTY_MEDIA_CAPABILITIES" }
        assertEquals(listOf("application" to "@xml/media_capabilities"), named.map { (it.parentNode as Element).tagName to it["resource"] })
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
        assertEquals(ofSecurity + "app.shkriuss.photos.PhotosActivity", of("activity", "activity-alias").names())
        LauncherCheck.check(PhotosActivity::class.java, file)
    }

    @Test
    fun anotherAppReachesThreePartsAndEachIsNamedAsItsCallersKnowIt() {
        assertTrue("No receiver at all", of("receiver").isEmpty())
        val exported = of("activity", "activity-alias", "service", "provider").filter { it["exported"] == "true" }
        assertEquals(setOf("app.shkriuss.photos.PhotosActivity", "HandoverActivity", "KeeperStatusProvider"), exported.names())
        assertEquals(setOf("$applicationId.keeper"), exported.map { it["authorities"] }.filter { it.isNotEmpty() }.toSet())
        exported.forEach { part ->
            // A permission would look like a check, and each of them checks its caller in code.
            listOf("permission", "readPermission", "writePermission", "grantUriPermissions").forEach { assertEquals("${part["name"]}: $it", "", part[it]) }
        }
    }

    @Test
    fun onlyTheLauncherAndTheOtherAppsOfTheSuiteAreAnswered() {
        val answered = of("activity", "activity-alias", "service", "provider", "receiver").associate { part ->
            part["name"].removePrefix("app.shkriuss.core.security.") to elements.filter { it.tagName == "action" && it.parentNode.parentNode === part }.map { it["name"] }
        }
        val expected = mapOf(
            "app.shkriuss.photos.PhotosActivity" to listOf("android.intent.action.MAIN"),
            "HandoverActivity" to listOf("app.shkriuss.action.HANDOVER"),
        )
        assertEquals(expected, answered.filterValues { it.isNotEmpty() })
    }

    @Test
    fun itLooksForNoAppButThoseOfTheSuite() {
        val sought = of("queries").flatMap { queries -> elements.filter { it.parentNode === queries || it.parentNode.parentNode === queries } }
        assertEquals(setOf("app.shkriuss.action.HANDOVER"), sought.filter { it.tagName == "action" }.map { it["name"] }.toSet())
        assertTrue("Not the Sync app, nor any other by its name", sought.none { it.tagName == "provider" || it.tagName == "package" })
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
