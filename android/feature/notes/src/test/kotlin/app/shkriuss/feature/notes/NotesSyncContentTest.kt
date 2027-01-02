package app.shkriuss.feature.notes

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
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.StreamFinish
import app.shkriuss.core.sync.StreamListLayout
import app.shkriuss.core.sync.StreamWork
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.FileTotals
import app.shkriuss.feature.notes.data.NoteEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
 * Notes' records and streams through sync (docs/apps/notes/spec.md,
 * "Sync"): what goes out of one phone comes into another as it was,
 * through `core/sync-client`, deleted records only once wiped, and a file
 * of a note that another phone deleted goes with the note's time (ADR
 * 0046). The Sync app and the server are left out: a batch of one phone
 * becomes the page of the other, byte for byte as the server would hand
 * it over, and a test moves a stream as the Sync app would.
 */
@RunWith(RobolectricTestRunner::class)
class NotesSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val random = Random(11)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val phones = mutableListOf<NotesPhone>()

    @After
    fun closePhones() = phones.forEach { it.close() }

    private val recoveryKey: RecoveryKey by lazy {
        SoftwareKeysApp(temporary.newFolder(), NotesServices.APP_NAME).crypto.setup.createRecoveryKey()
    }

    /** One phone with Notes and sync, its keys from the test's one recovery key. */
    private inner class Phone(val pokes: FakeSyncApp = FakeSyncApp(), gateOpen: Flow<Boolean> = flowOf(true)) {
        val notes = NotesPhone(temporary.newFolder(), syncApp = pokes, gateOpen = gateOpen).also { phones += it }
        val client get() = notes.services.syncClient
        val repository get() = notes.repository
        val call: CourierCall

        /** How far this phone has fetched: the number of the last record of the last page. */
        var cursor = 0L

        init {
            notes.giveKeys(recoveryKey)
            call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), notes.keys.crypto.records.keyIds().current)
        }

        /** Every note and file, deleted ones too, without change numbers: what every phone must end with. */
        fun records(): List<String> =
            notes.notes().map { "${it.record} ${it.title} ${it.body} ${it.pinned} ${it.fileChanges}" }.sorted() +
                notes.files().map { "${it.record} ${it.noteId} ${it.name} ${it.mimeType} ${it.size} ${it.wrappedKey.toHex()}" }.sorted()

        /** Takes [batch] of another phone as the next page from the server. */
        suspend fun take(batch: ByteArray): ImportResult {
            val (page, through) = pageOf(batch, cursor)
            return client.import(call, page).also { if (it is ImportResult.Taken) cursor = through }
        }

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: NoteEntity): SyncTake = takeOne(NotesBackupCodec.encode(row))

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: AttachmentEntity): SyncTake = takeOne(NotesBackupCodec.encode(row))

        private suspend fun takeOne(entry: BackupRecord): SyncTake {
            val content = notes.services.syncContent
            val answer = notes.database.withWriteTransaction { content.take(checkNotNull(content.read(1, entry))) { _, _ -> 0 }.answer }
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
         * Sends the streams of [fileIds], as the Sync app does once every
         * chunk is on the server. An export first lists them: a file's
         * record waits for its stream. No answer of the server comes in
         * these tests, so what was in a batch stays to send.
         */
        suspend fun sendStreams(vararg fileIds: String) {
            client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
            client.streams(call, ByteArrayOutputStream())
            fileIds.forEach { id -> client.streamSent(call, id, sha256(notes.store.stream(id)), fits = true) }
        }

        /** Fetches the stream of [fileId] from [from]'s stored bytes, as the Sync app does with the chunks of the server. */
        suspend fun fetchStream(fileId: String, from: Phone): StreamFinish {
            client.streams(call, ByteArrayOutputStream())
            val out = checkNotNull(client.writeStream(call, fileId, 0)) { "the stream is wanted" }
            out.use { it.write(from.notes.store.stream(fileId).readBytes()) }
            return checkNotNull(client.finishStream(call, fileId)) { "every byte was written" }
        }
    }

    /** A phone with sync on, whose first comparison of everything is over, so what it writes now is ordinary. */
    private fun syncingPhone(): Phone = Phone().also {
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

    /** A note with one file on [phone]: returns the note's `id` and the file. */
    private suspend fun sentNoteWithFile(phone: Phone, size: Int = 3_000): Pair<String, AttachmentEntity> {
        val id = phone.notes.note("Trip", "Passport")
        val file = phone.notes.add(id, picked("ticket.jpg", size)).single()
        return id to file
    }

    @Test
    fun aNoteAndItsFileComeToAnotherPhoneAndTheFileWaitsForItsStreamOnTheServer() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        val picked = picked("ticket.jpg", 3_000).bytes

        val first = phone.batch()
        assertEquals("the note goes; the file's record waits for its stream", 1, recordsIn(first))
        phone.sendStreams(file.record.id)
        val second = phone.batch()
        assertEquals("the file, and the note again: no answer of the server came", 2, recordsIn(second))

        val tablet = syncingPhone()
        tablet.take(first)
        tablet.take(second)
        assertEquals(phone.records(), tablet.records())
        assertEquals("the record is there, its stream not yet", FileState.NOT_ON_PHONE, tablet.notes.stateOf(file))
        // The note is open on the tablet while its stream comes: the row shows the file once it is here.
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val services = tablet.notes.services
        val open = NoteViewModel(services.repository, services.adds, services.reader, services.snackbars, id, screen)
        eventually { open.state.value.files.singleOrNull()?.state == FileState.NOT_ON_PHONE }

        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))
        eventually { open.state.value.files.singleOrNull()?.state == FileState.READY }
        screen.cancel()
        assertArrayEquals(picked, tablet.notes.read(file))
        assertEquals(listOf(file.record.id), tablet.notes.filesOf(id).map { it.record.id })
        assertEquals("what sync took is not poked", 0, tablet.pokes.pokes.get())
    }

    @Test
    fun aDeletedNoteGoesOnlyOnceWipedAndItsFileAndStreamGoOnTheOtherPhone() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        phone.sendStreams(file.record.id)
        val tablet = syncingPhone()
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))

        phone.notes.clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteNote(id))
        assertTrue("while its Undo is open, the deletion waits on this phone", phone.nothingToSend())
        phone.repository.wipe(undo)
        val deletion = phone.batch()
        assertEquals(2, recordsIn(deletion))

        tablet.take(deletion)
        assertEquals(phone.records(), tablet.records())
        assertTrue(NoteRules.isWiped(checkNotNull(tablet.notes.database.notes().find(id))))
        assertTrue(NoteRules.isWiped(checkNotNull(tablet.notes.database.attachments().find(file.record.id))))
        assertFalse("the stream goes from the other phone too", tablet.notes.store.has(file.record.id))
    }

    @Test
    fun aFileThatIsNotOnThisPhoneAndThatUndoBroughtBackGivesWayToItsDeletionFromAnotherPhone() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        phone.sendStreams(file.record.id)
        val tablet = syncingPhone()
        tablet.take(phone.batch())
        assertEquals("the tablet does not have the file", FileState.NOT_ON_PHONE, tablet.notes.stateOf(file))

        // The phone removes the file. Before that deletion comes, the tablet removes it too and taps Undo: its version is
        // later, but the tablet has no bytes to send with it.
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.removeFile(file.record.id)))
        val deletion = phone.batch()
        tablet.notes.clock.advanceBy(120_000)
        assertTrue(tablet.repository.undo(checkNotNull(tablet.repository.removeFile(file.record.id))))

        tablet.take(deletion)
        val ofTheFile = { records: List<String> -> records.filter { file.record.id in it } }
        assertEquals("the deletion wins on the tablet", ofTheFile(phone.records()), ofTheFile(tablet.records()))
        assertTrue(NoteRules.isWiped(checkNotNull(tablet.notes.database.attachments().find(file.record.id))))
    }

    /**
     * Removes [file] on [phone], and later on [tablet], which has not heard
     * of that and where Undo brings it back: so the tablet's version is the
     * later. Returns the deletion that the phone sends.
     */
    private suspend fun removedOnThePhoneAndKeptOnTheTablet(phone: Phone, tablet: Phone, file: AttachmentEntity): ByteArray {
        phone.sendStreams(file.record.id)
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.removeFile(file.record.id)))
        tablet.notes.clock.advanceBy(120_000)
        assertTrue(tablet.repository.undo(checkNotNull(tablet.repository.removeFile(file.record.id))))
        return phone.batch()
    }

    /** A look at the storage can fail once. The deletion would remove the bytes of a file that is there. */
    @Test
    fun aFileWhoseStreamCannotBeLookedAtNowDoesNotGiveWayToAnOlderDeletion() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        val deletion = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, file)

        // Every look into the folder fails, and none says that the stream is not there.
        val folder = tablet.notes.store.folder
        val away = File(temporary.newFolder(), folder.name)
        assertTrue(folder.renameTo(away))
        Files.createSymbolicLink(folder.toPath(), folder.toPath())
        tablet.take(deletion)
        assertTrue(folder.delete() && away.renameTo(folder))

        assertEquals("the tablet keeps the file", listOf(file.record.id), tablet.notes.filesOf(id).map { it.record.id })
        assertEquals(FileState.READY, tablet.notes.stateOf(file))
    }

    /** A restore writes the records first, and then moves the streams in. */
    @Test
    fun aFileWhoseStreamARestoreMovesInNowDoesNotGiveWayToAnOlderDeletion() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        val deletion = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, file)
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), tablet.notes.services.backups.write(backup) {})

        // A new phone restores the tablet's backup. The deletion comes once the records are written, before the streams move.
        val restored = syncingPhone()
        val backups = restored.notes.services.backups
        val question = backups.look(backup) {} as BackupStep.Question
        restored.repository.streams.lock()
        val restore = async(Dispatchers.Default) { backups.restore(backup, question) {} }
        val sync = try {
            eventually { restored.notes.files().isNotEmpty() }
            async(Dispatchers.Default) { restored.take(deletion) }.also {
                eventually { it.isCompleted || restored.notes.filesOf(id).isEmpty() }
            }
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            restored.repository.streams.unlock()
        }
        assertEquals(BackupStep.Restored, restore.await())
        sync.await()

        assertEquals("the new phone keeps the file", listOf(file.record.id), restored.notes.filesOf(id).map { it.record.id })
        assertEquals(FileState.READY, restored.notes.stateOf(file))
        assertEquals("the restore has ended", emptySet<String>(), restored.notes.store.movingIn)
    }

    /** What sync knows of the damaged stream says nothing of the one that takes its place. */
    @Test
    fun aDamagedFileThatARestoreReplacesNowDoesNotGiveWayToAnOlderDeletionAndIsSentAgain() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        val deletion = removedOnThePhoneAndKeptOnTheTablet(phone, tablet, file)
        val good = sha256(tablet.notes.store.stream(file.record.id))
        val question = tablet.backedUpAndThenDamaged(backup, file)
        // The Sync app finds it too.
        tablet.client.streamSent(tablet.call, file.record.id, good, fits = false)

        tablet.repository.streams.lock()
        val restore = async(Dispatchers.Default) { tablet.notes.services.backups.restore(backup, question) {} }
        val sync = try {
            eventually { tablet.notes.store.movingIn.isNotEmpty() }
            async(Dispatchers.Default) { tablet.take(deletion) }.also { eventually { it.isCompleted } }
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            tablet.repository.streams.unlock()
        }
        assertEquals(BackupStep.Restored, restore.await())
        sync.await()

        assertEquals("the tablet keeps the file", listOf(file.record.id), tablet.notes.filesOf(id).map { it.record.id })
        assertEquals(FileState.READY, tablet.notes.stateOf(file))
        assertEquals("its good stream goes to the server", listOf(file.record.id to StreamWork.SEND), tablet.streamWork())
    }

    /** The Sync app found that a damaged stream does not fit its hash, so it waits. A restore brings one that fits. */
    @Test
    fun aDamagedFileThatARestoreReplacedIsSentWithoutAFetch() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        val good = sha256(phone.notes.store.stream(file.record.id))
        phone.sendStreams(file.record.id)
        val question = phone.backedUpAndThenDamaged(backup, file)
        phone.client.streamSent(phone.call, file.record.id, good, fits = false)
        assertEquals(emptyList<Pair<String, StreamWork>>(), phone.streamWork())

        assertEquals(BackupStep.Restored, phone.notes.services.backups.restore(backup, question) {})

        assertEquals(listOf(file.record.id to StreamWork.SEND), phone.streamWork())
    }

    /** After a comparison starts, a stream counts as on the server only once the server says so, also while a restore replaces it. */
    @Test
    fun aDamagedFileWhoseRecordComesWhileARestoreReplacesItIsStillSentToAServerWithoutIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        phone.sendStreams(file.record.id)
        val page = phone.batch()
        tablet.take(page)
        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))
        val question = tablet.backedUpAndThenDamaged(backup, file)
        tablet.client.compare(tablet.call)
        tablet.cursor = 0

        tablet.repository.streams.lock()
        val restore = async(Dispatchers.Default) { tablet.notes.services.backups.restore(backup, question) {} }
        try {
            eventually { tablet.notes.store.movingIn.isNotEmpty() }
            tablet.take(page)
        } finally {
            // Also after a wait in vain: a restore cannot be cancelled, so the test would never end.
            tablet.repository.streams.unlock()
        }

        assertEquals(BackupStep.Restored, restore.await())
        assertEquals(listOf(file.record.id to StreamWork.SEND), tablet.streamWork())
    }

    /** The stream of [file] here gets another byte, as a fault of the storage changes one. Returns the bytes from before. */
    private fun Phone.damage(file: AttachmentEntity): ByteArray {
        val stream = notes.store.stream(file.record.id)
        val good = stream.readBytes()
        stream.writeBytes(good.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        return good
    }

    /** Two phones were restored from one backup, and the storage of one damaged the file before it synced first. */
    @Test
    fun aGoodFileStaysWhenTheDamagedOneOfAnotherPhoneComesAndGoesOnceNotesReadIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), phone.notes.services.backups.write(backup) {})
        val gate = MutableStateFlow(false)
        val pokes = FakeSyncApp()
        val tablet = Phone(pokes, gate)
        gate.value = true
        val backups = tablet.notes.services.backups
        assertEquals(BackupStep.Restored, backups.restore(backup, backups.look(backup) {} as BackupStep.Question) {})
        gate.value = false
        tablet.client.setOn(true)
        tablet.client.status(tablet.call)

        val good = phone.damage(file)
        phone.sendStreams(file.record.id)
        tablet.take(phone.batch())
        tablet.notes.services.start()
        val before = pokes.pokes.get()

        assertEquals("while Notes is locked, nothing is fetched or sent", emptyList<Pair<String, StreamWork>>(), tablet.streamWork())
        assertArrayEquals(good, tablet.notes.store.stream(file.record.id).readBytes())
        assertEquals("nor was sync poked", before, pokes.pokes.get())

        gate.value = true
        eventually { runBlocking { tablet.streamWork() } == listOf(file.record.id to StreamWork.SEND) }
        eventually { pokes.pokes.get() > before }
        assertArrayEquals("the good one stays", good, tablet.notes.store.stream(file.record.id).readBytes())
        assertEquals(FileState.READY, tablet.notes.stateOf(file))
        assertTrue("and opens", runCatching { tablet.notes.read(file) }.isSuccess)
    }

    @Test
    fun aDamagedFileIsReplacedOnlyOnceNotesFoundItDamagedItself() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        phone.sendStreams(file.record.id)
        val gate = MutableStateFlow(false)
        val pokes = FakeSyncApp()
        val tablet = Phone(pokes, gate)
        tablet.client.setOn(true)
        tablet.client.status(tablet.call)
        tablet.take(phone.batch())
        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))
        val good = tablet.damage(file)
        tablet.notes.services.start()
        // The Sync app finds it, before it sends the stream to a new server.
        tablet.client.streamSent(tablet.call, file.record.id, sha256(phone.notes.store.stream(file.record.id)), fits = false)
        val before = pokes.pokes.get()
        assertEquals("while Notes is locked, it waits", emptyList<Pair<String, StreamWork>>(), tablet.streamWork())

        gate.value = true
        eventually { runBlocking { tablet.streamWork() } == listOf(file.record.id to StreamWork.FETCH) }
        eventually { pokes.pokes.get() > before }
        assertEquals(StreamFinish.STORED, tablet.fetchStream(file.record.id, phone))
        assertArrayEquals(good, tablet.notes.store.stream(file.record.id).readBytes())
        assertTrue(runCatching { tablet.notes.read(file) }.isSuccess)
    }

    /** Sync knows only the hash of the damaged bytes, which went to the server as the file. The restore tells sync which streams it brings. */
    @Test
    fun aFileThatWasDamagedBeforeItSyncedGoesAgainOnceARestoreMendedIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        val question = phone.backedUpAndThenDamaged(backup, file)
        phone.sendStreams(file.record.id)
        assertEquals("the damaged one is on the server", emptyList<Pair<String, StreamWork>>(), phone.streamWork())
        phone.notes.services.start()

        assertEquals(BackupStep.Restored, phone.notes.services.backups.restore(backup, question) {})

        eventually { runBlocking { phone.streamWork() } == listOf(file.record.id to StreamWork.SEND) }
        assertTrue(runCatching { phone.notes.read(file) }.isSuccess)
    }

    /**
     * The app stops once the restore has moved the stream in, or no more of sync's rows can be written then: nothing
     * after the restore's transaction counts. The app starts again, and the good one still goes.
     */
    @Test
    fun aFileThatARestoreMendedGoesAlsoWhenTheAppStoppedRightAfterIt() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        val question = phone.backedUpAndThenDamaged(backup, file)
        phone.sendStreams(file.record.id)
        phone.notes.database.useWriterConnection {
            it.executeSQL("CREATE TRIGGER stopped BEFORE UPDATE ON sync_stream WHEN OLD.doesNotFit <> 0 BEGIN SELECT RAISE(ABORT, 'stopped'); END")
        }

        assertEquals(BackupStep.Restored, phone.notes.services.backups.restore(backup, question) {})
        phone.notes.database.useWriterConnection { it.executeSQL("DROP TRIGGER stopped") }
        assertEquals("it waits for the app", emptyList<Pair<String, StreamWork>>(), phone.streamWork())
        phone.notes.services.start()

        eventually { runBlocking { phone.streamWork() } == listOf(file.record.id to StreamWork.SEND) }
        assertTrue(runCatching { phone.notes.read(file) }.isSuccess)
    }

    /** Another stream can come between the end of a fetch and its move, as from a restore. */
    @Test
    fun aFetchedStreamReplacesOneOfTheRightLengthOnlyIfItIsStillTheDamagedOne() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (_, file) = sentNoteWithFile(phone)
        val content = phone.notes.services.syncContent
        val stream = phone.notes.store.stream(file.record.id)
        val good = phone.damage(file)
        val damaged = stream.readBytes()
        val fetched = { temporary.newFile().apply { writeBytes(good) } }

        assertFalse(content.files.moveStreamIn(file.record.id, fetched()))
        assertFalse(content.files.replaceStream(file.record.id, fetched()) { false })
        assertArrayEquals("it stays", damaged, stream.readBytes())

        assertTrue(content.files.replaceStream(file.record.id, fetched()) { true })
        assertArrayEquals(good, stream.readBytes())
        assertTrue(stream.delete())
        assertTrue("one that is missing needs no yes", content.files.replaceStream(file.record.id, fetched()) { false })
        assertArrayEquals(good, stream.readBytes())
    }

    /** What sync has to do with each stream on this phone, by its file's `id`. */
    private suspend fun Phone.streamWork(): List<Pair<String, StreamWork>> {
        val list = ByteArrayOutputStream().also { client.streams(call, it) }.toByteArray()
        return StreamListLayout.read(list).orEmpty().map { it.fileId to it.work }
    }

    /** Writes [backup], then damages the stream of [file], with its length kept, so that a read finds it. Returns the question before a restore. */
    private suspend fun Phone.backedUpAndThenDamaged(backup: Uri, file: AttachmentEntity): BackupStep.Question {
        val backups = notes.services.backups
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backups.write(backup) {})
        val stream = notes.store.stream(file.record.id)
        stream.writeBytes(stream.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertTrue(runCatching { notes.read(file) }.isFailure)
        return backups.look(backup) {} as BackupStep.Question
    }

    /** A version that Undo brought back without its stream waits for it. A restore can bring that stream, and then it goes. */
    @Test
    fun aFileThatUndoBroughtBackWithoutItsStreamGoesToTheOtherPhonesOnceARestoreBringsTheStream() = runBlocking<Unit> {
        pickerDocumentsIn(temporary.newFolder())
        val backup = TestDocuments.uri("notes.shkbackup")
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), phone.notes.services.backups.write(backup) {})
        phone.sendStreams(file.record.id)
        tablet.take(phone.batch())
        assertEquals("the tablet does not have the file", FileState.NOT_ON_PHONE, tablet.notes.stateOf(file))
        // The phone removes the file for good. That deletion comes while the tablet has removed it too, and then Undo brings it back.
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.removeFile(file.record.id)))
        tablet.notes.clock.advanceBy(120_000)
        val removal = checkNotNull(tablet.repository.removeFile(file.record.id))
        tablet.take(phone.batch())
        assertTrue(tablet.repository.undo(removal))
        assertFalse("the tablet has no bytes to send", file.record.id in idsIn(tablet.batch()))

        val backups = tablet.notes.services.backups
        assertEquals(BackupStep.Restored, backups.restore(backup, backups.look(backup) {} as BackupStep.Question) {})
        assertEquals(FileState.READY, tablet.notes.stateOf(file))
        tablet.sendStreams(file.record.id)
        phone.take(tablet.batch())

        assertEquals("the file is back on the phone too", listOf(file.record.id), phone.notes.filesOf(id).map { it.record.id })
        assertEquals(StreamFinish.STORED, phone.fetchStream(file.record.id, tablet))
        assertEquals(FileState.READY, phone.notes.stateOf(file))
    }

    @Test
    fun aFileAddedElsewhereToANoteDeletedHereGoesWithTheNotesTimeOnBothPhones() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.notes.note("Trip", "Passport")
        val tablet = syncingPhone()
        tablet.take(phone.batch())

        // The tablet adds a file, and does not send it before the phone deletes the note.
        tablet.notes.clock.advanceBy(60_000)
        val added = tablet.notes.add(id, picked("ticket.jpg", 2_000)).single()
        phone.notes.clock.advanceBy(120_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(id)))
        val deletedAt = checkNotNull(phone.notes.database.notes().find(id)).record.updatedAt
        assertTrue(added.record.updatedAt < deletedAt)

        tablet.sendStreams(added.record.id)
        phone.take(tablet.batch())
        val there = checkNotNull(phone.notes.database.attachments().find(added.record.id))
        assertEquals("the phone writes it with the note's time, not now", RecordFields(added.record.id, added.record.createdAt, deletedAt, deletedAt), there.record)
        assertTrue(NoteRules.isWiped(there))

        tablet.take(phone.batch())
        assertEquals(phone.records(), tablet.records())
        assertFalse("its stream goes from the tablet", tablet.notes.store.has(added.record.id))
    }

    @Test
    fun aFileAddedElsewhereAfterTheDeletionBringsTheNoteBackAndStays() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.notes.note("Trip", "Passport")
        val tablet = syncingPhone()
        tablet.take(phone.batch())

        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(id)))
        // The tablet, which has not seen the deletion, adds a file later.
        tablet.notes.clock.advanceBy(120_000)
        val added = tablet.notes.add(id, picked("ticket.jpg", 2_000)).single()

        tablet.sendStreams(added.record.id)
        phone.take(tablet.batch())
        assertNull("the later version of the note wins: it is back", checkNotNull(phone.notes.database.notes().find(id)).record.deletedAt)
        assertEquals(listOf(added.record.id), phone.notes.filesOf(id).map { it.record.id })
    }

    @Test
    fun aFileTakesItsNotesTimeSoADeletionElsewhereEndsTheSameOnBothPhonesInEitherOrder() = runBlocking<Unit> {
        for (deletionLater in listOf(false, true)) {
            for (deletionFirst in listOf(false, true)) {
                val phone = syncingPhone()
                val id = phone.notes.note("Trip", "Passport")
                val tablet = syncingPhone()
                tablet.take(phone.batch())

                // The tablet's clock moves between its reads, as a real clock does: the file still takes its note's time.
                tablet.notes.clock.advanceBy(60_000)
                tablet.notes.clock.stepEachRead = 2
                val added = tablet.notes.add(id, picked("ticket.jpg", 2_000)).single()
                tablet.notes.clock.stepEachRead = 0
                val noteThere = checkNotNull(tablet.notes.database.notes().find(id))
                assertEquals("the file takes its note's time", noteThere.record.updatedAt, added.record.updatedAt)
                assertTrue("the note goes first", noteThere.changeNumber < added.changeNumber)

                // The phone, which has not seen the file, deletes the note just before that time, or just after it.
                phone.notes.clock.nowMillis = added.record.updatedAt + if (deletionLater) 1 else -1
                phone.repository.wipe(checkNotNull(phone.repository.deleteNote(id)))

                tablet.sendStreams(added.record.id)
                if (deletionFirst) tablet.take(phone.batch())
                phone.take(tablet.batch())
                if (!phone.nothingToSend()) tablet.take(phone.batch())
                val what = "deletion later $deletionLater, deletion first $deletionFirst"
                assertEquals(what, phone.records(), tablet.records())
                for (notes in listOf(phone.notes, tablet.notes)) {
                    val note = checkNotNull(notes.database.notes().find(id))
                    val file = checkNotNull(notes.database.attachments().find(added.record.id))
                    if (deletionLater) {
                        assertNotNull("$what: the later deletion wins", note.record.deletedAt)
                        assertEquals("$what: the file goes with the note's time", note.record.updatedAt, file.record.deletedAt)
                    } else {
                        assertNull("$what: the later addition brings the note back", note.record.deletedAt)
                        assertEquals("$what: and its file shows", listOf(added.record.id), notes.filesOf(id).map { it.record.id })
                    }
                }
            }
        }
    }

    @Test
    fun aFileWithTheNotesTimeOrALaterOneIsLeftAsItIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single()
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(id)))
        val deletedAt = checkNotNull(phone.notes.database.notes().find(id)).record.updatedAt

        val sameTime = file.copy(record = file.record.copy(updatedAt = deletedAt), changeNumber = 0)
        assertEquals(SyncTake.TAKEN, phone.takeOne(sameTime))
        assertNull(checkNotNull(phone.notes.database.attachments().find(file.record.id)).record.deletedAt)

        val later = file.copy(record = file.record.copy(updatedAt = deletedAt + 1), changeNumber = 0)
        assertEquals(SyncTake.TAKEN, phone.takeOne(later))
        assertNull(checkNotNull(phone.notes.database.attachments().find(file.record.id)).record.deletedAt)

        // The sweep leaves them alone too.
        phone.repository.sweep(phone.notes.services.snackbars)
        assertNull(checkNotNull(phone.notes.database.attachments().find(file.record.id)).record.deletedAt)
    }

    @Test
    fun aFileThatCameWhileTheUndoOfItsNoteIsOpenGoesWhenTheUndoEnds() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single().copy(changeNumber = 0)
        phone.notes.clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteNote(id))

        phone.takeOne(file)
        assertNull("the note is not wiped yet: its Undo can still bring it back", phone.notes.database.attachments().find(file.record.id)?.record?.deletedAt)

        phone.repository.wipe(undo)
        val deletedAt = checkNotNull(phone.notes.database.notes().find(id)).record.updatedAt
        val there = checkNotNull(phone.notes.database.attachments().find(file.record.id))
        assertEquals(deletedAt, there.record.updatedAt)
        assertEquals(deletedAt, there.record.deletedAt)
        assertTrue(NoteRules.isWiped(there))
    }

    @Test
    fun aFileWhoseNoteHasNotComeIsLeftOutOfABackupUntilItComes() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single()
        phone.takeOne(file.copy(changeNumber = 0))
        // Its stream, as the Sync app would have fetched it.
        tablet.notes.store.stream(file.record.id).copyTo(phone.notes.store.stream(file.record.id).apply { parentFile?.mkdirs() })

        assertEquals(emptyList<String>(), listed(phone).first)
        assertEquals(emptyList<String>(), listed(phone).second)
        assertEquals("Settings and the limit of 1 GB do not count it", FileTotals(0, 0), phone.repository.totals().first().getOrThrow())
        assertEquals(0L, phone.repository.shownBytes())

        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        assertEquals(listOf(id, file.record.id), listed(phone).first)
        assertEquals(listOf(file.record.id), listed(phone).second)
        assertEquals(listOf(file.record.id), phone.notes.filesOf(id).map { it.record.id })
        assertEquals(FileTotals(1, file.size), phone.repository.totals().first().getOrThrow())
        assertEquals(file.size, phone.repository.shownBytes())
    }

    @Test
    fun aStreamIsMovedInOnlyForAFileThatIsNotDeletedAndGoesOnlyForOneThatIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val (id, file) = sentNoteWithFile(phone)
        val content = phone.notes.services.syncContent
        val bytes = phone.notes.store.stream(file.record.id).readBytes()

        content.files.removeStream(file.record.id)
        assertTrue("a file that is not deleted keeps its stream", phone.notes.store.has(file.record.id))

        val undo = checkNotNull(phone.repository.removeFile(file.record.id))
        val fetched = temporary.newFile().apply { writeBytes(bytes) }
        phone.notes.store.remove(file.record.id)
        content.files.moveStreamIn(file.record.id, fetched)
        assertFalse("a deleted file takes no stream", phone.notes.store.has(file.record.id))
        assertFalse(fetched.exists())

        phone.repository.undo(undo)
        val again = temporary.newFile().apply { writeBytes(bytes) }
        content.files.moveStreamIn(file.record.id, again)
        assertArrayEquals(bytes, phone.notes.store.stream(file.record.id).readBytes())
        assertEquals(listOf(file.record.id), phone.notes.filesOf(id).map { it.record.id })
    }

    @Test
    fun everyFileRecordWaitsWhileTheMoveOfTheFileKeysIsPendingAndTheEndOfTheMovePokes() = runBlocking<Unit> {
        // Files added before the recovery key are sealed by the random key of this phone.
        val pokes = FakeSyncApp()
        val notes = NotesPhone(temporary.newFolder(), syncApp = pokes).also { phones += it }
        val id = notes.note("Trip")
        val file = notes.add(id, picked("ticket.jpg", 1_000)).single()
        notes.giveKeys(recoveryKey)
        val content = notes.services.syncContent
        val client = notes.services.syncClient
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), notes.keys.crypto.records.keyIds().current)
        client.setOn(true)
        client.status(call)
        // Notes held records when sync was turned on, so the first call started a comparison of everything. An empty server's
        // one page ends its fetch, and the records go in its batches.
        val emptyPage = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4).put(0).put(epoch.toBytes()).putLong(0).putLong(0).put(0).putInt(0).array()
        assertTrue(client.import(call, emptyPage) is ImportResult.Taken)
        val request = ExportRequest(comparison = true, mostRecords = 100, mostBytes = 524_288)
        client.export(call, request)
        client.streams(call, ByteArrayOutputStream())
        client.streamSent(call, file.record.id, sha256(notes.store.stream(file.record.id)), fits = true)
        assertTrue(content.files.fileKeysOnlyOnThisPhone())
        val waiting = client.export(call, request) as ExportResult.Batch
        assertEquals("the note goes; the file's record, whose stream is on the server, waits for the move", 1, recordsIn(waiting.bytes))
        val pokesBefore = pokes.pokes.get()

        assertTrue(notes.services.keyMove.run())

        assertFalse(content.files.fileKeysOnlyOnThisPhone())
        // Its key sealed again is a new change: it goes as an ordinary one.
        val ordinary = client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288)) as ExportResult.Batch
        assertEquals("now the file goes", listOf(file.record.id), idsIn(ordinary.bytes))
        eventually { pokes.pokes.get() == pokesBefore + 1 }
    }

    @Test
    fun anEmptyNoteDeletedWhileItsUndoIsOpenWaitsAndSoDoesAFileOfItThatCame() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single().copy(changeNumber = 0)
        // On the phone the note is empty: an empty note that is deleted looks wiped.
        phone.notes.clock.advanceBy(60_000)
        phone.repository.save(id, "", "")
        val snackbars = phone.notes.services.snackbars
        val deleted = checkNotNull(snackbars.offer(snackbars.leaveCount()) { phone.repository.deleteNote(id)?.let(NotesMessage::NoteDeleted) })
        val content = phone.notes.services.syncContent

        assertFalse("while its Undo is open, its deletion is not wiped yet: it waits", checkNotNull(content.find(id)).wiped)
        phone.takeOne(file)
        assertNull("its Undo may still bring the note back", phone.notes.database.attachments().find(file.record.id)?.record?.deletedAt)

        snackbars.gone(deleted)
        eventually { runBlocking { phone.notes.database.attachments().find(file.record.id) }?.record?.deletedAt != null }
        val deletedAt = checkNotNull(phone.notes.database.notes().find(id)).record.updatedAt
        assertEquals(deletedAt, checkNotNull(phone.notes.database.attachments().find(file.record.id)).record.deletedAt)
        eventually { runBlocking { content.find(id) }?.wiped == true }
    }

    @Test
    fun whileTheDeletionOfAnEmptyNoteIsWrittenOnlyItsOwnFileWaitsAndAFileOfAnotherWipedNoteGoesAtOnce() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val trip = tablet.notes.note("Trip")
        val plan = tablet.notes.note("Plan")
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(trip)).copy(changeNumber = 0))
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(plan)).copy(changeNumber = 0))
        val ofTrip = tablet.notes.add(trip, picked("ticket.jpg", 1_000)).single().copy(changeNumber = 0)
        val ofPlan = tablet.notes.add(plan, picked("map.jpg", 1_000)).single().copy(changeNumber = 0)
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(trip)))
        val tripDeletedAt = checkNotNull(phone.notes.database.notes().find(trip)).record.updatedAt
        // On the phone, Plan is empty: an empty note that is deleted looks wiped.
        phone.repository.save(plan, "", "")
        val snackbars = phone.notes.services.snackbars

        checkNotNull(
            snackbars.offer(snackbars.leaveCount(), deleting = plan) {
                val deleted = phone.repository.deleteNote(plan)?.let(NotesMessage::NoteDeleted)
                // Its snackbar does not show yet: sync comes now.
                phone.takeOne(ofPlan)
                phone.takeOne(ofTrip)
                assertNull("Plan's Undo may still bring it back", phone.notes.database.attachments().find(ofPlan.record.id)?.record?.deletedAt)
                assertEquals(
                    "Trip's Undo is over: its file goes, though a turn runs",
                    tripDeletedAt,
                    phone.notes.database.attachments().find(ofTrip.record.id)?.record?.deletedAt,
                )
                deleted
            },
        )
        assertTrue("then its snackbar keeps it", snackbars.undoMayBringBack(plan))
        assertFalse(snackbars.undoMayBringBack(trip))
    }

    @Test
    fun aFileThatSyncBringsBackWhileTheWipeOfItsUndoWaitsForTheStreamsKeepsItsStream() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.notes.note("Trip", "Passport")
        val file = phone.notes.add(id, picked("ticket.jpg", 2_000)).single()
        phone.notes.clock.advanceBy(60_000)
        val removed = checkNotNull(phone.repository.removeFile(file.record.id))
        // Another phone brought the file back after this removal: its version is the newer.
        val newer = file.copy(record = file.record.copy(updatedAt = phone.notes.clock.nowMillis + 60_000), changeNumber = 0)

        phone.repository.streams.lock()
        val wipe = async(Dispatchers.Default) { phone.repository.wipe(removed) }
        try {
            eventually { runBlocking { phone.notes.database.attachments().find(file.record.id) }?.let(NoteRules::isWiped) == true }
            assertEquals(SyncTake.TAKEN, phone.takeOne(newer))
        } finally {
            // Also after a wait in vain: a wipe cannot be cancelled, so the test would never end.
            phone.repository.streams.unlock()
        }
        wipe.await()

        assertNull(checkNotNull(phone.notes.database.attachments().find(file.record.id)).record.deletedAt)
        assertTrue("the stream of a file that is live again stays", phone.notes.store.has(file.record.id))
    }

    @Test
    fun aFileThatComesOnceTheWipeOfItsNoteIsWrittenGoesWhileTheWipeStillWaitsForTheStreams() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single().copy(changeNumber = 0)
        phone.notes.clock.advanceBy(60_000)
        val snackbars = phone.notes.services.snackbars
        val deleted = checkNotNull(snackbars.offer(snackbars.leaveCount()) { phone.repository.deleteNote(id)?.let(NotesMessage::NoteDeleted) })

        phone.repository.streams.lock()
        val take = try {
            snackbars.gone(deleted)
            // The wipe is written; its end still waits for the streams.
            eventually { runBlocking { phone.notes.database.notes().find(id) }?.let(NoteRules::isWiped) == true }
            // The tidying after the page waits for the streams too.
            async(Dispatchers.Default) { phone.takeOne(file) }.also {
                eventually { runBlocking { phone.notes.database.attachments().find(file.record.id) }?.record?.deletedAt != null }
            }
        } finally {
            phone.repository.streams.unlock()
        }
        assertEquals(SyncTake.TAKEN, take.await())

        val deletedAt = checkNotNull(phone.notes.database.notes().find(id)).record.updatedAt
        val there = checkNotNull(phone.notes.database.attachments().find(file.record.id))
        assertEquals("no Undo can bring the note back: its file goes with its time", deletedAt, there.record.deletedAt)
        assertEquals(deletedAt, there.record.updatedAt)
        assertTrue(NoteRules.isWiped(there))
    }

    @Test
    fun aFilesStreamIsWantedOnlyWhileItsNoteIsHereAndNotDeleted() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val file = tablet.notes.add(id, picked("ticket.jpg", 1_000)).single().copy(changeNumber = 0)
        val phone = syncingPhone()
        val content = phone.notes.services.syncContent

        phone.takeOne(file)
        assertFalse("its note has not come: it shows nowhere, so it is not fetched", content.files.wantsStream(file.record.id))
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        assertTrue(content.files.wantsStream(file.record.id))
        phone.notes.clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(id)))
        assertFalse("its note is deleted", content.files.wantsStream(file.record.id))
        assertFalse("no such file", content.files.wantsStream("6f0c2b8e-7a5d-4c3e-9b1a-2d4e6f8a0c1e"))
    }

    @Test
    fun filesAreFetchedOnlyWhileTheStreamsHereStayWithinTheRoomAndOneMoreOnceAnotherGoes() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val added = tablet.notes.add(id, picked("a.jpg", 1_000), picked("b.jpg", 1_000), picked("c.jpg", 1_000))
        tablet.sendStreams(*added.map { it.record.id }.toTypedArray())
        val phone = syncingPhone()
        phone.take(tablet.batch())
        // Room for two of the three, as 1 GB is for Notes.
        val services = phone.notes.services
        val room = NotesSyncFiles(phone.notes.database, phone.repository, { false }, {}, phone.notes.services.fetchFolder, mostStreamBytes = 2_500)
        val (a, b, c) = added.map { it.record.id }

        assertTrue("nothing is here yet: each fits", listOf(a, b, c).all { room.wantsStream(it) })
        assertEquals(StreamFinish.STORED, phone.fetchStream(a, tablet))
        assertEquals(StreamFinish.STORED, phone.fetchStream(b, tablet))
        assertFalse("the third is past the room: it waits, however its time compares", room.wantsStream(c))

        val removed = checkNotNull(phone.repository.removeFile(a))
        assertFalse("a removed file keeps its stream while its Undo is open: it still counts", room.wantsStream(c))
        phone.repository.wipe(removed)
        assertTrue("once its Undo ended and its stream went, it fits", room.wantsStream(c))
        assertTrue("the content of the app counts the same way", services.syncContent.files.wantsStream(c))
    }

    @Test
    fun streamsOfLiveFilesOfADeletedNoteStillCountAgainstTheRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val trip = tablet.notes.note("Trip")
        val before = checkNotNull(tablet.notes.database.notes().find(trip))
        tablet.notes.clock.advanceBy(60_000)
        val (a, b) = tablet.notes.add(trip, picked("a.jpg", 1_000), picked("b.jpg", 1_000))
        val plan = tablet.notes.note("Plan")
        val c = tablet.notes.add(plan, picked("c.jpg", 1_000)).single()
        val phone = syncingPhone()
        val room = NotesSyncFiles(phone.notes.database, phone.repository, { false }, {}, phone.notes.services.fetchFolder, mostStreamBytes = 2_500)

        // As a server could hand them out: an old version of Trip with its later files, whose streams come.
        phone.takeOne(before.copy(changeNumber = 0))
        for (file in listOf(a, b)) {
            phone.takeOne(file.copy(changeNumber = 0))
            phone.notes.store.folder.mkdirs()
            tablet.notes.store.stream(file.record.id).copyTo(phone.notes.store.stream(file.record.id))
        }
        // Then a deletion of Trip older than its files: they stay live, and show nowhere, and their streams stay.
        val deletedAt = before.record.updatedAt + 1
        phone.takeOne(NoteRules.wiped(before).copy(record = before.record.copy(updatedAt = deletedAt, deletedAt = deletedAt), changeNumber = 0))
        assertNull(phone.notes.database.attachments().find(a.record.id)?.record?.deletedAt)
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(plan)).copy(changeNumber = 0))
        phone.takeOne(c.copy(changeNumber = 0))

        assertFalse("the streams that show nowhere still count: no room for a third", room.wantsStream(c.record.id))
    }

    @Test
    fun aFetchThatStopsCountsItsFilesWholeSizeSoUnfinishedFetchesCannotPassTheRoom() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val added = tablet.notes.add(id, picked("a.jpg", 1_000), picked("b.jpg", 1_000), picked("c.jpg", 1_000))
        tablet.sendStreams(*added.map { it.record.id }.toTypedArray())
        val phone = syncingPhone()
        phone.take(tablet.batch())
        val services = phone.notes.services
        val room = NotesSyncFiles(
            phone.notes.database, phone.repository, { false }, {},
            mostStreamBytes = 2_500, fetchFolder = services.fetchFolder,
        )
        val (a, b, c) = added.map { it.record.id }

        // As a server that never hands out the last bytes: two fetches stop part way.
        for (fileId in listOf(a, b)) {
            phone.client.streams(phone.call, ByteArrayOutputStream())
            checkNotNull(phone.client.writeStream(phone.call, fileId, 0)).use { it.write(ByteArray(100)) }
        }
        assertFalse("each stopped fetch counts its whole file: no room for a third", room.wantsStream(c))
        assertTrue("a fetch goes on: it is not counted twice", room.wantsStream(a))
    }

    @Test
    fun theAppItselfCountsTheFetchesUnderWayAgainstItsGigabyte() = runBlocking<Unit> {
        val tablet = syncingPhone()
        val id = tablet.notes.note("Trip")
        val file = tablet.notes.add(id, picked("a.jpg", 1_000)).single()
        val phone = syncingPhone()
        phone.takeOne(checkNotNull(tablet.notes.database.notes().find(id)).copy(changeNumber = 0))
        // Files of 25 MB, the largest there are: 40 of them are 1 GB.
        val ids = List(41) { UUID.randomUUID().toString() }
        for (fileId in ids) phone.takeOne(file.copy(record = file.record.copy(id = fileId), changeNumber = 0, size = NoteLimits.MOST_FILE_BYTES))
        val services = phone.notes.services
        services.fetchFolder.mkdirs()
        for (fileId in ids.take(39)) File(services.fetchFolder, fileId).writeBytes(ByteArray(1))

        assertTrue("39 fetches have begun: the next file still fits", services.syncContent.files.wantsStream(ids.last()))
        File(services.fetchFolder, ids[39]).writeBytes(ByteArray(1))
        assertFalse("40 have begun: no file fits beside them", services.syncContent.files.wantsStream(ids.last()))
    }

    @Test
    fun aStreamThatIsHereAndIsFetchedAgainIsNotCountedTwice() = runBlocking<Unit> {
        val phone = syncingPhone()
        val id = phone.notes.note("Trip")
        val (a, b) = phone.notes.add(id, picked("a.jpg", 1_000), picked("b.jpg", 1_000))
        val room = NotesSyncFiles(phone.notes.database, phone.repository, { false }, {}, phone.notes.services.fetchFolder, mostStreamBytes = 2_500)

        // As sync asks for a stream that does not fit its hash: the new one takes the place of the one that is here.
        assertTrue(room.wantsStream(a.record.id))
        assertTrue(room.wantsStream(b.record.id))
    }

    @Test
    fun theChangesOfBothTablesComeLowestChangeNumberFirstAndEachRecordSaysWhatItIs() = runBlocking<Unit> {
        val phone = syncingPhone()
        val first = phone.notes.note("Trip")
        val file = phone.notes.add(first, picked("ticket.jpg", 1_000)).single()
        val content = phone.notes.services.syncContent

        val all = content.changesSince(0, 100)
        assertEquals(all.map { it.changeNumber }.sorted(), all.map { it.changeNumber })
        assertEquals(setOf(first, file.record.id), all.map { it.id }.toSet())
        assertEquals(1, content.changesSince(0, 1).size)
        assertTrue(content.wipes)

        val note = checkNotNull(content.find(first))
        assertFalse(note.isFile)
        val found = checkNotNull(content.find(file.record.id))
        assertTrue(found.isFile)
        assertEquals(StreamLength.of(file.size), found.streamLength)
        assertEquals("the file key names the key that sync seals with", phone.call.serverKeyId, found.wrappedKeyId)
        assertTrue(content.files.hasStream(file.record.id, StreamLength.of(file.size)))
        assertFalse(content.files.hasStream(file.record.id, StreamLength.of(file.size) + 1))

        phone.repository.wipe(checkNotNull(phone.repository.deleteNote(first)))
        val wiped = checkNotNull(content.find(file.record.id))
        assertTrue(wiped.wiped)
        assertNull(wiped.streamLength)
        assertNull(wiped.wrappedKeyId)
        assertTrue(checkNotNull(content.find(first)).wiped)
        assertNull(content.find("44444444-4444-4444-8444-000000000009"))
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() {
        val phone = syncingPhone()
        val fields = RecordFields("44444444-4444-4444-8444-000000000001", 100, 100, null)
        val note = NotesBackupCodec.encode(NoteEntity(fields, 0, title = "Trip", body = "Passport", pinned = false, fileChanges = 0))
        val content = phone.notes.services.syncContent
        assertEquals(fields.id, content.read(1, note)?.id)
        assertNull("another data version", content.read(2, note))
        assertNull("another type", content.read(1, BackupRecord("task", fields, note.content)))
        assertNull("another length", content.read(1, BackupRecord(NoteEntity.TABLE, fields, note.content + 0)))
        assertNull("an ID that is not a version 4 UUID names no stream", content.read(1, BackupRecord(NoteEntity.TABLE, fields.copy(id = "../keys"), note.content)))
        assertNull("a time no record holds", content.read(1, BackupRecord(NoteEntity.TABLE, fields.copy(updatedAt = -1), note.content)))
        val wipedFile = AttachmentEntity(fields.copy(deletedAt = 100), 0, fields.id, "", "", 0, ByteArray(0))
        assertNotNull("a deleted file in its wiped form", content.read(1, NotesBackupCodec.encode(wipedFile)))
        assertNull("a file in the wiped form that is not deleted", content.read(1, NotesBackupCodec.encode(wipedFile.copy(record = fields))))
    }

    /** What a backup of [phone] lists now: the `id`s of its records and of its streams. */
    private suspend fun listed(phone: Phone): Pair<List<String>, List<String>> {
        val records = mutableListOf<String>()
        val streams = mutableListOf<String>()
        NotesBackupContent(phone.notes.database, phone.repository, phone.notes.clock, TestIdSource(), phone.notes.services.filesLook).list(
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
