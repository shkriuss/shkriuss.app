package app.shkriuss.core.photos.files

import android.database.SQLException
import androidx.room3.InvalidationTracker
import androidx.room3.RoomDatabase
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Which streams stay and which go. A stream that something needs is a file
 * that could not be opened again. The tests of Meals show the same with its
 * database (`MealsRepositoryTest`).
 */
@RunWith(RobolectricTestRunner::class)
class StreamKeeperTest {
    private val store by lazy { StreamStore(testDatabaseFile()) }

    /** The records: the `id` of each file whose record is not wiped, and whether it is deleted. */
    private val records = mutableMapOf<String, Boolean>()

    /** True while the database refuses every read. */
    private var isRefusing = false

    /** Runs before the records are read. */
    private var beforeRead: () -> Unit = {}

    /** Runs once, just after the records were read. */
    private var afterRead: () -> Unit = {}

    private val keeper by lazy {
        StreamKeeper(
            store,
            RecordWriter(NoDatabase, NoTable, TestClock(), TestIdSource()),
            isShown = { id -> read()[id] == false },
            notWiped = { read().keys },
        )
    }

    private fun read(): Map<String, Boolean> {
        beforeRead()
        if (isRefusing) throw SQLException("refused")
        return records.toMap().also {
            afterRead()
            afterRead = {}
        }
    }

    /** Writes a stream under [id]. */
    private fun stream(id: String): String = id.also {
        val part = store.startPart(id)
        part.output.use { it.write(1) }
        part.finish()
    }

    /** A new file of [size] bytes, with its stream. */
    private fun newFile(size: Long = 10): NewFile = NewFile(stream(keeper.reserve()), size, byteArrayOf(1, 2, 3)).also(keeper::keep)

    /** Writes the record of [file], as a Save does. */
    private fun save(file: NewFile) {
        records[file.id] = false
        keeper.written(listOf(file))
    }

    @Test
    fun aNewFileIsKnownUntilItsRecordIsWritten() = runBlocking {
        val id = keeper.reserve()
        assertTrue("One is being made", keeper.hasNew())
        keeper.keep(NewFile(stream(id), 10, byteArrayOf(1, 2, 3)))
        val other = newFile(size = 32)

        assertArrayEquals(byteArrayOf(1, 2, 3), keeper.keyOfNew(id))
        assertEquals(42, keeper.newBytes())
        assertTrue(keeper.removeUnneeded())
        assertTrue("No record names it, and it stays", store.has(id))

        records[id] = false
        keeper.written(listOf(NewFile(id, 10, byteArrayOf())))
        assertNull(keeper.keyOfNew(id))
        assertEquals(32, keeper.newBytes())
        assertTrue(store.has(id))
        assertTrue("The other one waits", keeper.hasNew())
        save(other)
        assertFalse(keeper.hasNew())
    }

    @Test
    fun aFileWhoseMakingFailedIsNoLongerNew() {
        val id = keeper.reserve()

        keeper.release(id)

        assertFalse(keeper.hasNew())
    }

    @Test
    fun aDroppedFileLosesItsStreamItsKeyAndItsReservation() = runBlocking {
        val dropped = newFile()
        val kept = newFile()

        keeper.drop(listOf(dropped))
        keeper.drop(emptyList())

        assertFalse(store.has(dropped.id))
        assertNull(keeper.keyOfNew(dropped.id))
        assertTrue(store.has(kept.id))
        assertTrue(keeper.hasNew())
        keeper.drop(listOf(kept))
        assertFalse(keeper.hasNew())
    }

    @Test
    fun whoAsksWhetherAFileWasSavedWaitsForTheEndOfItsSave() = runBlocking {
        val saving = newFile()
        val dropped = newFile()
        val asks = listOf(saving, dropped).map { async(start = CoroutineStart.UNDISPATCHED) { keeper.awaitEndOfNew(it.id) } }

        keeper.awaitEndOfNew("a file that is not new")
        assertTrue(asks.none { it.isCompleted })

        save(saving)
        asks[0].await()
        assertFalse(asks[1].isCompleted)
        keeper.drop(listOf(dropped))
        asks[1].await()
    }

    /** A backup holds the lock while it reads the streams. */
    @Test
    fun noStreamIsRemovedWhileABackupReads() = runBlocking {
        val new = newFile()
        records[stream("deleted")] = true
        stream("unknown")
        keeper.removals.lock()

        val removals = listOf<suspend () -> Any>({ keeper.drop(listOf(new)) }, { keeper.removeDeleted(listOf("deleted")) }, { keeper.removeUnneeded() })
            .map { removal -> async(start = CoroutineStart.UNDISPATCHED) { removal() } }

        assertTrue(removals.none { it.isCompleted })
        assertTrue(listOf(new.id, "deleted", "unknown").all(store::has))
        assertTrue("A dropped file stays new until its stream is gone", keeper.hasNew())
        keeper.removals.unlock()
        removals.forEach { it.await() }
        assertTrue(listOf(new.id, "deleted", "unknown").none(store::has))
    }

    /** The screen of a form can end while its new photos wait for a backup. */
    @Test
    fun aFileThatIsBeingDroppedGoesAlsoIfWhoDropsItIsCancelled() = runBlocking {
        val dropped = newFile()
        keeper.removals.lock()
        val drop = async(start = CoroutineStart.UNDISPATCHED) { keeper.drop(listOf(dropped)) }

        drop.cancel()
        keeper.removals.unlock()
        drop.join()

        assertFalse(store.has(dropped.id))
        assertFalse(keeper.hasNew())
    }

    @Test
    fun onlyTheStreamOfADeletedFileGoes() = runBlocking {
        records[stream("shown")] = false
        records[stream("deleted")] = true
        stream("wiped long ago")

        keeper.removeDeleted(listOf("shown", "deleted", "wiped long ago"))

        assertEquals(listOf(true, false, false), listOf("shown", "deleted", "wiped long ago").map(store::has))
    }

    @Test
    fun aRefusedReadAfterAWriteThatIsDoneLeavesTheStreamsForTheNextStart() = runBlocking {
        records[stream("deleted")] = true
        isRefusing = true

        keeper.removeDeleted(listOf("deleted"))
        assertTrue(store.has("deleted"))

        assertThrows(SQLException::class.java) { runBlocking { keeper.removeUnneeded() } }
        assertTrue(store.has("deleted"))
        assertFalse("The lock is free again", keeper.removals.isLocked)
        isRefusing = false
        records -= "deleted"
        assertTrue(keeper.removeUnneeded())
        assertFalse(store.has("deleted"))
    }

    @Test
    fun whatNoRecordAndNoFormNeedsGoesAndADeletedFileStaysUntilItsWipe() = runBlocking {
        records[stream("shown")] = false
        records[stream("deleted, and Undo is open")] = true
        val new = newFile()
        stream("unknown")

        assertTrue(keeper.removeUnneeded())

        assertEquals(setOf("shown", "deleted, and Undo is open", new.id), store.list()?.map { it.name }?.toSet())
    }

    @Test
    fun aSweepThatCouldNotDoAllSaysSo() = runBlocking {
        val stuck = File(store.stream("stuck").apply { mkdirs() }, "inside")
        stuck.writeText("A folder with something in it cannot be deleted")
        stream("unknown")
        assertFalse(keeper.removeUnneeded())
        assertFalse("The rest goes all the same", store.has("unknown"))
        assertTrue(stuck.delete())
        assertTrue(keeper.removeUnneeded())


        // A folder that cannot be listed.
        assertTrue(store.folder.delete())
        store.folder.writeText("A file where the folder should be")
        assertFalse(keeper.removeUnneeded())
        assertTrue(store.folder.delete())
        assertTrue("There is no folder yet", keeper.removeUnneeded())
    }

    private fun thumbnail(id: String): File = File(store.thumbnails.folder.apply { mkdirs() }, id).apply { writeBytes(byteArrayOf(1)) }

    private fun thumbnails(): Set<String> = store.thumbnails.folder.list().orEmpty().toSet()

    @Test
    fun theSweepTakesTheThumbnailsThatNoFileNeedsAndEveryPart() = runBlocking {
        records["shown"] = false
        records["deleted, and Undo is open"] = true
        val new = newFile()
        listOf("shown", "shown.part", "deleted, and Undo is open", new.id, "unknown").forEach(::thumbnail)

        assertTrue(keeper.removeUnneeded())

        assertEquals("Also of a file whose stream is not on this phone", setOf("shown", "deleted, and Undo is open", new.id), thumbnails())
    }

    @Test
    fun aThumbnailThatCannotGoHoldsUpNothingElseAndIsTold() = runBlocking {
        val stuck = File(thumbnail("stuck").apply { delete() }, "inside").apply { mkdirs() }
        thumbnail("unknown")
        stream("unknown")

        assertFalse(keeper.removeUnneeded())
        assertEquals(setOf("stuck"), thumbnails())
        assertFalse(store.has("unknown"))

        assertTrue(stuck.delete())
        assertTrue(keeper.removeUnneeded())
        assertTrue(store.thumbnails.folder.delete())
        store.thumbnails.folder.writeText("A file where the folder should be")
        stream("unknown")
        assertFalse("It cannot be listed", keeper.removeUnneeded())
        assertFalse(store.has("unknown"))
    }

    /** One that is made after the list may be of a file that the records did not have yet. */
    @Test
    fun aThumbnailThatIsMadeDuringTheSweepStays() = runBlocking {
        afterRead = {
            records["late"] = false
            thumbnail("late")
        }

        assertTrue(keeper.removeUnneeded())

        assertEquals(setOf("late"), thumbnails())
    }

    /** A Save writes its record while the sweep runs: whichever comes first, the stream stays. */
    @Test
    fun aFileThatIsMadeOrSavedDuringTheSweepStays() = runBlocking {
        val saved = newFile()
        var made: NewFile? = null
        beforeRead = {
            beforeRead = {}
            save(saved)
            made = newFile()
        }

        assertTrue(keeper.removeUnneeded())

        assertTrue(store.has(saved.id))
        assertTrue(store.has(checkNotNull(made).id))

        // The Save ends just after the records were read: they do not have it, and it is reserved no more.
        val late = newFile()
        afterRead = { save(late) }
        assertTrue(keeper.removeUnneeded())
        assertTrue(store.has(late.id))
    }

    /** The writer reserves `id`s without its database. */
    private object NoDatabase : RoomDatabase() {
        override fun createInvalidationTracker(): InvalidationTracker = InvalidationTracker(this, emptyMap(), emptyMap())

        override suspend fun clearAllTables() = error("No tables")
    }

    private class NoRecord(override val record: RecordFields, override val changeNumber: Long) : Record<NoRecord> {
        override fun withRecord(record: RecordFields, changeNumber: Long) = NoRecord(record, changeNumber)
    }

    private object NoTable : RecordDao<NoRecord> {
        override suspend fun rawInsert(record: NoRecord) = error("No table")

        override suspend fun rawUpdate(record: NoRecord): Int = error("No table")

        override suspend fun find(id: String): NoRecord? = error("No table")

        override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<NoRecord> = error("No table")
    }
}
