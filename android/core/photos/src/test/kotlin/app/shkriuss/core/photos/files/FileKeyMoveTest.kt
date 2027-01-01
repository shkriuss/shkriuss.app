package app.shkriuss.core.photos.files

import android.database.SQLException
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.testing.putDamagedAside
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    private val databaseFile by lazy { testDatabaseFile() }
    private val records by lazy { TestRecords(StreamStore(databaseFile)) }
    private val usable = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var openUndo: Set<String> = emptySet()
    private val ended = AtomicInteger()

    private val undoTurns = object : UndoTurns {
        override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(openUndo)
    }

    @After
    fun stop() = scope.cancel()

    /** Held while a file is being made. */
    private val fileKeys = Mutex()

    private fun move(mayUse: Flow<Boolean> = usable) =
        FileKeyMove(records, crypto, fileKeys, undoTurns, Dispatchers.IO, mayUse, scope, databaseFile) { ended.incrementAndGet() }

    /** Whether the app may use its file keys at each look: always but at the [no]th. [looks] counts the looks. */
    private fun noAt(no: Int) = flow { emit(looks.incrementAndGet() != no) }

    private val looks = AtomicInteger()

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
        assertFalse("No damaged database needs the old keys", File(folder, "shk-keys/file-key-kept").exists())
        // Once to seal them, and once more before the end. The last page of each is empty.
        assertEquals(List(2) { listOf("", ids[499], ids[999], ids[1_000]) }.flatten(), pages)
        assertEquals(1, ended.get())
    }

    /** An app may leave a row out of what its table gave for a page: the files after it are not forgotten. */
    @Test
    fun aShortPageIsNotTakenForTheLastOne() = runBlocking {
        val ids = saveFiles(1_100)
        getRecoveryKey()
        // A row whose content is wiped has no key, and takes a place in the page all the same.
        records.wiped += listOf(ids[3], ids[700], ids[1_050])

        assertTrue(move().run())

        assertEquals("Files whose key was forgotten", 0, (ids.toSet() - records.wiped - sealedAgain()).size)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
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
        // With no scope, nothing goes on after the run.
        scope.cancel()
        saveFiles(3)
        getRecoveryKey()
        // Yes to the start, to the first page and to the first key.
        var looks = 0
        val leaves = flow { emit(++looks <= 3) }

        assertFalse(move(leaves).run())

        assertEquals("No key is sealed again: the look never ended", emptySet<String>(), sealedAgain())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertTrue(records.flushes.isEmpty())
    }

    /** One look at the start. Then, twice, one before each page, also the empty last one, and one before each key, and in between two for each file. */
    @Test
    fun theAppIsAskedBeforeEachPageAndEachKey() = runBlocking {
        val ids = saveFiles(2)
        getRecoveryKey()

        assertTrue(move(noAt(0)).run())

        assertEquals(1 + 4 + 2 * 2 + 4, looks.get())
        assertEquals(ids.toSet(), sealedAgain())
    }

    /** Wherever it stops, a run does nothing more, also if the app could go on right after. */
    @Test
    fun aRunThatMayNotGoOnStopsThereAndKeepsTheOldKeys() = runBlocking {
        // With no scope, nothing goes on after the run.
        scope.cancel()
        saveFiles(2)
        getRecoveryKey()

        // The looks of [theAppIsAskedBeforeEachPageAndEachKey]: the seventh is in the turn of the first file.
        listOf(1 to 0, 2 to 0, 4 to 0, 5 to 0, 6 to 0, 7 to 0, 9 to 1).forEach { (no, sealed) ->
            looks.set(0)
            assertFalse("No at look $no", move(noAt(no)).run())
            assertEquals("No at look $no", no, looks.get())
            assertEquals("No at look $no", sealed, sealedAgain().size)
            assertTrue(crypto.setup.fileKeyMoveIsPending())
        }
        // One file is left: start, page, two keys, last page, two for the file, then the page of the second look.
        looks.set(0)
        assertFalse(move(noAt(8)).run())
        assertEquals("Both are sealed, but that was not seen", 2, sealedAgain().size)
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertTrue(records.flushes.isEmpty())
    }

    /** The key of a file that is being made may be wrapped already. */
    @Test
    fun theOldKeysStayWhileAFileIsBeingMade() = runBlocking {
        saveFiles(1)
        getRecoveryKey()
        fileKeys.lock()

        val run = async(Dispatchers.IO) { move().run() }
        withTimeout(10_000) { while (sealedAgain().isEmpty()) delay(10) }
        delay(100)
        assertTrue(run.isActive)
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        fileKeys.unlock()
        assertTrue(run.await())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aReadThatFailsKeepsTheOldKeysAndTheNextRunGoesOn() = runBlocking {
        saveFiles(1)
        getRecoveryKey()

        listOf(SQLException("The database is busy"), IOException("The storage failed")).forEach { failure ->
            records.beforePage = { throw failure }
            assertFalse(move().run())
            assertTrue(crypto.setup.fileKeyMoveIsPending())
            assertEquals(0, ended.get())
        }

        records.beforePage = {}
        assertTrue(move().run())
        assertEquals(1, ended.get())
    }

    /** A phone that is locked opens no key: the run ends, and says that the move is not done. */
    @Test
    fun aLockedPhoneKeepsTheOldKeys() = runBlocking {
        saveFiles(1)
        getRecoveryKey()
        crypto.onScreenOff()
        keys.phoneLocked = true

        assertFalse(move().run())
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        keys.phoneLocked = false
        assertTrue(move().run())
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

    /** They hold their keys themselves, sealed by the old one, and the app can make them again. */
    @Test
    fun everyThumbnailGoesBeforeTheOldKeysDo() = runBlocking {
        val (first, second) = saveFiles(2)
        val thumbnails = records.store.thumbnails
        listOf(first, second).forEach { id -> thumbnails.write(id, byteArrayOf(1), crypto.files) { true } }
        getRecoveryKey()
        records.canFlush = false

        assertFalse(move().run())
        assertEquals("They stay while the move is not at its end", setOf(first, second), thumbnails.folder.list()?.toSet())
        assertEquals(listOf<Byte>(1), thumbnails.read(first, crypto.files)?.toList())

        records.canFlush = true
        assertTrue(move().run())
        assertEquals(emptyList<String>(), thumbnails.folder.list()?.toList())
    }

    @Test
    fun aThumbnailThatCannotBeRemovedKeepsTheOldKeys() = runBlocking {
        val id = saveFiles(1).single()
        getRecoveryKey()
        val inTheWay = File(records.store.thumbnails.folder, "$id/inside").apply { mkdirs() }

        assertFalse(move().run())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertEquals(0, ended.get())

        inTheWay.delete()
        assertTrue(move().run())
        assertEquals(1, ended.get())
    }

    @Test
    fun aRunThatSyncAsksForPokesNothing() = runBlocking {
        saveFiles(1)
        getRecoveryKey()

        val move = move()
        assertTrue(move.run(poke = false))

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(0, ended.get())
        assertTrue("No move is pending any more", move.run())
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
