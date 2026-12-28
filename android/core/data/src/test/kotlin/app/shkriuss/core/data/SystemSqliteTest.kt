package app.shkriuss.core.data

import android.database.SQLException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import java.io.File
import java.util.concurrent.CyclicBarrier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How Room opens the file of a database: with no lock file of its own, so
 * that storage that refuses a file, as a full or a failing one does, gives
 * the answer that every screen knows, an [SQLException]. Any other closes
 * the app (docs/architecture/data.md, "Storage that opens no file").
 */
@RunWith(RobolectricTestRunner::class)
class SystemSqliteTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val path: File = context.getDatabasePath(NAME)
    private val folder: File = checkNotNull(path.parentFile)
    private val lockFile = File(folder, "$NAME.lck")
    private val away = File("$folder-away")
    private val open = mutableListOf<SampleDatabase>()

    @After
    fun removeAll() {
        closeAll()
        lockFile.deleteRecursively()
        forgetDatabase(context, NAME)
    }

    @Test
    fun theDatabaseOpensWhereNoLockFileCanBeMade() {
        // A folder in the place of the file: nobody can open it to write.
        assertTrue(lockFile.mkdirs())
        val database = opened()

        add(database, "A note")

        assertEquals(listOf("A note"), titles(database))
    }

    @Test
    fun aFirstStartOnStorageThatTakesNoFileIsRefusedAsEveryScreenExpectsAndWorksOnceItTakesOne() {
        val database = opened()
        // Nothing can be made in the folder of the databases: a file is in its place.
        folder.renameTo(away)
        assertTrue(folder.createNewFile())
        try {
            repeat(2) {
                assertThrows(SQLException::class.java) { titles(database) }
                assertThrows(SQLException::class.java) { add(database, "Not written") }
            }
        } finally {
            assertTrue(folder.delete())
            away.renameTo(folder)
        }

        add(database, "Written")
        assertEquals("the same run goes on", listOf("Written"), titles(database))
    }

    @Test
    fun theRecordsAreInTheFileWithItsWriteAheadFileAndNoLockFile() {
        val database = opened()

        add(database, "A note")

        assertTrue(path.isFile)
        assertTrue("write-ahead logging is on", File("$path-wal").length() > 0)
        assertFalse(lockFile.exists())
        database.close()
        assertEquals("they are there at the next start", listOf("A note"), titles(opened()))
    }

    /** Room keeps its lock inside the process, which every instance shares: only the file between processes is gone. */
    @Test
    fun severalInstancesInOneProcessMakeOneDatabaseAndLoseNoRecord() {
        repeat(ROUNDS) { round ->
            forgetDatabase(context, NAME)
            val databases = List(INSTANCES) { opened() }
            writeAtTheSameTime(databases)

            // Each opened the new file at the same moment. Only one may make the tables, and every write must stay.
            val expected = databases.indices.flatMap { n -> List(RECORDS) { "$n-$it" } }.toSet()
            databases.forEach { assertEquals("round $round", expected, titles(it).toSet()) }
            closeAll()
        }
    }

    private fun writeAtTheSameTime(databases: List<SampleDatabase>) {
        val together = CyclicBarrier(databases.size)
        runBlocking(Dispatchers.IO) {
            databases.forEachIndexed { n, database ->
                launch {
                    together.await()
                    val writer = RecordWriter(database, database.notes(), TestClock(), IdSource.RandomUuid)
                    repeat(RECORDS) { writer.create { record, change -> SampleNote(record, change, "$n-$it", false) } }
                }
            }
        }
    }

    private fun opened(): SampleDatabase =
        systemSqliteDatabaseBuilder<SampleDatabase>(DatabaseFile(context, NAME, folders = emptyList())).build().also { open += it }

    private fun closeAll() {
        open.forEach { it.close() }
        open.clear()
    }

    private fun titles(database: SampleDatabase): List<String> = runBlocking { database.notes().all().map { it.title } }

    private fun add(database: SampleDatabase, title: String) = runBlocking {
        RecordWriter(database, database.notes(), TestClock(), TestIdSource()).create { record, change -> SampleNote(record, change, title, false) }
    }

    private companion object {
        const val NAME = "system-sqlite-test.db"
        const val ROUNDS = 20
        const val INSTANCES = 6
        const val RECORDS = 5
    }
}
