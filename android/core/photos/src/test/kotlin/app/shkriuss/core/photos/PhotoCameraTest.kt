package app.shkriuss.core.photos

import app.shkriuss.core.testing.jpeg
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The capture files, which the camera app writes into (docs/apps/meals/spec.md, "Taking a photo"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoCameraTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { File(temporary.newFolder(), "camera") }
    private val camera by lazy { PhotoCamera(folder, AUTHORITY) }

    private fun namesInTheFolder(): List<String> = folder.list().orEmpty().sorted()

    @Test
    fun aCaptureFileIsEmptyAndHasOneAddressOfTheCameraProvider() {
        val capture = camera.newCapture()

        assertEquals(folder, capture.file.parentFile)
        assertEquals(0L, capture.file.length())
        assertEquals("content://$AUTHORITY/${capture.file.name}", capture.uri.toString())
        assertTrue("The app waits for the camera", capture.isWaiting)
    }

    /** Two windows of the app can each have a camera open. The name is random, so that no camera of an earlier run knows it. */
    @Test
    fun eachCameraHasAFileOfItsOwn() {
        val first = camera.newCapture()
        first.file.writeBytes(byteArrayOf(1))
        val second = camera.newCapture()
        second.file.writeBytes(byteArrayOf(2))

        assertNotEquals(first.uri, second.uri)
        assertEquals(4, UUID.fromString(second.file.nameWithoutExtension).version())
        assertEquals(listOf(first, second), camera.captures)
        first.end()
        assertTrue("The end of one camera", !first.isWaiting && second.isWaiting)
        assertTrue(first.remove())
        assertEquals(listOf(second), camera.captures)
        assertEquals(listOf(second.file.name), namesInTheFolder())
        assertEquals(listOf<Byte>(2), second.file.readBytes().toList())
    }

    @Test
    fun aRemovedCaptureFileIsGoneAndTheAppWaitsNoMore() {
        val capture = camera.newCapture()
        capture.file.writeBytes(jpeg())

        assertTrue(capture.remove())

        assertFalse(capture.isWaiting)
        assertEquals(emptyList<String>(), namesInTheFolder())
        assertEquals(emptyList<CaptureFile>(), camera.captures)
        assertTrue("Nothing to remove is done", capture.remove())
    }

    /** A camera app may still have the file open. The photo in it is not encrypted. */
    @Test
    fun aRemovedCaptureFileIsEmptyForWhoeverStillHasItOpen() {
        val capture = camera.newCapture()
        capture.file.writeBytes(jpeg())

        FileInputStream(capture.file).use { open ->
            assertTrue(capture.remove())

            assertEquals("The end of the file", -1, open.read())
        }
    }

    @Test
    fun everyCaptureFileThatIsLeftGoesButNoneThatACameraHas() {
        val earlier = List(2) { camera.newCapture().file.apply { writeBytes(jpeg()) } }
        // Versions with one capture file for all cameras gave it this name.
        val ofAnOldVersion = File(folder, "capture.jpg").apply { writeBytes(jpeg()) }
        // Another run of the app knows nothing of those cameras: the files are ones that were left.
        val nextRun = PhotoCamera(folder, AUTHORITY)
        val now = List(2) { nextRun.newCapture() }
        // One camera is back, and its photo is not made yet.
        now.first().end()

        FileInputStream(ofAnOldVersion).use { open ->
            assertTrue(nextRun.removeLeftCaptures())
            assertEquals("Cut to zero as well", -1, open.read())
        }

        assertEquals(emptyList<File>(), earlier.filter { it.exists() })
        assertEquals(now.map { it.file.name }.sorted(), namesInTheFolder())
        assertTrue("The app still waits for the other camera", now.last().isWaiting)
        assertTrue(now.all { it.remove() })
        assertTrue("Nothing to remove is done", nextRun.removeLeftCaptures())
    }

    /** For an app that keeps the photo of the camera over a stop. */
    @Test
    fun theNextRunTakesBackTheFilesThatAreLeftOnce() {
        val earlier = List(2) { camera.newCapture().file }
        earlier.first().writeBytes(byteArrayOf(1))
        val nextRun = PhotoCamera(folder, AUTHORITY)
        val ofThisRun = nextRun.newCapture()

        val left = nextRun.takeLeftCaptures(areWaiting = true)!!.sortedBy { it.isEmpty }

        assertEquals(earlier, left.map { it.file })
        assertEquals(listOf(false, true), left.map { it.isEmpty })
        assertEquals("content://$AUTHORITY/${earlier.first().name}", left.first().uri.toString())
        assertTrue("Their cameras may still write", left.all { it.isWaiting })
        assertEquals(setOf(ofThisRun) + left, nextRun.captures.toSet())
        assertEquals(emptyList<CaptureFile>(), nextRun.takeLeftCaptures(areWaiting = true))
        assertTrue(nextRun.removeLeftCaptures())
        assertEquals("They are in use now", 3, namesInTheFolder().size)
        assertTrue(left.first().remove())
        assertTrue("A file that is gone holds nothing", left.first().isEmpty)
        val laterRun = PhotoCamera(folder, AUTHORITY)
        assertFalse(laterRun.takeLeftCaptures(areWaiting = false)!!.any { it.isWaiting })
        assertTrue(laterRun.removeLeftCaptures())
        assertEquals("In use too, though no camera writes", 2, namesInTheFolder().size)
    }

    /** As with too many open files. An app that took this for "nothing is left" would remove the only copy of a photo. */
    @Test
    fun aFolderThatCannotBeReadDoesNotCountAsEmpty() {
        camera.newCapture().file.writeBytes(byteArrayOf(1))
        val unreadable = object : File(folder.path) {
            override fun listFiles(): Array<File>? = null
        }
        assertEquals(null, PhotoCamera(unreadable, AUTHORITY).takeLeftCaptures(areWaiting = true))
        assertEquals(1, PhotoCamera(folder, AUTHORITY).takeLeftCaptures(areWaiting = true)?.size)
    }

    @Test
    fun withNoFolderThereIsNothingToRemove() {
        assertTrue(camera.removeLeftCaptures())
        assertFalse(folder.exists())
    }

    /** The app tries it again, and writes no backup before that worked. */
    @Test
    fun aCaptureFileThatCannotBeRemovedIsTriedAgain() {
        val capture = camera.newCapture()
        // A folder that holds something stands in for a file that cannot be deleted.
        val inTheWay = File(capture.file, "kept")
        assertTrue(capture.file.delete() && inTheWay.mkdirs())
        val another = File(folder, "left.jpg").apply { writeBytes(jpeg()) }

        assertFalse(capture.remove())
        assertFalse(camera.removeLeftCaptures())
        assertFalse("The others go all the same", another.exists())

        assertTrue(inTheWay.delete())
        assertTrue(camera.removeLeftCaptures())
        assertEquals(emptyList<String>(), namesInTheFolder())
    }

    @Test
    fun aFolderThatCannotBeReadIsNotSaidToBeEmpty() {
        folder.writeText("A file where the folder should be")

        assertFalse(camera.removeLeftCaptures())
    }

    @Test
    fun noFolderForTheCameraThrows() {
        folder.writeText("A file where the folder should be")

        assertThrows(IOException::class.java) { camera.newCapture() }
        assertEquals(emptyList<CaptureFile>(), camera.captures)
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.camera"
    }
}
