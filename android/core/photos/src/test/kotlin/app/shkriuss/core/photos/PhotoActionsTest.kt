package app.shkriuss.core.photos

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.shkriuss.core.photos.files.ChosenDocument
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.theOpenedScreenCloses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * How a form starts the camera, the photo picker and "create document",
 * and what it hears of each, also when the phone has no such app or Android
 * makes the screen anew meanwhile.
 */
@RunWith(RobolectricTestRunner::class)
class PhotoActionsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private val form = TestForm()
    private lateinit var actions: PhotoActions

    /** The addresses whose grant was ended, in order. */
    private val revoked = mutableListOf<Uri>()
    private val screen = StateRestorationTester(compose)

    private fun show() = screen.setContent {
        val context = LocalContext.current
        val watched = object : ContextWrapper(context) {
            override fun revokeUriPermission(uri: Uri, modeFlags: Int) {
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, modeFlags)
                revoked += uri
            }
        }
        CompositionLocalProvider(LocalContext provides (watched as Context)) { actions = rememberPhotoActions(form, mostPhotos = 4) }
    }

    private val scenario get() = compose.activityRule.scenario

    private fun opened(): String? = scenario.openedForResult()?.action

    private fun press(action: PhotoActions.() -> Unit) = compose.runOnIdle { actions.action() }

    /** From now on the phone has no app for any of the three screens. */
    private fun noAppAnswers() = shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)

    @Test
    fun eachCameraGetsTheAddressOfItsFileAndItsGrantEndsWhenItReturnsWhateverItAnswers() {
        show()
        listOf(true, false).forEach { ok ->
            press { takePhoto() }
            val camera = checkNotNull(scenario.openedForResult())
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, camera.action)
            @Suppress("DEPRECATION")
            assertEquals(form.captureUri, camera.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))
            revoked.clear()

            compose.theOpenedScreenCloses(scenario, answer = null, ok = ok)

            assertEquals(listOf(form.captureUri), revoked)
            assertEquals(ok, form.returned.last())
        }
        assertEquals(2, form.returned.size)
    }

    /** The next run of the app knows nothing of the file. The address is in the saved state of the screen. */
    @Test
    fun theGrantOfTheCameraEndsAlsoOnceAndroidMadeTheScreenAnew() {
        show()
        press { takePhoto() }
        val given = form.captureUri
        form.captureUri = null

        screen.emulateSavedInstanceStateRestore()
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        assertEquals(listOf(given), revoked)
        assertEquals(listOf(true), form.returned)
    }

    /** The file goes with the form: a camera would have nothing to write into. */
    @Test
    fun noCameraStartsForAFormThatClosedInThatMoment() {
        show()
        form.closesAtOnce = true

        press { takePhoto() }

        assertNull(opened())
        assertEquals(0, form.noCamera)
    }

    @Test
    fun noCameraStartsWhileTheFormMayNotTakeAPhoto() {
        show()
        form.mayTake = false

        press { takePhoto() }

        assertNull(opened())
        assertEquals(0, form.noCamera)
    }

    @Test
    fun withNoCameraAppTheGrantEndsAndTheFormHearsOfIt() {
        show()
        noAppAnswers()

        press { takePhoto() }

        assertEquals(listOf(form.captureUri), revoked)
        assertEquals(1, form.noCamera)
    }

    @Test
    fun theFormGetsWhatThePickerGave() {
        show()
        press { choosePhotos() }
        assertEquals(MediaStore.ACTION_PICK_IMAGES, opened())

        compose.theOpenedScreenCloses(scenario, pickedAnswer(document(1), document(2)))

        assertEquals(listOf(2), form.picked)
    }

    /** Without an answer the buttons of the form would stay off. */
    @Test
    fun withNoPickerTheFormHearsThatNothingWasPicked() {
        show()
        noAppAnswers()

        press { choosePhotos() }

        assertEquals(listOf(0), form.picked)
    }

    @Test
    fun aCopyGoesIntoTheChosenDocumentAlsoOnceAndroidMadeTheScreenAnew() {
        show()
        press { saveCopy("photo-1") }
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, opened())

        screen.emulateSavedInstanceStateRestore()
        compose.theOpenedScreenCloses(scenario, picked = document(1))

        assertEquals(listOf("photo-1"), form.copies.map { it.first })
        assertTrue(form.copies.single().second is ChosenDocument)
    }

    @Test
    fun oneCopyAtATimeIsAskedFor() {
        show()
        press { saveCopy("photo-1") }
        press { saveCopy("photo-2") }
        compose.theOpenedScreenCloses(scenario, picked = document(1))
        assertNull("The second press opened nothing", opened())
        assertEquals(listOf("photo-1"), form.copies.map { it.first })

        form.isCopying = true
        press { saveCopy("photo-2") }
        assertNull(opened())

        form.isCopying = false
        press { saveCopy("photo-2") }
        compose.theOpenedScreenCloses(scenario)
        assertEquals("Left without a document", 1, form.copies.size)
        press { saveCopy("photo-3") }
        compose.theOpenedScreenCloses(scenario, picked = document(3))
        assertEquals(listOf("photo-1", "photo-3"), form.copies.map { it.first })
    }

    @Test
    fun aPhoneThatCouldNotAskForADocumentIsAskedAgain() {
        show()
        noAppAnswers()
        press { saveCopy("photo-1") }
        assertNull(opened())

        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(false)
        press { saveCopy("photo-2") }
        compose.theOpenedScreenCloses(scenario, picked = document(2))

        assertEquals(listOf("photo-2"), form.copies.map { it.first })
    }

    private fun document(number: Int): Uri = Uri.parse("content://com.android.externalstorage.documents/document/$number")

    /** A form that notes what it hears. */
    private class TestForm : PhotoForm {
        var mayTake = true
        var closesAtOnce = false
        var cameras = 0
        var noCamera = 0
        val returned = mutableListOf<Boolean>()
        val picked = mutableListOf<Int>()
        val copies = mutableListOf<Pair<String, CopyTarget>>()

        override var captureUri: Uri? = null

        override fun takePhoto(): Boolean {
            if (mayTake) captureUri = if (closesAtOnce) null else Uri.parse("content://app.shkriuss.test.camera/${++cameras}.jpg")
            return mayTake
        }

        override fun noCameraApp() {
            noCamera++
        }

        override fun cameraReturned(tookPhoto: Boolean) {
            returned += tookPhoto
        }

        override fun choosePhotos(): Int? = 3

        override fun photosPicked(picked: List<PhotoSource>) {
            this.picked += picked.size
        }

        override var isCopying: Boolean = false

        override fun copyName(): String = "copy.jpg"

        override fun saveCopyOf(photoId: String, target: CopyTarget) {
            copies += photoId to target
        }
    }
}
