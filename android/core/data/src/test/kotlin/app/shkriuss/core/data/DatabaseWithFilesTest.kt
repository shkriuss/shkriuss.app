package app.shkriuss.core.data

import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.core.testing.writeDamaged
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The folder where an app keeps the files of its records is the one that
 * its [DatabaseFile] knows (docs/architecture/data.md, "A damaged file").
 * A new [DatabaseWithFiles] stands for the next start of the app.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseWithFilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = TestClock()
    private val aside = File(context.noBackupFilesDir, "shk-damaged")

    private fun file() = DatabaseWithFiles(context, NAME, FOLDER, clock)

    /** A file that a record names, where the app keeps it. */
    private fun aFileIn(folder: File) {
        folder.mkdirs()
        File(folder, "a file").writeBytes(CONTENT)
    }

    @After
    fun removeAll() {
        forgetDatabase(context, NAME)
        aside.deleteRecursively()
        file().filesFolder.deleteRecursively()
    }

    @Test
    fun theFolderIsInTheNoBackupFilesFolderUnderItsName() = assertEquals(File(context.noBackupFilesDir, FOLDER), file().filesFolder)

    @Test
    fun onlyADatabaseWithAFolderOfFilesNamesFiles() {
        assertTrue(file().namesFiles)
        assertFalse(DatabaseFile(context, NAME, emptyList(), clock).namesFiles)
    }

    @Test
    fun theFilesGoAsideWithADamagedDatabase() {
        val file = file()
        aFileIn(file.filesFolder)
        writeDamaged(file)
        assertTrue(runBlocking { file.startEmpty() })

        val next = file()

        assertFalse("No sweep finds the files beside the empty database", next.filesFolder.exists())
        assertArrayEquals(CONTENT, File(aside, "${clock.nowMillis}/$FOLDER/a file").readBytes())
        assertFalse(next.isDamaged.value)
    }

    @Test
    fun aDatabaseThatIsGoneIsLostWhileItsFilesAreThere() {
        aFileIn(file().filesFolder)

        val next = file()

        assertEquals(Remains.FILES, next.remains)
        assertTrue(next.isDamaged.value)
    }

    private companion object {
        const val NAME = "with-files-test.db"
        const val FOLDER = "files-test"
        val CONTENT = ByteArray(1_000) { it.toByte() }
    }
}
