package app.shkriuss.feature.drive

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The dialogs of a name, **Details** and **Move to trash** (docs/apps/drive/spec.md, "Naming", "Details" and "The trash"). */
@RunWith(RobolectricTestRunner::class)
class ActionsViewModelTest {
    private val models = TestModels()
    private val drive = models.drive
    private val actions = models.actions()
    private val names = actions.names
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    private fun item(id: String, place: String = FIRST_LEVEL) = DriveItem.of(drive, id, place)

    private fun refused(): NameProblem? = names.state.await { it?.isSaving == false && it.problem != null }?.problem

    @Test
    fun aNewFolderComesIntoTheOpenFolder() {
        val trips = drive.folder("Trips")
        names.openNew(trips)
        assertEquals(NameScreen(item = null, place = trips, name = ""), names.state.value)
        assertNull("Nothing to select", names.state.value?.selectedAtStart)
        names.onNameChange(" 2026 ")
        names.save()
        names.state.await { it == null }
        assertEquals(listOf("2026"), drive.names(trips))
        assertNull("The folder itself is the answer", message.value)
    }

    @Test
    fun renameSelectsTheNameWithoutTheEndingOfAFile() {
        fun selected(name: String, type: String?): IntRange? {
            names.openRename(DriveItem("id", name, FIRST_LEVEL, createdAt = 0, mimeType = type))
            return names.state.value?.selectedAtStart.also { names.cancel() }
        }
        assertEquals(0 until 6, selected("ticket.pdf", "application/pdf"))
        assertEquals(0 until 11, selected("archive.tar.gz", "application/gzip"))
        assertEquals(0 until 6, selected("README", "text/plain"))
        assertEquals("A folder has no ending", 0 until 9, selected("Trip.2026", type = null))
        val id = drive.file("ticket.pdf")
        names.openRename(item(id))
        names.onNameChange("flight.pdf")
        assertNull("The next key would replace what was typed", names.state.value?.selectedAtStart)
        names.save()
        names.state.await { it == null }
        assertEquals(listOf("flight.pdf"), drive.names())
    }

    @Test
    fun aWrongNameIsNotWrittenAndTheWordsFollowTheTyping() {
        drive.folder("Trips")
        names.openNew(FIRST_LEVEL)
        fun problemOf(name: String): NameProblem? {
            names.onNameChange(name)
            names.save()
            return refused()
        }
        names.onNameChange("/")
        assertNull("Nothing is said before Save", names.state.value?.problem)
        assertEquals(NameProblem.EMPTY, problemOf("  "))
        assertEquals(NameProblem.TOO_LONG, problemOf("a".repeat(256)))
        assertEquals(NameProblem.SLASH, problemOf("a/b"))
        assertEquals(NameProblem.DOTS, problemOf(".."))
        names.onNameChange("a/c")
        assertEquals("What is typed next can be wrong in another way", NameProblem.SLASH, names.state.value?.problem)
        names.onNameChange("a")
        assertNull(names.state.value?.problem)
        assertEquals(NameProblem.TAKEN, problemOf("trips"))
        names.onNameChange("trips 2")
        assertNull("The other name can be free", names.state.value?.problem)
        names.onNameChange("a\nb")
        assertEquals("a b", names.state.value?.name)
        assertEquals(listOf("Trips"), drive.names())
    }

    @Test
    fun aRefusalThatIsNotOfTheNameStaysUntilTheNextSave() {
        drive.database.refuseWrites("folder")
        names.openNew(FIRST_LEVEL)
        names.onNameChange("Trips")
        names.save()
        assertEquals(NameProblem.NOT_SAVED, refused())
        names.onNameChange("Trips 2")
        assertEquals(NameProblem.NOT_SAVED, names.state.value?.problem)
        drive.database.acceptWrites("folder")
        names.save()
        names.state.await { it == null }
        assertEquals(listOf("Trips 2"), drive.names())
    }

    @Test
    fun aFolderOnTheTwentyFirstLevelIsRefused() {
        var place = FIRST_LEVEL
        repeat(20) { place = drive.folder("f$it", place) }
        names.openNew(place)
        names.onNameChange("deeper")
        names.save()
        assertEquals(NameProblem.TOO_DEEP, refused())
        names.cancel()
        assertNull(names.state.value)
    }

    @Test
    fun ifTheItemOrThePlaceWentAwayTheSnackbarSaysSo() {
        val trips = drive.folder("Trips")
        val a = drive.file("a.pdf", trips)
        names.openRename(item(a, trips))
        models.toTrash(trips)
        names.onNameChange("b.pdf")
        names.save()
        names.state.await { it == null }
        assertEquals(DriveMessage.NotChanged, message.await { it != null })
        models.snackbars.gone(DriveMessage.NotChanged)
        names.openNew(trips)
        names.onNameChange("2026")
        names.save()
        names.state.await { it == null }
        assertEquals(DriveMessage.NotChanged, message.await { it != null })
        assertEquals(emptyList<String>(), drive.names())
    }

    /** While it writes, the answer decides: no second write, and no Cancel that hides a refusal. */
    @Test
    fun whileItSavesTheDialogTakesNothingElse() {
        names.openNew(FIRST_LEVEL)
        names.onNameChange("Trips")
        models.whileTheDatabaseWaits {
            names.save()
            names.save()
            names.cancel()
            names.onNameChange("Other")
            names.openNew(idOf(1))
            assertEquals(NameScreen(item = null, place = FIRST_LEVEL, name = "Trips", isSaving = true), names.state.value)
        }
        names.state.await { it == null }
        assertEquals(listOf("Trips"), drive.names())
        stays { drive.names() == listOf("Trips") }
    }

    @Test
    fun detailsSayWhatIsStoredAndFollowIt() {
        val trips = drive.folder("Trips")
        val year = drive.folder("2026", trips)
        val a = drive.file("a.pdf", year, size = 7)
        drive.file("b.pdf", year, size = 3)
        drive.file("c.pdf", trips, size = 1)
        models.toTrash(drive.file("old.pdf", trips, size = 100))

        actions.showDetails(a)
        val ofFile = checkNotNull(actions.details.await { it != null })
        assertEquals(DetailsScreen(item(a, year), listOf("Trips", "2026"), FileTotals(1, 7), modifiedAt = null), ofFile)
        actions.closeDetails()
        actions.details.await { it == null }

        actions.showDetails(trips)
        val ofFolder = checkNotNull(actions.details.await { it != null })
        assertEquals("Trips", ofFolder.item.name)
        assertEquals(emptyList<String>(), ofFolder.path)
        assertEquals("With all its folders, and not what is in the trash", FileTotals(3, 11), ofFolder.files)
        runBlocking { drive.repository.rename(trips, "Travel") }
        actions.details.await { it?.item?.name == "Travel" }
        models.toTrash(trips)
        actions.details.await { it == null }
    }

    /** What the picker said of the original. */
    @Test
    fun detailsSayWhenTheOriginalChanged() {
        val file = drive.newFile()
        runBlocking { drive.repository.addFile(file, PickedRecord(FIRST_LEVEL, "a.pdf", "application/pdf", modifiedAt = 123)) }
        actions.showDetails(file.id)
        assertEquals(123L, actions.details.await { it != null }?.modifiedAt)
    }

    @Test
    fun moveToTrashOffersUndo() {
        val ids = setOf(drive.file("a.pdf"), drive.folder("Trips"))
        actions.moveToTrash(ids)
        assertEquals(2, (message.await { it != null } as DriveMessage.Trashed).undo.items)
        assertEquals(emptyList<String>(), drive.names())
        models.snackbars.undo()
        eventually { drive.names() == listOf("Trips", "a.pdf") }
    }

    @Test
    fun aMoveToTrashThatIsRefusedSaysSo() {
        val id = drive.file("a.pdf")
        drive.database.refuseWrites("file")
        actions.moveToTrash(setOf(id))
        assertEquals(DriveMessage.NotChanged, message.await { it != null })
        assertEquals(listOf("a.pdf"), drive.names())
    }

    /** Two presses in one moment, or a row that goes away under the finger. */
    @Test
    fun aMoveToTrashOfWhatIsThereNoMoreSaysNothing() {
        val id = drive.file("a.pdf")
        models.toTrash(id)
        actions.moveToTrash(setOf(id))
        stays { message.value == null }
    }

    /** With no screen, nobody can press Undo: it is over at once. */
    @Test
    fun ifDriveLeavesTheScreenBeforeTheWriteThereIsNoUndo() {
        val id = drive.file("a.pdf")
        models.whileTheDatabaseWaits {
            actions.moveToTrash(setOf(id))
            models.snackbars.endUndo()
        }
        eventually { drive.trash() == listOf("a.pdf") }
        stays { message.value == null }
        assertTrue(drive.names().orEmpty().isEmpty())
    }
}
