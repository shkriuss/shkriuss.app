package app.shkriuss.feature.drive

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The open file (docs/apps/drive/spec.md, "A file"). */
@RunWith(RobolectricTestRunner::class)
class FileViewModelTest {
    private val models = TestModels()
    private val drive = models.drive

    @After
    fun close() = models.close()

    private fun FileViewModel.shows(name: String): FileScreen = checkNotNull(state.await { it?.file?.name == name })

    private fun rename(id: String, name: String) = runBlocking { drive.repository.rename(id, name) }

    @Test
    fun aFileOpensWithItsPlaceAndFollowsItsRecord() {
        val trips = drive.folder("Trips")
        val id = drive.file("a.pdf", trips, size = 9)
        val file = models.file()
        assertNull(file.state.value)
        file.open(id)
        val shown = file.shows("a.pdf")
        assertEquals(DriveItem.of(drive, id, trips), shown.file)
        rename(id, "b.pdf")
        file.shows("b.pdf")
        file.close()
        file.state.await { it == null }
    }

    @Test
    fun anotherFileTakesThePlaceOfTheOpenOne() {
        val a = drive.file("a.pdf")
        val b = drive.file("b.pdf")
        val c = drive.file("c.pdf")
        val file = models.file()
        file.open(a)
        file.shows("a.pdf")
        file.open(b)
        file.shows("b.pdf")
        // Of two taps the second one counts. The first file may show until then.
        file.open(a)
        file.open(c)
        file.shows("c.pdf")
        stays { file.state.value?.id == c }
        file.open(a)
        file.close()
        file.state.await { it == null }
        stays { file.state.value == null }
    }

    @Test
    fun aFileThatGoesToTheTrashCloses() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf", trips)
        val saved = SavedStateHandle()
        val file = models.file(saved)
        file.open(a)
        file.shows("a.pdf")
        // With the folder it is in, too.
        models.toTrash(trips)
        file.state.await { it == null }
        eventually { saved.get<String>("openFile") == null }
        // And it stays closed when an Undo brings it back.
        runBlocking { drive.repository.restore(listOf(trips)) }
        stays { file.state.value == null }
    }

    /** The row can still show when the file goes. */
    @Test
    fun aFileThatIsGoneDoesNotOpen() {
        val a = drive.file("a.pdf")
        models.toTrash(a)
        val file = models.file()
        file.open(a)
        file.open(idOf(77))
        stays { file.state.value == null }
    }

    @Test
    fun androidKeepsWhichFileIsOpen() {
        val a = drive.file("a.pdf")
        val saved = SavedStateHandle()
        val file = models.file(saved)
        file.open(a)
        file.shows("a.pdf")
        assertEquals(setOf("openFile"), saved.keys())
        models.file(SavedStateHandle(mapOf("openFile" to saved.get<String>("openFile")))).shows("a.pdf")
        models.toTrash(a)
        models.file(SavedStateHandle(mapOf("openFile" to a))).state.await { it == null }
    }

    @Test
    fun aFileThatCannotBeReadSaysSoAndIsReadAgain() {
        val a = drive.file("a.pdf")
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        val file = models.file()
        file.open(a)
        assertEquals(FileScreen(a, Loading.FAILED), file.state.await { it?.loading == Loading.FAILED })
        drive.database.sql("ALTER TABLE file_away RENAME TO file")
        file.shows("a.pdf")
    }
}
