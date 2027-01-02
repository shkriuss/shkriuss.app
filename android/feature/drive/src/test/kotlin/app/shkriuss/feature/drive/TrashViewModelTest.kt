package app.shkriuss.feature.drive

import java.util.concurrent.CopyOnWriteArrayList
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

/** The destination **Trash** (docs/apps/drive/spec.md, "Trash"). */
@RunWith(RobolectricTestRunner::class)
class TrashViewModelTest {
    private val models = TestModels()
    private val drive = models.drive
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    private val TrashScreen.names: List<String> get() = rows.map { it.item.name }

    private fun TrashViewModel.shows(vararg names: String): TrashScreen = state.await { it.loading == Loading.DONE && it.names == names.toList() }

    /** Puts a file of [size] bytes into the trash, and returns its `id`. */
    private fun trashed(name: String, place: String = FIRST_LEVEL, size: Long = 5): String = drive.file(name, place, size).also { models.toTrash(it) }

    @Test
    fun theLatestComesFirstWithItsSizeAndTheDaysLeft() {
        val trips = drive.folder("Trips")
        drive.file("a.pdf", trips, size = 7)
        drive.file("b.pdf", drive.folder("2026", trips), size = 3)
        models.toTrash(trips)
        drive.clock.advanceBy(2 * DAY + 1)
        trashed("c.pdf", size = 1)
        val trash = models.trash()
        assertEquals(Loading.WAITS, TrashScreen().loading)
        val shown = trash.shows("c.pdf", "Trips")
        assertEquals(listOf(FileTotals(1, 1), FileTotals(2, 10)), shown.rows.map { it.item.files })
        assertEquals(listOf(30, 28), shown.rows.map { it.daysLeft })
    }

    @Test
    fun theDaysFollowWithinTheHourAndWhenDriveComesBack() {
        trashed("a.pdf")
        val waits = CopyOnWriteArrayList<Pair<Long, CompletableDeferred<Unit>>>()
        val trash = models.trash { millis -> CompletableDeferred<Unit>().also { waits += millis to it }.await() }
        fun daysLeft() = trash.state.value.rows.singleOrNull()?.daysLeft
        eventually { daysLeft() == 30 && waits.size == 1 }
        drive.clock.advanceBy(DAY + 1)
        stays { daysLeft() == 30 }
        assertEquals(60L * 60 * 1_000, waits.single().first)
        waits.single().second.complete(Unit)
        eventually { daysLeft() == 29 }
        drive.clock.advanceBy(28 * DAY + 1)
        trash.lookAgain()
        eventually { daysLeft() == 0 }
    }

    @Test
    fun restoreBringsTheChosenBackAndEndsTheChoosing() {
        val trips = drive.folder("Trips")
        val a = trashed("a.pdf", trips)
        val b = trashed("b.pdf", trips)
        trashed("c.pdf")
        val trash = models.trash()
        trash.state.await { it.rows.size == 3 }
        trash.choose(a)
        trash.choose(b)
        trash.choose(idOf(99))
        assertEquals(setOf(a, b), trash.state.value.chosen)
        trash.restore(trash.state.value.chosen)
        assertFalse(trash.state.value.isChoosing)
        trash.shows("c.pdf")
        assertEquals(DriveMessage.ItemsRestored(Restored(2, "Trips")), message.await { it != null })
        assertEquals(listOf("a.pdf", "b.pdf"), drive.names(trips))
    }

    @Test
    fun rowsAreChosenAndLeftOut() {
        val a = trashed("a.pdf")
        val b = trashed("b.pdf")
        val trash = models.trash()
        trash.state.await { it.rows.size == 2 }
        trash.choose(a)
        trash.choose(a)
        assertFalse(trash.state.value.isChoosing)
        trash.chooseAll()
        assertEquals(setOf(a, b), trash.state.value.chosen)
        models.toTrash(drive.file("c.pdf"))
        trash.restore(setOf(a))
        trash.state.await { it.names.toSet() == setOf("b.pdf", "c.pdf") }
        trash.choose(b)
        trash.endChoosing()
        assertFalse(trash.state.value.isChoosing)
    }

    /** What is erased by age, or brought back on another phone, while rows are chosen. */
    @Test
    fun whatGoesAwayIsChosenNoMore() {
        val a = trashed("a.pdf")
        val b = trashed("b.pdf")
        val trash = models.trash()
        trash.state.await { it.rows.size == 2 }
        trash.chooseAll()
        runBlocking { drive.repository.restore(listOf(a)) }
        trash.shows("b.pdf")
        assertEquals(setOf(b), trash.state.value.chosen)
    }

    @Test
    fun eraseAsksFirstAndErasesWhatItAskedAbout() {
        val trips = drive.folder("Trips")
        drive.file("a.pdf", trips, size = 7)
        val inside = trashed("b.pdf", trips, size = 3)
        models.toTrash(trips)
        val trash = models.trash()
        trash.state.await { it.rows.size == 2 }
        trash.askErase(setOf(trips))
        val question = trash.state.await { it.erasing != null }.erasing
        // What was moved to the trash before its folder goes with it, and the user is told of both.
        assertEquals(EraseQuestion(setOf(trips), FileTotals(2, 10)), question)
        trash.keep()
        assertNull(trash.state.value.erasing)
        trash.erase()
        stays { trash.state.value.rows.size == 2 }

        trash.chooseAll()
        trash.askErase(setOf(trips, inside))
        trash.state.await { it.erasing != null }
        trash.erase()
        assertNull("It closes at the press", trash.state.value.erasing)
        assertFalse(trash.state.value.isChoosing)
        trash.shows()
        // The records go first, and then the streams.
        eventually { drive.streams().isEmpty() }
        assertNull("The empty list is the answer", message.value)
    }

    @Test
    fun emptyTrashAsksAboutAllThatShows() {
        val a = trashed("a.pdf", size = 1)
        val b = trashed("b.pdf", size = 2)
        val trash = models.trash()
        trash.state.await { it.rows.size == 2 }
        trash.askEmpty()
        assertEquals(EraseQuestion(setOf(a, b), FileTotals(2, 3)), trash.state.await { it.erasing != null }.erasing)
        // What comes meanwhile was not asked about.
        trashed("c.pdf")
        trash.state.await { it.rows.size == 3 }
        trash.erase()
        trash.shows("c.pdf")
    }

    /** The button goes with the last row. A late press finds nothing to ask about. */
    @Test
    fun anEmptyTrashAsksNothing() {
        val trash = models.trash()
        trash.shows()
        trash.askEmpty()
        stays { trash.state.value.erasing == null }
    }

    @Test
    fun whatTheDatabaseRefusesIsSaid() {
        val a = trashed("a.pdf")
        val trash = models.trash()
        trash.shows("a.pdf")
        fun saidSo() {
            assertEquals(DriveMessage.NotChanged, message.await { it != null })
            models.snackbars.gone(DriveMessage.NotChanged)
        }
        drive.database.refuseWrites("file")
        trash.restore(setOf(a))
        saidSo()
        trash.askErase(setOf(a))
        trash.state.await { it.erasing != null }
        trash.erase()
        saidSo()
        assertEquals(listOf("a.pdf"), drive.trash())
        drive.database.acceptWrites("file")

        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        trash.askErase(setOf(a))
        saidSo()
        trash.lookAgain()
        assertTrue(trash.state.value.erasing == null)
        drive.database.sql("ALTER TABLE file_away RENAME TO file")
    }

    @Test
    fun aTrashThatCannotBeReadSaysSoAndIsReadAgain() {
        trashed("a.pdf")
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        val trash = models.trash()
        trash.state.await { it.loading == Loading.FAILED }
        drive.database.sql("ALTER TABLE file_away RENAME TO file")
        trash.shows("a.pdf")
    }
}
