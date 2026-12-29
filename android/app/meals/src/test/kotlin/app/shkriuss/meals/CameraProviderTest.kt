package app.shkriuss.meals

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.CaptureFile
import app.shkriuss.feature.meals.MealsServices
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What Meals' camera provider opens, as the camera app reaches it through
 * Android (docs/apps/meals/spec.md, "Taking a photo", point 2): the
 * capture file of that camera alone, only while this run of Meals waits
 * for it, only to write, and never a file it would have to make.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class)
class CameraProviderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val resolver = app.contentResolver
    private lateinit var services: MealsServices

    /** The form made the empty capture file and starts the camera, as Take a photo does. */
    private lateinit var made: CaptureFile
    private lateinit var capture: Uri

    @Before
    fun theCameraStarts() {
        services = (app as MealsTestApp).test.services
        made = services.camera.newCapture()
        capture = made.uri
    }

    @Test
    fun whileMealsWaitsTheCameraWritesThePhotoIntoTheCaptureFile() {
        resolver.openOutputStream(capture, "w")!!.use { it.write(byteArrayOf(1, 2, 3)) }

        assertArrayEquals(byteArrayOf(1, 2, 3), made.file.readBytes())
    }

    @Test
    fun aCameraThatReadsWhatItWroteOpensTheFileToReadAndWrite() {
        resolver.openFileDescriptor(capture, "rw")!!.use { }
        resolver.openOutputStream(capture, "wt")!!.use { it.write(byteArrayOf(4)) }

        assertArrayEquals(byteArrayOf(4), made.file.readBytes())
    }

    @Test
    fun theFileIsNotOpenedToReadAlone() {
        refused { resolver.openInputStream(capture) }
        refused { resolver.openFileDescriptor(capture, "r") }
    }

    @Test
    fun nothingIsOpenedOnceMealsWaitsForTheCameraNoMore() {
        made.end()

        refused { resolver.openOutputStream(capture, "w") }
        assertTrue(made.file.isFile)
    }

    /** Two windows of Meals can each have a camera open. */
    @Test
    fun eachCameraWritesIntoItsOwnFileAndTheEndOfOneLeavesTheOther() {
        val other = services.camera.newCapture()

        resolver.openOutputStream(other.uri, "w")!!.use { it.write(byteArrayOf(2)) }
        other.end()
        resolver.openOutputStream(capture, "w")!!.use { it.write(byteArrayOf(1)) }

        assertArrayEquals(byteArrayOf(1), made.file.readBytes())
        assertArrayEquals(byteArrayOf(2), other.file.readBytes())
        refused { resolver.openOutputStream(other.uri, "w") }
    }

    @Test
    fun noOtherAddressOfTheProviderOpensAFile() {
        val authority = capture.authority
        File(services.camera.folder, "capture.jpg").writeBytes(byteArrayOf(9))

        refused { resolver.openOutputStream(Uri.parse("content://$authority/other.jpg"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/capture.jpg"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/camera/${made.file.name}"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/../camera/${made.file.name}"), "w") }
        refused { resolver.openOutputStream(Uri.parse("content://$authority/"), "w") }
    }

    @Test
    fun aCaptureFileThatIsGoneIsNotMadeAgain() {
        assertTrue(made.file.delete())

        refused { resolver.openOutputStream(capture, "w") }
        assertFalse(made.file.exists())
    }

    @Test
    fun itAnswersNoQueryAndChangesNoRecord() {
        assertNull(resolver.query(capture, null, null, null, null))
        assertNull(resolver.getType(capture))
        assertNull(resolver.insert(capture, ContentValues()))
        assertEquals(0, resolver.update(capture, ContentValues(), null, null))
        assertEquals(0, resolver.delete(capture, null, null))
        assertTrue(made.file.isFile)
    }

    private fun refused(open: () -> Any?) {
        assertThrows(FileNotFoundException::class.java) { open() }
    }
}
