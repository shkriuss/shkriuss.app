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
    private val capture = app.repairs.camera.newCapture()

    /** What the camera app does with the address that it was given. */
    private fun takeAPhoto() = checkNotNull(app.contentResolver.openOutputStream(capture.uri, "w")).use { it.write("photo".toByteArray()) }

    @Test
    fun theCameraWritesTheCaptureFileOnlyWhileRepairsWaitsForIt() {
        takeAPhoto()
        assertEquals("photo", capture.file.readText())
        assertThrows("Never to read alone", FileNotFoundException::class.java) { app.contentResolver.openInputStream(capture.uri) }
        capture.end()
        assertThrows("It is back", FileNotFoundException::class.java) { takeAPhoto() }
    }

    @Test
    fun noOtherAddressOpensAFile() {
        val other = capture.uri.buildUpon().path("photos/capture.jpg").build()
        assertThrows(FileNotFoundException::class.java) { app.contentResolver.openOutputStream(other, "w") }
    }
}
