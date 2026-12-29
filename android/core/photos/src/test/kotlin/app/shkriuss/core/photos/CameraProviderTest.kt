package app.shkriuss.core.photos

import android.app.Application
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The camera provider in an app that is no [CameraHost], and in one that
 * is. Meals' tests show all that it opens and refuses, as its manifest
 * declares it (`app/meals`).
 */
@RunWith(RobolectricTestRunner::class)
class CameraProviderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val provider = Robolectric.buildContentProvider(CameraProvider::class.java).create(ProviderInfo().apply { authority = AUTHORITY }).get()

    @Test
    fun anAppClassThatHasNoCameraOpensNothing() {
        assertThrows(FileNotFoundException::class.java) { provider.openFile(Uri.parse("content://$AUTHORITY/capture.jpg"), "w") }
    }

    @Test
    @Config(application = CameraApp::class)
    fun aCaptureFileOpensOnlyByItsAddressOnlyToWriteAndOnlyWhileTheAppWaitsForItsCamera() {
        val camera = (app as CameraApp).camera
        val capture = camera.newCapture()
        fun refused(uri: Uri, mode: String) {
            assertThrows(FileNotFoundException::class.java) { provider.openFile(uri, mode) }
        }
        fun write(to: CaptureFile, byte: Int) = provider.openFile(to.uri, "w").use { opened -> FileOutputStream(opened.fileDescriptor).write(byte) }

        write(capture, 7)

        assertArrayEquals(byteArrayOf(7), capture.file.readBytes())
        refused(capture.uri, "r")
        refused(capture.uri, "nonsense")
        // A file of an earlier run is there, but no camera of this run has it.
        File(camera.folder, "other.jpg").writeBytes(byteArrayOf(1))
        refused(Uri.parse("content://$AUTHORITY/other.jpg"), "w")
        refused(Uri.parse("content://app.shkriuss.other.camera/${capture.file.name}"), "w")
        val ofAnotherWindow = camera.newCapture()
        capture.end()
        refused(capture.uri, "w")
        write(ofAnotherWindow, 8)
        assertArrayEquals(byteArrayOf(7), capture.file.readBytes())
        assertArrayEquals(byteArrayOf(8), ofAnotherWindow.file.readBytes())
    }

    /** An app with a camera. */
    class CameraApp : Application(), CameraHost {
        override val camera: PhotoCamera by lazy { PhotoCamera(File(noBackupFilesDir, "camera"), AUTHORITY) }
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.camera"
    }
}
