package app.shkriuss.buildlogic

import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document

/**
 * Shows that the rule of ADR 0033, point 5, in the APK rules check
 * ([CheckApkRulesTask.securityScreenProblems]) fails an app whose merged
 * manifest declares a screen of `core/security` unless it requests both
 * `USE_BIOMETRIC` and `HIDE_OVERLAY_WINDOWS`, names each permission that is
 * missing, and passes an app with no such screen. A permission requested
 * with `android:maxSdkVersion`, `minSdkVersion`, `requiredFeature` or
 * `requiredNotFeature` counts as missing. A screen or a permission written
 * with a namespace prefix counts as Android counts it. The owner asked for
 * the rule and this test in step 2.5, and for those requests not to count.
 *
 * The names of the screens and of the permissions are written out here, not
 * taken from the check. So a check with a shorter list fails a test.
 */
class SecurityScreensRuleTest {
    /** The eight screens of `core/security`, as its manifest declares them. */
    private val screens = listOf(
        "app.shkriuss.core.security.SecurityActivity",
        "app.shkriuss.core.security.CreateRecoveryKeyActivity",
        "app.shkriuss.core.security.EnterRecoveryKeyActivity",
        "app.shkriuss.core.security.ShowRecoveryKeyActivity",
        "app.shkriuss.core.security.AppLockActivity",
        "app.shkriuss.core.security.TurnOnAppLockActivity",
        "app.shkriuss.core.security.HandoverActivity",
        "app.shkriuss.core.security.GetKeysActivity",
    )

    private val prompt = "android.permission.USE_BIOMETRIC"
    private val hiding = "android.permission.HIDE_OVERLAY_WINDOWS"

    /**
     * One permission element of a manifest: its tag, its name, more attributes of the Android namespace, a
     * namespace prefix for the tag, if any, and child elements, as XML.
     */
    private data class Request(
        val tag: String,
        val name: String,
        val attributes: Map<String, String> = emptyMap(),
        val prefixed: Boolean = false,
        val children: List<String> = emptyList(),
    )

    /** An element [tag], in another namespace if [prefixed]. Android reads its name without the namespace. */
    private fun startTag(tag: String, prefixed: Boolean) = if (prefixed) """<x:$tag xmlns:x="urn:example"""" else "<$tag"

    /** A merged manifest with one element per entry of [permissions], the screens [activities] and [prefixedActivities]. */
    private fun manifest(permissions: List<Request>, activities: List<String>, prefixedActivities: List<String> = emptyList()): Document {
        val requested = permissions.joinToString("\n") { (tag, name, attributes, prefixed, children) ->
            val more = attributes.entries.joinToString("") { (key, value) -> """ android:$key="$value"""" }
            val start = """    ${startTag(tag, prefixed)} android:name="$name"$more"""
            if (children.isEmpty()) "$start />" else "$start>${children.joinToString("")}</${if (prefixed) "x:" else ""}$tag>"
        }
        val declared = activities.map { it to false }.plus(prefixedActivities.map { it to true })
            .joinToString("\n") { (name, prefixed) -> """        ${startTag("activity", prefixed)} android:name="$name" android:exported="false" />""" }
        val xml = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.shkriuss.test">
            $requested
                <application>
            $declared
                </application>
            </manifest>
        """.trimIndent()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
    }

    private fun requests(vararg names: String) = names.map { Request("uses-permission", it) }

    private fun problems(permissions: List<Request>, activities: List<String>, prefixedActivities: List<String> = emptyList()): List<String> =
        CheckApkRulesTask.securityScreenProblems(manifest(permissions, activities, prefixedActivities))

    private fun assertOneProblem(expected: String, problems: List<String>) {
        assertEquals("expected one problem with \"$expected\", found $problems", 1, problems.size)
        assertTrue("expected \"$expected\" in ${problems.single()}", expected in problems.single())
        assertTrue("the problem names its decision record: ${problems.single()}", "ADR 0033" in problems.single())
    }

    @Test
    fun anAppWithTheScreensAndBothPermissionsPasses() {
        assertEquals(emptyList<String>(), problems(requests(prompt, hiding), screens))
        // As Water has them, beside the three of its reminders and its own screen.
        val water = requests("android.permission.POST_NOTIFICATIONS", prompt, "android.permission.USE_EXACT_ALARM", hiding)
        assertEquals(emptyList<String>(), problems(water, listOf("app.shkriuss.water.WaterActivity") + screens))
    }

    @Test
    fun anAppWithNoScreenOfCoreSecurityNeedsNeitherPermission() {
        // As Catalog: it removes the eight screens and both permissions.
        assertEquals(emptyList<String>(), problems(emptyList(), listOf("app.shkriuss.catalog.CatalogActivity")))
        assertEquals(emptyList<String>(), problems(emptyList(), emptyList()))
    }

    @Test
    fun theScreensWithoutThePermissionToHideOtherAppsWindowsFail() =
        assertOneProblem("no <uses-permission> $hiding", problems(requests(prompt), screens))

    @Test
    fun theScreensWithoutThePermissionForTheSystemPromptFail() =
        assertOneProblem("no <uses-permission> $prompt", problems(requests(hiding), screens))

    @Test
    fun theScreensWithNeitherPermissionFailOnceForEach() {
        val found = problems(emptyList(), screens)
        assertEquals(found.toString(), 2, found.size)
        assertTrue(found.toString(), found.any { "no <uses-permission> $prompt" in it })
        assertTrue(found.toString(), found.any { "no <uses-permission> $hiding" in it })
        found.forEach { assertTrue(it, "ADR 0033" in it) }
    }

    @Test
    fun eachOfTheEightScreensAloneNeedsBothPermissions() {
        screens.forEach { screen ->
            val found = problems(requests(prompt), listOf("app.shkriuss.water.WaterActivity", screen))
            assertOneProblem("<activity> $screen of core/security", found)
            assertTrue(found.single(), "no <uses-permission> $hiding" in found.single())
        }
    }

    @Test
    fun aNewScreenOfTheModuleCountsToo() =
        assertOneProblem(
            "<activity> app.shkriuss.core.security.SomeLaterActivity of core/security",
            problems(requests(prompt), listOf("app.shkriuss.core.security.SomeLaterActivity")),
        )

    @Test
    fun theProblemNamesTheFirstScreenAndCountsTheRest() =
        assertOneProblem("<activity> ${screens.first()} and 7 more of core/security", problems(requests(prompt), screens))

    @Test
    fun aPermissionDeclaredOrAskedAnyOtherWayDoesNotCount() {
        listOf("permission", "uses-permission-sdk-23").forEach { tag ->
            assertOneProblem("no <uses-permission> $hiding", problems(requests(prompt) + Request(tag, hiding), screens))
        }
    }

    /**
     * The attributes with which Android requests a permission only on some versions or phones, each with a value
     * that leaves it out somewhere: on Android 16 and 17, on Android 15, on a phone without the feature, and on a
     * phone with a touchscreen.
     */
    private val notAlwaysRequested = listOf(
        "maxSdkVersion" to "35",
        "minSdkVersion" to "36",
        "requiredFeature" to "android.hardware.nonexistent",
        "requiredNotFeature" to "android.hardware.touchscreen",
    )

    @Test
    fun aPermissionRequestedOnlyOnSomeVersionsOrPhonesDoesNotCount() {
        notAlwaysRequested.forEach { (attribute, value) ->
            listOf(prompt to hiding, hiding to prompt).forEach { (limited, other) ->
                val found = problems(requests(other) + Request("uses-permission", limited, mapOf(attribute to value)), screens)
                assertOneProblem("requests $limited only with android:$attribute", found)
            }
        }
    }

    @Test
    fun aPermissionWithAFeatureConditionInsideDoesNotCount() {
        // Each child as written, and one in another namespace: Android reads the child's name without it.
        listOf(
            "<required-feature>" to """<required-feature android:name="android.hardware.nonexistent" />""",
            "<required-not-feature>" to """<required-not-feature android:name="android.hardware.touchscreen" />""",
            "<required-feature>" to """<x:required-feature xmlns:x="urn:example" android:name="android.hardware.nonexistent" />""",
        ).forEach { (element, child) ->
            listOf(prompt to hiding, hiding to prompt).forEach { (limited, other) ->
                val found = problems(requests(other) + Request("uses-permission", limited, children = listOf(child)), screens)
                assertOneProblem("requests $limited only with $element", found)
            }
        }
    }

    @Test
    fun theTaskRunsTheRule() {
        // Through the list of rules the task runs on every merged manifest, not the rule alone. Both
        // permissions are on Notes' allow list, so the only problem is the capped request.
        val capped = requests(prompt) + Request("uses-permission", hiding, mapOf("maxSdkVersion" to "35"))
        val found = CheckApkRulesTask.manifestRuleProblems(manifest(capped, screens), "notes")
        assertOneProblem("requests $hiding only with android:maxSdkVersion", found)
    }

    @Test
    fun aCapAtAnyAndroidVersionFails() {
        // Android 15 is the minimum and 17 the newest today. A later Android would not grant the permission.
        listOf("35", "36", "37").forEach { sdk ->
            val found = problems(requests(prompt) + Request("uses-permission", hiding, mapOf("maxSdkVersion" to sdk)), screens)
            assertOneProblem("requests $hiding only with android:maxSdkVersion", found)
        }
    }

    @Test
    fun aLimitedRequestBesideAFullOneStillPasses() {
        notAlwaysRequested.forEach { (attribute, value) ->
            val both = requests(prompt, hiding) + Request("uses-permission", hiding, mapOf(attribute to value))
            assertEquals(attribute, emptyList<String>(), problems(both, screens))
        }
    }

    @Test
    fun aScreenWithANamespacePrefixCountsAsAScreen() =
        assertOneProblem(
            "no <uses-permission> $hiding",
            problems(requests(prompt), emptyList(), prefixedActivities = listOf("app.shkriuss.core.security.SecurityActivity")),
        )

    @Test
    fun aPermissionWithANamespacePrefixCountsAsARequest() {
        val prefixedHiding = requests(prompt) + Request("uses-permission", hiding, prefixed = true)
        assertEquals(emptyList<String>(), problems(prefixedHiding, screens))
    }

    @Test
    fun aScreenOfAnotherPackageWithALikeNameDoesNotCount() {
        val others = listOf("app.shkriuss.core.securityx.SecurityActivity", "com.example.app.shkriuss.core.security.SecurityActivity")
        assertEquals(emptyList<String>(), problems(emptyList(), others))
    }
}
