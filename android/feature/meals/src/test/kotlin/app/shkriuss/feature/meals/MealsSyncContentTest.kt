package app.shkriuss.feature.meals

import android.graphics.Color
import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.StreamFinish
import app.shkriuss.core.sync.StreamListLayout
import app.shkriuss.core.sync.StreamWork
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
import app.shkriuss.feature.meals.data.PhotoTotals
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Meals' records and streams through sync (docs/apps/meals/spec.md,
 * "Sync", as Notes' notes and files): what goes out of one phone comes
 * into another as it was, through `core/sync-client`, deleted records only
 * once wiped, and a photo of a meal that another phone deleted goes with
 * the meal's time (ADR 0046). The Sync app and the server are left out: a
 * batch of one phone becomes the page of the other, byte for byte as the
 * server would hand it over, and a test moves a stream as the Sync app
 * would.
 */
@RunWith(RobolectricTestRunner::class)
class MealsSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val random = Random(13)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val phones = mutableListOf<MealsPhone>()

    @After
    fun closePhones() = phones.forEach { it.close() }

    private val recoveryKey: RecoveryKey by lazy {
        SoftwareKeysApp(temporary.newFolder(), MealsServices.APP_NAME).crypto.setup.createRecoveryKey()
    }

    /** One phone with Meals and sync, its keys from the test's one recovery key. */
    private inner class SyncPhone(val pokes: FakeSyncApp = FakeSyncApp(), gateOpen: Flow<Boolean> = flowOf(true)) {
        val meals = MealsPhone(temporary.newFolder(), syncApp = pokes, gateOpen = gateOpen).also { phones += it }
        val client get() = meals.services.syncClient
        val content get() = meals.services.syncContent
        val repository get() = meals.repository
        val call: CourierCall

        /** How far this phone has fetched: the number of the last record of the last page. */
        var cursor = 0L

        init {
            meals.giveKeys(recoveryKey)
            call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), meals.keys.crypto.records.keyIds().current)
        }

        /** Every meal and photo, deleted ones too, without change numbers: what every phone must end with. */
        fun records(): List<String> =
            meals.meals().map { "${it.record} ${it.kind} ${it.name} ${it.day} ${it.minuteOfDay} ${it.note} ${it.photoChanges}" }.sorted() +
                meals.photos().map { "${it.record} ${it.mealId} ${it.position} ${it.size} ${it.wrappedKey.toHex()}" }.sorted()

        /** The meal [id] as stored, deleted or not. */
        fun meal(id: String): MealEntity? = runBlocking { meals.database.meals().find(id) }

        /** The photo [id] as stored, deleted or not. */
        fun photo(id: String): PhotoEntity? = runBlocking { meals.database.photos().find(id) }

        /** Takes [batch] of another phone as the next page from the server. */
        suspend fun take(batch: ByteArray): ImportResult {
            val (page, through) = pageOf(batch, cursor)
            return client.import(call, page).also { if (it is ImportResult.Taken) cursor = through }
        }

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: MealEntity): SyncTake = takeOne(MealsBackupCodec.encode(row.copy(changeNumber = 0)))

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: PhotoEntity): SyncTake = takeOne(MealsBackupCodec.encode(row.copy(changeNumber = 0)))

        private suspend fun takeOne(entry: BackupRecord): SyncTake {
            val content = content
            val answer = meals.database.withWriteTransaction { content.take(checkNotNull(content.read(1, entry))) { _, _ -> 0 }.answer }
            content.afterPage()
            return answer
        }

        /** What this phone sends now. */
        suspend fun batch(): ByteArray {
            val batch = client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
            assertTrue("a batch, not $batch", batch is ExportResult.Batch)
            return (batch as ExportResult.Batch).bytes
        }

        /** True if this phone has nothing to send now. */
        suspend fun nothingToSend(): Boolean =
            client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288)) !is ExportResult.Batch

        /**
         * Sends the streams of [photoIds], as the Sync app does once every
         * chunk is on the server. An export first lists them: a photo's
         * record waits for its stream. No answer of the server comes in
         * these tests, so what was in a batch stays to send.
         */
        suspend fun sendStreams(vararg photoIds: String) {
            client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
            client.streams(call, ByteArrayOutputStream())
            photoIds.forEach { id -> client.streamSent(call, id, sha256(meals.store.stream(id)), fits = true) }
        }

        /** Fetches the stream of [photoId] from [from]'s stored bytes, as the Sync app does with the chunks of the server. */
        suspend fun fetchStream(photoId: String, from: SyncPhone): StreamFinish {
            client.streams(call, ByteArrayOutputStream())
            val out = checkNotNull(client.writeStream(call, photoId, 0)) { "the stream is wanted" }
            out.use { it.write(from.meals.store.stream(photoId).readBytes()) }
            return checkNotNull(client.finishStream(call, photoId)) { "every byte was written" }
        }
    }

    /** A phone with sync on, whose first comparison of everything is over, so what it writes now is ordinary. */
    private fun syncingPhone(): SyncPhone = SyncPhone().also {
        runBlocking {
            it.client.setOn(true)
            it.client.status(it.call)
        }
    }

    /**
     * The page the server gives for [batch] after [since]: the batch's
     * records numbered on from it, and its Through.
     */
    private fun pageOf(batch: ByteArray, since: Long): Pair<ByteArray, Long> {
        val records = ByteBuffer.wrap(batch, 50, 4).int
        val through = since + records
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4)
        head.put(0).put(epoch.toBytes()).putLong(since).putLong(through).put(0).putInt(records)
        out.write(head.array())
        var at = 54
        for (number in 1..records) {
            val length = ByteBuffer.wrap(batch, at + 16, 4).int
            out.write(batch, at, 16)
            out.write(ByteBuffer.allocate(8).putLong(since + number).array())
            out.write(batch, at + 16, 4 + length)
            at += 20 + length
        }
        return out.toByteArray() to through
    }

    private fun recordsIn(batch: ByteArray): Int = ByteBuffer.wrap(batch, 50, 4).int

    /** The record IDs of [batch], in their order. */
    private fun idsIn(batch: ByteArray): List<String> {
        var at = 54
        return List(recordsIn(batch)) {
            val id = ByteBuffer.wrap(batch, at, 16)
            at += 20 + ByteBuffer.wrap(batch, at + 16, 4).int
            java.util.UUID(id.long, id.long).toString()
        }
    }

    private fun sha256(file: File): ByteArray = file.inputStream().use { input -> MessageDigest.getInstance("SHA-256").digest(input.readBytes()) }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** A meal with one photo on [phone]: returns the meal's `id` and the photo. */
    private fun mealWithPhoto(phone: SyncPhone): Pair<String, PhotoEntity> {
        val id = phone.meals.meal("Khachapuri", jpeg())
        return id to phone.meals.photosOf(id).single()
    }

    /** Adds a new photo to the meal [id] on [phone], as a Save of the form does, and returns it. */
    private suspend fun addPhoto(phone: SyncPhone, id: String, bytes: ByteArray = jpeg(color = Color.BLUE)): PhotoEntity {
        val before = phone.meals.photosOf(id).map { it.record.id }.toSet()
        assertEquals(Saved.WRITTEN, phone.repository.saveMeal(id, MealChanges(newPhotos = listOf(phone.meals.newPhoto(bytes)))))
        return phone.meals.photosOf(id).single { it.record.id !in before }
    }

    @Test
    fun aMealAndItsPhotoComeToAnotherPhoneAndThePhotoWaitsForItsStreamOnTheServer() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)

        val first = phone.batch()
        assertEquals("the meal goes; the photo's record waits for its stream", 1, recordsIn(first))
        phone.sendStreams(photo.record.id)
        val second = phone.batch()
        assertEquals("the photo, and the meal again: no answer of the server came", 2, recordsIn(second))

        val tablet = syncingPhone()
        tablet.take(first)
        tablet.take(second)
        assertEquals(phone.records(), tablet.records())
        assertEquals("the record is there, its stream not yet", FileState.NOT_ON_PHONE, tablet.meals.stateOf(photo))
        val day = tablet.repository.day(DEC_16).first().getOrThrow().single()
        assertEquals("the day shows what came at once", id, day.meal.id)
        assertEquals(listOf(photo.record.id), day.photos.map { it.id })

        val movedIn = tablet.meals.services.reader.streamsMovedIn.value
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))
        assertEquals("an open form and the rows read the photo again", movedIn + 1, tablet.meals.services.reader.streamsMovedIn.value)
        assertEquals(FileState.READY, tablet.meals.stateOf(photo))
        assertArrayEquals(phone.meals.read(photo), tablet.meals.read(photo))
        assertEquals(listOf(photo.record.id), tablet.meals.photosOf(id).map { it.record.id })
        stays { tablet.pokes.pokes.get() == 0 }
    }

    @Test
    fun aDeletedMealGoesOnlyOnceWipedAndItsPhotoAndStreamGoOnTheOtherPhone() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        phone.sendStreams(photo.record.id)
        val tablet = syncingPhone()
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))

        phone.meals.clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteMeal(id))
        assertTrue("while its Undo is open, the deletion waits on this phone", phone.nothingToSend())
        phone.repository.wipe(undo)
        val deletion = phone.batch()
        assertEquals(2, recordsIn(deletion))

        tablet.take(deletion)
        assertEquals(phone.records(), tablet.records())
        assertTrue(MealRules.isWiped(checkNotNull(tablet.meal(id))))
        assertTrue(MealRules.isWiped(checkNotNull(tablet.photo(photo.record.id))))
        assertFalse("the stream goes from the other phone too", tablet.meals.store.has(photo.record.id))
    }

    @Test
    fun aPhotoThatIsNotOnThisPhoneAndThatUndoBroughtBackGivesWayToItsRemovalOnAnotherPhone() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        phone.sendStreams(photo.record.id)
        val tablet = syncingPhone()
        tablet.take(phone.batch())
        assertEquals("the tablet does not have the photo", FileState.NOT_ON_PHONE, tablet.meals.stateOf(photo))

        // The phone removes the photo in the form. Before that removal comes, the tablet deletes the meal and taps Undo:
        // its version of the photo is later, but the tablet has no bytes to send with it.
        phone.meals.clock.advanceBy(60_000)
        assertEquals(Saved.WRITTEN, phone.repository.saveMeal(id, MealChanges(removedPhotoIds = setOf(photo.record.id))))
        val removal = phone.batch()
        tablet.meals.clock.advanceBy(120_000)
        assertTrue(tablet.repository.undo(checkNotNull(tablet.repository.deleteMeal(id))))

        tablet.take(removal)
        val ofThePhoto = { records: List<String> -> records.filter { photo.record.id in it } }
        assertEquals("the removal wins on the tablet", ofThePhoto(phone.records()), ofThePhoto(tablet.records()))
        assertTrue(MealRules.isWiped(checkNotNull(tablet.photo(photo.record.id))))
    }

    /**
     * Removes [photo] of the meal [id] on [phone], and later the whole meal
     * on [tablet], which has not heard of that and where Undo brings it
     * back: so the tablet's version of the photo is the later. Returns the
     * removal that the phone sends.
     */
    private suspend fun removedOnThePhoneAndKeptOnTheTablet(phone: SyncPhone, tablet: SyncPhone, id: String, photo: PhotoEntity): ByteArray {
        phone.sendStreams(photo.record.id)
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))
        phone.meals.clock.advanceBy(60_000)
        assertEquals(Saved.WRITTEN, phone.repository.saveMeal(id, MealChanges(removedPhotoIds = setOf(photo.record.id))))
        tablet.meals.clock.advanceBy(120_000)
        assertTrue(tablet.repository.undo(checkNotNull(tablet.repository.deleteMeal(id))))
        return phone.batch()
    }

    /** A look at the storage can fail once. The removal would remove the bytes of a photo that is there. */
    @Test
    fun aPhotoWhoseStreamCannotBeLookedAtNowDoesNotGiveWayToAnOlderRemoval() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        val removal = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, id, photo)

        // Every look into the folder fails, and none says that the stream is not there.
        val folder = tablet.meals.store.folder
        val away = File(temporary.newFolder(), folder.name)
        assertTrue(folder.renameTo(away))
        Files.createSymbolicLink(folder.toPath(), folder.toPath())
        tablet.take(removal)
        assertTrue(folder.delete() && away.renameTo(folder))

        assertEquals("the tablet keeps the photo", listOf(photo.record.id), tablet.meals.photosOf(id).map { it.record.id })
        assertEquals(FileState.READY, tablet.meals.stateOf(photo))
    }

    /** A restore writes the records first, and then moves the streams in. */
    @Test
    fun aPhotoWhoseStreamARestoreMovesInNowDoesNotGiveWayToAnOlderRemoval() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        val removal = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, id, photo)
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), tablet.meals.services.backups.write(backup) {})

        // A new phone restores the tablet's backup. The removal comes once the records are written, before the streams move.
        val restored = syncingPhone()
        val backups = restored.meals.services.backups
        val question = backups.look(backup) {} as BackupStep.Question
        restored.repository.streams.lock()
        val restore = async(Dispatchers.Default) { backups.restore(backup, question) {} }
        val sync = try {
            eventually { restored.meals.photos().isNotEmpty() }
            async(Dispatchers.Default) { restored.take(removal) }.also {
                eventually { it.isCompleted || restored.meals.photosOf(id).isEmpty() }
            }
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            restored.repository.streams.unlock()
        }
        assertEquals(BackupStep.Restored, restore.await())
        sync.await()

        assertEquals("the new phone keeps the photo", listOf(photo.record.id), restored.meals.photosOf(id).map { it.record.id })
        assertEquals(FileState.READY, restored.meals.stateOf(photo))
        assertEquals("the restore has ended", emptySet<String>(), restored.meals.store.movingIn)
    }

    /** What sync knows of the damaged stream says nothing of the one that takes its place. */
    @Test
    fun aDamagedPhotoThatARestoreReplacesNowDoesNotGiveWayToAnOlderRemovalAndIsSentAgain() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        val removal = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, id, photo)
        val good = sha256(tablet.meals.store.stream(photo.record.id))
        val question = tablet.backedUpAndThenDamaged(backup, photo)
        // The Sync app finds it too.
        tablet.client.streamSent(tablet.call, photo.record.id, good, fits = false)

        tablet.repository.streams.lock()
        val restore = async(Dispatchers.Default) { tablet.meals.services.backups.restore(backup, question) {} }
        val sync = try {
            eventually { tablet.meals.store.movingIn.isNotEmpty() }
            async(Dispatchers.Default) { tablet.take(removal) }.also { eventually { it.isCompleted } }
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            tablet.repository.streams.unlock()
        }
        assertEquals(BackupStep.Restored, restore.await())
        sync.await()

        assertEquals("the tablet keeps the photo", listOf(photo.record.id), tablet.meals.photosOf(id).map { it.record.id })
        assertEquals(FileState.READY, tablet.meals.stateOf(photo))
        assertEquals("its good stream goes to the server", listOf(photo.record.id to StreamWork.SEND), tablet.streamWork())
    }

    /** The Sync app found that a damaged stream does not fit its hash, so it waits. A restore brings one that fits. */
    @Test
    fun aDamagedPhotoThatARestoreReplacedIsSentWithoutAFetch() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        val good = sha256(phone.meals.store.stream(photo.record.id))
        phone.sendStreams(photo.record.id)
        val question = phone.backedUpAndThenDamaged(backup, photo)
        phone.client.streamSent(phone.call, photo.record.id, good, fits = false)
        assertEquals(emptyList<Pair<String, StreamWork>>(), phone.streamWork())

        assertEquals(BackupStep.Restored, phone.meals.services.backups.restore(backup, question) {})

        assertEquals(listOf(photo.record.id to StreamWork.SEND), phone.streamWork())
    }

    /** After a comparison starts, a stream counts as on the server only once the server says so, also while a restore replaces it. */
    @Test
    fun aDamagedPhotoWhoseRecordComesWhileARestoreReplacesItIsStillSentToAServerWithoutIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        phone.sendStreams(photo.record.id)
        val page = phone.batch()
        tablet.take(page)
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))
        val question = tablet.backedUpAndThenDamaged(backup, photo)
        tablet.client.compare(tablet.call)
        tablet.cursor = 0

        tablet.repository.streams.lock()
        val restore = async(Dispatchers.Default) { tablet.meals.services.backups.restore(backup, question) {} }
        try {
            eventually { tablet.meals.store.movingIn.isNotEmpty() }
            tablet.take(page)
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            tablet.repository.streams.unlock()
        }

        assertEquals(BackupStep.Restored, restore.await())
        assertEquals(listOf(photo.record.id to StreamWork.SEND), tablet.streamWork())
    }

    /** The stream of [photo] here gets another byte, as a fault of the storage changes one. Returns the bytes from before. */
    private fun SyncPhone.damage(photo: PhotoEntity): ByteArray {
        val stream = meals.store.stream(photo.record.id)
        val good = stream.readBytes()
        stream.writeBytes(good.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        return good
    }

    /** Two phones were restored from one backup, and the storage of one damaged the photo before it synced first. */
    @Test
    fun aGoodPhotoStaysWhenTheDamagedOneOfAnotherPhoneComesAndGoesOnceMealsReadIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), phone.meals.services.backups.write(backup) {})
        val gate = MutableStateFlow(false)
        val pokes = FakeSyncApp()
        val tablet = SyncPhone(pokes, gate)
        gate.value = true
        val backups = tablet.meals.services.backups
        assertEquals(BackupStep.Restored, backups.restore(backup, backups.look(backup) {} as BackupStep.Question) {})
        gate.value = false
        tablet.client.setOn(true)
        tablet.client.status(tablet.call)

        val good = phone.damage(photo)
        phone.sendStreams(photo.record.id)
        tablet.take(phone.batch())
        tablet.meals.services.start()
        val before = pokes.pokes.get()

        assertEquals("while Meals is locked, nothing is fetched or sent", emptyList<Pair<String, StreamWork>>(), tablet.streamWork())
        assertArrayEquals(good, tablet.meals.store.stream(photo.record.id).readBytes())
        assertEquals("nor was sync poked", before, pokes.pokes.get())

        gate.value = true
        eventually { runBlocking { tablet.streamWork() } == listOf(photo.record.id to StreamWork.SEND) }
        eventually { pokes.pokes.get() > before }
        assertArrayEquals("the good one stays", good, tablet.meals.store.stream(photo.record.id).readBytes())
        assertEquals(FileState.READY, tablet.meals.stateOf(photo))
        assertTrue("and opens", runCatching { tablet.meals.read(photo) }.isSuccess)
    }

    @Test
    fun aDamagedPhotoIsReplacedOnlyOnceMealsFoundItDamagedItself() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        phone.sendStreams(photo.record.id)
        val gate = MutableStateFlow(false)
        val pokes = FakeSyncApp()
        val tablet = SyncPhone(pokes, gate)
        tablet.client.setOn(true)
        tablet.client.status(tablet.call)
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))
        val good = tablet.damage(photo)
        tablet.meals.services.start()
        // The Sync app finds it, before it sends the stream to a new server.
        tablet.client.streamSent(tablet.call, photo.record.id, sha256(phone.meals.store.stream(photo.record.id)), fits = false)
        val before = pokes.pokes.get()
        assertEquals("while Meals is locked, it waits", emptyList<Pair<String, StreamWork>>(), tablet.streamWork())

        gate.value = true
        eventually { runBlocking { tablet.streamWork() } == listOf(photo.record.id to StreamWork.FETCH) }
        eventually { pokes.pokes.get() > before }
        assertEquals(StreamFinish.STORED, tablet.fetchStream(photo.record.id, phone))
        assertArrayEquals(good, tablet.meals.store.stream(photo.record.id).readBytes())
        assertTrue(runCatching { tablet.meals.read(photo) }.isSuccess)
    }

    /** Sync knows only the hash of the damaged bytes, which went to the server as the photo. The restore tells sync which streams it brings. */
    @Test
    fun aPhotoThatWasDamagedBeforeItSyncedGoesAgainOnceARestoreMendedIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        val question = phone.backedUpAndThenDamaged(backup, photo)
        phone.sendStreams(photo.record.id)
        assertEquals("the damaged one is on the server", emptyList<Pair<String, StreamWork>>(), phone.streamWork())
        phone.meals.services.start()

        assertEquals(BackupStep.Restored, phone.meals.services.backups.restore(backup, question) {})

        eventually { runBlocking { phone.streamWork() } == listOf(photo.record.id to StreamWork.SEND) }
        assertTrue(runCatching { phone.meals.read(photo) }.isSuccess)
    }

    /**
     * The app stops once the restore has moved the stream in, or no more of sync's rows can be written then: nothing
     * after the restore's transaction counts. The app starts again, and the good one still goes.
     */
    @Test
    fun aPhotoThatARestoreMendedGoesAlsoWhenTheAppStoppedRightAfterIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("meals.shkbackup")
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        val question = phone.backedUpAndThenDamaged(backup, photo)
        phone.sendStreams(photo.record.id)
        phone.meals.database.useWriterConnection {
            it.executeSQL("CREATE TRIGGER stopped BEFORE UPDATE ON sync_stream WHEN OLD.doesNotFit <> 0 BEGIN SELECT RAISE(ABORT, 'stopped'); END")
        }

        assertEquals(BackupStep.Restored, phone.meals.services.backups.restore(backup, question) {})
        phone.meals.database.useWriterConnection { it.executeSQL("DROP TRIGGER stopped") }
        assertEquals("it waits for the app", emptyList<Pair<String, StreamWork>>(), phone.streamWork())
        phone.meals.services.start()

        eventually { runBlocking { phone.streamWork() } == listOf(photo.record.id to StreamWork.SEND) }
        assertTrue(runCatching { phone.meals.read(photo) }.isSuccess)
    }

    /** Another stream can come between the end of a fetch and its move, as from a restore. */
    @Test
    fun aFetchedStreamReplacesOneOfTheRightLengthOnlyIfItIsStillTheDamagedOne() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        val content = phone.meals.services.syncContent
        val stream = phone.meals.store.stream(photo.record.id)
        val good = phone.damage(photo)
        val damaged = stream.readBytes()
        val fetched = { temporary.newFile().apply { writeBytes(good) } }

        assertFalse(content.files.moveStreamIn(photo.record.id, fetched()))
        assertFalse(content.files.replaceStream(photo.record.id, fetched()) { false })
        assertArrayEquals("it stays", damaged, stream.readBytes())

        assertTrue(content.files.replaceStream(photo.record.id, fetched()) { true })
        assertArrayEquals(good, stream.readBytes())
        assertTrue(stream.delete())
        assertTrue("one that is missing needs no yes", content.files.replaceStream(photo.record.id, fetched()) { false })
        assertArrayEquals(good, stream.readBytes())
    }

    /** What sync has to do with each stream on this phone, by its photo's `id`. */
    private suspend fun SyncPhone.streamWork(): List<Pair<String, StreamWork>> {
        val list = ByteArrayOutputStream().also { client.streams(call, it) }.toByteArray()
        return StreamListLayout.read(list).orEmpty().map { it.fileId to it.work }
    }

    /** Writes [backup], then damages the stream of [photo], with its length kept, so that a read finds it. Returns the question before a restore. */
    private suspend fun SyncPhone.backedUpAndThenDamaged(backup: Uri, photo: PhotoEntity): BackupStep.Question {
        val backups = meals.services.backups
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backups.write(backup) {})
        val stream = meals.store.stream(photo.record.id)
        stream.writeBytes(stream.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertTrue(runCatching { meals.read(photo) }.isFailure)
        return backups.look(backup) {} as BackupStep.Question
    }

    @Test
    fun aPhotoAddedElsewhereToAMealDeletedHereGoesWithTheMealsTimeOnBothPhones() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.meals.meal("Khachapuri")
        val tablet = syncingPhone()
        tablet.take(phone.batch())

        // The tablet adds a photo, and does not send it before the phone deletes the meal.
        tablet.meals.clock.advanceBy(60_000)
        val added = addPhoto(tablet, id)
        phone.meals.clock.advanceBy(120_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        val deletedAt = checkNotNull(phone.meal(id)).record.updatedAt
        assertTrue(added.record.updatedAt < deletedAt)

        tablet.sendStreams(added.record.id)
        phone.take(tablet.batch())
        val there = checkNotNull(phone.photo(added.record.id))
        assertEquals("the phone writes it with the meal's time, not now", RecordFields(added.record.id, added.record.createdAt, deletedAt, deletedAt), there.record)
        assertTrue(MealRules.isWiped(there))

        tablet.take(phone.batch())
        assertEquals(phone.records(), tablet.records())
        assertFalse("its stream goes from the tablet", tablet.meals.store.has(added.record.id))
    }

    @Test
    fun aPhotoAddedElsewhereAfterTheDeletionBringsTheMealBackAndStays() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.meals.meal("Khachapuri")
        val tablet = syncingPhone()
        tablet.take(phone.batch())

        phone.meals.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        // The tablet, which has not seen the deletion, adds a photo later.
        tablet.meals.clock.advanceBy(120_000)
        val added = addPhoto(tablet, id)

        tablet.sendStreams(added.record.id)
        phone.take(tablet.batch())
        assertNull("the later version of the meal wins: it is back", checkNotNull(phone.meal(id)).record.deletedAt)
        assertEquals(listOf(added.record.id), phone.meals.photosOf(id).map { it.record.id })
    }

    @Test
    fun aPhotoWithTheMealsTimeOrALaterOneIsLeftAsItIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(tablet)
        phone.takeOne(checkNotNull(tablet.meal(id)))
        phone.meals.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        val deletedAt = checkNotNull(phone.meal(id)).record.updatedAt

        assertEquals(SyncTake.TAKEN, phone.takeOne(photo.copy(record = photo.record.copy(updatedAt = deletedAt))))
        assertNull(checkNotNull(phone.photo(photo.record.id)).record.deletedAt)

        assertEquals(SyncTake.TAKEN, phone.takeOne(photo.copy(record = photo.record.copy(updatedAt = deletedAt + 1))))
        assertNull(checkNotNull(phone.photo(photo.record.id)).record.deletedAt)

        // The sweep leaves them alone too.
        phone.repository.sweep(phone.meals.services.snackbars)
        assertNull(checkNotNull(phone.photo(photo.record.id)).record.deletedAt)
    }

    @Test
    fun aPhotoThatCameWhileTheUndoOfItsMealIsOpenGoesWhenTheUndoEnds() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.meals.meal("Khachapuri")
        phone.takeOne(checkNotNull(tablet.meal(id)))
        val photo = addPhoto(tablet, id)
        phone.meals.clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteMeal(id))

        phone.takeOne(photo)
        assertNull("the meal is not wiped yet: its Undo can still bring it back", phone.photo(photo.record.id)?.record?.deletedAt)

        phone.repository.wipe(undo)
        val deletedAt = checkNotNull(phone.meal(id)).record.updatedAt
        val there = checkNotNull(phone.photo(photo.record.id))
        assertEquals(deletedAt, there.record.updatedAt)
        assertEquals(deletedAt, there.record.deletedAt)
        assertTrue(MealRules.isWiped(there))
    }

    @Test
    fun aPhotoWhoseMealHasNotComeShowsNowhereAndIsLeftOutOfABackupUntilItComes() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(tablet)
        phone.takeOne(photo)
        // Its stream, as the Sync app would have fetched it.
        tablet.meals.store.stream(photo.record.id).copyTo(phone.meals.store.stream(photo.record.id).apply { parentFile?.mkdirs() })

        assertEquals(emptyList<String>(), listed(phone).first)
        assertEquals(emptyList<String>(), listed(phone).second)
        assertEquals("Settings and the limit of 2 GB do not count it", PhotoTotals(0, 0), phone.repository.totals().first().getOrThrow())
        assertEquals(0L, phone.repository.shownBytes())
        assertEquals(emptyList<DaySummary>(), phone.repository.history().first().getOrThrow())

        phone.takeOne(checkNotNull(tablet.meal(id)))
        assertEquals(listOf(id, photo.record.id), listed(phone).first)
        assertEquals(listOf(photo.record.id), listed(phone).second)
        assertEquals(listOf(photo.record.id), phone.meals.photosOf(id).map { it.record.id })
        assertEquals(PhotoTotals(1, photo.size), phone.repository.totals().first().getOrThrow())
        assertEquals(photo.size, phone.repository.shownBytes())
        assertEquals(FileState.READY, phone.meals.stateOf(photo))
    }

    @Test
    fun aStreamIsMovedInOnlyForAPhotoThatIsNotDeletedAndGoesOnlyForOneThatIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        val content = phone.content
        val bytes = phone.meals.store.stream(photo.record.id).readBytes()

        content.files.removeStream(photo.record.id)
        assertTrue("a photo that is not deleted keeps its stream", phone.meals.store.has(photo.record.id))

        val undo = checkNotNull(phone.repository.deleteMeal(id))
        val fetched = temporary.newFile().apply { writeBytes(bytes) }
        phone.meals.store.remove(photo.record.id)
        assertFalse(content.files.moveStreamIn(photo.record.id, fetched))
        assertFalse("a deleted photo takes no stream", phone.meals.store.has(photo.record.id))
        assertFalse(fetched.exists())

        phone.repository.undo(undo)
        val again = temporary.newFile().apply { writeBytes(bytes) }
        assertTrue(content.files.moveStreamIn(photo.record.id, again))
        assertArrayEquals(bytes, phone.meals.store.stream(photo.record.id).readBytes())
        assertEquals(listOf(photo.record.id), phone.meals.photosOf(id).map { it.record.id })

        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        phone.meals.store.stream(photo.record.id).writeBytes(bytes)
        content.files.removeStream(photo.record.id)
        assertFalse("the stream of a deleted photo goes", phone.meals.store.has(photo.record.id))
    }

    @Test
    fun aPhotoThatAReadFoundDamagedIsReadyOnceSyncMovesItsWholeStreamIn() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, photo) = mealWithPhoto(phone)
        val whole = phone.meals.store.stream(photo.record.id).readBytes()
        RandomAccessFile(phone.meals.store.stream(photo.record.id), "rw").use { it.setLength(it.length() - 1) }
        // A row's image meets the damage, and the reader remembers it while Meals runs.
        assertNull(phone.meals.services.images.decode(photo.record.id, photo.size, 100))
        assertEquals(FileState.DAMAGED, phone.meals.stateOf(photo))

        assertTrue(phone.content.files.moveStreamIn(photo.record.id, temporary.newFile().apply { writeBytes(whole) }))

        assertEquals("the stream that came replaced the damaged one", FileState.READY, phone.meals.stateOf(photo))
    }

    @Test
    fun everyPhotoRecordWaitsWhileTheMoveOfTheFileKeysIsPendingAndTheEndOfTheMovePokes() = runBlocking<Unit> {
        // Photos made before the recovery key are sealed by the random key of this phone.
        val pokes = FakeSyncApp()
        val meals = MealsPhone(temporary.newFolder(), syncApp = pokes).also { phones += it }
        val id = meals.meal("Khachapuri", jpeg())
        val photo = meals.photosOf(id).single()
        meals.giveKeys(recoveryKey)
        val content = meals.services.syncContent
        val client = meals.services.syncClient
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), meals.keys.crypto.records.keyIds().current)
        client.setOn(true)
        client.status(call)
        // Meals held records when sync was turned on, so the first call started a comparison of everything. An empty
        // server's one page ends its fetch, and the records go in its batches.
        val emptyPage = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4).put(0).put(epoch.toBytes()).putLong(0).putLong(0).put(0).putInt(0).array()
        assertTrue(client.import(call, emptyPage) is ImportResult.Taken)
        val request = ExportRequest(comparison = true, mostRecords = 100, mostBytes = 524_288)
        client.export(call, request)
        client.streams(call, ByteArrayOutputStream())
        client.streamSent(call, photo.record.id, sha256(meals.store.stream(photo.record.id)), fits = true)
        assertTrue(content.files.fileKeysOnlyOnThisPhone())
        val waiting = client.export(call, request) as ExportResult.Batch
        assertEquals("the meal goes; the photo's record, whose stream is on the server, waits for the move", 1, recordsIn(waiting.bytes))
        val pokesBefore = pokes.pokes.get()

        assertTrue(meals.services.keyMove.run())

        assertFalse(content.files.fileKeysOnlyOnThisPhone())
        // Its key sealed again is a new change: it goes as an ordinary one.
        val ordinary = client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288)) as ExportResult.Batch
        assertEquals("now the photo goes", listOf(photo.record.id), idsIn(ordinary.bytes))
        eventually { pokes.pokes.get() == pokesBefore + 1 }
    }

    @Test
    fun aMoveOfTheFileKeysThatSyncAsksForPokesNothing() = runBlocking<Unit> {
        val pokes = FakeSyncApp()
        val meals = MealsPhone(temporary.newFolder(), syncApp = pokes).also { phones += it }
        meals.meal("Khachapuri", jpeg())
        meals.giveKeys(recoveryKey)
        meals.services.syncClient.setOn(true)
        eventually { pokes.pokes.get() == 0 }
        val before = pokes.pokes.get()

        meals.services.syncContent.files.sealFileKeysAgain()

        assertFalse(meals.services.syncContent.files.fileKeysOnlyOnThisPhone())
        stays { pokes.pokes.get() == before }
    }

    @Test
    fun everyWriteOfMealsOwnPokesTheSyncAppAndWhatSyncTakesDoesNot() = runBlocking<Unit> {
        val phone = syncingPhone()
        val pokes = phone.pokes.pokes
        val id = phone.meals.meal("Khachapuri", jpeg())
        eventually { pokes.get() == 1 }
        assertEquals(Saved.WRITTEN, phone.repository.saveMeal(id, MealChanges(name = "Lobio")))
        eventually { pokes.get() == 2 }
        assertEquals(Saved.NOTHING, phone.repository.saveMeal(id, MealChanges(name = "Lobio")))
        val undo = checkNotNull(phone.repository.deleteMeal(id))
        eventually { pokes.get() == 3 }
        assertTrue(phone.repository.undo(undo))
        eventually { pokes.get() == 4 }
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        eventually { pokes.get() == 6 }

        val tablet = syncingPhone()
        tablet.take(phone.batch())
        assertNotNull(tablet.meal(id))
        stays { tablet.pokes.pokes.get() == 0 }
    }

    @Test
    fun aDeletedMealThatLooksWipedWaitsWhileItsUndoIsOpenAndSoDoesAPhotoOfItThatCame() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        // A breakfast with no name and no note on the first day at midnight looks wiped once it is deleted.
        val id = tablet.repository.addMeal(NewMeal(MealKind.BREAKFAST, "", DayTime(MealDays.FIRST, 0), ""))
        phone.takeOne(checkNotNull(tablet.meal(id)))
        val photo = addPhoto(tablet, id)
        phone.meals.clock.advanceBy(60_000)
        val snackbars = phone.meals.services.snackbars
        val deleted = checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { phone.repository.deleteMeal(id)?.let(MealsMessage::MealDeleted) })
        assertTrue("it looks wiped", MealRules.isWiped(checkNotNull(phone.meal(id))))

        assertFalse("while its Undo is open, its deletion is not wiped yet: it waits", checkNotNull(phone.content.find(id)).wiped)
        phone.takeOne(photo)
        assertNull("its Undo may still bring the meal back", phone.photo(photo.record.id)?.record?.deletedAt)

        snackbars.gone(deleted)
        eventually { phone.photo(photo.record.id)?.record?.deletedAt != null }
        val deletedAt = checkNotNull(phone.meal(id)).record.updatedAt
        assertEquals(deletedAt, checkNotNull(phone.photo(photo.record.id)).record.deletedAt)
        eventually { runBlocking { phone.content.find(id) }?.wiped == true }
    }

    /**
     * Two phones can delete the same meal at the very same time, as when
     * both clocks are behind its last write. Then the deletion that is
     * wiped wins, also over one whose Undo is still open.
     */
    @Test
    fun aWipedDeletionThatComesWinsOverOneOfTheSameTimeWhoseUndoIsOpen() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.meals.meal("Khachapuri")
        phone.takeOne(checkNotNull(tablet.meal(id)))
        listOf(phone, tablet).forEach { it.meals.clock.advanceBy(-60_000) }
        val snackbars = phone.meals.services.snackbars
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { phone.repository.deleteMeal(id)?.let(MealsMessage::MealDeleted) })
        tablet.repository.wipe(checkNotNull(tablet.repository.deleteMeal(id)))
        assertEquals("the same time", checkNotNull(tablet.meal(id)).record, checkNotNull(phone.meal(id)).record)

        phone.take(tablet.batch())

        assertEquals(tablet.records(), phone.records())
        snackbars.undo()
        eventually { snackbars.current.value !is MealsMessage.MealDeleted }
        assertEquals("Undo brings nothing back", tablet.records(), phone.records())
    }

    @Test
    fun whileTheDeletionOfAMealIsWrittenOnlyItsOwnPhotoWaitsAndAPhotoOfAnotherWipedMealGoesAtOnce() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val lunch = tablet.meals.meal("Khachapuri")
        val breakfast = tablet.repository.addMeal(NewMeal(MealKind.BREAKFAST, "", DayTime(MealDays.FIRST, 0), ""))
        phone.takeOne(checkNotNull(tablet.meal(lunch)))
        phone.takeOne(checkNotNull(tablet.meal(breakfast)))
        val ofLunch = addPhoto(tablet, lunch)
        val ofBreakfast = addPhoto(tablet, breakfast)
        phone.meals.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(lunch)))
        val lunchDeletedAt = checkNotNull(phone.meal(lunch)).record.updatedAt
        val snackbars = phone.meals.services.snackbars

        checkNotNull(
            snackbars.offer(snackbars.leaveCount(), deleting = breakfast) {
                val deleted = phone.repository.deleteMeal(breakfast)?.let(MealsMessage::MealDeleted)
                // Its snackbar does not show yet: sync comes now.
                phone.takeOne(ofBreakfast)
                phone.takeOne(ofLunch)
                assertNull("the breakfast's Undo may still bring it back", phone.photo(ofBreakfast.record.id)?.record?.deletedAt)
                assertEquals(
                    "the lunch's Undo is over: its photo goes, though a turn runs",
                    lunchDeletedAt,
                    phone.photo(ofLunch.record.id)?.record?.deletedAt,
                )
                deleted
            },
        )
        assertTrue("then its snackbar keeps it", snackbars.undoMayBringBack(breakfast))
        assertFalse(snackbars.undoMayBringBack(lunch))
    }

    @Test
    fun aMealWhoseDeletionAnOfferWritesMayComeBackOnlyUntilTheOfferEnds() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.repository.addMeal(NewMeal(MealKind.BREAKFAST, "", DayTime(MealDays.FIRST, 0), ""))
        val snackbars = phone.meals.services.snackbars
        // The form's Delete passes the meal it deletes: while that is written, before its snackbar shows, it waits.
        snackbars.offer(snackbars.leaveCount(), deleting = id) {
            assertTrue(snackbars.undoMayBringBack(id))
            null
        }
        assertFalse("nothing was deleted: nothing waits", snackbars.undoMayBringBack(id))
    }

    @Test
    fun aPhotoThatComesOnceTheWipeOfItsMealIsWrittenGoesWhileTheWipeStillWaitsForTheStreams() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.meals.meal("Khachapuri")
        phone.takeOne(checkNotNull(tablet.meal(id)))
        val photo = addPhoto(tablet, id)
        phone.meals.clock.advanceBy(60_000)
        val snackbars = phone.meals.services.snackbars
        val deleted = checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { phone.repository.deleteMeal(id)?.let(MealsMessage::MealDeleted) })

        phone.repository.streams.lock()
        val take = try {
            snackbars.gone(deleted)
            // The wipe is written; its end still waits for the streams.
            eventually { phone.meal(id)?.let(MealRules::isWiped) == true }
            // The tidying after the page waits for the streams too.
            async(Dispatchers.Default) { phone.takeOne(photo) }.also {
                eventually { phone.photo(photo.record.id)?.record?.deletedAt != null }
            }
        } finally {
            phone.repository.streams.unlock()
        }
        assertEquals(SyncTake.TAKEN, take.await())

        val deletedAt = checkNotNull(phone.meal(id)).record.updatedAt
        val there = checkNotNull(phone.photo(photo.record.id))
        assertEquals("no Undo can bring the meal back: its photo goes with its time", deletedAt, there.record.deletedAt)
        assertEquals(deletedAt, there.record.updatedAt)
        assertTrue(MealRules.isWiped(there))
    }

    @Test
    fun aPhotosStreamIsWantedOnlyWhileItsMealIsHereAndNotDeleted() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(tablet)
        val phone = syncingPhone()
        val content = phone.content

        phone.takeOne(photo)
        assertFalse("its meal has not come: it shows nowhere, so it is not fetched", content.files.wantsStream(photo.record.id))
        phone.takeOne(checkNotNull(tablet.meal(id)))
        assertTrue(content.files.wantsStream(photo.record.id))
        phone.meals.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        assertFalse("its meal is deleted", content.files.wantsStream(photo.record.id))
        assertFalse("no such photo", content.files.wantsStream("6f0c2b8e-7a5d-4c3e-9b1a-2d4e6f8a0c1e"))
    }

    @Test
    fun photosAreFetchedOnlyWhileTheStreamsHereStayWithinTheRoomAndOneMoreOnceAnotherGoes() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val bytes = jpeg()
        val lunch = tablet.meals.meal("Khachapuri", bytes)
        val dinner = tablet.meals.meal("Lobio", bytes, bytes)
        val a = tablet.meals.photosOf(lunch).single()
        val (b, c) = tablet.meals.photosOf(dinner)
        tablet.sendStreams(a.record.id, b.record.id, c.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        // Room for two of the three, as 2 GB is for Meals.
        val room = MealsSyncFiles(phone.meals.database, phone.repository, { false }, {}, phone.meals.services.fetchFolder, mostStreamBytes = a.size * 5 / 2)

        assertTrue("nothing is here yet: each fits", listOf(a, b, c).all { room.wantsStream(it.record.id) })
        assertEquals(StreamFinish.STORED, phone.fetchStream(a.record.id, tablet))
        assertEquals(StreamFinish.STORED, phone.fetchStream(b.record.id, tablet))
        assertFalse("the third is past the room: it waits", room.wantsStream(c.record.id))

        phone.meals.clock.advanceBy(60_000)
        val deleted = checkNotNull(phone.repository.deleteMeal(lunch))
        assertFalse("a deleted photo keeps its stream while its Undo is open: it still counts", room.wantsStream(c.record.id))
        phone.repository.wipe(deleted)
        assertTrue("once its Undo ended and its stream went, it fits", room.wantsStream(c.record.id))
        assertTrue("the content of the app counts the same way", phone.content.files.wantsStream(c.record.id))
    }

    /** Sync fetches a photo again whose stream here has its length but not its bytes: the new stream takes the place of that one. */
    @Test
    fun aPhotoThatIsFetchedAgainTakesNoMoreRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val bytes = jpeg()
        val id = tablet.meals.meal("Khachapuri", bytes, bytes, bytes)
        val (a, b, c) = tablet.meals.photosOf(id)
        tablet.sendStreams(a.record.id, b.record.id, c.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        listOf(a, b).forEach { assertEquals(StreamFinish.STORED, phone.fetchStream(it.record.id, tablet)) }
        val fetchFolder = phone.meals.services.fetchFolder
        // Two photos are here, and there is room for no byte more.
        val room = MealsSyncFiles(
            phone.meals.database, phone.repository, { false }, {},
            mostStreamBytes = a.size + b.size, fetchFolder = fetchFolder,
        )

        assertTrue(room.wantsStream(a.record.id))
        assertFalse("a third is past the room", room.wantsStream(c.record.id))

        fetchFolder.mkdirs()
        fetchFolder.resolve(a.record.id).writeBytes(ByteArray(100))
        assertTrue("also while its fetch goes on", room.wantsStream(a.record.id))
        assertFalse(room.wantsStream(c.record.id))
    }

    @Test
    fun theNewPhotosOfAnOpenFormCountAgainstTheRoomUntilTheFormDropsThem() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val bytes = jpeg()
        val lunch = tablet.meals.meal("Khachapuri", bytes, bytes)
        val (a, b) = tablet.meals.photosOf(lunch)
        tablet.sendStreams(a.record.id, b.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        val room = MealsSyncFiles(phone.meals.database, phone.repository, { false }, {}, phone.meals.services.fetchFolder, mostStreamBytes = a.size * 5 / 2)

        // A form here holds a new photo: its stream is on the phone, its record not yet.
        val held = phone.meals.newPhoto(bytes)
        assertEquals(a.size, held.size)
        assertEquals(StreamFinish.STORED, phone.fetchStream(a.record.id, tablet))
        assertFalse("the new photo takes the room of the second", room.wantsStream(b.record.id))

        phone.repository.dropNewPhotos(listOf(held))
        assertTrue("once the form drops it, the second fits", room.wantsStream(b.record.id))
    }

    @Test
    fun streamsOfLivePhotosOfADeletedMealStillCountAgainstTheRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val lunch = tablet.meals.meal("Khachapuri")
        val before = checkNotNull(tablet.meal(lunch))
        tablet.meals.clock.advanceBy(60_000)
        val bytes = jpeg()
        val a = addPhoto(tablet, lunch, bytes)
        val b = addPhoto(tablet, lunch, bytes)
        val dinner = tablet.meals.meal("Lobio", bytes)
        val c = tablet.meals.photosOf(dinner).single()
        val phone = syncingPhone()
        val room = MealsSyncFiles(phone.meals.database, phone.repository, { false }, {}, phone.meals.services.fetchFolder, mostStreamBytes = a.size * 5 / 2)

        // As a server could hand them out: an old version of the lunch with its later photos, whose streams come.
        phone.takeOne(before)
        for (photo in listOf(a, b)) {
            phone.takeOne(photo)
            phone.meals.store.folder.mkdirs()
            tablet.meals.store.stream(photo.record.id).copyTo(phone.meals.store.stream(photo.record.id))
        }
        // Then a deletion of the lunch older than its photos: they stay live, show nowhere, and their streams stay.
        val deletedAt = before.record.updatedAt + 1
        phone.takeOne(MealRules.wiped(before).copy(record = before.record.copy(updatedAt = deletedAt, deletedAt = deletedAt)))
        assertNull(phone.photo(a.record.id)?.record?.deletedAt)
        phone.takeOne(checkNotNull(tablet.meal(dinner)))
        phone.takeOne(c)

        assertFalse("the streams that show nowhere still count: no room for a third", room.wantsStream(c.record.id))
    }

    @Test
    fun aFetchThatStopsCountsItsPhotosWholeSizeSoUnfinishedFetchesCannotPassTheRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val bytes = jpeg()
        val id = tablet.meals.meal("Khachapuri", bytes, bytes, bytes)
        val (a, b, c) = tablet.meals.photosOf(id)
        tablet.sendStreams(a.record.id, b.record.id, c.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        val room = MealsSyncFiles(
            phone.meals.database, phone.repository, { false }, {},
            mostStreamBytes = a.size * 5 / 2, fetchFolder = phone.meals.services.fetchFolder,
        )

        // As a server that never hands out the last bytes: two fetches stop part way.
        for (photo in listOf(a, b)) {
            phone.client.streams(phone.call, ByteArrayOutputStream())
            checkNotNull(phone.client.writeStream(phone.call, photo.record.id, 0)).use { it.write(ByteArray(100)) }
        }
        assertFalse("each stopped fetch counts its whole photo: no room for a third", room.wantsStream(c.record.id))
        assertTrue("a fetch goes on: it is not counted twice", room.wantsStream(a.record.id))
    }

    @Test
    fun theAppItselfCountsTheFetchesUnderWayAgainstItsTwoGigabytes() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val id = tablet.meals.meal("Khachapuri", jpeg())
        val photo = tablet.meals.photosOf(id).single()
        val phone = syncingPhone()
        phone.takeOne(checkNotNull(tablet.meal(id)))
        // Photos of 10 MB, the largest there are: 200 of them are 2 GB.
        val ids = List(201) { UUID.randomUUID().toString() }
        for (photoId in ids) phone.takeOne(photo.copy(record = photo.record.copy(id = photoId), size = MealLimits.MOST_PHOTO_BYTES))
        val fetchFolder = phone.meals.services.fetchFolder.apply { mkdirs() }
        for (photoId in ids.take(199)) File(fetchFolder, photoId).writeBytes(ByteArray(1))

        assertTrue("199 fetches have begun: the next photo still fits", phone.content.files.wantsStream(ids.last()))
        File(fetchFolder, ids[199]).writeBytes(ByteArray(1))
        assertFalse("200 have begun: no photo fits beside them", phone.content.files.wantsStream(ids.last()))
    }

    @Test
    fun photosListedTogetherAreCheckedAgainOneByOneAsTheSyncAppWritesThemSoTheListCannotPassTheRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val bytes = jpeg()
        val id = tablet.meals.meal("Khachapuri", bytes, bytes, bytes)
        val (a, b, c) = tablet.meals.photosOf(id)
        tablet.sendStreams(a.record.id, b.record.id, c.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        val fetchFolder = phone.meals.services.fetchFolder
        val room = MealsSyncFiles(
            phone.meals.database, phone.repository, { false }, {},
            mostStreamBytes = a.size * 5 / 2, fetchFolder = fetchFolder,
        )
        // The phone's engine, with room for two of the three photos.
        val content = MealsSyncContent(phone.meals.database, phone.repository, phone.meals.clock, TestIdSource(), room)
        val client = SyncClient(phone.meals.database, content, SyncKeys.ofSealer(phone.meals.keys.crypto.records), phone.meals.clock, fetchFolder)

        // Nothing is here yet, so each photo fits alone, and one list names all three, as from a server that hands out more than fits.
        assertTrue(listOf(a, b, c).all { room.wantsStream(it.record.id) })
        client.streams(phone.call, ByteArrayOutputStream())
        // The Sync app fetches the listed streams one after another.
        for (photo in listOf(a, b)) {
            checkNotNull(client.writeStream(phone.call, photo.record.id, 0)).use { it.write(tablet.meals.store.stream(photo.record.id).readBytes()) }
            assertEquals(StreamFinish.STORED, client.finishStream(phone.call, photo.record.id))
        }

        assertNull("the third is checked again before its first byte: no room", client.writeStream(phone.call, c.record.id, 0))
        assertFalse("nothing of it is written", fetchFolder.resolve(c.record.id).exists())
        assertFalse(phone.meals.store.has(c.record.id))
    }

    @Test
    fun theStartDropsTheBytesOfAFetchOfADeletedPhoto() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val (id, photo) = mealWithPhoto(tablet)
        tablet.sendStreams(photo.record.id)
        val phone = syncingPhone()
        phone.take(tablet.batch())
        phone.client.streams(phone.call, ByteArrayOutputStream())
        checkNotNull(phone.client.writeStream(phone.call, photo.record.id, 0)).use { it.write(ByteArray(100)) }
        assertTrue(File(phone.meals.services.fetchFolder, photo.record.id).exists())
        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        phone.client.setOn(false)

        phone.meals.services.start()

        eventually { !File(phone.meals.services.fetchFolder, photo.record.id).exists() }
    }

    @Test
    fun theChangesOfBothTablesComeLowestChangeNumberFirstAndEachRecordSaysWhatItIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, photo) = mealWithPhoto(phone)
        val content = phone.content

        val all = content.changesSince(0, 100)
        assertEquals(all.map { it.changeNumber }.sorted(), all.map { it.changeNumber })
        assertEquals(setOf(id, photo.record.id), all.map { it.id }.toSet())
        assertEquals(1, content.changesSince(0, 1).size)
        assertTrue(content.wipes)

        val meal = checkNotNull(content.find(id))
        assertFalse(meal.isFile)
        val found = checkNotNull(content.find(photo.record.id))
        assertTrue(found.isFile)
        assertEquals(StreamLength.of(photo.size), found.streamLength)
        assertEquals("the file key names the key that sync seals with", phone.call.serverKeyId, found.wrappedKeyId)
        assertTrue(content.files.hasStream(photo.record.id, StreamLength.of(photo.size)))
        assertFalse(content.files.hasStream(photo.record.id, StreamLength.of(photo.size) + 1))
        assertFalse("an ID that is not a version 4 UUID names no stream", content.files.hasStream("../shk-keys", 0))

        phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(id)))
        val wiped = checkNotNull(content.find(photo.record.id))
        assertTrue(wiped.wiped)
        assertNull(wiped.streamLength)
        assertNull(wiped.wrappedKeyId)
        assertTrue(checkNotNull(content.find(id)).wiped)
        assertNull(content.find("44444444-4444-4444-8444-000000000009"))
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() {
        val phone = syncingPhone()
        val fields = RecordFields("44444444-4444-4444-8444-000000000001", 100, 100, null)
        val meal = MealsBackupCodec.encode(MealEntity(fields, 0, kind = 1, name = "Khachapuri", day = 20_000, minuteOfDay = 785, note = "", photoChanges = 0))
        val content = phone.content
        assertEquals(fields.id, content.read(1, meal)?.id)
        assertNull("another data version", content.read(2, meal))
        assertNull("another type", content.read(1, BackupRecord("note", fields, meal.content)))
        assertNull("another length", content.read(1, BackupRecord(MealEntity.TABLE, fields, meal.content + 0)))
        assertNull("an ID that is not a version 4 UUID names no stream", content.read(1, BackupRecord(MealEntity.TABLE, fields.copy(id = "../keys"), meal.content)))
        assertNull("a time no record holds", content.read(1, BackupRecord(MealEntity.TABLE, fields.copy(updatedAt = -1), meal.content)))
        val kindOutside = meal.content.copyOf().also { it[0] = 4 }
        assertNull("a kind outside its limits", content.read(1, BackupRecord(MealEntity.TABLE, fields, kindOutside)))

        val photoFields = fields.copy(id = "44444444-4444-4444-8444-000000000002")
        val photo = PhotoEntity(photoFields, 0, fields.id, 0, 1_000, Phone.WRAPPED_KEY)
        assertNotNull("a photo whose meal is not here: only a backup must hold its meal", content.read(1, MealsBackupCodec.encode(photo)))
        assertNull("a size outside its limits", content.read(1, MealsBackupCodec.encode(photo.copy(size = MealLimits.MOST_PHOTO_BYTES + 1))))
        val wipedPhoto = MealRules.wiped(photo).copy(record = photoFields.copy(deletedAt = 100))
        assertNotNull("a deleted photo in its wiped form", content.read(1, MealsBackupCodec.encode(wipedPhoto)))
        assertNull("a photo in the wiped form that is not deleted", content.read(1, MealsBackupCodec.encode(wipedPhoto.copy(record = photoFields))))
    }

    /** What a backup of [phone] lists now: the `id`s of its records and of its streams. */
    private suspend fun listed(phone: SyncPhone): Pair<List<String>, List<String>> {
        val records = mutableListOf<String>()
        val streams = mutableListOf<String>()
        MealsBackupContent(phone.meals.database, phone.repository, phone.meals.clock, TestIdSource(), phone.meals.services.filesLook).list(
            object : BackupSink {
                override suspend fun record(record: BackupRecord) {
                    records += record.fields.id
                }

                override suspend fun file(id: String, length: Long, content: InputStream) {
                    streams += id
                }

                override fun filesLeftOut(count: Long) = Unit
            },
        )
        return records to streams
    }
}
