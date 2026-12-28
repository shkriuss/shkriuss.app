package app.shkriuss.repairs

import androidx.test.core.app.ApplicationProvider
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * That the camera provider in the manifest of Repairs finds the camera of
 * Repairs, and opens its capture file only while Repairs waits for it. The
 * provider itself is code of core/photos, and the tests of Meals cover it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class)
class CameraProviderTest {
    private val app = ApplicationProvider.getApplicationContext<UnlockedRepairsApp>()
    private val camera = app.repairs.camera

    /** What the camera app does with the address that it was given. */
    private fun takeAPhoto() = checkNotNull(app.contentResolver.openOutputStream(camera.captureUri, "w")).use { it.write("photo".toByteArray()) }

    @Test
    fun theCameraWritesTheCaptureFileOnlyWhileRepairsWaitsForIt() {
        camera.newCapture()
        assertThrows("Not started yet", FileNotFoundException::class.java) { takeAPhoto() }
        camera.start()
        takeAPhoto()
        assertEquals("photo", camera.capture.readText())
        assertThrows("Never to read alone", FileNotFoundException::class.java) { app.contentResolver.openInputStream(camera.captureUri) }
        camera.end()
        assertThrows("It is back", FileNotFoundException::class.java) { takeAPhoto() }
    }

    @Test
    fun noOtherAddressOpensAFile() {
        camera.newCapture()
        camera.start()
        val other = camera.captureUri.buildUpon().path("photos/capture.jpg").build()
        assertThrows(FileNotFoundException::class.java) { app.contentResolver.openOutputStream(other, "w") }
    }
}
