package app.shkriuss.shelf

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.FileNotFoundException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Shelf's camera provider, as the camera app reaches it through Android
 * (docs/apps/meals/spec.md, "Taking a photo", point 2): the capture file
 * alone, only while Shelf waits for the camera, and only to write or to
 * read and write. What else the provider refuses is tested with Meals:
 * the code is the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class)
class CameraProviderTest {
    private val app = ApplicationProvider.getApplicationContext<UnlockedShelfApp>()
    private val resolver = app.contentResolver
    private val camera = app.shelf.camera

    /** The form made the empty capture file and starts the camera, as **Take a photo** does. */
    private fun theCameraStarts() {
        camera.newCapture()
        camera.start()
    }

    private fun refused(open: () -> Any?) {
        assertThrows(FileNotFoundException::class.java) { open() }
    }

    @Test
    fun whileShelfWaitsTheCameraWritesThePhotoIntoTheCaptureFile() {
        theCameraStarts()
        checkNotNull(resolver.openOutputStream(camera.captureUri, "w")).use { it.write(byteArrayOf(1, 2, 3)) }
        assertArrayEquals(byteArrayOf(1, 2, 3), camera.capture.readBytes())
        refused { resolver.openInputStream(camera.captureUri) }
    }

    @Test
    fun nothingIsOpenedBeforeAndAfter() {
        camera.newCapture()
        refused { resolver.openOutputStream(camera.captureUri, "w") }
        camera.start()
        camera.end()
        refused { resolver.openOutputStream(camera.captureUri, "w") }
    }

    @Test
    fun noOtherFileIsOpenedAndNoneIsMade() {
        theCameraStarts()
        refused { resolver.openOutputStream(Uri.parse("content://${camera.captureUri.authority}/photos/other"), "w") }
        camera.removeCapture()
        refused { resolver.openOutputStream(camera.captureUri, "w") }
        assertFalse(camera.capture.exists())
    }
}
