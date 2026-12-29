package app.shkriuss.repairs

import app.shkriuss.core.testing.LauncherCheck
import app.shkriuss.core.testing.MergedManifest
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.junit.runners.Parameterized.Parameters
import org.w3c.dom.Element

/**
 * What the manifest of Repairs asks for and lets others reach, in every
 * variant, with what each shared module adds to it. It is the list of
 * docs/security/permissions.md, "Repairs".
 */
@RunWith(Parameterized::class)
class RepairsManifestTest(private val variant: String) {
    private val file = MergedManifest.byVariant().getValue(variant)
    private val manifest: Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement
    private val id = if (variant == "preview") "app.shkriuss.repairs.preview" else "app.shkriuss.repairs"

    /** The parts of the app that Android can start. */
    private val parts = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { manifest.all(it) }

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    /** The attribute [name], or "" if it is not there. */
    private operator fun Element.get(name: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    /** The short name of a part: Repairs' own and those of the modules differ in it. */
    private val Element.shortName: String get() = this["name"].substringAfterLast('.')

    @Test
    fun itAsksForTheThreePermissionsOfTheRemindersAndTheTwoOfTheAppLock() {
        assertEquals(id, manifest.getAttribute("package"))
        val permissions = listOf("uses-permission", "uses-permission-sdk-23", "permission", "permission-group", "permission-tree").flatMap { manifest.all(it) }
        val names = listOf("HIDE_OVERLAY_WINDOWS", "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "USE_BIOMETRIC", "USE_EXACT_ALARM")
        assertEquals(names.map { "uses-permission android.permission.$it" }, permissions.map { "${it.tagName} ${it["name"]}" }.sorted())
    }

    @Test
    fun itHasOneScreenOfItsOwnAndEightOfCoreSecurity() {
        val (own, shared) = (manifest.all("activity") + manifest.all("activity-alias")).map { it["name"] }.partition { it.startsWith("app.shkriuss.repairs.") }
        assertEquals(listOf("app.shkriuss.repairs.RepairsActivity"), own)
        val screens = listOf("AppLock", "CreateRecoveryKey", "EnterRecoveryKey", "GetKeys", "Handover", "Security", "ShowRecoveryKey", "TurnOnAppLock")
        assertEquals(screens.map { "app.shkriuss.core.security.${it}Activity" }, shared.sorted())
        LauncherCheck.check(RepairsActivity::class.java, file)
    }

    /** The three of the shared modules check in their code who calls. A permission on one of them would hide that nobody else does. */
    @Test
    fun othersReachFourPartsAndNoReceiver() {
        val receivers = manifest.all("receiver").associate { it["name"] to it["exported"] }
        assertEquals(listOf("Alarm", "Button", "SystemEvent").associate { "app.shkriuss.core.notify.${it}Receiver" to "false" }, receivers)
        val open = parts.filter { it["exported"] == "true" }.associateBy { it.shortName }
        assertEquals(setOf("RepairsActivity", "HandoverActivity", "KeeperStatusProvider", "CourierProvider"), open.keys)
        assertEquals("$id.keeper" to "$id.courier", open.getValue("KeeperStatusProvider")["authorities"] to open.getValue("CourierProvider")["authorities"])
        val checks = listOf("permission", "readPermission", "writePermission", "grantUriPermissions")
        assertEquals(emptyList<String>(), open.flatMap { (name, part) -> checks.filter { part[it].isNotEmpty() }.map { "$name $it" } })
    }

    @Test
    fun onlyTheLauncherTheHandoverAndAndroidItselfAreAnswered() {
        val actions = parts.associate { part -> part.shortName to part.all("action").map { it["name"].substringAfterLast('.') }.sorted() }.filterValues { it.isNotEmpty() }
        val expected = mapOf(
            "RepairsActivity" to listOf("MAIN"),
            "HandoverActivity" to listOf("HANDOVER"),
            "SystemEventReceiver" to listOf("BOOT_COMPLETED", "MY_PACKAGE_REPLACED", "TIMEZONE_CHANGED", "TIME_SET"),
        )
        assertEquals(expected, actions)
    }

    @Test
    fun theCameraProviderIsClosedButForAGrant() {
        val camera = parts.single { it.shortName == "CameraProvider" }
        val attributes = listOf("name", "authorities", "exported", "grantUriPermissions", "permission", "readPermission", "writePermission")
        assertEquals(listOf("app.shkriuss.core.photos.CameraProvider", "$id.camera", "false", "true", "", "", ""), attributes.map { camera[it] })
        assertEquals("No path is granted by itself", 0, camera.all("*").size)
    }

    @Test
    fun itSeesOnlyTheAppsOfTheSuite() {
        val queries = manifest.all("queries")
        assertEquals(listOf("app.shkriuss.action.HANDOVER"), queries.flatMap { it.all("action") }.map { it["name"] }.distinct())
        val providers = queries.flatMap { it.all("provider") }.map { it["authorities"] }.distinct().sorted()
        assertEquals(listOf("app.shkriuss.sync.courier", "app.shkriuss.sync.preview.courier"), providers)
        assertEquals(0, queries.sumOf { it.all("package").size })
    }

    @Test
    fun androidMakesNoBackup() {
        val app = manifest.all("application").single()
        assertEquals("false" to "@xml/data_extraction_rules", app["allowBackup"] to app["dataExtractionRules"])
        assertEquals("Only debug", variant == "debug", app["debuggable"] == "true")
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun variants(): List<String> = MergedManifest.byVariant().keys.toList().also { assertEquals(listOf("debug", "preview", "release"), it) }
    }
}
