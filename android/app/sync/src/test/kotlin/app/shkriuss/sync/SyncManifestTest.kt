package app.shkriuss.sync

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
 * What Sync's merged manifest holds (docs/security/permissions.md,
 * "Sync"): the network and the two permissions JobScheduler needs, and no
 * other, and none that it defines; no receiver; Sync's one screen and none
 * of core/security's; and nothing that another app can reach but that
 * screen, Sync's courier provider, which checks its caller itself, and
 * the job service, which only Android can bind.
 *
 * The APK rules check fails an APK with any permission that is not on
 * Sync's allow list too. This test also checks which parts are exported,
 * so a library that adds another fails here first.
 *
 * Each test runs on the merged manifest of every variant, debug, preview
 * and release. The unit tests run for debug only, and a manifest of the
 * release or preview build type could change what ships.
 */
@RunWith(Parameterized::class)
class SyncManifestTest(private val variant: String) {
    private val manifest: Element = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(MergedManifest.byVariant().getValue(variant)).documentElement

    private fun elements(tag: String): List<Element> =
        manifest.getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    /** The variant's application ID: `app.shkriuss.sync`, with `.preview` for the preview. */
    private val applicationId: String get() = manifest.getAttribute("package")

    @Test
    fun everyVariantIsChecked() {
        assertEquals(listOf("debug", "preview", "release"), MergedManifest.byVariant().keys.toList())
        assertEquals("app.shkriuss.sync" + if (variant == "preview") ".preview" else "", applicationId)
        // Debug and release have the same application ID. Only debug is debuggable, so this tells release from
        // debug: the [release] tests fail if they were given the debug manifest.
        assertEquals("debuggable", if (variant == "debug") "true" else "", elements("application").single().android("debuggable"))
    }

    @Test
    fun syncHoldsTheNetworkAndTheTwoThatJobSchedulerNeedsAndNoOther() {
        val tags = listOf("uses-permission", "uses-permission-sdk-23", "permission", "permission-group", "permission-tree")
        assertEquals(
            listOf(
                "<uses-permission> android.permission.INTERNET",
                "<uses-permission> android.permission.ACCESS_NETWORK_STATE",
                "<uses-permission> android.permission.RECEIVE_BOOT_COMPLETED",
            ).sorted(),
            tags.flatMap { tag -> elements(tag).map { "<$tag> ${it.android("name")}" } }.sorted(),
        )
    }

    @Test
    fun syncHasNoReceiverAndOnlyItsOwnScreen() {
        // The receiver of the profile installer is removed.
        assertEquals(emptyList<String>(), elements("receiver").map { it.android("name") })
        val screens = elements("activity")
        assertEquals(listOf(SyncActivity::class.java.name), screens.map { it.android("name") })
        // The launcher's intent filter and no other, so no intent but the launcher's finds Sync's screen.
        // Another app can still start it by its name: it is exported.
        val filters = screens.single().getElementsByTagName("intent-filter").let { nodes -> List(nodes.length) { nodes.item(it) as Element } }
        assertEquals(
            listOf(listOf("<action> android.intent.action.MAIN", "<category> android.intent.category.LAUNCHER")),
            filters.map { filter ->
                filter.childNodes.let { nodes -> List(nodes.length) { nodes.item(it) } }.filterIsInstance<Element>().map { "<${it.tagName}> ${it.android("name")}" }
            },
        )
    }

    @Test
    fun theScreenTheCourierProviderAndTheJobServiceAreTheOnlyExportedParts() {
        val exported = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap(::elements)
            .filter { it.android("exported") == "true" }
        assertEquals(setOf(SyncActivity::class.java.name, COURIER_PROVIDER, JOB_SERVICE), exported.map { it.android("name") }.toSet())
        assertEquals(3, exported.size)

        val provider = elements("provider").single { it.android("name") == COURIER_PROVIDER }
        assertEquals("$applicationId.courier", provider.android("authorities"))
        listOf("permission", "readPermission", "writePermission", "grantUriPermissions").forEach {
            assertEquals("$it: its own check is the gate", "", provider.android(it))
        }
        val service = elements("service").single { it.android("name") == JOB_SERVICE }
        assertEquals("only Android can bind it", "android.permission.BIND_JOB_SERVICE", service.android("permission"))
        assertEquals("no other service", listOf(JOB_SERVICE), elements("service").map { it.android("name") })
        assertEquals(
            "no provider of core/security",
            setOf(COURIER_PROVIDER, "androidx.startup.InitializationProvider"),
            elements("provider").map { it.android("name") }.toSet(),
        )
    }

    @Test
    fun syncSeesOnlyTheAppsWithAHandoverScreen() {
        val actions = elements("queries").flatMap { queries ->
            queries.getElementsByTagName("action").let { nodes -> List(nodes.length) { (nodes.item(it) as Element).android("name") } }
        }
        assertEquals(listOf("app.shkriuss.action.HANDOVER"), actions)
        assertEquals(0, elements("queries").sumOf { it.getElementsByTagName("package").length })
        // core/sync-client lets a data app see the Sync app's courier. Sync removes that: it sees no Sync app.
        assertEquals(0, elements("queries").sumOf { it.getElementsByTagName("provider").length })
    }

    @Test
    fun androidBackupAndCleartextAreOffAndTheNetworkConfigurationIsSet() {
        val application = elements("application").single()
        assertEquals("false", application.android("allowBackup"))
        assertEquals("false", application.android("usesCleartextTraffic"))
        assertEquals("@xml/network_security_config", application.android("networkSecurityConfig"))
    }

    @Test
    fun lintIsToldToIgnoreOnlyTheCourierProviderAndTheTwoPartsOfLibrariesThatAreRemovedOrChanged() {
        // docs/development/build.md, "Lint": the provider is exported with no permission, as every courier provider
        // (sync-protocol.md, "No permission of our own"), and lint cannot see the two library classes.
        val androidFolder = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile && File(it, "build-logic").isDirectory }
        val ignoring = listOf("app/sync", "feature/sync").flatMap { module ->
            val source = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newDocumentBuilder().parse(File(androidFolder, "$module/src/main/AndroidManifest.xml")).documentElement
            source.getElementsByTagName("*").let { nodes -> List(nodes.length) { nodes.item(it) as Element } }
                .filter { it.hasAttributeNS(TOOLS, "ignore") }
                .map { "${it.android("name")} ${it.getAttributeNS(TOOLS, "ignore")}" }
        }
        assertEquals(
            listOf(
                "androidx.profileinstaller.ProfileInstallReceiver MissingClass",
                "androidx.startup.InitializationProvider MissingClass",
                "$COURIER_PROVIDER ExportedContentProvider",
            ),
            ignoring.sorted(),
        )
    }

    companion object {
        /** The variants whose merged manifests the build gives the tests: debug, preview and release. */
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun variants(): List<String> = MergedManifest.byVariant().keys.toList()

        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val TOOLS = "http://schemas.android.com/tools"
        const val COURIER_PROVIDER = "app.shkriuss.feature.sync.SyncCourierProvider"
        const val JOB_SERVICE = "app.shkriuss.feature.sync.SyncJobService"
    }
}
