package app.shkriuss.feature.repairs

import androidx.activity.ComponentActivity
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import app.shkriuss.feature.repairs.ui.RepairsModels
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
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
import org.robolectric.annotation.Config

/**
 * A backup and a restore as [RepairsServices] connects them: the wipe, the
 * photos and their keys, the reminders and the sweep, with real keys and a
 * document of a test's file picker. What the shared steps do for every app
 * is tested in `core/backup`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = PhoneTestApp::class)
class RepairsBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phones = mutableListOf<RepairsPhone>()
    private val phone = phone()

    private fun phone(): RepairsPhone = RepairsPhone(File(context.cacheDir, "phone-${phones.size}")).also { phones += it }

    /** Another phone of the user, with the same recovery key. */
    private fun otherPhone(): RepairsPhone = phone().also { it.giveKeys(recoveryKey) }

    private val recoveryKey = phone.giveKeys()
    private val database get() = phone.database
    private val repository get() = phone.repository
    private val document = TestDocuments.uri(NAME)

    @Before
    fun aFilePicker() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun close() {
        TestDocuments.onOpen = {}
        phones.forEach { it.close() }
    }

    /** What another writer made, such as another version of Repairs, with the keys of this phone. */
    private fun writtenElsewhere(content: OtherContent) = writeBackup(phone.crypto, RepairsServices.APP_NAME, content, phone.clock, document)

    private fun RepairsPhone.numbers() = runBlocking {
        database.entries().changedSince(-1, 1_000).map { it.changeNumber } + database.photos().changedSince(-1, 1_000).map { it.changeNumber }
    }

    // There and back.

    @Test
    fun everythingComesBackOnAnotherPhoneOnceAndEachPhotoByteForByte() {
        val car = phone.addThing("Car")
        val pictures = listOf(picture(1), picture(2, size = 1_500_000), picture(3))
        val service = phone.add(content(car, kind = EntryKind.SERVICE, cost = gel(18_000), note = "5W-30", next = NEXT_YEAR), *pictures.toTypedArray())
        phone.add(content(title = "Boiler"), picture(4))
        val other = otherPhone()

        assertEquals("repairs-2026-12-24.shkbackup", phone.services.backups.suggestedName())
        assertEquals("two entries, and not the thing", BackupStep.Written(count = 2, files = 4), phone.backUp(document))
        assertEquals(BackupStep.Restored, other.restore(document))

        assertEquals(database.everything(), other.database.everything())
        assertEquals(phone.records.entry(service), other.records.entry(service))
        assertEquals("every photo opens there", pictures.size, other.photosOf(service).size)
        pictures.zip(other.photosOf(service)).forEach { (picture, photo) -> assertArrayEquals(picture, other.read(photo)) }
        assertEquals("the same streams, and nothing else", phone.records.streams(), other.records.streams())

        val numbers = other.numbers()
        assertEquals("nothing twice", BackupStep.Restored, other.restore(document))
        assertEquals(database.everything(), other.database.everything())
        assertEquals("nothing was written", numbers, other.numbers())
    }

    @Test
    fun aRestoreKeepsWhatIsHereAndTheQuestionChangesNothing() {
        val other = otherPhone()
        other.add(content(title = "Boiler"), picture(1))
        other.clock.advanceBy(5_000)
        other.backUp(document)
        val mine = phone.add(content(title = "Oil change"), picture(2))
        val before = database.everything()

        val question = runBlocking { phone.services.backups.look(document) {} } as BackupStep.Question
        assertEquals(1L to 1L, question.count to question.backup.files)
        assertEquals("nothing is taken before the answer", before, database.everything())
        val restored = runBlocking { phone.services.backups.restore(document, question) {} }

        assertEquals(BackupStep.Restored, restored)
        assertEquals("nothing lost, nothing twice", before + other.database.everything(), database.everything())
        assertArrayEquals(picture(2), phone.read(phone.photosOf(mine).single()))
    }

    // Before a backup.

    @Test
    fun whatIsDeletedIsWipedFirstAndSoIsWhatTheCameraLeft() {
        val gone = phone.add(content(title = "Boiler", note = "Do not tell anybody"), picture(1))
        phone.add(content(title = "Oil change"), picture(2))
        val photo = phone.photosOf(gone).single()
        // Android stopped Repairs before the Undo ended.
        runBlocking { repository.deleteEntry(gone) }
        val capture = File(phone.phone.noBackupFilesDir, "camera/left.jpg").apply { check(checkNotNull(parentFile).mkdirs()) }
        capture.writeBytes(ByteArray(7))
        var wasThere = true
        TestDocuments.onOpen = { if (it == "wt") wasThere = capture.exists() || phone.stream(photo).exists() }

        assertEquals(BackupStep.Written(count = 1, files = 1), phone.backUp(document))

        assertFalse("both went before the document was opened", wasThere)
        val row = phone.records.entryRow(gone)
        assertEquals("the wipe came first", RepairsRules.wiped(row), row)
    }

    @Test
    fun aWipeThatTheStorageRefusesStopsTheBackupBeforeTheDocumentIsOpened() {
        val gone = phone.add(content(title = "Boiler"))
        runBlocking { repository.deleteEntry(gone) }
        phone.records.refuseWrites("entry")
        val opened = CopyOnWriteArrayList<String>()
        TestDocuments.onOpen = { opened += it }

        assertEquals(BackupStep.NotWiped, phone.backUp(document))
        assertEquals(emptyList<String>(), opened.toList())

        phone.records.acceptWrites("entry")
        assertEquals("the next one goes through", BackupStep.Written(count = 0), phone.backUp(document))
    }

    /** What stays may be the photo of a deleted entry, or a picture that the camera left. */
    @Test
    fun aFileThatCannotGoStopsTheBackupAndTheOthersGoAllTheSame() {
        phone.add(content(title = "Oil change"))
        val camera = File(phone.phone.noBackupFilesDir, "camera").apply { mkdirs() }
        val left = File(camera, "left.jpg").apply { writeBytes(ByteArray(7)) }
        // Nothing can be listed where the photos go, so nobody can tell what is left there.
        phone.store.folder.deleteRecursively()
        phone.store.folder.writeBytes(ByteArray(1))
        assertEquals(BackupStep.NotWiped, phone.backUp(document))
        assertFalse(left.exists())
        check(phone.store.folder.delete())

        // A folder that is not empty stands where a picture of the camera was.
        File(left, "stays").mkdirs()
        assertEquals(BackupStep.NotWiped, phone.backUp(document))
        assertFalse(TestDocuments.file(NAME).exists())
        left.deleteRecursively()
        assertEquals(BackupStep.Written(count = 1), phone.backUp(document))
    }

    /** Else the wipe would take what **Undo** offers back, or the backup would hold it. */
    @Test
    fun aDeletedEntryWithItsUndoStillOpenStopsTheBackupAndKeepsItsContentAndPhoto() {
        val id = phone.add(content(title = "Boiler"), picture(1))
        val snackbars = phone.services.snackbars
        val deleted = CompletableDeferred<Unit>()
        val shows = CompletableDeferred<Unit>()
        phone.services.scope.launch {
            snackbars.offer(snackbars.leaveCount(), deleting = id) {
                repository.deleteEntry(id)?.let(RepairsMessage::Deleted).also {
                    deleted.complete(Unit)
                    shows.await()
                }
            }
        }
        runBlocking { deleted.await() }

        val ending = CompletableFuture.supplyAsync { phone.backUp(document) }
        staysSo { !ending.isDone }
        shows.complete(Unit)

        assertEquals(BackupStep.NotWiped, ending.get(WAIT, TimeUnit.MILLISECONDS))
        assertEquals("Boiler", phone.records.entryRow(id).title)
        snackbars.undo()
        waitUntil { phone.records.entry(id)?.photos?.size == 1 }
        assertArrayEquals(picture(1), phone.read(phone.photosOf(id).single()))
    }

    @Test
    fun aNewPhotoOfAnOpenFormIsNotInTheBackupAndStays() {
        phone.add(content(title = "Oil change"), picture(1))
        val new = phone.newPhoto(picture(2))

        assertEquals(BackupStep.Written(count = 1, files = 1), phone.backUp(document))

        assertTrue(phone.store.isWhole(new.id, new.size))
    }

    // The keys of the photos.

    @Test
    fun thePhotoKeysFromBeforeTheRecoveryKeyMoveFirstSoAnotherPhoneOpensThem() {
        val first = phone()
        val id = first.add(content(title = "Oil change"), picture(1))
        val second = phone()
        second.giveKeys(first.giveKeys())
        assertTrue("the key of the photo is sealed by a key of the first phone only", first.crypto.setup.fileKeyMoveIsPending())

        assertEquals(BackupStep.Written(count = 1, files = 1), first.backUp(document))

        assertFalse("the move ended before the backup", first.crypto.setup.fileKeyMoveIsPending())
        assertEquals(BackupStep.Restored, second.restore(document))
        assertArrayEquals(picture(1), second.read(second.photosOf(id).single()))
    }

    @Test
    fun whileTheMoveCannotEndNoBackupIsMade() {
        val first = phone()
        first.add(content(title = "Oil change"), picture(1))
        first.giveKeys()
        // A photo of an open form has its key, and no record says so yet.
        val new = first.newPhoto(picture(2))

        assertEquals(BackupStep.FilesStillMoving, first.backUp(document))
        assertFalse(TestDocuments.file(NAME).exists())

        runBlocking { first.repository.files.drop(listOf(new)) }
        assertEquals(BackupStep.Written(count = 1, files = 1), first.backUp(document))
    }

    @Test
    fun theFilePickerOpensOnlyOnceThePhotoKeysHaveMoved() {
        val first = phone()
        first.add(content(title = "Oil change"), picture(1))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        try {
            val models = RepairsModels(activity.get(), first.services)
            first.giveKeys()
            assertTrue(first.crypto.setup.fileKeyMoveIsPending())

            models.backup.goOn(RecoveryKeyNeed.BACKUP)

            assertEquals(BackupOpen.NewDocument(NAME), models.backup.state.waitFor { it.open != null }.open)
            assertFalse(first.crypto.setup.fileKeyMoveIsPending())
            assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
        } finally {
            activity.destroy()
        }
    }

    // After the records of a restore.

    /**
     * No Repairs writes a deleted entry with its content into a backup. If
     * one comes all the same, nothing keeps it here, not even until the next
     * start. Here is no new start, so only what follows the restore can do it.
     */
    @Test
    fun aRestoreWipesAtOnceWhatTheBackupHoldsDeletedWithItsContent() {
        val thing = ThingEntity(fieldsOf(randomId()), 0, "Car").changed(deleted = true)
        val entry = EntryEntity(fieldsOf(randomId()), 0, OTHER, 0, "Boiler", 20_000, null, "", "Do not tell anybody", 0, null, null).changed(deleted = true)
        writtenElsewhere(OtherContent(1, listOf(thing, entry).map(RepairsBackupCodec::encode)))
        val stray = phone.store.stream(randomId()).apply {
            check(checkNotNull(parentFile).mkdirs())
            writeBytes(ByteArray(10))
        }

        assertEquals(BackupStep.Restored, phone.restore(document))

        assertEquals("", phone.records.thingRow(thing.record.id).name)
        assertEquals("" to "", phone.records.entryRow(entry.record.id).let { it.title to it.note })
        assertFalse("it is the whole sweep", stray.exists())
    }

    @Test
    fun aSweepThatIsRefusedLeavesTheRestoreAsItIsAndTheNextStartMendsIt() {
        val entry = EntryEntity(fieldsOf(randomId()), 0, OTHER, 0, "Boiler", 20_000, null, "", "", 0, null, null).changed(deleted = true)
        writtenElsewhere(OtherContent(1, listOf(RepairsBackupCodec.encode(entry))))
        // Only a change of a stored entry is refused, so the restore goes through and its sweep does not.
        phone.records.sql("CREATE TRIGGER no_update BEFORE UPDATE ON entry BEGIN SELECT RAISE(ABORT, 'full'); END")

        assertEquals("the records are written by then", BackupStep.Restored, phone.restore(document))
        assertEquals("Boiler", phone.records.entryRow(entry.record.id).title)

        phone.records.sql("DROP TRIGGER no_update")
        phone.services.start()
        waitUntil { phone.records.entryRow(entry.record.id).title.isEmpty() }
    }

    /** The alarm is there although the photos never come: Android can stop Repairs at any time from here on. */
    @Test
    fun aRestoredReminderHasItsAlarmBeforeThePhotosMoveIn() {
        val other = otherPhone()
        val id = other.add(content(next = NEXT_YEAR), picture(1))
        other.backUp(document)
        val device = NotifyTestDevice(context)
        phone.notify.start()
        assertEquals("the other phone's is gone", emptyList<Long>(), device.waitingAlarms())
        val nine = NEXT_YEAR.day.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        // The lock of the photos is held, so the restore waits before it moves the first one in.
        runBlocking { repository.files.removals.lock() }
        val ending = CompletableFuture.supplyAsync { phone.restore(document) }
        waitUntil { device.waitingAlarms() == listOf(nine) }
        assertEquals(FileState.NOT_ON_PHONE, phone.stateOf(phone.photosOf(id).single()))
        assertFalse(ending.isDone)

        // Repairs stops: what was put aside goes, and the photo with it.
        phone.aside.listFiles().orEmpty().forEach { it.deleteRecursively() }
        repository.files.removals.unlock()
        assertEquals(BackupStep.RestoredFilesLeft, ending.get(WAIT, TimeUnit.MILLISECONDS))
        assertEquals(other.database.everything(), database.everything())
        assertEquals("the same backup again brings it", BackupStep.Restored, phone.restore(document))
        assertArrayEquals(picture(1), phone.read(phone.photosOf(id).single()))
        assertEquals(listOf(nine), device.waitingAlarms())
    }

    // A restore that does not go through.

    /** As with a full storage. The things and the entries come first, so what is written of them must go again. */
    @Test
    fun aRestoreThatTheStorageRefusesChangesNothing() {
        val other = otherPhone()
        other.add(content(other.addThing("Car"), next = NEXT_YEAR), picture(1))
        other.backUp(document)
        phone.add(content(title = "Boiler"), picture(2))
        val before = database.everything() to phone.records.streams()
        val alarms = NotifyTestDevice(context)
        phone.notify.start()
        phone.records.refuseWrites("photo")

        assertEquals(BackupStep.NoRoom, phone.restore(document))
        assertEquals(before, database.everything() to phone.records.streams())
        assertEquals(emptyList<Long>(), alarms.waitingAlarms())

        phone.records.acceptWrites("photo")
        assertEquals(BackupStep.Restored, phone.restore(document))
        assertEquals(before.first + other.database.everything(), database.everything())
        assertEquals(1, alarms.waitingAlarms().size)
    }

    @Test
    fun aFileThatRepairsCannotReadIsRefusedBeforeTheQuestionAndChangesNothing() {
        phone.add(content(title = "Boiler"), picture(1))
        val before = database.everything()
        val thing = RepairsBackupCodec.encode(ThingEntity(fieldsOf(randomId()), 0, "Car"))

        listOf(
            OtherContent(dataVersion = 2, listOf(thing)) to BackupStep.Refused(BackupAnswer.NewerVersion),
            OtherContent(dataVersion = 1, listOf(thing, otherRecord("note"))) to BackupStep.Unreadable,
            OtherContent(dataVersion = 1, listOf(thing), files = listOf(randomId() to ByteArray(3))) to BackupStep.Unreadable,
        ).forEach { (content, answer) ->
            writtenElsewhere(content)
            assertEquals(answer, phone.restore(document))
            assertEquals(before, database.everything())
        }
    }

    @Test
    fun aStartEmptiesWhatAStoppedRestoreLeftAside() {
        val left = File(phone.aside, "half-a-backup")
        check(phone.aside.mkdirs())
        left.writeText("left when Repairs was stopped")

        phone.services.start()

        waitUntil { !left.exists() }
    }

    /** The photo goes with the time of its entry, as on every other phone (ADR 0046). */
    @Test
    fun aPhotoOfAnEntryThatWasDeletedLaterGoesAgainWithItsStream() {
        val other = otherPhone()
        val id = other.add(content(), picture(1))
        other.backUp(document)
        phone.restore(document)
        phone.clock.advanceBy(60_000)
        runBlocking { repository.wipe(checkNotNull(repository.deleteEntry(id))) }
        val gone = phone.records.entryRow(id).record
        // Before the delete, the other phone got one more photo, which this one never saw.
        other.clock.advanceBy(30_000)
        val late = other.newPhoto(picture(2))
        runBlocking { other.repository.changeEntry(id, EntryChanges(photos = PhotoChanges(new = listOf(late))), FreeTurns) }
        other.backUp(document)

        assertEquals(BackupStep.Restored, phone.restore(document))

        assertNull(phone.records.entry(id))
        val fields = phone.records.photoRow(late.id).record
        assertEquals(RecordFields(late.id, fields.createdAt, gone.updatedAt, gone.updatedAt), fields)
        assertEquals(emptySet<String>(), phone.records.streams())
    }

    private companion object {
        /** The name that Repairs suggests on the day of the tests. */
        const val NAME = "repairs-2026-12-24.shkbackup"
    }
}
