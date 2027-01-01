package app.shkriuss.feature.drive

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.core.testing.TestClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What each action of Drive writes, and what the lists then show (docs/apps/drive/spec.md, "Files in Drive", "The trash" and "When things go wrong"). */
@RunWith(RobolectricTestRunner::class)
class DriveRepositoryTest {
    private val drive = TestDrive()
    private val repository = drive.repository

    @After
    fun close() = drive.close()

    private fun toTrash(vararg ids: String): TrashUndo? = runBlocking { repository.moveToTrash(ids.toList()) }

    private fun move(target: String, vararg ids: String): Moved = runBlocking { repository.move(ids.toList(), target) }

    private fun restore(vararg ids: String): Restored? = runBlocking { repository.restore(ids.toList()) }

    private fun erase(vararg ids: String) = runBlocking { repository.erase(ids.toSet()) }

    private fun rename(id: String, name: String): NameSaved = runBlocking { repository.rename(id, name) }

    private fun addFolder(name: String, place: String = FIRST_LEVEL): NameSaved = runBlocking { repository.addFolder(place, name) }

    /** Every row, as a change of any of them would show. */
    private fun rows(): List<Any> = drive.database.folders().all() + drive.database.files().all()

    private fun totals(): DriveTotals = repository.totals().now()

    // Adding

    @Test
    fun anAddedFileHoldsWhatThePickerSaid() {
        val trips = drive.folder("Trips")
        val file = drive.newFile(size = 7)
        assertTrue(repository.files.hasNewFiles())
        drive.clock.advanceBy(5)
        assertTrue(runBlocking { repository.addFile(file, PickedRecord(trips, "ticket.pdf", "application/pdf", modifiedAt = 3)) })

        val row = drive.fileRow(file.id)
        assertEquals(listOf(trips, "ticket.pdf", "application/pdf", 7L, 3L, null), listOf(row.folderId, row.name, row.mimeType, row.size, row.modifiedAt, row.trashedAt))
        assertEquals("The day it was added", TestClock.START_MILLIS + 5, row.record.createdAt)
        assertTrue(row.wrappedKey.contentEquals(WRAPPED_KEY))
        assertFalse("It is a new file no more", repository.files.hasNewFiles())
        assertEquals(listOf("ticket.pdf"), drive.names(trips))
        assertEquals(emptyList<String>(), drive.names().orEmpty() - "Trips")
    }

    @Test
    fun anAddedFileWithATakenNameGetsANumber() {
        drive.folder("Trip.pdf")
        drive.file("TRIP.pdf")
        drive.file("Trip.pdf")
        assertEquals(listOf("TRIP (2).pdf", "Trip (3).pdf"), drive.names().orEmpty() - "Trip.pdf")
    }

    /** What is in the trash holds no name. */
    @Test
    fun aNameInTheTrashIsFree() {
        toTrash(drive.file("a.pdf"), drive.folder("b"))
        drive.file("a.pdf")
        assertEquals(NameSaved.DONE, addFolder("b"))
        assertEquals(listOf("b", "a.pdf"), drive.names())
    }

    @Test
    fun aFileWhoseFolderWentAwayMeanwhileComesToTheFirstLevel() {
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        toTrash(outer)
        drive.file("a.pdf", inner)
        drive.file("a.pdf", idOf(9))
        assertEquals(listOf("a (2).pdf", "a.pdf"), drive.names())
        assertEquals(FIRST_LEVEL, drive.fileRow(repository.folder(FIRST_LEVEL).now()!!.files.first().id).folderId)
    }

    @Test
    fun aFileThatTheDatabaseRefusesStaysANewOne() {
        val file = drive.newFile()
        drive.database.refuseWrites("file")
        assertThrows(SQLException::class.java) { runBlocking { repository.addFile(file, PickedRecord(FIRST_LEVEL, "a.pdf", "a/b", null)) } }
        assertTrue(repository.files.hasNewFiles())
        runBlocking { repository.files.drop(file) }
        assertFalse(repository.files.hasNewFiles())
        assertEquals(emptySet<String>(), drive.streams())
    }

    /** The folder of a file that a restore brought can be missing here. Its name is taken on the first level, where it shows. */
    @Test
    fun aNameOnTheFirstLevelIsTakenAlsoByAFileWhoseFolderIsNotHere() {
        drive.takeFile(idOf(1), "a.pdf", place = idOf(9))
        drive.file("a.pdf")
        assertEquals(listOf("a (2).pdf", "a.pdf"), drive.names())
        assertEquals(NameSaved.TAKEN, addFolder("A.PDF"))
    }

    @Test
    fun withFiftyThousandFilesNoneIsAdded() {
        val first = drive.file("a.pdf")
        drive.database.sql(COPIES_OF_THE_FIRST_FILE.format(DriveLimits.MOST_FILES - 2))
        toTrash(first)
        assertFalse(runBlocking { repository.isFull() })
        drive.file("last.pdf")
        assertTrue("Those in the trash count", runBlocking { repository.isFull() })
        val file = drive.newFile()
        assertFalse(runBlocking { repository.addFile(file, PickedRecord(FIRST_LEVEL, "more.pdf", "a/b", null)) })
        assertTrue("The caller drops it", repository.files.hasNewFiles())
        erase(first)
        assertFalse(runBlocking { repository.isFull() })
    }

    // Names

    @Test
    fun aFolderIsMadeInTheOpenFolder() {
        val trips = drive.folder("Trips")
        assertEquals(NameSaved.DONE, addFolder("2026", trips))
        assertEquals(listOf("2026"), drive.names(trips))
        assertEquals(NameSaved.TAKEN, addFolder("TRIPS"))
        drive.file("notes")
        assertEquals("The name of a file is taken too", NameSaved.TAKEN, addFolder("Notes"))
        toTrash(trips)
        assertEquals(NameSaved.IS_GONE, addFolder("2027", trips))
        assertEquals(NameSaved.IS_GONE, addFolder("2027", idOf(9)))
    }

    @Test
    fun foldersGoTwentyLevelsDeep() {
        val deepest = (1..20).fold(FIRST_LEVEL) { place, level -> drive.folder("$level", place) }
        assertEquals(NameSaved.TOO_DEEP, addFolder("21", deepest))
        assertEquals(20, repository.folder(deepest).now()?.path?.size)
    }

    @Test
    fun driveKeepsFiveThousandFolders() {
        drive.folder("a")
        drive.database.sql(COPIES_OF_THE_FIRST_FOLDER.format(DriveLimits.MOST_FOLDERS - 1))
        assertEquals(NameSaved.TOO_MANY, addFolder("more"))
    }

    @Test
    fun aNewNameIsStoredUnlessAnotherItemHasIt() {
        val trips = drive.folder("Trips")
        val file = drive.file("a.pdf")
        drive.file("b.pdf")
        val before = drive.fileRow(file)
        assertEquals(NameSaved.DONE, rename(file, "a.pdf"))
        assertEquals("No change writes nothing", before, drive.fileRow(file))
        assertEquals(NameSaved.TAKEN, rename(file, "B.PDF"))
        assertEquals(NameSaved.TAKEN, rename(file, "trips"))
        assertEquals(before, drive.fileRow(file))
        assertEquals("Only its capitals change", NameSaved.DONE, rename(file, "A.pdf"))
        assertEquals(NameSaved.DONE, rename(file, "c.txt"))
        assertEquals("The type stays", "application/pdf", drive.fileRow(file).mimeType)
        assertEquals(NameSaved.DONE, rename(trips, "Journeys"))
        assertEquals(listOf("Journeys", "b.pdf", "c.txt"), drive.names())
        toTrash(file)
        assertEquals(NameSaved.IS_GONE, rename(file, "d"))
        assertEquals(NameSaved.IS_GONE, rename(idOf(9), "d"))
    }

    /** The screen that asked can go meanwhile, and its question with it. */
    @Test
    fun aWriteThatBeganRunsToItsEnd() = runBlocking {
        val file = drive.file("a.pdf")
        val screen = this
        val press = drive.database.withWriteTransaction {
            screen.launch(Dispatchers.Unconfined) { repository.rename(file, "b.pdf") }.also { it.cancel() }
        }
        press.join()
        assertEquals(listOf("b.pdf"), drive.names())
    }

    /** A restore changes no name, so two items can have the same one: each can be given its own again. */
    @Test
    fun oneOfTwoWithTheSameNameCanBeRenamed() {
        drive.takeFile(idOf(1), "a.pdf")
        drive.takeFile(idOf(2), "a.pdf")
        assertEquals(listOf("a.pdf", "a.pdf"), drive.names())
        val before = rows()
        assertEquals("Nothing to change", NameSaved.DONE, rename(idOf(2), "a.pdf"))
        assertEquals(before, rows())
        assertEquals(NameSaved.DONE, rename(idOf(2), "b.pdf"))
        assertEquals(listOf("a.pdf", "b.pdf"), drive.names())
    }

    @Test
    fun noNameOutsideItsLimitsIsEverWritten() {
        val id = drive.file("a.pdf")
        listOf("", "a/b", " a", "a\n").forEach { name ->
            assertThrows(name, IllegalArgumentException::class.java) { rename(id, name) }
            assertThrows(name, IllegalArgumentException::class.java) { addFolder(name) }
        }
        assertEquals(listOf("a.pdf"), drive.names())
    }

    // Moving

    @Test
    fun itemsMoveTogetherAndATakenNameGetsANumber() {
        val from = drive.folder("From")
        val to = drive.folder("To")
        val folder = drive.folder("Same", from)
        val file = drive.file("same.pdf", from)
        drive.folder("same", to)
        drive.file("Same.pdf", to)
        val inside = drive.file("inside.pdf", folder)
        val there = drive.file("there.pdf", to)
        val before = drive.fileRow(there)

        assertEquals(Moved.Done(2), move(to, folder, file, there))

        assertEquals(listOf("Same (2)", "same", "Same.pdf", "same (2).pdf", "there.pdf"), drive.names(to))
        assertEquals("What was there already keeps its name", before, drive.fileRow(there))
        assertEquals(emptyList<String>(), drive.names(from))
        assertEquals("What is in a folder goes with it", listOf("inside.pdf"), drive.names(folder))
        assertEquals(folder, drive.fileRow(inside).folderId)
    }

    @Test
    fun twoThatComeTogetherWithOneNameGetDifferentOnes() {
        val a = drive.folder("A")
        val b = drive.folder("B")
        val first = drive.file("x.pdf", a)
        val second = drive.file("X.pdf", b)
        assertEquals(Moved.Done(2), move(FIRST_LEVEL, first, second))
        assertEquals(listOf("A", "B", "X (2).pdf", "x.pdf"), drive.names())
    }

    @Test
    fun aFolderDoesNotMoveIntoItself() {
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        val file = drive.file("a.pdf")
        val before = rows()
        assertEquals(Moved.PlaceIsGone, move(inner, outer, file))
        assertEquals(Moved.PlaceIsGone, move(outer, outer, file))
        assertEquals("All or none", before, rows())
    }

    @Test
    fun nothingMovesToAPlaceThatWentAway() {
        val target = drive.folder("Target")
        val file = drive.file("a.pdf")
        toTrash(target)
        assertEquals(Moved.PlaceIsGone, move(target, file))
        assertEquals(Moved.PlaceIsGone, move(idOf(9), file))
        assertEquals(listOf("a.pdf"), drive.names())
    }

    @Test
    fun anItemThatWentAwayIsPassedOver() {
        val target = drive.folder("Target")
        val gone = drive.file("gone.pdf")
        val file = drive.file("a.pdf")
        toTrash(gone)
        assertEquals(Moved.Done(1), move(target, gone, file, idOf(9)))
        assertEquals(listOf("gone.pdf"), drive.trash())
        assertEquals(Moved.Done(0), move(target, file))
    }

    @Test
    fun noFolderComesDeeperThanTwentyLevels() {
        val deep = (1..18).fold(FIRST_LEVEL) { place, level -> drive.folder("$level", place) }
        val two = drive.folder("two").also { drive.folder("in it", it) }
        val three = drive.folder("three").also { drive.folder("in it", drive.folder("in it", it)) }
        val file = drive.file("a.pdf")
        val before = rows()
        assertEquals(Moved.TooDeep, move(deep, file, two, three))
        assertEquals("All or none", before, rows())
        assertEquals(Moved.Done(2), move(deep, file, two))
    }

    /** They come to the new place side by side, so none is deeper there for the other. */
    @Test
    fun aFolderAndOneInItThatMoveTogetherCountEachForItself() {
        val deep = (1..18).fold(FIRST_LEVEL) { place, level -> drive.folder("$level", place) }
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        val last = drive.folder("Last", inner)
        assertEquals(Moved.TooDeep, move(deep, outer))
        val more = drive.folder("More", last)
        assertEquals("More would be on level 21", Moved.TooDeep, move(deep, outer, inner))
        move(FIRST_LEVEL, more)
        assertEquals(Moved.Done(2), move(deep, outer, inner))
        assertEquals(listOf("Inner", "Outer"), drive.names(deep))
        assertEquals(emptyList<String>(), drive.names(outer))
        assertEquals(listOf("Last"), drive.names(inner))
    }

    /** A restore can leave a file that names a folder which is erased here. It is on the first level, and a move there writes its new place. */
    @Test
    fun anItemThatNamesAFolderThatIsNotHereMovesFromTheFirstLevel() {
        drive.takeFile(idOf(1), "a.pdf", place = idOf(9))
        drive.takeFolder(idOf(2), "b", place = idOf(3))
        drive.takeFolder(idOf(3), "c", place = idOf(2))
        assertEquals(listOf("b", "a.pdf"), drive.names())
        assertEquals("Nothing was written", idOf(9), drive.fileRow(idOf(1)).folderId)
        assertEquals(Moved.Done(0), move(FIRST_LEVEL, idOf(1), idOf(2)))
        val target = drive.folder("Target")
        assertEquals(Moved.Done(2), move(target, idOf(1), idOf(2)))
        assertEquals(listOf("b", "a.pdf"), drive.names(target))
        assertEquals(listOf(target, target), listOf(drive.fileRow(idOf(1)).folderId, drive.folderRow(idOf(2)).parentId))
    }

    // The trash

    /** Big, in it Trips, in it Old, and Old holds Big: three folders that are in each other, as a restore can bring them. A file is in Big. */
    private fun takeRing() {
        drive.takeFolder(BIG, "Big", place = OLD)
        drive.takeFolder(TRIPS, "Trips", place = BIG)
        drive.takeFolder(OLD, "Old", place = TRIPS)
        drive.takeFile(idOf(9), "a.pdf", place = BIG)
        assertEquals(listOf("Big"), drive.names())
    }

    /** "Where an item shows", point 5. Else Big would be in Old now, in the trash, and erased with it. */
    @Test
    fun aFolderThatLeavesARingTakesNoOtherAlong() {
        takeRing()
        toTrash(OLD)
        assertEquals(Moved.Done(1), move(FIRST_LEVEL, TRIPS))
        assertEquals(listOf("Big", "Trips"), drive.names())
        assertEquals(FIRST_LEVEL, drive.folderRow(BIG).parentId)
        erase(OLD)
        assertEquals(listOf("Big", "Trips"), drive.names())
        assertEquals(listOf("a.pdf"), drive.names(BIG))
    }

    @Test
    fun theTopOfARingGoesOnlyWhereItIsMoved() {
        takeRing()
        val other = drive.folder("Other")
        assertEquals(Moved.Done(2), move(other, TRIPS, OLD))
        assertEquals(listOf("Big", "Other"), drive.names())
        assertEquals(listOf("Old", "Trips"), drive.names(other))

        drive.takeFolder(idOf(4), "Top", place = idOf(5))
        drive.takeFolder(idOf(5), "In it", place = idOf(4))
        val inRing = drive.folder("Hangs on it", idOf(5))
        val top = drive.folderRow(idOf(4))
        move(other, inRing)
        assertEquals("No ring was left", top, drive.folderRow(idOf(4)))
        move(other, idOf(4))
        assertEquals(listOf("Hangs on it", "Old", "Top", "Trips"), drive.names(other))
        assertEquals(listOf("In it"), drive.names(idOf(4)))
    }

    @Test
    fun foldersOfARingMoveTogether() {
        takeRing()
        val other = drive.folder("Other")
        assertEquals(Moved.Done(2), move(other, TRIPS, BIG))
        assertEquals(listOf("Other"), drive.names())
        assertEquals(listOf("Big", "Trips"), drive.names(other))
        assertEquals(listOf("Old"), drive.names(TRIPS))
    }

    @Test
    fun aFolderThatIsRestoredOutOfARingTakesNoOtherAlong() {
        takeRing()
        toTrash(TRIPS)
        toTrash(BIG)
        assertEquals("Big is in the trash", Restored(1, ""), restore(TRIPS))
        assertEquals(listOf("Trips"), drive.names())
        assertEquals(listOf("Old"), drive.names(TRIPS))
        assertEquals(emptyList<String>(), drive.names(OLD))
        assertEquals(listOf("Big"), drive.trash())
        assertEquals(Restored(1, ""), restore(BIG))
        assertEquals(listOf("Big", "Trips"), drive.names())
    }

    /** Whoever comes back to its own place leaves the ring as it is. */
    @Test
    fun aFolderThatIsRestoredInARingStaysInIt() {
        takeRing()
        val top = drive.folderRow(BIG)
        toTrash(TRIPS)
        assertEquals(Restored(1, "Big"), restore(TRIPS))
        assertEquals(top, drive.folderRow(BIG))
        assertEquals(listOf("Old"), drive.names(TRIPS))
    }

    @Test
    fun whatIsInATrashedFolderGoesWithItAndOnlyTheFolderIsWritten() {
        val trips = drive.folder("Trips")
        val inner = drive.folder("2026", trips)
        val file = drive.file("a.pdf", inner)
        val rowsInside = listOf(drive.folderRow(inner), drive.fileRow(file))
        drive.clock.advanceBy(5)

        assertEquals("Only the outer one of the chosen", 1, toTrash(trips, inner, file)?.items)

        assertEquals(TestClock.START_MILLIS + 5, drive.folderRow(trips).trashedAt)
        assertEquals(rowsInside, listOf(drive.folderRow(inner), drive.fileRow(file)))
        assertEquals(emptyList<String>(), drive.names())
        assertNull("An open folder that went to the trash closes", drive.names(inner))
        assertEquals(listOf("Trips"), drive.trash())
        assertEquals(FileTotals(1, 5), repository.trash().now().single().files)
        assertNull("A second press finds nothing", toTrash(trips, inner, file))
        assertEquals("A backup holds it", listOf(file to 5L), runBlocking { repository.files.filesOfABackup() }.map { it.id to it.size })
    }

    @Test
    fun undoBringsBackWhatDidNotChangeMeanwhile() {
        val kept = drive.file("kept.pdf")
        val restored = drive.file("restored.pdf")
        val undo = checkNotNull(toTrash(kept, restored))
        assertEquals(2, undo.items)
        restore(restored)
        toTrash(restored)
        val before = drive.fileRow(restored)
        drive.file("KEPT.pdf")
        runBlocking { repository.undo(undo) }
        assertEquals("A name taken meanwhile gets a number", listOf("KEPT.pdf", "kept (2).pdf"), drive.names())
        assertEquals(before, drive.fileRow(restored))
        val rows = rows()
        runBlocking { repository.undo(undo) }
        assertEquals("Once", rows, rows())
    }

    /** Each one that came back takes its name from those after it. */
    @Test
    fun undoGivesNoTwoItemsOneName() {
        val undo = checkNotNull(toTrash(drive.folder("T"), drive.folder("T (2)"), drive.file("t (2) (2)")))
        drive.folder("T")
        runBlocking { repository.undo(undo) }
        val names = drive.names().orEmpty()
        assertEquals(4, names.size)
        assertEquals("$names", 4, names.map(NameText::keyOf).toSet().size)
    }

    @Test
    fun anItemComesBackToItsFolderOrToTheFirstLevel() {
        val trips = drive.folder("Trips")
        val first = drive.file("first.pdf", trips)
        val second = drive.file("second.pdf", trips)
        toTrash(first)
        toTrash(second)
        drive.file("First.pdf", trips)
        assertEquals(Restored(1, "Trips"), restore(first))
        assertEquals(listOf("First.pdf", "first (2).pdf"), drive.names(trips))

        toTrash(trips)
        drive.file("second.pdf")
        assertEquals("Its folder is in the trash", Restored(1, ""), restore(second))
        assertEquals(listOf("second (2).pdf", "second.pdf"), drive.names())
        assertEquals(FIRST_LEVEL, drive.fileRow(second).folderId)
        assertNull("It is not in the trash any more", restore(second, idOf(9)))
    }

    /** In whatever order the two are chosen, the folder comes first. */
    @Test
    fun anItemAndItsFolderComeBackTogether() {
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        val file = drive.file("a.pdf", inner)
        listOf(listOf(file, inner, outer), listOf(outer, inner, file)).forEach { order ->
            toTrash(file)
            toTrash(inner)
            toTrash(outer)
            assertEquals(Restored(3, null), runBlocking { repository.restore(order) })
            assertEquals(listOf("Outer"), drive.names())
            assertEquals(listOf("Inner"), drive.names(outer))
            assertEquals(listOf("a.pdf"), drive.names(inner))
        }
    }

    /** What is above its folder does not matter: that one comes to the first level, with the file in it. */
    @Test
    fun anItemFollowsItsFolderToTheFirstLevel() {
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        val file = drive.file("a.pdf", inner)
        listOf(file, inner, outer).forEach { toTrash(it) }
        assertEquals(Restored(2, null), restore(file, inner))
        assertEquals(listOf("Inner"), drive.names())
        assertEquals(listOf("a.pdf"), drive.names(inner))
    }

    @Test
    fun aNameIsTakenOnlyInItsOwnPlace() {
        val places = listOf(drive.folder("Trips"), drive.folder("Work"))
        val files = places.map { drive.file("a.pdf", it) }.toTypedArray()
        runBlocking { repository.undo(checkNotNull(toTrash(*files))) }
        assertEquals(listOf(listOf("a.pdf"), listOf("a.pdf")), places.map(drive::names))
        toTrash(*files)
        restore(*files)
        assertEquals(listOf(listOf("a.pdf"), listOf("a.pdf")), places.map(drive::names))
    }

    /** A folder between the two that stays in the trash keeps the file from coming back to its place. */
    @Test
    fun anItemComesToTheFirstLevelIfAFolderAboveItStaysInTheTrash() {
        val outer = drive.folder("Outer")
        val inner = drive.folder("Inner", outer)
        val file = drive.file("a.pdf", inner)
        listOf(file, inner, outer).forEach { toTrash(it) }
        assertEquals(Restored(2, ""), restore(file, outer))
        assertEquals(listOf("Outer", "a.pdf"), drive.names())
        assertEquals(emptyList<String>(), drive.names(outer))
    }

    /** With 10,000 files, a look at all names for each of them takes half a minute, and every other write waits for it. */
    @Test
    fun restoreAndUndoReadTheNamesOfAPlaceOnce() {
        val reads = CountedReads()
        val counted = TestDrive(memoryDatabase(reads))
        try {
            val place = counted.folder("Trips")
            val ids = (1..4).flatMap { listOf(counted.folder("$it", place), counted.file("$it.pdf", place)) }
            fun readsOf(action: suspend () -> Unit): List<Int> {
                reads.of.clear()
                runBlocking { action() }
                return listOf("SELECT name FROM file", "SELECT id, createdAt, parentId").map { start -> reads.of.count { it.startsWith(start) } }
            }
            val undo = checkNotNull(runBlocking { counted.repository.moveToTrash(ids) })
            assertEquals(listOf(1, 1), readsOf { counted.repository.undo(undo) })
            runBlocking { counted.repository.moveToTrash(ids) }
            assertEquals(listOf(1, 1), readsOf { counted.repository.restore(ids) })
            assertEquals(8, counted.names(place)?.size)
        } finally {
            counted.close()
        }
    }

    @Test
    fun restoreAndUndoWorkWithoutRoomForLevelsOrFolders() {
        val deep = (1..20).fold(FIRST_LEVEL) { place, level -> drive.folder("$level", place) }
        drive.takeFolder(idOf(1), "deeper", place = deep, trashedAt = 1)
        assertEquals(Restored(1, "20"), restore(idOf(1)))
        assertEquals(listOf("deeper"), drive.names(deep))
    }

    @Test
    fun erasingAFolderErasesAllThatIsInItAndNothingElse() {
        val trips = drive.folder("Trips")
        val inner = drive.folder("2026", trips)
        val inside = drive.file("a.pdf", inner)
        val byItself = drive.file("b.pdf", trips, size = 10)
        val other = drive.file("c.pdf")
        val trashed = drive.file("d.pdf")
        toTrash(byItself)
        toTrash(trips)
        toTrash(trashed)
        assertEquals(listOf("d.pdf", "b.pdf", "Trips").sorted(), drive.trash().sorted())
        assertEquals(FileTotals(2, 15), runBlocking { repository.filesToErase(setOf(trips)) })
        assertEquals("Counted once", FileTotals(3, 20), runBlocking { repository.filesToErase(setOf(trips, byItself, trashed, other)) })
        val cuts = drive.cuts

        erase(trips, other)

        listOf(inside, byItself).map(drive::fileRow).forEach { assertTrue(it.record.isDeleted && DriveRules.mayBeTaken(it)) }
        listOf(trips, inner).map(drive::folderRow).forEach { assertTrue(it.record.isDeleted && DriveRules.mayBeTaken(it)) }
        assertEquals("What is not in the trash is not erased", listOf("c.pdf"), drive.names())
        assertEquals(listOf("d.pdf"), drive.trash())
        assertEquals(setOf(other, trashed), drive.streams())
        assertEquals("The write-ahead file is cut", cuts + 1, drive.cuts)
        erase(trips)
        assertEquals("Nothing was left to erase", cuts + 1, drive.cuts)
    }

    /** A press can come late: nothing acts on what is erased by then. */
    @Test
    fun nothingActsOnAnErasedItem() {
        val file = drive.file("a.pdf")
        val folder = drive.folder("b")
        val target = drive.folder("Target")
        toTrash(file, folder)
        erase(file, folder)
        val before = rows()
        assertEquals(listOf(NameSaved.IS_GONE, NameSaved.IS_GONE), listOf(rename(file, "c"), rename(folder, "c")))
        assertEquals(Moved.Done(0), move(target, file, folder))
        assertNull(toTrash(file, folder))
        assertNull(restore(file, folder))
        assertEquals(before, rows())
    }

    @Test
    fun whatIsThirtyDaysInTheTrashIsErasedByAge() {
        val old = drive.folder("Old").also { drive.file("in it.pdf", it) }
        val young = drive.file("young.pdf")
        drive.file("shown.pdf")
        toTrash(old)
        drive.clock.advanceBy(1)
        toTrash(young)
        drive.takeFile(idOf(1), "future.pdf", trashedAt = RecordTimes.LAST_MILLIS)
        val dueAt = TestClock.START_MILLIS + 30 * DAY
        runBlocking { repository.eraseOlder(dueAt - 1) }
        assertEquals(3, drive.trash().size)
        runBlocking { repository.eraseOlder(dueAt) }
        assertEquals(listOf("future.pdf", "young.pdf"), drive.trash())
        assertEquals(setOf(young, drive.repository.folder(FIRST_LEVEL).now()!!.files.single().id), drive.streams())
    }

    @Test
    fun anEraseThatTheDatabaseRefusesErasesNothing() {
        val trips = drive.folder("Trips")
        drive.file("a.pdf", trips)
        toTrash(trips)
        val before = rows()
        drive.database.refuseWrites("folder")
        assertThrows(SQLException::class.java) { erase(trips) }
        assertEquals("Also the files that were written before the folders", before, rows())
        assertEquals(1, drive.streams().size)
    }

    // The sweep

    @Test
    fun theSweepRemovesEveryStreamThatNoFileNeeds() {
        val kept = drive.file("kept.pdf")
        val trashed = drive.file("trashed.pdf").also { toTrash(it) }
        val adding = drive.newFile()
        drive.store.stream(idOf(1)).writeBytes(ByteArray(3))
        drive.store.part(idOf(2)).writeBytes(ByteArray(3))
        assertTrue(runBlocking { repository.sweep() })
        assertEquals(setOf(kept, trashed, adding.id), drive.streams())
        drive.isCut = { false }
        assertFalse("A backup does not start then", runBlocking { repository.sweep() })
    }

    @Test
    fun theSweepSaysThatAStreamCouldNotBeRemoved() {
        // No file call removes a folder with something in it.
        drive.store.stream(idOf(1)).resolve("held").mkdirs()
        assertFalse(runBlocking { repository.sweep() })
        drive.store.stream(idOf(1)).deleteRecursively()
        assertTrue(runBlocking { repository.sweep() })
    }

    /** With no answer of the database every stream would look like one that no file needs. */
    @Test
    fun aSweepThatCannotReadTheRecordsRemovesNothing() {
        drive.file("kept.pdf")
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        val cuts = drive.cuts
        assertThrows(SQLException::class.java) { runBlocking { repository.sweep() } }
        assertEquals(1, drive.streams().size)
        assertEquals("What an earlier erase cleared can still be in the file", cuts + 1, drive.cuts)
    }

    // What shows

    @Test
    fun aFolderCountsTheItemsThatShowInIt() {
        val trips = drive.folder("Trips")
        drive.folder("2026", trips).also { drive.file("deeper.pdf", it) }
        drive.file("a.pdf", trips)
        toTrash(drive.file("b.pdf", trips), drive.folder("gone", trips))
        assertEquals(2, repository.folder(FIRST_LEVEL).now()?.folders?.single()?.items)
        assertEquals(listOf("2026", "a.pdf"), drive.names(trips))
        assertEquals(listOf("Trips"), repository.folder(trips).now()?.path?.map { it.name })
    }

    @Test
    fun theTotalsCountWhatShowsAndWhatIsInTheTrash() {
        assertEquals(DriveTotals(), totals())
        val trips = drive.folder("Trips")
        drive.file("a.pdf", trips, size = 1)
        drive.file("b.pdf", size = 2)
        toTrash(drive.file("c.pdf", size = 4), drive.file("d.pdf", trips, size = 8))
        drive.takeFile(idOf(1), "e.pdf", place = idOf(9), size = 4_000_000_000)
        assertEquals(DriveTotals(FileTotals(3, 4_000_000_003), FileTotals(2, 12)), totals())
        toTrash(trips)
        assertEquals(DriveTotals(FileTotals(2, 4_000_000_002), FileTotals(3, 13)), totals())
    }

    @Test
    fun everyListFollowsAWrite() = runBlocking {
        val seen = mutableListOf<Int>()
        repository.everyItem().first { read ->
            seen += read.getOrThrow().shownFiles.count()
            if (seen.last() < 2) drive.file("${seen.last()}.pdf")
            seen.last() == 2
        }
        assertEquals(listOf(0, 1, 2), seen.distinct())
    }

    @Test
    fun aListThatCannotBeReadSaysSoAndIsReadAgain() = runBlocking {
        drive.file("a.pdf")
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        var failures = 0
        val read = repository.folder(FIRST_LEVEL).first { read ->
            if (read.isFailure && failures++ == 0) drive.database.sql("ALTER TABLE file_away RENAME TO file")
            read.isSuccess
        }
        assertNotEquals(0, failures)
        assertNotNull(read.getOrThrow()?.files?.single())
    }

    private companion object {
        val BIG = idOf(1)
        val TRIPS = idOf(2)
        val OLD = idOf(3)
        private const val COUNTER = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < %d) "
        private const val NEW_ID = "printf('22222222-2222-4222-8222-%%012d', i), createdAt, updatedAt, deletedAt, 1000000 + i, "
        const val COPIES_OF_THE_FIRST_FILE = "INSERT INTO file (id, createdAt, updatedAt, deletedAt, changeNumber, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey) " +
            COUNTER + "SELECT " + NEW_ID + "folderId, 'n' || i, mimeType, size, modifiedAt, trashedAt, wrappedKey FROM n, file"
        const val COPIES_OF_THE_FIRST_FOLDER = "INSERT INTO folder (id, createdAt, updatedAt, deletedAt, changeNumber, parentId, name, trashedAt) " +
            COUNTER + "SELECT " + NEW_ID + "parentId, 'n' || i, trashedAt FROM n, folder"
    }
}
