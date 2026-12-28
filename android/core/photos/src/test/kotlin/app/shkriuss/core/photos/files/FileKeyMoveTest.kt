package app.shkriuss.core.photos.files

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.testing.putDamagedAside
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The move of the file keys to the recovery key, with real keys and with
 * records of an app in memory: which keys it reads, when it stops, and
 * when it deletes the old keys. The tests of Meals show it with its
 * database (`PhotoFilesTest`).
 */
@RunWith(RobolectricTestRunner::class)
class FileKeyMoveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val keys by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")) }
    private val crypto get() = keys.crypto
    private val records by lazy { TestRecords(StreamStore(File(folder, "files"))) }
    private val usable = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val databaseFile by lazy {
        DatabaseFile(ApplicationProvider.getApplicationContext<Application>(), "test.db", folders = listOf("files"))
    }
    private var openUndo: Set<String> = emptySet()
    private val ended = AtomicInteger()

    private val undoTurns = object : UndoTurns {
        override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(openUndo)
    }

    @After
    fun stop() = scope.cancel()

    private fun move(mayUse: Flow<Boolean> = usable) =
        FileKeyMove(records, crypto, Mutex(), undoTurns, Dispatchers.IO, mayUse, scope, databaseFile) { ended.incrementAndGet() }

    /** Records of [count] files, with keys from before the recovery key, in the order of their `id`s. */
    private fun saveFiles(count: Int): List<String> = List(count) {
        val id = records.reserveFileId()
        records.save(NewFile(id, 1, crypto.files.wrap(id, crypto.files.newFileKey())))
        id
    }

    private fun getRecoveryKey() = crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())

    private fun sealedAgain(): Set<String> = records.saved.filterValues { crypto.files.isSealedByCurrentKey(it) }.keys

    @Test
    fun everyKeyIsSealedAgainAPageAtATimeAndThenTheOldKeysGo() = runBlocking {
        val ids = saveFiles(1_001)
        getRecoveryKey()
        val pages = mutableListOf<String>()
        records.beforePage = { pages += it }
        records.atFlush = { crypto.setup.fileKeyMoveIsPending() && sealedAgain() == ids.toSet() }

        assertTrue(move().run())

        assertEquals(ids.toSet(), sealedAgain())
        assertEquals("The new seals are stored before the old keys go", listOf(true), records.flushes)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        // Once to seal them, and once more before the end.
        assertEquals(List(2) { listOf("", ids[499], ids[999]) }.flatten(), pages)
        assertEquals(1, ended.get())
    }

    /** A page that is exactly full is not the last one for certain. */
    @Test
    fun aFullPageIsFollowedByAnother() = runBlocking {
        val ids = saveFiles(500)
        getRecoveryKey()
        val pages = mutableListOf<String>()
        records.beforePage = { pages += it }

        assertTrue(move().run())

        assertEquals(List(2) { listOf("", ids[499]) }.flatten(), pages)
        assertEquals(ids.toSet(), sealedAgain())
    }

    @Test
    fun theFilesOfAnOpenUndoAreLeftAloneAndTheMoveWaitsForThem() = runBlocking {
        val (first, second) = saveFiles(2)
        getRecoveryKey()
        openUndo = setOf(first)

        assertFalse(move().run())
        assertEquals(setOf(second), sealedAgain())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertEquals("Nothing ended", 0, ended.get())

        openUndo = emptySet()
        assertTrue(move().run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }

    /** An app drops its file keys when it leaves the screen: a look at the next key would load them again. */
    @Test
    fun theLookForKeysStopsBeforeTheNextOneOnceTheAppMayNotUseThem() = runBlocking {
        saveFiles(3)
        getRecoveryKey()
        // Yes to the start, to the first page and to the first key. The move then waits, and does not go on by itself.
        var looks = 0
        val leaves = flow { emit(++looks <= 3) }

        assertFalse(move(leaves).run())

        assertEquals("No key is sealed again: the look never ended", emptySet<String>(), sealedAgain())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertTrue(records.flushes.isEmpty())
    }

    @Test
    fun aMoveThatStoppedGoesOnByItselfOnceTheAppIsBack() = runBlocking {
        saveFiles(2)
        getRecoveryKey()
        usable.value = false

        assertFalse(move().run())
        assertEquals(emptySet<String>(), sealedAgain())

        usable.value = true
        withTimeout(10_000) { while (ended.get() == 0) delay(10) }
        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun theOldKeysStayWhileANewFileHasNoRecord() = runBlocking {
        val written = NewFileWriter(records, crypto.files, usable, Mutex()).write { it.write(1) }
        val file = (written as FileWritten.Kept).file
        getRecoveryKey()

        assertFalse(move().run())
        assertTrue("Only the old key opens it", crypto.setup.fileKeyMoveIsPending())

        records.save(file)
        assertTrue(move().run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(1, StreamReader(records, crypto, usable, Dispatchers.IO).open(file.id).use { it.readBytes() }.size)
    }

    @Test
    fun theOldKeysStayWhileTheNewSealsAreNotStored() = runBlocking {
        saveFiles(1)
        getRecoveryKey()
        records.canFlush = false

        assertFalse(move().run())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertEquals(0, ended.get())
    }

    @Test
    fun aKeyThatCannotBeSealedAgainKeepsTheOldKeysAndTheOthersMove() = runBlocking {
        val (first, second) = saveFiles(2)
        records.saved[first] = records.saved.getValue(first).copyOf().also { it[60] = (it[60] + 1).toByte() }
        getRecoveryKey()

        assertFalse(move().run())

        assertEquals(setOf(second), sealedAgain())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aRunThatSyncAsksForPokesNothing() = runBlocking {
        saveFiles(1)
        getRecoveryKey()

        assertTrue(move().run(poke = false))

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(0, ended.get())
        assertTrue("No move is pending any more", move().run())
        assertEquals("Only a run that ended one pokes", 0, ended.get())
    }

    /** The rows of the damaged database hold keys that only the old keyset opens, and nothing can seal them again. */
    @Test
    fun theOldKeysAreKeptForADatabaseThatIsPutAside() = runBlocking {
        saveFiles(1)
        val kept = File(folder, "shk-keys/file-key-kept")
        putDamagedAside(databaseFile.context, databaseFile.name, atMillis = 1)
        getRecoveryKey()

        assertTrue(move().run())

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertTrue(kept.isFile)
    }
}
