package app.shkriuss.core.data

import android.database.SQLException
import androidx.room3.RoomDatabase
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withReadTransaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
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
 * What an app that wipes needs of SQLite (docs/architecture/data.md, "What
 * an app that wipes needs"): with [SecureDelete] and a [checkpoint] no file
 * of the database holds what was wiped, and a checkpoint that cannot finish
 * is tried again. The files are real ones. The retries run on the thread of
 * the test, so a test sees at once what follows a try.
 */
@RunWith(RobolectricTestRunner::class)
class WriteAheadFileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val path: File = context.getDatabasePath(NAME)
    private val writeAhead = File("${path.path}-wal")
    private val open = mutableListOf<SampleDatabase>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** What each try answers, and the pause before each new one. */
    private val answers = ArrayDeque<() -> Boolean>()
    private val pauses = mutableListOf<Long>()

    @After
    fun removeAll() {
        scope.cancel()
        open.forEach(SampleDatabase::close)
        forgetDatabase(context, NAME)
    }

    // The files.

    @Test
    fun afterAWipeTheContentIsWrittenOverAndCut() = runBlocking {
        val database = opened(SecureDeleteOff, SecureDelete)
        val id = secretNote(database)
        assertTrue("The write went into the write-ahead file", holdsTheSecret(writeAhead))
        assertTrue(database.checkpoint())
        assertTrue("The checkpoint moved it into the database file", holdsTheSecret(path))

        wipe(database, id)
        cut(database)

        assertFalse(holdsTheSecret(path))
        assertEquals(0L, writeAhead.length())
        assertEquals("", database.notes().find(id)?.title)
    }

    /** Shows that the test above would notice a database without `secure_delete`. A file that is written anew holds nothing either way ([RewriteTest]). */
    @Test
    fun withoutSecureDeleteTheContentStaysInTheFile() = runBlocking {
        val database = opened(SecureDeleteOff)
        val id = secretNote(database)
        assertTrue(database.checkpoint())

        wipe(database, id)
        cut(database)

        assertTrue(holdsTheSecret(path))
    }

    @Test
    fun aReadThatStaysOpenKeepsTheCheckpointFromFinishing() = runBlocking {
        val database = opened(SecureDelete)
        val id = secretNote(database)

        val finished = database.withReadTransaction {
            assertEquals(SECRET, database.notes().find(id)?.title)
            runBlocking(Dispatchers.IO) { database.checkpoint() }
        }

        assertFalse(finished)
        assertTrue("The file is not cut", writeAhead.length() > 0)
        assertTrue("Once the read ended, it can finish", database.checkpoint())
        assertEquals(0L, writeAhead.length())
    }

    // The retries.

    @Test
    fun aCheckpointThatFinishesIsNotTriedAgain() = runBlocking {
        answers += { true }

        assertTrue(file().checkpointOrRetry())

        assertEquals(emptyList<Long>(), pauses)
    }

    @Test
    fun oneThatCannotFinishIsTriedAgainAfter1And5And30SecondsAndThenNoMore() = runBlocking {
        repeat(5) { answers += { false } }

        assertFalse(file().checkpointOrRetry())

        assertEquals(listOf(1_000L, 5_000L, 30_000L), pauses)
        assertEquals("One try and three more", 1, answers.size)
    }

    @Test
    fun theFirstTryThatFinishesIsTheLast() = runBlocking {
        answers += { false }
        answers += { false }
        answers += { true }

        assertFalse("It did not finish now", file().checkpointOrRetry())

        assertEquals(listOf(1_000L, 5_000L), pauses)
    }

    @Test
    fun oneThatTheDatabaseRefusesIsTriedAgainToo() = runBlocking {
        answers += { throw SQLException("The disk is full") }
        answers += { throw SQLException("The disk is full") }
        answers += { true }

        assertFalse(file().checkpointOrRetry())

        assertEquals(listOf(1_000L, 5_000L), pauses)
    }

    @Test
    fun theCallerDoesNotWaitForTheNextTry() = runBlocking {
        val pause = CompletableDeferred<Unit>()
        answers += { false }
        answers += { true }

        assertFalse(file(wait = { pause.await() }).checkpointOrRetry())
        assertEquals("The next try waits", 1, answers.size)

        pause.complete(Unit)
        assertEquals("Now it ran", 0, answers.size)
    }

    @Test
    fun withNowhereToTryAgainThereIsOneTry() = runBlocking {
        answers += { false }

        assertFalse(file(background = null).checkpointOrRetry())

        assertEquals(emptyList<Long>(), pauses)
        assertEquals(0, answers.size)
    }

    @Test
    fun aSingleTryIsNeverRepeated() = runBlocking {
        answers += { false }
        answers += { throw SQLException("The disk is full") }
        answers += { true }

        val file = file()

        assertEquals(listOf(false, false, true), List(3) { file.tryCheckpoint() })
        assertEquals(emptyList<Long>(), pauses)
    }

    /** Two that write the database file anew at once could each take the end of the other for its own. */
    @Test
    fun aSecondCheckpointWaitsForTheFirst() = runBlocking {
        val first = CompletableDeferred<Unit>()
        var running = 0
        val file = WriteAheadFile(
            scope,
            checkpoint = {
                assertEquals("One at a time", 1, ++running)
                first.await()
                running--
                true
            },
        )

        val both = List(2) { scope.async { file.tryCheckpoint() } }
        assertEquals(1, running)
        first.complete(Unit)

        assertEquals(listOf(true, true), both.awaitAll())
    }

    /** A fault of the app is no refusal of the database, and must not look like one. */
    @Test
    fun anotherFailureGoesToTheCaller() {
        answers += { error("A fault") }

        assertThrows(IllegalStateException::class.java) { runBlocking { file().checkpointOrRetry() } }

        assertEquals(emptyList<Long>(), pauses)
    }

    private fun file(background: CoroutineScope? = scope, wait: suspend (Long) -> Unit = { pauses += it }) =
        WriteAheadFile(background, checkpoint = { answers.removeFirst()() }, wait = wait)

    private fun opened(vararg callbacks: RoomDatabase.Callback): SampleDatabase =
        systemSqliteDatabaseBuilder<SampleDatabase>(DatabaseFile(context, NAME, folders = emptyList()))
            .apply { callbacks.forEach(::addCallback) }
            .build()
            .also(open::add)

    private suspend fun secretNote(database: SampleDatabase): String =
        writer(database).create { record, change -> SampleNote(record, change, SECRET, false) }.record.id

    private suspend fun wipe(database: SampleDatabase, id: String) {
        val writer = writer(database)
        writer.markDeleted(id)
        writer.wipe(id) { it.copy(title = "") }
    }

    /** Cuts the write-ahead file, and does not write the database file anew as [checkpoint] does. */
    private suspend fun cut(database: SampleDatabase) = database.useWriterConnection { it.executeSQL("PRAGMA wal_checkpoint(TRUNCATE)") }

    private fun writer(database: SampleDatabase) = RecordWriter(database, database.notes(), TestClock(), TestIdSource())

    /** Looks for one word of [SECRET]: a page of the database holds only a part of the text. */
    private fun holdsTheSecret(file: File): Boolean = file.readBytes().toString(Charsets.ISO_8859_1).contains(WORD)

    /** SQLite can be built with `secure_delete` on. Off first, so that only [SecureDelete] can turn it on. */
    private object SecureDeleteOff : RoomDatabase.Callback() {
        override suspend fun onOpen(connection: SQLiteConnection) {
            connection.execSQL("PRAGMA secure_delete = OFF")
        }
    }

    private companion object {
        const val NAME = "wiped.db"
        const val WORD = "passport"

        /** Longer than a page of the database, so that a wipe also frees whole pages. */
        val SECRET = "$WORD ".repeat(2_000)
    }
}
