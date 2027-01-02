package app.shkriuss.feature.drive

import androidx.lifecycle.SavedStateHandle
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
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

    /** What is asked for the text of each file, and what it gives. */
    private val texts = ConcurrentHashMap<String, MutableStateFlow<FileText?>>()
    private val asked = CopyOnWriteArrayList<String>()

    private fun textOf(id: String, size: Long): Flow<FileText?> {
        asked += "$id $size"
        return texts.getOrPut(id) { MutableStateFlow(null) }
    }

    @Test
    fun aTextShowsInTheViewOfItsFileOnly() {
        val a = drive.file("a.txt", size = 7, type = "text/plain")
        val b = drive.file("b.json", type = "application/json")
        val file = models.file(textOf = ::textOf)
        file.open(a)
        assertNull("It loads", file.shows("a.txt").text)
        eventually { texts[a] != null }
        texts.getValue(a).value = FileText.TooLarge
        file.state.await { it?.text == FileText.TooLarge }
        file.open(b)
        assertNull("Nothing of the one before", file.shows("b.json").text)
        eventually { texts[b] != null }
        stays { file.state.value?.text == null }
        assertEquals(listOf("$a 7", "$b 5"), asked)
        file.close()
        file.state.await { it == null }
    }

    /** The view of the new file is there before the first word about its own text. */
    @Test
    fun theTextOfTheFileBeforeNeverShowsInTheNextOne() {
        val a = drive.file("a.txt", type = "text/plain")
        val b = drive.file("b.txt", type = "text/plain")
        val file = models.file(textOf = { id, _ -> if (id == a) flowOf(FileText.TooLarge) else emptyFlow() })
        file.open(a)
        file.state.await { it?.text == FileText.TooLarge }
        file.open(b)
        file.shows("b.txt")
        stays { file.state.value?.text == null }
    }

    /** It would go back to "Opening the file", and lose its place. */
    @Test
    fun aTextIsNotReadAgainForAnotherName() {
        val a = drive.file("a.txt", type = "text/plain")
        val file = models.file(textOf = ::textOf)
        file.open(a)
        file.shows("a.txt")
        rename(a, "b.txt")
        file.shows("b.txt")
        stays { asked.size == 1 }
    }

    @Test
    fun aFileOfAnotherKindIsNotReadAsAText() {
        val a = drive.file("a.zip", type = "application/zip")
        val file = models.file(textOf = ::textOf)
        file.open(a)
        file.shows("a.zip")
        stays { asked.isEmpty() && file.state.value?.text == null }
    }

    /** "Keys and the app lock", point 2 in docs/architecture/large-files.md. */
    @Test
    fun anOpenFileClosesWhenTheAppLocks() {
        val a = drive.file("a.pdf")
        // At a start the gate is not open yet: what Android kept stays.
        models.gateOpen.value = false
        val saved = SavedStateHandle(mapOf("openFile" to a))
        val file = models.file(saved)
        file.shows("a.pdf")
        models.gateOpen.value = true
        stays { file.state.value?.id == a }
        models.gateOpen.value = false
        file.state.await { it == null }
        assertNull(saved.get<String>("openFile"))
        models.gateOpen.value = true
        stays { file.state.value == null }
    }
}
