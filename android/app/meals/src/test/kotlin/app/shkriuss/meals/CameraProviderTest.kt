package app.shkriuss.meals

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.PhotoIntents
import java.io.FileNotFoundException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What Meals' camera provider opens, as the camera app reaches it through
 * Android (docs/apps/meals/spec.md, "Taking a photo", point 2): the
 * capture file alone, only while this run of Meals waits for the camera,
 * only to write, and never a file it would have to make.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class)
class CameraProviderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val resolver = app.contentResolver
    private lateinit var services: MealsServices
    private lateinit var capture: Uri

    @Before
    fun theApp() {
        services = (app as MealsTestApp).test.services
        capture = PhotoIntents.captureUri(app)
    }

    /** The form made the empty capture file and starts the camera, as Take a photo does. */
    private fun theCameraStarts() {
        services.repository.store.newCapture()
        services.camera.start()
    }

    @Test
    fun whileMealsWaitsTheCameraWritesThePhotoIntoTheCaptureFile() {
        theCameraStarts()

        resolver.openOutputStream(capture, "w")!!.use { it.write(byteArrayOf(1, 2, 3)) }

        assertArrayEquals(byteArrayOf(1, 2, 3), services.repository.store.capture.readBytes())
    }

    @Test
    fun aCameraThatReadsWhatItWroteOpensTheFileToReadAndWrite() {
        theCameraStarts()

        resolver.openFileDescriptor(capture, "rw")!!.use { }
        resolver.openOutputStream(capture, "wt")!!.use { it.write(byteArrayOf(4)) }

        assertArrayEquals(byteArrayOf(4), services.repository.store.capture.readBytes())
    }

    @Test
    fun theFileIsNotOpenedToReadAlone() {
        theCameraStarts()

        refused { resolver.openInputStream(capture) }
        refused { resolver.openFileDescriptor(capture, "r") }
    }

    @Test
    fun nothingIsOpenedWhileMealsDoesNotWaitForTheCamera() {
        services.repository.store.newCapture()

        refused { resolver.openOutputStream(capture, "w") }
        services.camera.start()
        services.camera.end()
        refused { resolver.openOutputStream(capture, "w") }
    }

    @Test
    fun noOtherAddressOfTheProviderOpensAFile() {
        theCameraStarts()
        val authority = PhotoIntents.cameraAuthority(app)

        refused { resolver.openOutputStream(Uri.parse("content://$authority/other.jpg"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/camera/capture.jpg"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/"), "w") }
    }

    @Test
    fun aCaptureFileThatIsGoneIsNotMadeAgain() {
        theCameraStarts()
        services.repository.store.removeCapture()

        refused { resolver.openOutputStream(capture, "w") }
        assertFalse(services.repository.store.capture.exists())
    }

    @Test
    fun itAnswersNoQueryAndChangesNoRecord() {
        theCameraStarts()

        assertNull(resolver.query(capture, null, null, null, null))
        assertNull(resolver.getType(capture))
        assertNull(resolver.insert(capture, ContentValues()))
        assertEquals(0, resolver.update(capture, ContentValues(), null, null))
        assertEquals(0, resolver.delete(capture, null, null))
        assertEquals(true, services.repository.store.capture.isFile)
    }

    private fun refused(open: () -> Any?) {
        assertThrows(FileNotFoundException::class.java) { open() }
    }
}
