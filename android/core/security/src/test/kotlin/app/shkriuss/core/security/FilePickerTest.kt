package app.shkriuss.core.security

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitForOpened
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The file picker of `core/testing`, on which the backup tests of every app
 * rely: what a screen opened for a result, the answer it gets, and the
 * documents behind it. It is here because `core/testing` itself has no
 * Compose.
 */
@RunWith(RobolectricTestRunner::class)
class FilePickerTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<PickingScreen>

    @Before
    fun aScreenThatPicks() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, PickingScreen::class.java))
        scenario = ActivityScenario.launch(PickingScreen::class.java)
    }

    @After
    fun close() = scenario.close()

    private fun open(action: String) = scenario.onActivity { it.open(action) }

    /** The answers the screen got, in order. */
    private fun answers(): List<Pair<Int, Intent?>> {
        var answers = emptyList<Pair<Int, Intent?>>()
        scenario.onActivity { answers = it.answers.toList() }
        return answers
    }

    @Test
    fun aTestSeesWhatTheScreenOpenedUntilItCloses() {
        assertNull(scenario.openedForResult())
        open(Intent.ACTION_CREATE_DOCUMENT)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }.action)
        assertEquals("a look does not close it", Intent.ACTION_CREATE_DOCUMENT, scenario.openedForResult()?.action)
        compose.theOpenedScreenCloses(scenario)
        assertNull(scenario.openedForResult())
    }

    @Test
    fun aWaitForAnotherScreenThanTheOpenedOneFails() {
        open(Intent.ACTION_CREATE_DOCUMENT)
        assertThrows(ComposeTimeoutException::class.java) { compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT } }
    }

    @Test
    fun noScreenClosesWhenNoneWasOpened() {
        val failure = assertThrows(IllegalStateException::class.java) { compose.theOpenedScreenCloses(scenario) }
        assertEquals("The app has opened no screen for a result", failure.message)
    }

    @Test
    fun thePickedDocumentTheUserWhoLeftAndTheCameraEachGiveTheirAnswer() {
        val document = TestDocuments.uri("one.txt")
        open(Intent.ACTION_OPEN_DOCUMENT)
        compose.theOpenedScreenCloses(scenario, document)
        open(Intent.ACTION_OPEN_DOCUMENT)
        compose.theOpenedScreenCloses(scenario)
        open("camera")
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)
        val (picked, left, camera) = answers()
        assertEquals(Activity.RESULT_OK to document, picked.first to picked.second?.data)
        assertEquals(Activity.RESULT_CANCELED to null, left)
        assertEquals(Activity.RESULT_OK to null, camera)
    }

    @Test
    fun severalPickedDocumentsComeInTheirOrder() {
        val documents = listOf("one.txt", "two.txt", "three.txt").map(TestDocuments::uri)
        open(Intent.ACTION_OPEN_DOCUMENT)
        compose.theOpenedScreenCloses(scenario, pickedAnswer(*documents.toTypedArray()))
        val (code, answer) = answers().single()
        val clip = checkNotNull(answer?.clipData)
        assertEquals(Activity.RESULT_OK, code)
        assertEquals(documents, List<Uri>(clip.itemCount) { clip.getItemAt(it).uri })
    }

    @Test
    fun theDocumentsAreFilesInAFolderThatStartsEmpty() {
        pickerDocuments()
        TestDocuments.file("one.txt").writeText("One")
        TestDocuments.onOpen = { error("A test before this one") }
        pickerDocuments()
        assertFalse("the document of the test before is gone", TestDocuments.file("one.txt").exists())
        TestDocuments.file("two.txt").writeText("Two")
        val read = RuntimeEnvironment.getApplication().contentResolver.openInputStream(TestDocuments.uri("two.txt"))
        assertArrayEquals("Two".toByteArray(), checkNotNull(read).use { it.readBytes() })
        assertEquals(File(RuntimeEnvironment.getApplication().cacheDir, "picker-documents"), TestDocuments.folder)
    }
}

/** A screen that opens another one for a result and keeps each answer. */
internal class PickingScreen : ComponentActivity() {
    val answers = mutableListOf<Pair<Int, Intent?>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { BasicText("Pick") }
    }

    @Suppress("DEPRECATION") // The plain call: what the launchers of Activity Compose use in the end.
    fun open(action: String) = startActivityForResult(Intent(action), 1)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        answers += resultCode to data
    }
}
