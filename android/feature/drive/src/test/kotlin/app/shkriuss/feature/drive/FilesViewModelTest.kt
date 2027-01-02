package app.shkriuss.feature.drive

import androidx.lifecycle.SavedStateHandle
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The open folder, its rows, the search and the choosing (docs/apps/drive/spec.md, "Files" and "Search"). */
@RunWith(RobolectricTestRunner::class)
class FilesViewModelTest {
    private val models = TestModels()
    private val drive = models.drive

    @After
    fun close() = models.close()

    private val FilesScreen.names: List<String> get() = rows.map { it.name }

    private fun FilesViewModel.shows(vararg names: String): FilesScreen = state.await { it.loading == Loading.DONE && it.names == names.toList() }

    private fun FilesViewModel.idOf(name: String): String = state.value.rows.single { it.name == name }.id

    @Test
    fun theFirstLevelShowsFoldersAndThenFiles() {
        val trips = drive.folder("Trips")
        drive.folder("2026", trips)
        drive.file("ticket.pdf", trips, size = 9)
        drive.file("a.pdf", size = 7)
        assertFalse("Nothing is said before the first read", FilesScreen().hasNothing)
        val files = models.files()
        val shown = files.shows("Trips", "a.pdf")
        assertEquals(listOf(2, 0), shown.rows.map { it.items })
        assertEquals(listOf(0L, 7L), shown.rows.map { it.size })
        assertEquals(listOf(true, false), shown.rows.map { it.isFolder })
        assertNull(shown.folderItem)
        assertFalse(shown.goesBack)
        assertFalse(files.back())
    }

    @Test
    fun aFolderOpensAndBackGoesToTheOneAbove() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        drive.file("ticket.pdf", year)
        val files = models.files()
        files.shows("Trips")
        files.open(trips)
        files.shows("2026")
        files.open(year)
        val shown = files.shows("ticket.pdf")
        assertEquals(listOf("Trips", "2026"), shown.path.map { it.name })
        assertEquals(DriveItem(year, "2026", trips, shown.path.last().createdAt, mimeType = null), shown.folderItem)
        assertEquals(year, shown.rows.single().place)
        assertTrue(files.back())
        files.shows("2026")
        assertTrue(files.back())
        files.shows("Trips")
        assertFalse(files.back())
    }

    /** Back can come before the folder is read that was just tapped. */
    @Test
    fun backRightAfterATapGoesToTheFolderThatShows() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val files = models.files()
        files.shows("Trips")
        files.open(trips)
        val shown = files.shows("2026")
        assertEquals("While the tapped one is not read yet", trips, shown.copy(open = year).above)
        files.open(year)
        assertTrue(files.back())
        assertEquals(trips, files.state.value.open)
        files.open(year)
        files.state.await { it.folder == year }
        assertTrue(files.back())
        assertTrue(files.back())
        assertEquals("Two presses, two folders", FIRST_LEVEL, files.state.value.open)
    }

    @Test
    fun androidKeepsTheOpenFolderAndNothingOfASearch() {
        val trips = drive.folder("Trips")
        drive.folder("2026", trips)
        val saved = SavedStateHandle()
        val files = models.files(saved)
        files.open(trips)
        files.shows("2026")
        files.search("secret")
        files.shows()
        assertEquals(setOf("openFolder"), saved.keys())
        val again = models.files(SavedStateHandle(mapOf("openFolder" to saved.get<String>("openFolder"))))
        assertEquals(trips, again.shows("2026").folder)
        files.open(FIRST_LEVEL)
        eventually { saved.get<String>("openFolder") == FIRST_LEVEL }
    }

    @Test
    fun ifTheOpenFolderGoesAwayTheOneAboveOpens() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val may = drive.folder("May", year)
        val files = models.files()
        files.open(trips)
        files.shows("2026")
        files.open(year)
        files.shows("May")
        files.open(may)
        files.state.await { it.folder == may && it.hasNothing }
        models.toTrash(year)
        assertEquals("The nearest one that still shows", trips, files.state.await { it.loading == Loading.DONE && it.folder == it.open && it.open != may }.open)
        assertTrue(files.shows().hasNothing)
    }

    /** A search finds the folders above too, so the open one can go with a row. */
    @Test
    fun ifTheOpenFolderGoesAwayUnderASearchTheOneAboveOpensToo() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val may = drive.folder("May", year)
        drive.file("May.pdf")
        val pauses = AtomicInteger()
        val files = models.files { pauses.incrementAndGet() }
        files.open(trips)
        files.shows("2026")
        files.open(year)
        files.shows("May")
        files.open(may)
        files.state.await { it.folder == may && it.hasNothing }
        files.search("may")
        assertEquals("The open folder stays open under its search", may, files.shows("May", "May.pdf").open)
        models.toTrash(year)
        val found = files.state.await { it.folder == trips && it.open == trips }
        assertEquals("The nearest one that still shows", listOf("Trips"), found.path.map { it.name })
        assertEquals("may", files.shows("May.pdf").typed)
        assertEquals("It does not wait as after a key", 1, pauses.get())
        models.toTrash(trips)
        assertEquals("may", files.state.await { it.folder == FIRST_LEVEL && it.open == FIRST_LEVEL }.typed)
        assertTrue(files.shows("May.pdf").path.isEmpty())
    }

    /** A folder that Android kept can be gone at the next start. */
    @Test
    fun aKeptFolderThatIsGoneOpensTheFirstLevel() {
        drive.file("a.pdf")
        val files = models.files(SavedStateHandle(mapOf("openFolder" to idOf(77))))
        files.shows("a.pdf")
        assertEquals(FIRST_LEVEL, files.state.value.open)
    }

    @Test
    fun aSearchFindsInEveryFolderAndShowsThePlace() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        drive.file("My Ticket.pdf", year)
        drive.file("other.pdf", year)
        drive.folder("Tickets")
        val files = models.files()
        files.open(year)
        files.shows("My Ticket.pdf", "other.pdf")
        files.search(" tick\net")
        assertEquals("One line, and not trimmed while it is typed", " tick et", files.state.value.typed)
        files.state.await { it.hasNoMatch }
        files.search(" ticket ")
        val found = files.shows("Tickets", "My Ticket.pdf")
        assertEquals("ticket", found.search)
        assertEquals(listOf(emptyList(), listOf("Trips", "2026")), found.rows.map { it.path })
        assertEquals(listOf(FIRST_LEVEL, year), found.rows.map { it.place })
        assertEquals("The folder stays open under the search", year, found.folder)
        assertTrue(files.back())
        assertEquals("", files.state.value.typed)
        assertEquals(listOf(null, null), files.shows("My Ticket.pdf", "other.pdf").rows.map { it.path })
    }

    @Test
    fun aFolderThatASearchFoundOpensWithItsPath() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        drive.file("a.pdf", year)
        val files = models.files()
        files.search("2026")
        files.shows("2026")
        files.open(files.idOf("2026"))
        assertEquals(listOf("Trips", "2026"), files.shows("a.pdf").path.map { it.name })
        assertEquals("", files.state.value.typed)
        assertTrue(files.back())
        assertEquals("Up, and not back to the search", trips, files.state.value.open)
    }

    @Test
    fun theListFollowsAMomentAfterTheLastKey() {
        drive.file("a.pdf")
        drive.file("b.pdf")
        val waits = CopyOnWriteArrayList<Pair<Long, CompletableDeferred<Unit>>>()
        val files = models.files { millis -> CompletableDeferred<Unit>().also { waits += millis to it }.await() }
        files.shows("a.pdf", "b.pdf")
        assertEquals("The folder itself does not wait", 0, waits.size)
        files.search("a")
        eventually { waits.size == 1 }
        files.search("b.")
        eventually { waits.size == 2 }
        assertEquals(listOf(300L, 300L), waits.map { it.first })
        waits[0].second.complete(Unit)
        stays { files.state.value.names == listOf("a.pdf", "b.pdf") }
        waits[1].second.complete(Unit)
        files.shows("b.pdf")
        // A cleared field shows the folder at once.
        files.search("")
        files.shows("a.pdf", "b.pdf")
        assertEquals(2, waits.size)
    }

    @Test
    fun rowsAreChosenAndLeftOut() {
        val ids = listOf("a.pdf", "b.pdf", "c.pdf").map { drive.file(it) }
        val files = models.files()
        files.shows("a.pdf", "b.pdf", "c.pdf")
        files.choose(idOf(99))
        assertFalse("Only what shows can be chosen", files.state.value.isChoosing)
        files.choose(ids[0])
        files.choose(ids[1])
        files.choose(ids[0])
        assertEquals(setOf(ids[1]), files.state.value.chosen)
        files.chooseAll()
        assertEquals(ids.toSet(), files.state.value.chosen)
        assertTrue(files.back())
        assertFalse("Back ends the choosing first", files.state.value.isChoosing)
        files.choose(ids[2])
        files.endChoosing()
        assertFalse(files.state.value.isChoosing)
        files.choose(ids[2])
        files.choose(ids[2])
        assertFalse("The last one left out ends it", files.state.value.isChoosing)
    }

    @Test
    fun whatGoesAwayIsChosenNoMoreAlsoAfterAnUndo() {
        val a = drive.file("a.pdf")
        val b = drive.file("b.pdf")
        val files = models.files()
        files.shows("a.pdf", "b.pdf")
        files.chooseAll()
        val undo = models.toTrash(a)
        files.shows("b.pdf")
        assertEquals(setOf(b), files.state.value.chosen)
        runBlocking { drive.repository.undo(undo) }
        files.shows("a.pdf", "b.pdf")
        assertEquals(setOf(b), files.state.value.chosen)
    }

    @Test
    fun anotherListEndsTheChoosing() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf")
        val files = models.files()
        files.shows("Trips", "a.pdf")
        files.choose(a)
        files.open(trips)
        assertFalse(files.state.value.isChoosing)
        files.open(FIRST_LEVEL)
        files.shows("Trips", "a.pdf")
        files.choose(a)
        files.search("a")
        assertFalse(files.state.value.isChoosing)
        files.shows("a.pdf")
        files.choose(a)
        files.search("")
        assertFalse(files.state.value.isChoosing)
    }

    /** A row of the search can be pressed in the moment before the rows of the cleared field are there. */
    @Test
    fun whatWasChosenInTheListBeforeIsNotChosenInTheNext() {
        val a = drive.file("a.pdf")
        drive.file("b.pdf")
        val files = models.files()
        files.search("a")
        files.shows("a.pdf")
        // The list follows a moment later.
        models.whileTheDatabaseWaits {
            files.search("")
            files.choose(a)
            assertTrue(files.state.value.isChoosing)
        }
        files.shows("a.pdf", "b.pdf")
        assertFalse(files.state.value.isChoosing)
    }

    @Test
    fun theOrderHoldsForEveryFolderAndIsKept() {
        val trips = drive.folder("Trips")
        drive.file("a.pdf", trips)
        drive.clock.advanceBy(1)
        drive.file("b.pdf", trips)
        val files = models.files()
        assertEquals(ListOrder.NAME, files.state.value.order)
        files.open(trips)
        files.shows("a.pdf", "b.pdf")
        files.sortBy(ListOrder.NEWEST)
        assertEquals(ListOrder.NEWEST, files.state.value.order)
        files.shows("b.pdf", "a.pdf")
        assertEquals(ListOrder.NEWEST, DriveOnPhone.of(context).order.value)
        val again = models.files()
        assertEquals(ListOrder.NEWEST, again.state.value.order)
        again.search("pdf")
        again.shows("b.pdf", "a.pdf")
    }

    @Test
    fun aDatabaseThatCannotBeReadSaysSoAndIsReadAgain() {
        val a = drive.file("a.pdf")
        val files = models.files()
        files.shows("a.pdf")
        files.choose(a)
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        // It asks again.
        files.sortBy(ListOrder.NEWEST)
        val failed = files.state.await { it.loading == Loading.FAILED }
        assertEquals(emptyList<DriveItem>(), failed.rows)
        assertFalse(failed.isChoosing)
        assertFalse("Nobody is told that there are no files", failed.hasNothing || failed.hasNoMatch)
        drive.database.sql("ALTER TABLE file_away RENAME TO file")
        files.shows("a.pdf")
    }
}
