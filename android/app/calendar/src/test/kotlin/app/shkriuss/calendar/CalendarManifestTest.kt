package app.shkriuss.calendar

import app.shkriuss.core.testing.LauncherCheck
import app.shkriuss.core.testing.MergedManifest
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Element

/**
 * What the merged manifest of each variant, debug, preview and release,
 * holds (docs/security/permissions.md, "Calendar"): the two permissions of
 * core/security, the three of core/notify and no other, and none that
 * Calendar defines; the three receivers of core/notify; its one screen and
 * the eight of core/security; and nothing that another app can reach but
 * its screen, the two parts of the handover between apps (ADR 0041) and the
 * courier provider of core/sync-client, which each check their caller.
 */
@RunWith(Parameterized::class)
class CalendarManifestTest(private val variant: String) {
    private val file: File = MergedManifest.byVariant().getValue(variant)

    private val manifest: Element = DocumentBuilderFactory.newInstance().run {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        newDocumentBuilder().parse(file).documentElement
    }

    private val applicationId: String = manifest.getAttribute("package")

    /** The parts of the manifest with the tag [tag], anywhere in it, or in [this]. */
    private fun Element.parts(tag: String): List<Element> = getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    private fun Element.android(attribute: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", attribute)

    private fun names(tag: String): List<String> = manifest.parts(tag).map { it.android("name") }

    @Test
    fun everyVariantIsRead() {
        assertEquals(setOf("debug", "preview", "release"), MergedManifest.byVariant().keys)
        assertEquals(if (variant == "preview") "app.shkriuss.calendar.preview" else "app.shkriuss.calendar", applicationId)
        assertEquals("Only debug can be debugged", if (variant == "debug") "true" else "", manifest.parts("application").single().android("debuggable"))
    }

    @Test
    fun onlyTheFivePermissionsOfTheSuiteAreAskedForAndNoneIsDefined() {
        val five = listOf("HIDE_OVERLAY_WINDOWS", "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "USE_BIOMETRIC", "USE_EXACT_ALARM")
        assertEquals(five.map { "android.permission.$it" }, names("uses-permission").sorted())
        listOf("uses-permission-sdk-23", "permission", "permission-group", "permission-tree").forEach { assertEquals(it, emptyList<String>(), names(it)) }
    }

    @Test
    fun theReceiversAreTheThreeOfTheRemindersAndNoOtherAppReachesThem() {
        val three = listOf("AlarmReceiver", "ButtonReceiver", "SystemEventReceiver").map { "app.shkriuss.core.notify.$it" }
        assertEquals(three, names("receiver").sorted())
        assertEquals(listOf("false", "false", "false"), manifest.parts("receiver").map { it.android("exported") })
    }

    @Test
    fun theScreensAreItsOwnAndTheEightOfCoreSecurity() {
        assertEquals((SECURITY_SCREENS + CalendarActivity::class.java.name).sorted(), names("activity").sorted())
        LauncherCheck.check(CalendarActivity::class.java, file)
    }

    @Test
    fun onlyFourPartsAreExportedAndTheThreeOfTheSuiteHaveNoPermissionAndNoOtherWayIn() {
        val exported = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { manifest.parts(it) }.filter { it.android("exported") == "true" }
        assertEquals(listOf(CalendarActivity::class.java.name, HANDOVER_SCREEN, STATUS_PROVIDER, COURIER_PROVIDER).sorted(), exported.map { it.android("name") }.sorted())
        val authorities = mapOf(HANDOVER_SCREEN to "", STATUS_PROVIDER to "$applicationId.keeper", COURIER_PROVIDER to "$applicationId.courier")
        exported.filter { it.android("name") in authorities }.forEach { part ->
            val name = part.android("name")
            assertEquals(name, authorities[name], part.android("authorities"))
            listOf("permission", "readPermission", "writePermission", "grantUriPermissions").forEach { assertEquals("$name $it", "", part.android(it)) }
        }
        assertEquals("Only these two screens have an intent filter", setOf(CalendarActivity::class.java.name, HANDOVER_SCREEN), manifest.parts("activity").filter { it.parts("intent-filter").isNotEmpty() }.map { it.android("name") }.toSet())
    }

    @Test
    fun itSeesOnlyTheAppsWithAHandoverScreenAndTheSyncApp() {
        val queries = manifest.parts("queries")
        assertEquals(listOf("app.shkriuss.action.HANDOVER"), queries.flatMap { it.parts("action") }.map { it.android("name") })
        assertEquals(listOf("app.shkriuss.sync.courier", "app.shkriuss.sync.preview.courier"), queries.flatMap { it.parts("provider") }.map { it.android("authorities") }.sorted())
        assertEquals(0, queries.sumOf { it.parts("package").size })
    }

    @Test
    fun androidBackupIsOff() = assertEquals("false", manifest.parts("application").single().android("allowBackup"))

    companion object {
        /** The variants whose merged manifests the build gives to the tests. */
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun variants(): List<String> = MergedManifest.byVariant().keys.toList()

        private const val SECURITY = "app.shkriuss.core.security"
        private const val HANDOVER_SCREEN = "$SECURITY.HandoverActivity"
        private const val STATUS_PROVIDER = "$SECURITY.KeeperStatusProvider"
        private const val COURIER_PROVIDER = "app.shkriuss.core.sync.CourierProvider"

        /** Written out, so that a ninth screen fails this test first. */
        private val SECURITY_SCREENS = listOf(
            "$SECURITY.SecurityActivity",
            "$SECURITY.CreateRecoveryKeyActivity",
            "$SECURITY.EnterRecoveryKeyActivity",
            "$SECURITY.ShowRecoveryKeyActivity",
            "$SECURITY.AppLockActivity",
            "$SECURITY.TurnOnAppLockActivity",
            HANDOVER_SCREEN,
            "$SECURITY.GetKeysActivity",
        )
    }
}
