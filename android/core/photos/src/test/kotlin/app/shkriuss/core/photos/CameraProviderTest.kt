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
    fun theCaptureFileOpensOnlyByItsAddressOnlyToWriteAndOnlyWhileTheAppWaits() {
        val camera = (app as CameraApp).camera
        val capture = camera.newCapture()
        fun refused(uri: Uri, mode: String) {
            assertThrows(FileNotFoundException::class.java) { provider.openFile(uri, mode) }
        }
        refused(camera.captureUri, "w")

        camera.start()
        provider.openFile(camera.captureUri, "w").use { opened -> FileOutputStream(opened.fileDescriptor).write(7) }

        assertArrayEquals(byteArrayOf(7), capture.readBytes())
        refused(camera.captureUri, "r")
        refused(camera.captureUri, "nonsense")
        refused(Uri.parse("content://$AUTHORITY/other.jpg"), "w")
        refused(Uri.parse("content://app.shkriuss.other.camera/capture.jpg"), "w")
        camera.end()
        refused(camera.captureUri, "w")
    }

    /** An app with a camera. */
    class CameraApp : Application(), CameraHost {
        override val camera: PhotoCamera by lazy { PhotoCamera(File(noBackupFilesDir, "camera"), AUTHORITY) }
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.camera"
    }
}
