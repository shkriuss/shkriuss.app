package app.shkriuss.feature.shelf

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.sizeOf
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * What Shelf answers `core/photos` about its files, with photos that are
 * really made and really encrypted (docs/apps/shelf/spec.md, "Photos" and
 * "The recovery key and the file key"). `core/photos` itself is tested
 * with Meals.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoFilesTest {
    private val shelf = TestShelf()
    private val database = shelf.database
    private val repository = shelf.repository
    private val files = repository.files
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), ShelfServices.APP_NAME)
    private val crypto = keys.crypto
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isUsable = MutableStateFlow(true)
    private val fileKeys = Mutex()
    private var openUndo: Set<String> = emptySet()
    private val undoTurns = object : UndoTurns {
        override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(openUndo)
    }
    private val adds = PhotoAdds(files, crypto.files, isUsable, fileKeys, Dispatchers.IO, ShelfLimits.MOST_ALL_PHOTO_BYTES)
    private val reader = StreamReader(files, crypto, isUsable, Dispatchers.IO)
    private val keyMove = FileKeyMove(files, crypto, fileKeys, undoTurns, Dispatchers.IO, isUsable, scope, ShelfDatabase.file(context))

    @After
    fun close() {
        scope.end()
        shelf.close()
    }

    private fun make(source: PhotoSource): PhotoAdded = runBlocking { adds.make(source) { 0 } }

    private fun made(bytes: ByteArray = jpeg()): NewFile = (make(TestSource(bytes)) as PhotoAdded.Kept).photo

    /** A new item with one real photo. */
    private fun saved(bytes: ByteArray = jpeg()): Pair<String, NewFile> = made(bytes).let { shelf.add(photos = listOf(it)) to it }

    private fun read(id: String): ByteArray = runBlocking { reader.open(id).use { it.readBytes() } }

    private fun stateOf(photo: NewFile): FileState = runBlocking { reader.stateOf(photo.id, photo.size) }

    private fun getRecoveryKey() = crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())

    private fun moveKeys(): Boolean = runBlocking { keyMove.run() }

    @Test
    fun aPhotoIsMadeIntoItsEncryptedStreamAndReadsBackBeforeAndAfterTheSave() {
        val photo = made(jpeg(640, 480))
        assertTrue(shelf.store.isWhole(photo.id, photo.size))
        assertTrue(files.hasNewFiles())
        val jpeg = read(photo.id)
        assertEquals(photo.size, jpeg.size.toLong())
        assertEquals(640 to 480, sizeOf(jpeg))
        assertEquals(FileState.READY, stateOf(photo))

        shelf.add(photos = listOf(photo))
        assertFalse(files.hasNewFiles())
        val row = database.photo(photo.id)
        assertArrayEquals(photo.wrappedKey, row.wrappedKey)
        assertTrue("Another phone would take it", ShelfRules.mayBeTaken(row))
        assertArrayEquals(jpeg, read(photo.id))
        assertEquals(FileState.READY, stateOf(photo))
    }

    @Test
    fun whatIsNoPhotoLeavesNoFileAndNoReservedId() {
        assertEquals(PhotoProblem.CannotDecode, (make(TestSource("no photo".toByteArray())) as PhotoAdded.Refused).problem)
        assertFalse(files.hasNewFiles())
        assertTrue(shelf.streams().isEmpty())
    }

    @Test
    fun aDroppedPhotoHasNoStreamAndNoKey() = runBlocking {
        val kept = made()
        val dropped = made()
        files.drop(listOf(dropped))
        assertEquals(setOf(kept.id), shelf.streams())
        assertNull(files.wrappedKeyOf(dropped.id))
        assertArrayEquals(kept.wrappedKey, files.wrappedKeyOf(kept.id))
        assertTrue(files.hasNewFiles())
        files.drop(listOf(kept))
        assertFalse(files.hasNewFiles())
        files.drop(emptyList())
    }

    @Test
    fun aDeletedPhotoHasNoKeyAndAnUndoneOneHasItAgain() = runBlocking {
        val (item, photo) = saved()
        val undo = checkNotNull(repository.deleteItem(item))
        assertNull(files.wrappedKeyOf(photo.id))
        repository.undo(undo)
        assertArrayEquals(photo.wrappedKey, files.wrappedKeyOf(photo.id))
        assertNull(files.wrappedKeyOf(idNumber(999)))
        assertEquals(FileState.READY, stateOf(photo))
    }

    /** Of these, a backup reads and holds the streams. */
    @Test
    fun aBackupHasThePhotosOfStoredItemsThatAreNotDeleted() = runBlocking {
        val photos = List(2) { shelf.newPhoto(size = 3_000L + it) }
        shelf.add(photos = photos)
        val deleted = shelf.add(photos = listOf(shelf.newPhoto()))
        repository.deleteItem(deleted)
        shelf.newPhoto()
        val row = database.photo(photos[0].id)
        database.take(row.copy(record = row.record.copy(id = idNumber(500)), itemId = idNumber(501)))
        assertEquals(photos.map { it.id to it.size }, files.filesOfABackup().map { it.id to it.size })
    }

    @Test
    fun theMoveSealsEveryPhotoAgainAndChangesNoTime() {
        val (_, shown) = saved()
        val (item, deleted) = saved()
        runBlocking { repository.deleteItem(item) }
        val before = database.photos().all().associateBy { it.record.id }
        getRecoveryKey()
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        shelf.clock.advanceBy(60_000)
        assertTrue(moveKeys())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        val after = database.photos().all().associateBy { it.record.id }
        assertEquals("A deleted photo that is not wiped moves too", setOf(shown.id, deleted.id), after.keys)
        after.forEach { (id, row) ->
            assertEquals(before.getValue(id).record, row.record)
            assertEquals(before.getValue(id).itemId to before.getValue(id).size, row.itemId to row.size)
            assertTrue(crypto.files.isSealedByCurrentKey(row.wrappedKey))
        }
        assertEquals(FileState.READY, stateOf(shown))
    }

    @Test
    fun theMovePassesOverAWipedPhoto() {
        val (item, _) = saved()
        runBlocking { repository.wipe(checkNotNull(repository.deleteItem(item))) }
        getRecoveryKey()
        assertTrue(moveKeys())
        val wiped = database.photos().all().single()
        assertEquals(0, wiped.wrappedKey.size)
        // One that was wiped after the move read its key.
        runBlocking { files.sealAgain(wiped.record.id, mayGoOn = { true }, needsNewSeal = { true }, sealAgain = { _, _ -> error("It has no key") }) }
    }

    @Test
    fun theMoveWaitsForAPhotoOfAnOpenForm() {
        val photo = made()
        getRecoveryKey()
        assertFalse(moveKeys())
        assertTrue("Its key was wrapped by the old one", crypto.setup.fileKeyMoveIsPending())
        shelf.add(photos = listOf(photo))
        assertTrue(moveKeys())
        assertEquals(FileState.READY, stateOf(photo))
    }

    @Test
    fun theMoveLeavesThePhotosOfAnOpenUndo() = runBlocking {
        val (item, photo) = saved()
        val undo = checkNotNull(repository.deleteItem(item))
        openUndo = undo.ids
        getRecoveryKey()
        assertFalse(moveKeys())
        assertFalse(crypto.files.isSealedByCurrentKey(database.photo(photo.id).wrappedKey))
        repository.undo(undo)
        assertEquals("The Undo still works", 1, repository.findItem(item)?.photos?.size)
        openUndo = emptySet()
        assertTrue(moveKeys())
        assertEquals(FileState.READY, stateOf(photo))
    }

    @Test
    fun theOldKeysStayUntilTheWriteAheadFileIsCut() {
        val (_, photo) = saved()
        getRecoveryKey()
        shelf.isCut = false
        assertFalse(moveKeys())
        assertTrue("A loss of power could bring the old seal back", crypto.setup.fileKeyMoveIsPending())
        shelf.isCut = true
        assertTrue(moveKeys())
        assertEquals(FileState.READY, stateOf(photo))
    }

    @Test
    fun aMoveThatMayNotGoOnSealsNothing() = runBlocking {
        val (_, photo) = saved()
        getRecoveryKey()
        val seal: (String, ByteArray) -> ByteArray = { _, _ -> error("Not now") }
        assertFalse(files.sealAgain(photo.id, mayGoOn = { false }, needsNewSeal = { true }, sealAgain = seal))
        assertTrue("A key that needs no new seal stays", files.sealAgain(photo.id, mayGoOn = { true }, needsNewSeal = { false }, sealAgain = seal))
        assertArrayEquals(photo.wrappedKey, database.photo(photo.id).wrappedKey)
    }

    @Test
    fun theKeysComeInTheOrderOfTheirIds() = runBlocking {
        val ids = List(5) { saved().second.id }.sorted()
        assertEquals(ids.take(2), files.fileKeysAfter("", 2).map { it.id })
        assertEquals(ids.drop(3), files.fileKeysAfter(ids[2], 10).map { it.id })
    }
}
