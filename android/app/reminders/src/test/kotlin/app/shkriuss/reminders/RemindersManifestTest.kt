package app.shkriuss.reminders

import app.shkriuss.core.testing.MergedManifest
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Element

/**
 * What Reminders' merged manifest holds (docs/security/permissions.md,
 * "Reminders"): five permissions and no other, the three of core/notify
 * and the two of core/security, and none that it defines; the three
 * receivers of core/notify; Reminders' one screen and the eight screens of
 * core/security; and nothing that another app can reach but Reminders' own
 * screen, the two parts of the handover between apps (ADR 0041) and the
 * courier provider of core/sync-client (docs/architecture/sync-protocol.md,
 * "No permission of our own"). Those three have no permission: each checks
 * its caller itself. The receiver of the profile installer is removed, as
 * in Water.
 *
 * The APK rules check fails an APK with any permission that is not on
 * Reminders' allow list too. This test also checks which parts are exported,
 * so a library that adds another fails here first.
 *
 * Each test runs on the merged manifest of every variant, debug, preview
 * and release. The unit tests run for debug only, and a manifest of the
 * release or preview build type could change what ships.
 */
@RunWith(Parameterized::class)
class RemindersManifestTest(private val variant: String) {
    private val manifest: Element = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(MergedManifest.byVariant().getValue(variant)).documentElement

    private fun elements(tag: String): List<Element> =
        manifest.getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    /** The variant's application ID: `app.shkriuss.reminders`, with `.preview` for the preview. */
    private val applicationId: String get() = manifest.getAttribute("package")

    @Test
    fun everyVariantIsChecked() {
        assertEquals(listOf("debug", "preview", "release"), MergedManifest.byVariant().keys.toList())
        assertEquals("app.shkriuss.reminders" + if (variant == "preview") ".preview" else "", applicationId)
        // Debug and release have the same application ID. Only debug is debuggable, so this tells release from
        // debug: the [release] tests fail if they were given the debug manifest.
        assertEquals("debuggable", if (variant == "debug") "true" else "", elements("application").single().android("debuggable"))
    }

    @Test
    fun remindersHoldsTheThreePermissionsOfCoreNotifyTheTwoOfCoreSecurityAndNoOther() {
        val tags = listOf("uses-permission", "uses-permission-sdk-23", "permission", "permission-group", "permission-tree")
        assertEquals(
            listOf(
                "<uses-permission> android.permission.POST_NOTIFICATIONS",
                "<uses-permission> android.permission.USE_EXACT_ALARM",
                "<uses-permission> android.permission.RECEIVE_BOOT_COMPLETED",
                "<uses-permission> android.permission.USE_BIOMETRIC",
                "<uses-permission> android.permission.HIDE_OVERLAY_WINDOWS",
            ).sorted(),
            tags.flatMap { tag -> elements(tag).map { "<$tag> ${it.android("name")}" } }.sorted(),
        )
    }

    @Test
    fun theReceiversAreTheThreeOfCoreNotifyAndNoneIsExported() {
        // The receiver of the profile installer is removed.
        val receivers = elements("receiver")
        assertEquals(
            setOf(
                "app.shkriuss.core.notify.AlarmReceiver",
                "app.shkriuss.core.notify.SystemEventReceiver",
                "app.shkriuss.core.notify.ButtonReceiver",
            ),
            receivers.map { it.android("name") }.toSet(),
        )
        assertEquals("each receiver once", 3, receivers.size)
        receivers.forEach { assertEquals(it.android("name"), "false", it.android("exported")) }
    }

    @Test
    fun remindersHasItsOwnScreenAndTheEightOfCoreSecurity() {
        val screens = elements("activity")
        assertEquals((SECURITY_SCREENS + RemindersActivity::class.java.name).toSet(), screens.map { it.android("name") }.toSet())
        assertEquals("each screen once", SECURITY_SCREENS.size + 1, screens.size)
        val own = screens.single { it.android("name") == RemindersActivity::class.java.name }
        // The launcher's intent filter and no other, so no intent but the launcher's finds Reminders' screen.
        // Another app can still start it by its name: it is exported.
        val filters = own.getElementsByTagName("intent-filter").let { nodes -> List(nodes.length) { nodes.item(it) as Element } }
        assertEquals(
            listOf(listOf("<action> android.intent.action.MAIN", "<category> android.intent.category.LAUNCHER")),
            filters.map { filter ->
                filter.childNodes.let { nodes -> List(nodes.length) { nodes.item(it) } }.filterIsInstance<Element>().map { "<${it.tagName}> ${it.android("name")}" }
            },
        )
    }

    @Test
    fun noScreenOfCoreSecurityButTheHandoverScreenIsExportedOrStartsFromOutside() {
        elements("activity").filter { it.android("name") in SECURITY_SCREENS && it.android("name") != HANDOVER_SCREEN }.forEach { screen ->
            assertEquals(screen.android("name"), "false", screen.android("exported"))
            assertEquals("${screen.android("name")} has no intent filter", 0, screen.getElementsByTagName("intent-filter").length)
        }
    }

    @Test
    fun theScreenTheTwoPartsOfTheHandoverAndTheCourierProviderAreTheOnlyExportedParts() {
        val exported = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap(::elements)
            .filter { it.android("exported") == "true" }
        assertEquals(
            setOf(RemindersActivity::class.java.name, HANDOVER_SCREEN, STATUS_PROVIDER, COURIER_PROVIDER),
            exported.map { it.android("name") }.toSet(),
        )
        assertEquals(4, exported.size)
        exported.filter { it.android("name") != RemindersActivity::class.java.name }.forEach { part ->
            assertEquals("${part.android("name")}: its own check is the gate", "", part.android("permission"))
        }
        mapOf(STATUS_PROVIDER to "$applicationId.keeper", COURIER_PROVIDER to "$applicationId.courier").forEach { (name, authority) ->
            val provider = elements("provider").single { it.android("name") == name }
            listOf("readPermission", "writePermission", "grantUriPermissions").forEach { assertEquals("$name $it", "", provider.android(it)) }
            assertEquals(authority, provider.android("authorities"))
        }
    }

    @Test
    fun remindersSeesTheAppsWithAHandoverScreenAndTheSyncAppsCourier() {
        val actions = elements("queries").flatMap { queries ->
            queries.getElementsByTagName("action").let { nodes -> List(nodes.length) { (nodes.item(it) as Element).android("name") } }
        }
        assertEquals(listOf("app.shkriuss.action.HANDOVER"), actions)
        assertEquals(0, elements("queries").sumOf { it.getElementsByTagName("package").length })
        val providers = elements("queries").flatMap { queries ->
            queries.getElementsByTagName("provider").let { nodes -> List(nodes.length) { (nodes.item(it) as Element).android("authorities") } }
        }
        assertEquals(listOf("app.shkriuss.sync.courier", "app.shkriuss.sync.preview.courier"), providers.sorted())
    }

    @Test
    fun androidBackupIsOff() {
        val application = elements("application").single()
        assertEquals("false", application.android("allowBackup"))
    }

    companion object {
        /** The variants whose merged manifests the build gives the tests: debug, preview and release. */
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun variants(): List<String> = MergedManifest.byVariant().keys.toList()

        const val ANDROID = "http://schemas.android.com/apk/res/android"

        const val HANDOVER_SCREEN = "app.shkriuss.core.security.HandoverActivity"

        const val STATUS_PROVIDER = "app.shkriuss.core.security.KeeperStatusProvider"

        const val COURIER_PROVIDER = "app.shkriuss.core.sync.CourierProvider"

        /** The eight screens of core/security, written out here, so that a ninth fails this test first. */
        val SECURITY_SCREENS = listOf(
            "app.shkriuss.core.security.SecurityActivity",
            "app.shkriuss.core.security.CreateRecoveryKeyActivity",
            "app.shkriuss.core.security.EnterRecoveryKeyActivity",
            "app.shkriuss.core.security.ShowRecoveryKeyActivity",
            "app.shkriuss.core.security.AppLockActivity",
            "app.shkriuss.core.security.TurnOnAppLockActivity",
            HANDOVER_SCREEN,
            "app.shkriuss.core.security.GetKeysActivity",
        )
    }
}
