package app.shkriuss.feature.drive

import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sheet of **Move** (docs/apps/drive/spec.md, "Moving"). */
@RunWith(RobolectricTestRunner::class)
class MoveSheetTest {
    private val models = TestModels()
    private val drive = models.drive
    private val sheet = models.actions().moving
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    private fun item(id: String, place: String = FIRST_LEVEL) = DriveItem.of(drive, id, place)

    private fun shows(folder: String): MoveScreen = checkNotNull(sheet.state.await { it?.loading == Loading.DONE && it.folder == folder && it.open == folder })

    private val MoveScreen.names: List<String> get() = folders.map { it.name }

    @Test
    fun itStartsWhereTheItemsAreWithoutThoseThatMove() {
        val trips = drive.folder("Trips")
        drive.folder("2026", trips)
        val may = drive.folder("May", trips)
        val a = drive.file("a.pdf", trips)
        sheet.open(listOf(item(may, trips), item(a, trips)))
        val shown = shows(trips)
        assertEquals(listOf("2026"), shown.names)
        assertEquals(listOf("Trips"), shown.path.map { it.name })
        assertFalse("All of them are here already", shown.canMoveHere)
        assertEquals(FIRST_LEVEL, shown.above)
        sheet.cancel()
        assertNull(sheet.state.value)
    }

    @Test
    fun itemsOfSeveralPlacesStartOnTheFirstLevel() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf", trips)
        val b = drive.file("b.pdf")
        sheet.open(listOf(item(a, trips), item(b)))
        val shown = shows(FIRST_LEVEL)
        assertTrue("One of them is not here", shown.canMoveHere)
        sheet.moveHere()
        sheet.state.await { it == null }
        assertEquals(DriveMessage.ItemsMoved(1, ""), message.await { it != null })
        assertEquals(listOf("Trips", "a.pdf", "b.pdf"), drive.names())
    }

    @Test
    fun itMovesIntoTheFolderThatShows() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val a = drive.file("a.pdf")
        val moved = AtomicInteger()
        sheet.open(listOf(item(a)), moved::incrementAndGet)
        assertFalse("It is there already", shows(FIRST_LEVEL).canMoveHere)
        sheet.moveHere()
        assertFalse(checkNotNull(sheet.state.value).isMoving)
        sheet.openFolder(trips)
        val shown = shows(trips)
        assertTrue(shown.canMoveHere)
        assertFalse("After a tap on a folder that is not read yet, it would move into the one that still shows", shown.copy(open = year).canMoveHere)
        sheet.openFolder(year)
        assertTrue(shows(year).canMoveHere)
        assertEquals(emptyList<String>(), sheet.state.value?.names)
        sheet.moveHere()
        sheet.state.await { it == null }
        assertEquals(DriveMessage.ItemsMoved(1, "2026"), message.await { it != null })
        assertEquals(listOf("a.pdf"), drive.names(year))
        assertEquals(1, moved.get())
    }

    @Test
    fun backGoesUpToTheFirstLevel() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val a = drive.file("a.pdf", year)
        sheet.open(listOf(item(a, year)))
        shows(year)
        assertTrue(sheet.goUp())
        assertEquals(listOf("2026"), shows(trips).names)
        assertTrue(sheet.goUp())
        shows(FIRST_LEVEL)
        assertFalse("Back closes the sheet then", sheet.goUp())
        sheet.cancel()
        assertFalse(sheet.goUp())
    }

    @Test
    fun aFolderThatGoesAwayMeanwhileLeadsToTheFirstLevel() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val a = drive.file("a.pdf")
        sheet.open(listOf(item(a)))
        shows(FIRST_LEVEL)
        sheet.openFolder(trips)
        shows(trips)
        sheet.openFolder(year)
        shows(year)
        models.toTrash(trips)
        assertEquals(emptyList<String>(), shows(FIRST_LEVEL).names)
    }

    @Test
    fun aMoveThatIsTooDeepSaysSoUntilAnotherFolderOpens() {
        var place = FIRST_LEVEL
        val deep = List(20) { drive.folder("f$it", place).also { id -> place = id } }
        val trips = drive.folder("Trips")
        sheet.open(listOf(item(trips)))
        shows(FIRST_LEVEL)
        deep.forEach {
            sheet.openFolder(it)
            shows(it)
        }
        sheet.moveHere()
        assertEquals(MoveProblem.TOO_DEEP, sheet.state.await { it?.problem != null }?.problem)
        assertFalse(checkNotNull(sheet.state.value).isMoving)
        sheet.goUp()
        assertNull(sheet.state.value?.problem)
        shows(deep[18])
        sheet.moveHere()
        sheet.state.await { it == null }
        assertTrue("Trips" in drive.names(deep[18]).orEmpty())
    }

    @Test
    fun aRefusedMoveKeepsTheSheetAndWhatIsChosen() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf")
        val moved = AtomicInteger()
        sheet.open(listOf(item(a)), moved::incrementAndGet)
        shows(FIRST_LEVEL)
        sheet.openFolder(trips)
        shows(trips)
        drive.database.refuseWrites("file")
        sheet.moveHere()
        assertEquals(MoveProblem.NOT_MOVED, sheet.state.await { it?.problem != null }?.problem)
        assertEquals(0, moved.get())
        drive.database.acceptWrites("file")
        sheet.moveHere()
        assertNull("The words of before go at the press", sheet.state.value?.problem)
        sheet.state.await { it == null }
        assertEquals(1, moved.get())
    }

    /** They went to the trash while the sheet was open. */
    @Test
    fun ifNoneOfThemIsThereAnyMoreTheSheetClosesWithoutAWord() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf")
        sheet.open(listOf(item(a)))
        models.toTrash(a)
        sheet.openFolder(trips)
        shows(trips)
        sheet.moveHere()
        sheet.state.await { it == null }
        stays { message.value == null }
        assertEquals(emptyList<String>(), drive.names(trips))
    }

    @Test
    fun whileItMovesTheSheetTakesNothingElse() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf")
        sheet.open(listOf(item(a)))
        shows(FIRST_LEVEL)
        sheet.openFolder(trips)
        shows(trips)
        models.whileTheDatabaseWaits {
            sheet.moveHere()
            sheet.moveHere()
            sheet.cancel()
            sheet.goUp()
            sheet.openFolder(idOf(1))
            val shown = checkNotNull(sheet.state.value)
            assertTrue(shown.isMoving)
            assertFalse(shown.canMoveHere)
            assertEquals(trips, shown.open)
        }
        sheet.state.await { it == null }
        assertEquals(listOf("a.pdf"), drive.names(trips))
        assertEquals(DriveMessage.ItemsMoved(1, "Trips"), message.await { it != null })
    }

    @Test
    fun theFoldersComeInTheOrderOfTheLists() {
        drive.folder("Trip 9")
        drive.clock.advanceBy(1)
        drive.folder("Apples")
        drive.clock.advanceBy(1)
        drive.folder("Trip 10")
        val a = drive.file("a.pdf")
        sheet.open(listOf(item(a)))
        assertEquals(listOf("Apples", "Trip 9", "Trip 10"), shows(FIRST_LEVEL).names)
        models.phone.keepOrder(ListOrder.NEWEST)
        sheet.state.await { it?.names == listOf("Trip 10", "Apples", "Trip 9") }
    }

    @Test
    fun aListThatCannotBeReadMovesNothing() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf")
        val items = listOf(item(a))
        drive.database.sql("ALTER TABLE folder RENAME TO folder_away")
        sheet.open(items)
        sheet.state.await { it?.loading == Loading.FAILED }
        assertFalse(checkNotNull(sheet.state.value).canMoveHere)
        drive.database.sql("ALTER TABLE folder_away RENAME TO folder")
        assertEquals(listOf(trips), shows(FIRST_LEVEL).folders.map { it.id })
    }

    @Test
    fun nothingOpensForNoItemAndASecondSheetDoesNot() {
        sheet.open(emptyList())
        assertNull(sheet.state.value)
        val a = drive.file("a.pdf")
        val b = drive.file("b.pdf")
        sheet.open(listOf(item(a)))
        sheet.open(listOf(item(b)))
        assertEquals(listOf(a), sheet.state.value?.items?.map { it.id })
    }
}
