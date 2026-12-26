package app.shkriuss.core.testing

import android.app.Activity
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The check that the launcher finds an app's screen and no other intent
 * does ([LauncherCheck]), on sample manifests: one that passes, and one for
 * each way to fail.
 */
class LauncherCheckTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** A merged manifest with [activities], beside a screen of `core/security` and one that any app may start. */
    private fun manifest(activities: String): File = temporary.newFile().apply {
        writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.shkriuss.sample">
                <application>
                    <activity android:name="app.shkriuss.core.security.SecurityActivity" android:exported="false" />
                    <activity android:name="app.shkriuss.core.security.HandoverActivity" android:exported="true">
                        <intent-filter><action android:name="app.shkriuss.action.HANDOVER" /></intent-filter>
                    </activity>
                    $activities
                </application>
            </manifest>
            """.trimIndent(),
        )
    }

    /** The app's screen in a merged manifest, with [filters]. */
    private fun screen(filters: String, exported: String = "android:exported=\"true\""): String =
        "<activity android:name=\"${SampleScreen::class.java.name}\" $exported>$filters</activity>"

    private fun assertFails(activities: String, message: String) {
        val failure = assertThrows(AssertionError::class.java) { LauncherCheck.check(SampleScreen::class.java, manifest(activities)) }.message.orEmpty()
        assertTrue(failure, failure.startsWith(SampleScreen::class.java.name) || failure.startsWith("The launcher cannot start"))
        assertTrue(failure, failure.contains(message))
    }

    @Test
    fun aScreenWithTheFilterOfTheLauncherPasses() {
        LauncherCheck.check(SampleScreen::class.java, manifest(screen(LAUNCHER)))
    }

    @Test
    fun aScreenThatIsMissingOrThereTwiceFails() {
        assertFails("", "is in the merged manifest 0 times, not once")
        assertFails(screen(LAUNCHER) + screen(LAUNCHER), "is in the merged manifest 2 times, not once")
    }

    @Test
    fun aScreenThatIsNotExportedFails() {
        assertFails(screen(LAUNCHER, exported = "android:exported=\"false\""), "exported is \"false\"")
        assertFails(screen(LAUNCHER, exported = ""), "exported is \"\"")
    }

    @Test
    fun aScreenWithNoFilterFails() {
        assertFails(screen(""), "but has []")
    }

    /** What the first category alone does not show: the launcher finds the screen, and so does another app's intent. */
    @Test
    fun aSecondFilterFails() {
        assertFails(screen("$LAUNCHER<intent-filter><action android:name=\"android.intent.action.VIEW\" /></intent-filter>"), "<action> android.intent.action.VIEW")
    }

    @Test
    fun aWordMoreInTheFilterOfTheLauncherFails() {
        assertFails(screen(filter("<action android:name=\"android.intent.action.VIEW\" />")), "<action> android.intent.action.VIEW")
        assertFails(screen(filter("<category android:name=\"android.intent.category.DEFAULT\" />")), "<category> android.intent.category.DEFAULT")
        assertFails(screen(filter("<data android:scheme=\"https\" />")), "<data> ")
    }

    @Test
    fun aFilterThatTheLauncherDoesNotLookForFails() {
        assertFails(
            screen("<intent-filter><action android:name=\"android.intent.action.MAIN\" /><category android:name=\"android.intent.category.INFO\" /></intent-filter>"),
            "<category> android.intent.category.INFO",
        )
    }

    /** The name of the app's screen in the samples. No test starts it. */
    private class SampleScreen : Activity()

    private companion object {
        /** The launcher's intent filter, with [more] after it. */
        fun filter(more: String = ""): String =
            "<intent-filter><action android:name=\"android.intent.action.MAIN\" /><category android:name=\"android.intent.category.LAUNCHER\" />$more</intent-filter>"

        val LAUNCHER = filter()
    }
}
