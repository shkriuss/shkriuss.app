package app.shkriuss.core.data

import android.database.DatabaseUtils
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.room3.executeSQL
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnreadableFolder
import app.shkriuss.core.testing.forgetDatabase
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A damaged database file stays, is touched no more, and goes aside only
 * when the user asks (docs/architecture/data.md, "A damaged file"). Each
 * test damages the bytes of a real file with 400 notes. A new
 * [DatabaseFile] stands for the next start of the app.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseFileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val path: File = context.getDatabasePath(NAME)
    private val aside = File(context.noBackupFilesDir, "shk-damaged")
    private val had = File(context.noBackupFilesDir, "shk-had-$NAME")
    private val streams = File(context.noBackupFilesDir, STREAMS)
    private val clock = TestClock()
    private val open = mutableListOf<SampleDatabase>()

    @Before
    fun aFileWithNotes() {
        val database = opened(file())
        val writer = RecordWriter(database, database.notes(), clock, TestIdSource())
        runBlocking { repeat(NOTES) { n -> writer.create { record, change -> SampleNote(record, change, "Note $n " + "x".repeat(200), false) } } }
        closeAll()
    }

    @After
    fun removeAll() {
        closeAll()
        forgetDatabase(context, NAME)
        aside.deleteRecursively()
        streams.deleteRecursively()
    }

    @Test
    fun aDamagedHeaderDeletesNothing() = staysAfter { it.overwrite(at = 0, length = 100) }

    @Test
    fun aDamagedFirstPageDeletesNothing() = staysAfter { it.overwrite(at = 100, length = PAGE - 100) }

    @Test
    fun oneDamagedPageInTheMiddleDeletesNothing() = staysAfter(::aPageInTheMiddle)

    @Test
    fun aFileCutInHalfDeletesNothing() = staysAfter { it.setLength(it.length() / 2 / PAGE * PAGE) }

    /** The read finds the damage, says so, and the file is as it was, also after more reads, writes and starts of the app. */
    private fun staysAfter(damage: (RandomAccessFile) -> Unit) {
        RandomAccessFile(path, "rw").use(damage)
        val damagedBytes = path.readBytes()
        val file = file()
        val database = opened(file)

        assertThrows(SQLException::class.java) { runBlocking { database.notes().all() } }
        assertTrue(file.isDamaged.value)
        assertThrows(SQLException::class.java) { runBlocking { database.notes().all() } }
        assertThrows(SQLException::class.java) { addTo(database) }
        closeAll()

        val next = file()
        assertTrue(next.isDamaged.value)
        assertThrows(SQLiteDatabaseCorruptException::class.java) { runBlocking { opened(next).notes().all() } }
        assertThrows(SQLiteDatabaseCorruptException::class.java) { addTo(opened(next)) }
        closeAll()
        assertStays(damagedBytes, path)
    }

    /** What the transaction wrote before it met the damage is taken back, and the transaction ends. */
    @Test
    fun aWriteThatFindsTheDamageLeavesNothingHalf() {
        RandomAccessFile(path, "rw").use(::aPageInTheMiddle)
        val damagedBytes = path.readBytes()
        val database = opened(file())

        assertThrows(SQLException::class.java) {
            runBlocking {
                database.withWriteTransaction {
                    executeSQL("UPDATE sample_note SET title = 'new' WHERE rowid = 1")
                    executeSQL("UPDATE sample_note SET title = 'new'")
                }
            }
        }
        closeAll()

        assertStays(damagedBytes, path)
    }

    /**
     * Another read can find the damage while a write is under way. The end
     * of the write is then refused, and the transaction ends all the same:
     * otherwise the file stays locked until the process of the app ends.
     */
    @Test
    fun aWriteThatIsUnderWayWhenTheDamageIsFoundEndsAndWritesNothing() {
        val file = file()
        val database = opened(file)

        assertThrows(SQLiteDatabaseCorruptException::class.java) {
            runBlocking {
                database.withWriteTransaction {
                    executeSQL("UPDATE sample_note SET title = 'new'")
                    file.foundDamaged()
                }
            }
        }

        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE) {}.use { other ->
            other.beginTransaction()
            other.endTransaction()
            assertEquals(0L, DatabaseUtils.longForQuery(other, "SELECT COUNT(*) FROM sample_note WHERE title = 'new'", null))
        }
    }

    /**
     * SQLite keeps a map of the pages, which no read of a record touches.
     * Its damage shows only at the end of a write that frees pages, and
     * Android tells no handler of it.
     */
    @Test
    fun damageThatOnlyTheEndOfAWriteFindsCountsToo() {
        val writing = opened(file())
        runBlocking {
            val writer = RecordWriter(writing, writing.notes(), clock, IdSource.RandomUuid)
            writer.create { record, change -> SampleNote(record, change, LONG, false) }
            // The end of the file then has pages that move into those the long title gives back.
            repeat(30) { writer.create { record, change -> SampleNote(record, change, "Later " + "x".repeat(200), false) } }
        }
        closeAll()
        RandomAccessFile(path, "rw").use { it.overwrite(at = PAGE.toLong(), length = PAGE) }
        val file = file()
        val database = opened(file)
        assertEquals(NOTES + 31, notesOf(database))
        assertFalse(file.isDamaged.value)

        assertThrows(SQLiteDatabaseCorruptException::class.java) {
            runBlocking { database.withWriteTransaction { executeSQL("UPDATE sample_note SET title = '' WHERE title = '$LONG'") } }
        }

        assertTrue(file.isDamaged.value)
        assertThrows(SQLiteDatabaseCorruptException::class.java) { notesOf(database) }
        closeAll()
        assertTrue(file().isDamaged.value)
    }

    @Test
    fun aFileThatIsFineCountsAsFine() {
        val file = file()

        assertEquals(NOTES, notesOf(opened(file)))
        assertFalse(file.isDamaged.value)
        assertFalse(file().isDamaged.value)
    }

    @Test
    fun tryAgainSaysNoWhileTheFileIsDamagedAndChangesNothing() {
        RandomAccessFile(path, "rw").use(::aPageInTheMiddle)
        val damagedBytes = path.readBytes()
        val file = found()

        assertFalse(runBlocking { file.tryAgain() })

        assertTrue(file.isDamaged.value)
        assertTrue(file().isDamaged.value)
        assertStays(damagedBytes, path)
    }

    /** As after a read of the phone's storage that failed once. */
    @Test
    fun tryAgainOpensAFileThatIsFineNow() {
        val fine = path.readBytes()
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        val file = found()
        path.writeBytes(fine)

        assertTrue(runBlocking { file.tryAgain() })

        // The app starts again: until then nothing reads the file, as what runs has met the damage.
        assertTrue(file.isDamaged.value)
        val next = file()
        assertFalse(next.isDamaged.value)
        assertEquals(NOTES, notesOf(opened(next)))
    }

    /** Changes that SQLite had not yet written into the main file belong to it too. */
    @Test
    fun tryAgainReadsWhatIsStillInTheWriteAheadFile() {
        val database = opened(file())
        addTo(database)
        val main = path.readBytes()
        val ahead = File("$path-wal").readBytes()
        assertTrue(ahead.isNotEmpty())
        closeAll()
        path.writeBytes(main)
        File("$path-wal").writeBytes(ahead)
        aside.mkdirs()
        File(aside, "damaged").createNewFile()

        assertTrue(runBlocking { file().tryAgain() })

        assertEquals(NOTES + 1, notesOf(opened(file())))
    }

    @Test
    fun startEmptyPutsTheFileAsideAtTheNextStartWithWhatBelongsToIt() {
        RandomAccessFile(path, "rw").use(::aPageInTheMiddle)
        val damagedBytes = path.readBytes()
        File("$path-wal").writeBytes(byteArrayOf(1, 2, 3))
        aStream()
        val file = found()
        clock.nowMillis = PRESSED

        assertTrue(runBlocking { file.startEmpty() })
        // Nothing moves while the app still runs on the file.
        assertTrue(path.exists())
        assertTrue(runBlocking { file.setAside() }.isEmpty())

        val next = file()
        assertFalse(next.isDamaged.value)
        assertEquals(0, notesOf(opened(next)))
        val put = File(aside, PRESSED.toString())
        assertStays(damagedBytes, File(put, NAME))
        assertEquals(1000L, File(put, "$STREAMS/a file").length())
        assertFalse(streams.exists())
        assertEquals(listOf(SetAsideFile(PRESSED, put.walk().filter { it.isFile }.sumOf { it.length() }, remains = null)), runBlocking { next.setAside() })
        assertFalse(file().isDamaged.value)
    }

    /** The app can stop after each rename. Until all is moved, nothing opens a new database. */
    @Test
    fun aMoveThatStoppedHalfWayGoesOnAtTheNextStart() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        streams.mkdirs()
        runBlocking { found().startEmpty() }
        val wanted = checkNotNull(aside.listFiles()).single { it.isDirectory }
        // The database is moved, and the rest is not.
        assertTrue(path.renameTo(File(wanted, NAME)))

        val next = file()

        assertFalse(next.isDamaged.value)
        assertEquals(setOf(NAME, STREAMS), checkNotNull(aside.listFiles()).single { it.isDirectory }.list()?.toSet())
        assertEquals(0, notesOf(opened(next)))
    }

    /**
     * The app can also stop when all is moved, before the folder gets its
     * last name. The marks of the old file are gone by then: beside a new
     * database, they would call that one damaged, or lost before it is made.
     */
    @Test
    fun aMoveThatStoppedAtItsEndNeverCallsTheNewDatabaseDamaged() = stopsWhileItIsThere(File(aside, "damaged"))

    @Test
    fun aMoveThatStoppedAtItsEndNeverCallsTheNewDatabaseLost() = stopsWhileItIsThere(had)

    private fun stopsWhileItIsThere(mark: File) {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        runBlocking { found().startEmpty() }
        // The mark cannot be deleted: a folder that is not empty stands in its place.
        assertTrue(mark.delete())
        val inIt = File(mark, "in it").apply { mkdirs() }

        // All is moved, but the mark is still there, so no new database may start.
        assertTrue(file().isDamaged.value)
        assertFalse(path.exists())
        assertEquals(1, checkNotNull(aside.list()).count { it.endsWith(".wanted") })

        assertTrue(inIt.delete())
        val next = file()
        assertFalse(next.isDamaged.value)
        assertFalse(mark.exists())
        addTo(opened(next))
        closeAll()
        assertFalse(file().isDamaged.value)
        assertEquals(1, notesOf(opened(file())))
    }

    /** A file of the same name in its way: nothing is overwritten, and the app does not start empty beside what is left. */
    @Test
    fun aMoveThatCannotEndKeepsTheDatabaseClosed() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        streams.mkdirs()
        runBlocking { found().startEmpty() }
        val inTheWay = File(checkNotNull(aside.listFiles()).single { it.isDirectory }, STREAMS)
        assertTrue(inTheWay.createNewFile())

        val next = file()

        assertTrue(next.isDamaged.value)
        assertFalse(runBlocking { next.tryAgain() })
        assertThrows(SQLException::class.java) { runBlocking { opened(next).notes().all() } }
        assertFalse(path.exists())
        // Once the way is free, the next start ends the move.
        assertTrue(inTheWay.delete())
        assertFalse(file().isDamaged.value)
    }

    /** The app would start empty beside a folder that the move left behind, and later delete its files. */
    @Test
    fun startEmptyLeavesNoFolderBehindThatCannotBeReadNow() {
        clock.nowMillis = PRESSED
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        runBlocking { found().startEmpty() }
        cannotBeRead(streams)

        assertFalse(file().isDamaged.value)

        assertFalse("left behind", Files.isSymbolicLink(streams.toPath()))
        assertTrue("moved aside", Files.isSymbolicLink(File(aside, "$PRESSED/$STREAMS").toPath()))
    }

    /** A move writes over what is in its way. */
    @Test
    fun startEmptyWritesOverNothingThatCannotBeReadNow() {
        clock.nowMillis = PRESSED
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        runBlocking { found().startEmpty() }
        val inTheWay = File(aside, "$PRESSED.wanted/$NAME")
        cannotBeRead(inTheWay)

        assertTrue(file().isDamaged.value)

        assertTrue("written over", Files.isSymbolicLink(inTheWay.toPath()))
        assertTrue(path.exists())
        assertTrue(inTheWay.delete())
        assertFalse(file().isDamaged.value)
    }

    /** The phone's clock was set back: the folder of the earlier file is in the way of the last step. */
    @Test
    fun startEmptyAtTheTimeOfAnEarlierFileKeepsBothAndTheAppStarts() {
        clock.nowMillis = PRESSED
        repeat(2) {
            opened(file()).let(::addTo)
            closeAll()
            RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
            runBlocking { found().startEmpty() }
            assertFalse(file().isDamaged.value)
        }

        assertEquals(listOf(PRESSED + 1, PRESSED), runBlocking { file().setAside() }.map { it.atMillis })
    }

    /** It may have stopped before its last step, with the old database in the folder and no mark of it left. */
    @Test
    fun noNewDatabaseStartsWhileItIsNotKnownWhetherAStartEmptyEnded() {
        forgetDatabase(context, NAME)
        cannotBeRead(aside)
        assertTrue(file().isDamaged.value)

        assertTrue(aside.delete())
        assertFalse("now it is certain", file().isDamaged.value)
    }

    /** A file that is fine again is not put aside by a **Start empty** that did not begin. */
    @Test
    fun tryAgainCallsOffAStartEmptyThatDidNotBegin() {
        val fine = path.readBytes()
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        val file = found()
        runBlocking { file.startEmpty() }
        path.writeBytes(fine)

        assertTrue(runBlocking { file.tryAgain() })

        assertEquals(NOTES, notesOf(opened(file())))
    }

    @Test
    fun anEmptyFileIsLostWhileAFileOfItsRecordsIsThere() = isLostAfter { path.writeBytes(ByteArray(0)) }

    @Test
    fun aFileThatIsGoneIsLostWhileAFileOfItsRecordsIsThere() = isLostAfter { assertTrue(path.delete()) }

    /**
     * SQLite would start a new database, and delete the write-ahead file
     * beside it. So nothing opens the file, also not to check it, until it
     * is back or the user chose.
     */
    private fun isLostAfter(lose: () -> Unit) {
        val fine = path.readBytes()
        val ahead = File("$path-wal").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        aStream()
        lose()
        val exists = path.exists()
        val file = file()

        assertEquals(Remains.FILES, file.remains)
        assertTrue(file.isDamaged.value)
        assertThrows(SQLException::class.java) { runBlocking { opened(file).notes().all() } }
        assertThrows(SQLException::class.java) { addTo(opened(file)) }
        assertFalse(runBlocking { file.tryAgain() })
        closeAll()

        assertEquals(exists, path.exists())
        assertEquals(0L, path.length())
        assertEquals(3L, ahead.length())
        assertEquals(1, streams.list()?.size)
        assertTrue(file().isDamaged.value)

        assertTrue(ahead.delete())
        path.writeBytes(fine)
        assertTrue(runBlocking { file.tryAgain() })
        val next = file()
        assertNull(next.remains)
        assertEquals(NOTES, notesOf(opened(next)))
    }

    @Test
    fun anEmptyFileIsLostWhileItsWriteAheadFileIsThere() = isLostWithTheLatestChanges { path.writeBytes(ByteArray(0)) }

    @Test
    fun aFileThatIsGoneIsLostWhileItsWriteAheadFileIsThere() = isLostWithTheLatestChanges { assertTrue(path.delete()) }

    /**
     * The app stopped before SQLite moved its last note from the write-ahead
     * file into the main file, and then the main file was lost. The
     * write-ahead file stays byte for byte, also after a start, a read, a
     * write and **Try again**. If the main file comes back, all is there.
     */
    private fun isLostWithTheLatestChanges(lose: () -> Unit) {
        addTo(opened(file()))
        val main = path.readBytes()
        val ahead = File("$path-wal")
        val latest = ahead.readBytes()
        assertTrue(latest.isNotEmpty())
        closeAll()
        ahead.writeBytes(latest)
        lose()
        val file = file()

        assertEquals(Remains.CHANGES, file.remains)
        assertTrue(file.isDamaged.value)
        assertThrows(SQLException::class.java) { runBlocking { opened(file).notes().all() } }
        assertThrows(SQLException::class.java) { addTo(opened(file)) }
        assertFalse(runBlocking { file.tryAgain() })
        closeAll()
        assertTrue(file().isDamaged.value)
        assertArrayEquals(latest, ahead.readBytes())
        assertEquals(0L, path.length())

        path.writeBytes(main)
        assertTrue(runBlocking { file.tryAgain() })
        val next = file()
        assertFalse(next.isDamaged.value)
        assertEquals(NOTES + 1, notesOf(opened(next)))
    }

    @Test
    fun anEmptyFileIsLostAlsoIfNothingIsLeft() = isLostWithNothingLeft { path.writeBytes(ByteArray(0)) }

    @Test
    fun aFileThatIsGoneIsLostAlsoIfNothingIsLeft() = isLostWithNothingLeft { assertTrue(path.delete()) }

    /** Only the mark says that the app had a database. Nothing opens a new one until the user chose, or the file is back. */
    private fun isLostWithNothingLeft(lose: () -> Unit) {
        val fine = path.readBytes()
        lose()
        val exists = path.exists()
        val file = file()

        assertEquals(Remains.NOTHING, file.remains)
        assertTrue(file.isDamaged.value)
        assertThrows(SQLException::class.java) { runBlocking { opened(file).notes().all() } }
        assertThrows(SQLException::class.java) { addTo(opened(file)) }
        assertFalse(runBlocking { file.tryAgain() })
        closeAll()
        assertEquals(exists, path.exists())
        assertEquals(0L, path.length())
        assertEquals(Remains.NOTHING, file().remains)

        path.writeBytes(fine)
        assertTrue(runBlocking { file.tryAgain() })
        val next = file()
        assertNull(next.remains)
        assertFalse(next.isDamaged.value)
        assertEquals(NOTES, notesOf(opened(next)))
    }

    /** The version of the app before this one made no mark. */
    @Test
    fun aDatabaseOfAnEarlierVersionIsRememberedAtTheStart() {
        assertTrue(had.delete())
        file()

        assertTrue(path.delete())

        assertEquals(Remains.NOTHING, file().remains)
    }

    @Test
    fun aNewDatabaseIsRememberedAtItsFirstStart() {
        forgetDatabase(context, NAME)
        assertEquals(0, notesOf(opened(file())))
        closeAll()

        assertTrue(path.delete())

        assertEquals(Remains.NOTHING, file().remains)
    }

    /** The app can stop before it opens its database, or before SQLite wrote the first bytes of it. */
    @Test
    fun aFirstStartThatMadeNoDatabaseIsNotLost() {
        forgetDatabase(context, NAME)
        file()
        assertNull(file().remains)
        assertTrue(path.createNewFile())

        val next = file()

        assertNull(next.remains)
        assertFalse(next.isDamaged.value)
        assertEquals(0, notesOf(opened(next)))
    }

    /** The app can stop at any time after its first start. SQLite writes the main file before it puts anything into the write-ahead file. */
    @Test
    fun aFirstStartThatStopsIsNotLost() {
        forgetDatabase(context, NAME)
        addTo(opened(file()))
        assertTrue(File("$path-wal").length() > 0)

        // The database is still open: its files are as a stop of the app leaves them.
        assertFalse(file().isDamaged.value)
        assertTrue(path.length() > 0)
    }

    @Test
    fun startEmptyPutsTheFilesOfALostDatabaseAside() {
        aStream()
        File("$path-wal").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(path.delete())
        clock.nowMillis = PRESSED

        assertTrue(runBlocking { file().startEmpty() })

        val next = file()
        assertNull(next.remains)
        assertFalse(next.isDamaged.value)
        assertEquals(0, notesOf(opened(next)))
        assertFalse(streams.exists())
        assertEquals(1000L, File(aside, "$PRESSED/$STREAMS/a file").length())
        assertEquals(3L, File(aside, "$PRESSED/$NAME-wal").length())
        assertEquals(listOf(SetAsideFile(PRESSED, bytes = 1003, remains = Remains.FILES)), runBlocking { next.setAside() })
    }

    @Test
    fun startEmptyPutsAWriteAheadFileWithoutItsDatabaseAside() {
        File("$path-wal").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(path.delete())
        clock.nowMillis = PRESSED

        assertTrue(runBlocking { file().startEmpty() })

        val next = file()
        assertFalse(next.isDamaged.value)
        assertEquals(0, notesOf(opened(next)))
        assertEquals(3L, File(aside, "$PRESSED/$NAME-wal").length())
        assertEquals(listOf(SetAsideFile(PRESSED, bytes = 3, remains = Remains.CHANGES)), runBlocking { next.setAside() })
    }

    /** There is nothing to put aside, so Settings has nothing to delete. The start after that is as on a new phone. */
    @Test
    fun startEmptyPutsNothingAsideIfNothingIsLeft() {
        path.writeBytes(ByteArray(0))
        File("$path-shm").writeBytes(ByteArray(PAGE))

        assertTrue(runBlocking { file().startEmpty() })

        val next = file()
        assertNull(next.remains)
        assertFalse(next.isDamaged.value)
        assertTrue(runBlocking { next.setAside() }.isEmpty())
        addTo(opened(next))
        closeAll()
        assertEquals(1, notesOf(opened(file())))
    }

    /** The app must not start again then, as it would only ask the same once more. */
    @Test
    fun startEmptyFailsWhileTheMarkCannotBeDeleted() {
        assertTrue(path.delete())
        // The mark cannot be deleted: a folder that is not empty stands in its place.
        assertTrue(had.delete())
        val inIt = File(had, "in it").apply { mkdirs() }

        assertFalse(runBlocking { file().startEmpty() })

        val file = file()
        assertEquals(Remains.NOTHING, file.remains)
        assertTrue(file.isDamaged.value)
        assertTrue(inIt.delete())
        assertTrue(runBlocking { file.startEmpty() })
        assertFalse(file().isDamaged.value)
    }

    /** Found damaged, and empty since. The mark of the damage must not outlive the answer. */
    @Test
    fun startEmptyOfADamagedFileThatIsEmptyNowForgetsTheDamageToo() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        found()
        path.writeBytes(ByteArray(0))
        val file = file()
        assertEquals(Remains.NOTHING, file.remains)

        assertTrue(runBlocking { file.startEmpty() })

        assertFalse(file().isDamaged.value)
    }

    /** As on a new phone: the folder is not there, or empty. */
    @Test
    fun aFirstStartIsNotLost() {
        forgetDatabase(context, NAME)
        assertNull(file().remains)
        streams.mkdirs()
        val file = file()

        assertNull(file.remains)
        assertFalse(file.isDamaged.value)
        assertEquals(0, notesOf(opened(file)))
    }

    /** Taken for an empty one, it would make the app start empty, and delete the files later, as files that no record needs. */
    @Test
    fun aFolderOfItsRecordsThatCannotBeReadNowMayHoldFiles() {
        forgetDatabase(context, NAME)
        cannotBeRead(streams)
        val file = file()
        assertEquals(Remains.FILES, file.remains)
        assertTrue(file.isDamaged.value)

        assertTrue(streams.delete())
        assertNull("now it is certain", file().remains)
    }

    /** As before, but the folder opens, and only its names cannot be read. */
    @Test
    fun aFolderOfItsRecordsWhoseNamesCannotBeReadMayHoldFiles() = UnreadableFolder().use { unreadable ->
        forgetDatabase(context, NAME)
        unreadable.standInFor(streams)
        val file = file()
        assertEquals(Remains.FILES, file.remains)
        assertTrue(file.isDamaged.value)

        assertTrue(streams.delete())
        assertNull("now it is certain", file().remains)
    }

    /** Without the mark, the app would open and write a file that it found damaged, until a read meets the damage again. */
    @Test
    fun theMarkStaysWhileTheDatabaseFileCannotBeLookedAt() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        found()
        val away = File("$path-away")
        assertTrue(path.renameTo(away))
        cannotBeRead(path)

        file()

        assertTrue(path.delete())
        assertTrue(away.renameTo(path))
        assertTrue(file().isDamaged.value)
    }

    /**
     * Found damaged, and gone since, with no file of its records left and no
     * note that there was a database, as when the storage had no room for
     * it: the app starts empty. The mark of the damage goes, as it would
     * call the new one damaged at the start after that.
     */
    @Test
    fun theMarkOfAFileThatIsGoneNeverCallsTheNewDatabaseDamaged() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        found()
        forgetDatabase(context, NAME)

        addTo(opened(file()))
        closeAll()

        val next = file()
        assertFalse(next.isDamaged.value)
        assertEquals(1, notesOf(opened(next)))
    }

    /** Found damaged, and empty since: **Try again** does not start with a new database, which only **Start empty** may. */
    @Test
    fun tryAgainNeverCallsAnEmptyFileFine() {
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        val file = found()
        path.writeBytes(ByteArray(0))
        val ahead = File("$path-wal").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        assertFalse(runBlocking { file.tryAgain() })

        assertTrue(file().isDamaged.value)
        assertEquals(3L, ahead.length())
    }

    @Test
    fun everyDamagedFileStaysUntilItIsDeleted() {
        for (time in listOf(PRESSED, PRESSED + 1)) {
            clock.nowMillis = time
            opened(file()).let(::addTo)
            closeAll()
            RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
            runBlocking { found().startEmpty() }
            file()
        }
        val file = file()
        assertEquals(listOf(PRESSED + 1, PRESSED), runBlocking { file.setAside() }.map { it.atMillis })

        assertTrue(runBlocking { file.delete(file.setAside().first()) })

        assertEquals(listOf(PRESSED), runBlocking { file.setAside() }.map { it.atMillis })
        assertFalse(File(aside, "${PRESSED + 1}").exists())
        assertTrue(File(aside, "$PRESSED/$NAME").exists())
    }

    @Test
    fun aFileMayBeAsideFromStartEmptyUntilNothingOfItIsLeft() {
        opened(file()).let(::addTo)
        closeAll()
        assertFalse("no folder yet", mayHaveSetAside(file()))
        RandomAccessFile(path, "rw").use { it.overwrite(at = 0, length = 100) }
        val file = found()
        assertTrue("the folder is not empty: it holds the mark", mayHaveSetAside(file))

        runBlocking { file.startEmpty() }
        assertTrue("it goes aside at the next start", mayHaveSetAside(file))

        val next = file()
        assertTrue(mayHaveSetAside(next))
        runBlocking { next.delete(next.setAside().single()) }
        assertFalse(mayHaveSetAside(next))
    }

    /** After **Try again** on a file that is fine, only an empty folder is left. */
    @Test
    fun noFileIsAsideOnceTheMarkIsGone() {
        aside.mkdirs()
        val mark = File(aside, "damaged").apply { createNewFile() }
        val file = file()
        assertTrue(mayHaveSetAside(file))
        assertTrue("asking deletes nothing", mark.exists())

        assertTrue(runBlocking { file.tryAgain() })

        assertFalse(mayHaveSetAside(file))
    }

    /** `File.listFiles` gives an empty list then. The app would delete the only keys of the files that were put aside. */
    @Test
    fun aFolderWhoseNamesCannotBeReadMayHoldAFile() = UnreadableFolder().use { unreadable ->
        unreadable.standInFor(aside)
        val file = file()

        assertTrue(mayHaveSetAside(file))
        assertFalse("the database is there, and opens", file.isDamaged.value)

        assertTrue(aside.delete())
        assertFalse("now it is certain", mayHaveSetAside(file))
    }

    /** Taken for a folder with no **Start empty** in it, the next start would put aside a file that is fine. */
    @Test
    fun tryAgainWaitsUntilItIsKnownWhetherStartEmptyIsWrittenDown() = UnreadableFolder().use { unreadable ->
        unreadable.standInFor(aside)
        val file = file()
        assertFalse(runBlocking { file.tryAgain() })

        assertTrue(aside.delete())
        assertTrue(runBlocking { file.tryAgain() })
    }

    /** Its last step may be missing. The app would make a new database, which that step then finds in its way for ever. */
    @Test
    fun noNewDatabaseStartsWhileTheNamesOfTheFolderCannotBeRead() = UnreadableFolder().use { unreadable ->
        forgetDatabase(context, NAME)
        unreadable.standInFor(aside)
        assertTrue(file().isDamaged.value)

        assertTrue(aside.delete())
        assertFalse(file().isDamaged.value)
    }

    @Test
    fun aFolderThatCannotBeListedMayHoldAFile() {
        // Android then gives no list, as for a file in the folder's place.
        checkNotNull(aside.parentFile).mkdirs()
        aside.writeBytes(ByteArray(1))
        val file = file()

        assertTrue(mayHaveSetAside(file))
        assertFalse("the database is there, and opens", file.isDamaged.value)

        assertTrue(aside.delete())
        assertFalse("now it is certain", mayHaveSetAside(file))
    }

    private fun mayHaveSetAside(file: DatabaseFile): Boolean = runBlocking { file.mayHaveSetAside() }

    private fun file() = DatabaseFile(context, NAME, listOf(STREAMS), clock)

    /** A file that a record names, of 1,000 bytes. */
    private fun aStream() {
        streams.mkdirs()
        File(streams, "a file").writeBytes(ByteArray(1000))
    }

    /** In the place of [folder], a link to itself: a look at it fails, and never says that it is not there, as when a read of the storage fails. */
    private fun cannotBeRead(folder: File) {
        checkNotNull(folder.parentFile).mkdirs()
        Files.createSymbolicLink(folder.toPath(), folder.toPath())
    }

    /** The damaged file, after a read that found the damage. */
    private fun found(): DatabaseFile {
        val file = file()
        assertThrows(SQLException::class.java) { runBlocking { opened(file).notes().all() } }
        closeAll()
        assertTrue(file.isDamaged.value)
        return file
    }

    private fun opened(file: DatabaseFile): SampleDatabase = systemSqliteDatabaseBuilder<SampleDatabase>(file).build().also { open += it }

    private fun notesOf(database: SampleDatabase): Int = runBlocking { database.notes().all().size }

    private fun addTo(database: SampleDatabase) = runBlocking {
        RecordWriter(database, database.notes(), clock, IdSource.RandomUuid).create { record, change -> SampleNote(record, change, "One more", false) }
    }

    /**
     * Every byte is as it was, but for two numbers in the header: SQLite
     * counts up there when an app opens the file, before a read can find
     * the damage.
     */
    private fun assertStays(before: ByteArray, now: File) = assertArrayEquals(before.withoutCounters(), now.readBytes().withoutCounters())

    /** The change counter, and the number that names the change counter of the last write (sqlite.org/fileformat.html). */
    private fun ByteArray.withoutCounters() = copyOf().also { bytes -> listOf(24, 92).forEach { bytes.fill(0, it, it + 4) } }

    private fun closeAll() {
        open.forEach { it.close() }
        open.clear()
    }

    private fun aPageInTheMiddle(file: RandomAccessFile) = file.overwrite(at = 12L * PAGE, length = PAGE)

    private fun RandomAccessFile.overwrite(at: Long, length: Int) {
        seek(at)
        write(ByteArray(length) { 7 })
    }

    private companion object {
        const val NAME = "damaged-test.db"
        const val STREAMS = "streams-test"
        const val NOTES = 400
        const val PAGE = 4096

        /** Longer than a page, so it takes one of its own. */
        val LONG = "long ".repeat(1000)

        /** 22 December 2026, 09:00 UTC. */
        const val PRESSED = 1_797_930_000_000L
    }
}
