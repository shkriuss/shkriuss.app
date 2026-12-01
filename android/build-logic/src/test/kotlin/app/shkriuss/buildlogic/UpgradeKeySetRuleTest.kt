package app.shkriuss.buildlogic

import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document

/**
 * Shows that the rule on key sets in the APK rules check
 * ([CheckApkRulesTask.upgradeKeyProblems]) fails a merged manifest that
 * names keys for the app's later updates, each of the four elements alone
 * and in any namespace, and passes one that names none. The owner asked for
 * the rule and this test.
 *
 * The names of the elements are written out here, as aapt2 knows them, not
 * taken from the check. So a check with a shorter list fails a test.
 */
class UpgradeKeySetRuleTest {
    /** A merged manifest with Notes' kind of parts, and [extra] as children of `<manifest>`. */
    private fun manifest(extra: String = ""): Document {
        val xml = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.shkriuss.test">
                <uses-permission android:name="android.permission.USE_BIOMETRIC" />
                <uses-permission android:name="android.permission.HIDE_OVERLAY_WINDOWS" />
                $extra
                <application android:allowBackup="false">
                    <activity android:name="app.shkriuss.notes.NotesActivity" android:exported="true" />
                    <provider android:name="app.shkriuss.core.sync.CourierProvider" android:authorities="app.shkriuss.notes.courier" android:exported="true" />
                    <meta-data android:name="key-sets" android:value="upgrade-key-set" />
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

    private fun problems(extra: String = ""): List<String> = CheckApkRulesTask.upgradeKeyProblems(manifest(extra))

    /** A test key's name and value, as a key set would hold them. Never a real key. */
    private val keySets = """
        <key-sets>
            <key-set android:name="old">
                <public-key android:name="test" android:value="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE" />
            </key-set>
            <upgrade-key-set android:name="old" />
        </key-sets>
    """.trimIndent()

    @Test
    fun aManifestWithNoKeySetPasses() {
        // A meta-data entry whose name and value only look like the elements does not count.
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun aManifestThatNamesAnUpgradeKeyFailsOnceForEachElement() {
        val found = problems(keySets)
        assertEquals(found.toString(), 4, found.size)
        listOf("<key-sets>", "<key-set>", "<public-key>", "<upgrade-key-set>").forEach { element ->
            assertTrue("expected $element in $found", found.any { it.startsWith(element) })
        }
        found.forEach { assertTrue("the problem says what the rule is: $it", "only the suite key" in it) }
    }

    @Test
    fun eachElementAloneFails() {
        mapOf(
            "<key-sets />" to "<key-sets>",
            """<key-set android:name="old" />""" to "<key-set>",
            """<public-key android:name="test" android:value="MFkw" />""" to "<public-key>",
            """<upgrade-key-set android:name="old" />""" to "<upgrade-key-set>",
        ).forEach { (xml, element) ->
            val found = problems(xml)
            assertEquals("$xml: $found", listOf(element), found.map { it.substringBefore(' ') })
        }
    }

    @Test
    fun theTaskRunsTheRule() {
        // Through the list of rules the task runs on every merged manifest, not the rule alone.
        val found = CheckApkRulesTask.manifestRuleProblems(manifest(keySets), "notes")
        assertEquals(CheckApkRulesTask.upgradeKeyProblems(manifest(keySets)), found)
        assertEquals(4, found.size)
    }

    @Test
    fun anElementInAnotherNamespaceFailsToo() {
        // aapt2 keeps an element's name apart from its namespace, and Android reads the name.
        val found = problems("""<x:upgrade-key-set xmlns:x="urn:example" android:name="old" />""")
        assertEquals(found.toString(), listOf("<upgrade-key-set>"), found.map { it.substringBefore(' ') })
    }
}
