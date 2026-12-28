package app.shkriuss.core.photos

import android.net.Uri
import app.shkriuss.core.testing.jpeg
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The capture file, which the camera app writes into (docs/apps/meals/spec.md, "Taking a photo"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoCameraTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val camera by lazy { PhotoCamera(File(folder, "camera"), AUTHORITY) }

    @Test
    fun theCaptureFileHasOneAddressOfTheCameraProvider() {
        assertEquals(Uri.parse("content://app.shkriuss.test.camera/capture.jpg"), camera.captureUri)
    }

    @Test
    fun aNewCaptureFileIsEmptyAndCutsAnOldOneToZero() {
        val first = camera.newCapture()
        first.writeBytes(jpeg())

        val second = camera.newCapture()

        assertEquals(first, second)
        assertEquals(0L, second.length())
        assertEquals("camera", second.parentFile!!.name)
    }

    @Test
    fun theCaptureFileIsRemoved() {
        camera.newCapture().writeBytes(jpeg())

        assertTrue(camera.removeCapture())

        assertFalse(camera.capture.exists())
        assertTrue("Nothing to remove is done", camera.removeCapture())
    }

    /** A camera app may still have the file open. The photo in it is not encrypted. */
    @Test
    fun aRemovedCaptureFileIsEmptyForWhoeverStillHasItOpen() {
        camera.newCapture().writeBytes(jpeg())

        FileInputStream(camera.capture).use { open ->
            assertTrue(camera.removeCapture())

            assertEquals("The end of the file", -1, open.read())
        }
    }

    @Test
    fun aCaptureFileThatIsLeftGoesButNotTheOneThatTheCameraHas() {
        val capture = camera.newCapture()
        assertTrue(camera.removeLeftCapture())
        assertTrue("The camera has it", capture.exists())

        // Another run of Meals knows nothing of that camera: the file is one that was left.
        assertTrue(PhotoCamera(checkNotNull(capture.parentFile), AUTHORITY).removeLeftCapture())
        assertFalse(capture.exists())
        assertTrue(camera.removeCapture())
        assertTrue("Nothing to remove is done", camera.removeLeftCapture())
    }

    @Test
    fun noFolderForTheCameraThrows() {
        val blocked = PhotoCamera(File(folder, "camera").apply { writeBytes(byteArrayOf(1)) }, AUTHORITY)

        val thrown = runCatching { blocked.newCapture() }.exceptionOrNull()

        assertTrue(thrown is IOException)
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.camera"
    }
}
