package app.shkriuss.feature.shelf

import androidx.activity.ComponentActivity
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.ui.ShelfModels
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What Shelf gives the shared backup and restore of `core/backup`, through
 * [ShelfServices] and the ViewModels of its screens: its count, its wipe,
 * its sweep after a restore, and the move of its photo keys. What the
 * records and photos hold is in [ShelfBackupContentTest], and what the
 * shared steps do for every app is tested in `core/backup`.
 */
@RunWith(RobolectricTestRunner::class)
class ShelfBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** Where Shelf does its work. */
    private val work = HeldWork()
    private lateinit var phone: ShelfPhone
    private val services get() = phone.services
    private val database get() = phone.database
    private val repository get() = phone.repository
    private val crypto get() = phone.keys.crypto

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
    private lateinit var models: ShelfModels
    private val backup: BackupViewModel get() = models.backup
    private val step get() = backup.state.value.step

    private val document = TestDocuments.uri(NAME)

    @Before
    fun aPhoneWithAFilePicker() {
        pickerDocumentsIn(temporary.newFolder())
        phone = ShelfPhone(temporary.newFolder(), work = work)
        models = ShelfModels(activity.get(), services)
    }

    @After
    fun close() {
        TestDocuments.onOpen = {}
        activity.destroy()
        phone.close()
    }

    /** Waits until no dialog of a running step shows any more. */
    private fun ended(): BackupStep? = backup.state.await { it.step !is BackupStep.Working }.step

    /** The user closed the last dialog, and picked the place for a new backup. */
    private fun write(): BackupStep? {
        backup.close()
        backup.write(document)
        return ended()
    }

    /** The user closed the last dialog, and picked the file to restore. */
    private fun look(): BackupStep? {
        backup.close()
        backup.look(document)
        return ended()
    }

    /** **Restore** at the question. */
    private fun restore(): BackupStep? {
        backup.restore()
        return ended()
    }

    // A backup.

    @Test
    fun aBackupCountsTheItemsAndThePhotosAndHoldsWhatIsDeletedOnlyWiped() {
        phone.giveKeys()
        val room = phone.place("Storage room")
        phone.item(content(placeId = room), jpeg(), jpeg(200, 100))
        phone.item("Drill", jpeg())
        val gone = phone.item("Tent", jpeg())
        phone.delete(gone)

        assertEquals(NAME, services.backups.suggestedName())
        assertEquals("two items with three photos, and neither the place nor the deleted item", BackupStep.Written(count = 2, files = 3), write())

        assertEquals("the wipe came first", "", database.item(gone).name)
    }

    @Test
    fun aWipeThatTheStorageRefusesStopsTheBackupBeforeTheFileIsOpened() {
        phone.giveKeys()
        phone.delete(phone.item("Tent"))
        database.refuseWrites("item")
        val opened = CopyOnWriteArrayList<String>()
        TestDocuments.onOpen = { opened += it }

        assertEquals(BackupStep.NotWiped, write())
        assertEquals(emptyList<String>(), opened.toList())

        database.acceptWrites("item")
        assertEquals("the next one goes through", BackupStep.Written(count = 0), write())
    }

    /** Else the wipe would take what **Undo** offers back, or the backup would hold it. */
    @Test
    fun aDeletedItemWithItsUndoStillOpenStopsTheBackupAndKeepsItsContentAndItsPhoto() {
        phone.giveKeys()
        val id = phone.item("Tent", jpeg())
        val photo = phone.photosOf(id).single()
        val deleted = CompletableDeferred<Unit>()
        val shows = CompletableDeferred<Unit>()
        services.scope.launch {
            services.snackbars.offer(services.snackbars.leaveCount(), deleting = id) {
                repository.deleteItem(id)?.let(ShelfMessage::Deleted).also {
                    deleted.complete(Unit)
                    shows.await()
                }
            }
        }
        runBlocking { deleted.await() }

        backup.write(document)
        stays { step is BackupStep.Working }
        shows.complete(Unit)

        assertEquals(BackupStep.NotWiped, ended())
        assertEquals("Tent", database.item(id).name)
        services.snackbars.undo()
        eventually { phone.photosOf(id) == listOf(photo) }
        assertTrue(phone.store.isWhole(photo.id, photo.size))
    }

    // A restore.

    @Test
    fun aBackupOfAnotherPhoneIsAskedAboutAndThenEverythingOfItIsThere() {
        ShelfPhone(temporary.newFolder()).use { other ->
            other.giveKeys(phone.giveKeys())
            val chair = other.item(content(placeId = other.place("Storage room"), spot = "Box 3"), jpeg())
            other.item("Drill")
            other.clock.nowMillis = NOW + 30_000
            assertEquals(BackupStep.Written(count = 2, files = 1), runBlocking { other.services.backups.write(document) {} })
            phone.item("Tent")
            val before = phone.everything()

            val question = look() as BackupStep.Question
            assertEquals(LocalDateTime.of(2026, 12, 16, 13, 5, 30), question.madeAt)
            assertEquals(2L to 1L, question.count to question.backup.files)
            assertEquals("nothing is taken before the answer", before, phone.everything())

            assertEquals(BackupStep.Restored, restore())
            assertEquals("nothing lost, nothing twice", before + other.everything(), phone.everything())
            val photo = phone.photosOf(chair).single()
            assertArrayEquals(other.read(photo), phone.read(photo))
        }
    }

    /** What a restore changes shows at once, on the lists and in Settings. */
    @Test
    fun theListsShowWhatARestoreBroughtAtOnce() {
        phone.giveKeys()
        aBackupOf(BackupRecord("item", fieldsOf(CHAIR), ShelfBackupCodec.encode(chair()).content))
        models.items.state.await { it.loading == Loading.DONE && it.hasNoItems }
        look()

        assertEquals(BackupStep.Restored, restore())

        models.items.state.await { list -> list.rows.map { it.name } == listOf("Folding chair") }
    }

    @Test
    fun aRestoreWipesAtOnceWhatTheBackupHoldsDeletedWithItsContent() {
        phone.giveKeys()
        aBackupOf(ShelfBackupCodec.encode(chair(deleted = true)))
        look()

        assertEquals(BackupStep.Restored, restore())

        // Without another start: the sweep is part of the restore.
        assertEquals("", database.item(CHAIR).name)
    }

    /** The sweep takes its turn of the snackbar: what **Undo** still offers back stays. */
    @Test
    fun theSweepAfterARestoreLeavesTheRecordsOfAnOpenUndo() {
        phone.giveKeys()
        aBackupOf(ShelfBackupCodec.encode(chair(deleted = true)))
        look()
        val id = phone.item("Tent", jpeg())
        runBlocking {
            services.snackbars.offer(services.snackbars.leaveCount(), deleting = id) { repository.deleteItem(id)?.let(ShelfMessage::Deleted) }
        }

        assertEquals(BackupStep.Restored, restore())

        assertEquals("", database.item(CHAIR).name)
        assertEquals("Tent", database.item(id).name)
        services.snackbars.undo()
        eventually { phone.photosOf(id).size == 1 }
        assertTrue(phone.photosOf(id).all { phone.store.isWhole(it.id, it.size) })
    }

    @Test
    fun aSweepAfterARestoreThatTheStorageRefusesIsMendedAtTheNextStart() {
        phone.giveKeys()
        aBackupOf(ShelfBackupCodec.encode(chair(deleted = true)))
        // Only a change of a stored item is refused, so the restore goes through and its sweep does not.
        database.sql("CREATE TRIGGER no_update BEFORE UPDATE ON item BEGIN SELECT RAISE(ABORT, 'full'); END")
        look()

        assertEquals("the records are written by then", BackupStep.Restored, restore())
        assertEquals("Folding chair", database.item(CHAIR).name)

        database.sql("DROP TRIGGER no_update")
        services.start()
        eventually { database.item(CHAIR).name == "" }
    }

    /** As with a full storage. The items come before the photos, so what is written of them must go again. */
    @Test
    fun aRestoreThatTheStorageRefusesChangesNothing() {
        phone.giveKeys()
        val photo = PhotoEntity(fieldsOf(TestIdSource.idNumber(502)), 0, CHAIR, position = 0, size = 700, wrappedKey = WRAPPED_KEY)
        aBackupOf(ShelfBackupCodec.encode(chair()), ShelfBackupCodec.encode(photo))
        phone.item("Tent")
        val before = phone.everything()
        look()
        database.refuseWrites("photo")

        assertEquals(BackupStep.NoRoom, restore())
        assertEquals(before, phone.everything())

        database.acceptWrites("photo")
        look()
        assertEquals(BackupStep.Restored, restore())
        assertEquals(before + setOf(chair(), photo), phone.everything())
    }

    private fun chair(deleted: Boolean = false) = ItemEntity(fieldsOf(CHAIR, deleted = deleted), 0, "Folding chair", NO_PLACE, "", 1, "", 0)

    /** The document to restore holds [records], as another phone with the same recovery key could have written them. */
    private fun aBackupOf(vararg records: BackupRecord) {
        writeBackup(crypto, ShelfServices.APP_NAME, handMade(records.toList()), phone.clock, document)
    }

    @Test
    fun aStartEmptiesWhatAStoppedRestoreLeftAside() {
        val left = File(phone.stagingFolder, "half-a-backup")
        checkNotNull(left.parentFile).mkdirs()
        left.writeText("left when Shelf was stopped")

        services.start()

        eventually { !left.exists() }
    }

    // The way on once the recovery key is there.

    @Test
    fun theFilePickerOpensOnlyOnceThePhotosMadeBeforeTheRecoveryKeyAreMovedToIt() {
        phone.item("Tent", jpeg())
        phone.giveKeys()
        assertTrue("the move is pending", crypto.setup.fileKeyMoveIsPending())

        work.hold()
        backup.goOn(RecoveryKeyNeed.BACKUP)
        assertNull("the file picker waits", backup.state.value.open)
        work.release()

        assertEquals(BackupOpen.NewDocument(NAME), backup.state.await { it.open != null }.open)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
        backup.opened()
        assertEquals("and a backup can be made", BackupStep.Written(count = 1, files = 1), write())
    }

    private companion object {
        /** The name that Shelf suggests on the day of the tests. */
        const val NAME = "shelf-2026-12-16.shkbackup"

        /** The `id` of an item that another phone made. */
        val CHAIR = TestIdSource.idNumber(501)
    }
}
