package app.shkriuss.core.data

import android.database.SQLException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The reads that every screen of a data app follows: a read that fails
 * gives its failure and is tried again until it works, and once Room
 * could not start to watch the tables, no read shows data that would
 * follow no write.
 */
@RunWith(RobolectricTestRunner::class)
class ReadFailuresTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
    private val writer = RecordWriter(database, database.notes(), TestClock(), TestIdSource())
    private val scope = CoroutineScope(Dispatchers.Default)
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    @After
    fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    private fun add(title: String) = runBlocking {
        writer.create { fields, number -> SampleNote(fields, number, title, pinned = false) }
    }

    /** The titles, read as the repository of an app reads for a screen. */
    private fun titles(): Flow<Result<List<String>>> =
        database.invalidationTracker.createFlow("sample_note")
            .readEach { database.notes().live().map { it.title } }
            .startedAgain(cannotWatch) { database.notes().find("none") }

    /** What a screen that follows [titles] shows: null until the first read. */
    private fun screen(): StateFlow<Result<List<String>>?> = titles().stateIn(scope, SharingStarted.Eagerly, null)

    private fun StateFlow<Result<List<String>>?>.await(condition: (Result<List<String>>) -> Boolean) = runBlocking {
        withTimeout(10_000) { first { it != null && condition(it) } }
    }

    @Test
    fun aReadThatFailedIsTriedAgainWithoutAWriteAndTheScreenThenFollowsWrites() {
        add("One")
        val screen = screen()
        screen.await { it.getOrNull() == listOf("One") }
        database.refuseReadsOfShown("sample_note")
        database.writeTo("sample_note")
        assertTrue(screen.await { it.isFailure }?.exceptionOrNull() is SQLException)

        database.acceptReadsOfShown("sample_note")

        screen.await { it.getOrNull() == listOf("One") }
        add("Two")
        screen.await { it.getOrNull() == listOf("One", "Two") }
    }

    @Test
    fun aScreenThatStartsWhileATableCannotBeReadShowsItsDataOnceItCan() {
        add("One")
        database.rename("sample_note RENAME TO sample_note_away")
        val screen = screen()
        screen.await { it.isFailure }

        database.rename("sample_note_away RENAME TO sample_note")

        screen.await { it.getOrNull() == listOf("One") }
        add("Two")
        screen.await { it.getOrNull() == listOf("One", "Two") }
    }

    @Test
    fun onceRoomCouldNotStartToWatchEveryScreenKeepsTheFailureAlsoALaterOne() {
        add("One")
        val first = database.whileRoomCannotStartToWatch { screen().also { screen -> screen.await { it.isFailure } } }
        val later = screen()

        later.await { it.isFailure }
        val worked = runBlocking {
            withTimeoutOrNull(TRY_AGAIN_MILLIS + 1_000) { titles().first { it.isSuccess } }
        }

        assertNull("No screen may show data that would follow no write", worked)
        assertTrue(first.value?.isFailure == true && later.value?.isFailure == true)
    }

    /** Only the database's own failures are tried again. Any other is a fault of the app, and hiding it would loop for ever. */
    @Test
    fun anyOtherFailureGoesOn() {
        assertThrows(IOException::class.java) {
            runBlocking { flowOf(Unit).readEach<Unit, Unit> { throw IOException() }.toList() }
        }
        assertThrows(IOException::class.java) {
            runBlocking { titles().startedAgain(cannotWatch) { throw IOException() }.toList() }
        }
    }

    @Test
    fun whatIgnoresAFailureGetsOnlyTheReadsThatWork() = runBlocking {
        val reads = flowOf(Result.success(1), Result.failure(SQLException()), Result.success(2))

        assertEquals(listOf(1, 2), reads.ignoreReadFailure().toList())
    }
}
