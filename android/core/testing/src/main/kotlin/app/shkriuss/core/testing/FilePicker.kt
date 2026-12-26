package app.shkriuss.core.testing

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ActivityScenario
import java.io.File
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/*
 * The system file picker in the tests of an app. Robolectric shows no
 * picker: a test sees what the screen asked for ([waitForOpened]) and
 * hands it the answer ([theOpenedScreenCloses]).
 */

/** Sets up the documents of the test's file picker ([TestDocuments]), as files in [folder]. */
fun pickerDocumentsIn(folder: File) {
    TestDocuments.folder = folder
    TestDocuments.onOpen = {}
    Robolectric.setupContentProvider(TestDocuments::class.java, TestDocuments.AUTHORITY)
}

/** Sets up the documents of the test's file picker, as files in a new, empty folder of the test app. */
fun pickerDocuments() {
    val app = RuntimeEnvironment.getApplication()
    pickerDocumentsIn(
        File(app.cacheDir, "picker-documents").apply {
            deleteRecursively()
            mkdirs()
        },
    )
}

/** The screen of Android or of `core/security` that the app opened for a result and that still waits, or null. */
fun <A : Activity> ActivityScenario<A>.openedForResult(): Intent? {
    var opened: Intent? = null
    onActivity { opened = shadowOf(it).peekNextStartedActivityForResult()?.intent }
    return opened
}

/** Waits up to five seconds until the app has opened a screen for a result that [matches], and gives its intent. */
fun <A : Activity> ComposeTestRule.waitForOpened(scenario: ActivityScenario<A>, matches: (Intent) -> Boolean): Intent {
    waitUntil(WAIT_MILLIS) { scenario.openedForResult()?.let(matches) == true }
    return checkNotNull(scenario.openedForResult())
}

/**
 * The screen the app opened for a result closes. With [picked], it is
 * Android's file picker and the user picked that document. With null, the
 * user left it, or it is a screen of `core/security`, which sets no result.
 */
fun <A : Activity> ComposeTestRule.theOpenedScreenCloses(scenario: ActivityScenario<A>, picked: Uri? = null) =
    theOpenedScreenCloses(scenario, answer = picked?.let { Intent().setData(it) })

/**
 * The screen the app opened for a result closes with [answer], such as
 * several documents ([pickedAnswer]). [ok] says whether it did what it was
 * opened for: the camera says so with no answer.
 */
fun <A : Activity> ComposeTestRule.theOpenedScreenCloses(scenario: ActivityScenario<A>, answer: Intent?, ok: Boolean = answer != null) {
    scenario.onActivity { activity ->
        val opened = checkNotNull(shadowOf(activity).nextStartedActivityForResult) { "The app has opened no screen for a result" }
        shadowOf(activity).receiveResult(opened.intent, if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, answer)
    }
    waitForIdle()
}

/** The answer of a picker that takes several documents: [picked], at least one, in the order they were picked. */
fun pickedAnswer(vararg picked: Uri): Intent = Intent().apply {
    clipData = ClipData.newRawUri("", picked.first()).apply { picked.drop(1).forEach { addItem(ClipData.Item(it)) } }
}

private const val WAIT_MILLIS = 5_000L
