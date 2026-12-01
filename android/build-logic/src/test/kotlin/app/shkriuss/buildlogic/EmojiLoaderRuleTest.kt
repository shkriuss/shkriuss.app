package app.shkriuss.buildlogic

import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document

/**
 * Shows that the manifest part of rule 3 in the APK rules check
 * ([CheckApkRulesTask.emojiLoaderProblems]) fails a merged manifest that
 * still starts the emoji font loader, also when its `<meta-data>` has a
 * namespace prefix, and passes one that does not. The loader asks a system
 * font provider, usually Google Play services, for a font.
 *
 * The loader's class name is written out here, not taken from the check.
 */
class EmojiLoaderRuleTest {
    private val loader = "androidx.emoji2.text.EmojiCompatInitializer"

    /** A merged manifest whose application holds [entries]. */
    private fun manifest(vararg entries: String): Document {
        val xml = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.shkriuss.test">
                <application>
                    <provider android:name="androidx.startup.InitializationProvider" android:authorities="app.shkriuss.test.androidx-startup" android:exported="false">
                        ${entries.joinToString("\n")}
                    </provider>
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

    private fun problems(vararg entries: String) = CheckApkRulesTask.emojiLoaderProblems(manifest(*entries))

    @Test
    fun aManifestWithoutTheLoaderPasses() {
        assertEquals(emptyList<String>(), problems())
        // Another startup entry does not count.
        assertEquals(emptyList<String>(), problems("""<meta-data android:name="androidx.lifecycle.ProcessLifecycleInitializer" android:value="androidx.startup" />"""))
    }

    @Test
    fun theLoaderFails() {
        val found = problems("""<meta-data android:name="$loader" android:value="androidx.startup" />""")
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), found.single().startsWith("$loader in the manifest"))
        assertTrue(found.single(), "rule 3" in found.single())
    }

    @Test
    fun theTaskRunsTheRule() {
        // Through the list of rules the task runs on every merged manifest, not the rule alone.
        val document = manifest("""<meta-data android:name="$loader" android:value="androidx.startup" />""")
        val found = CheckApkRulesTask.manifestRuleProblems(document, "notes")
        assertEquals(1, found.size)
        assertTrue(found.single(), found.single().startsWith("$loader in the manifest"))
    }

    @Test
    fun theLoaderWithANamespacePrefixFailsToo() {
        // aapt2 keeps an element's name apart from its namespace, and Android reads only the name.
        val found = problems("""<x:meta-data xmlns:x="urn:example" android:name="$loader" android:value="androidx.startup" />""")
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), found.single().startsWith("$loader in the manifest"))
    }
}
