package app.shkriuss.feature.notes

import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupSummary
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.OlderTexts
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.testPreferences
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Notes' records and files in a backup and out of one
 * (docs/apps/notes/spec.md, "Backup contents"): the bytes of each record,
 * a backup that comes back on another phone byte for byte, the files that
 * are left out, the wipe before a backup, everything a restore refuses,
 * and which streams move in after it. Every backup here goes through
 * `Backups` of `core/backup`, with real keys, to a document of a test
 * file picker.
 */
@RunWith(RobolectricTestRunner::class)
class NotesBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(THE_TIME)
    private val phones = mutableListOf<NotesPhone>()
    private val document = TestDocuments.uri(DOCUMENT_NAME)

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() = phones.forEach { it.close() }

    /** A phone with Notes on the same clock as every other phone of the test. */
    private fun phone(): NotesPhone = NotesPhone(temporary.newFolder(), clock).also { phones += it }

    /** Two phones with the same recovery key. */
    private fun twoPhones(): Pair<NotesPhone, NotesPhone> {
        val first = phone()
        val second = phone()
        second.giveKeys(first.giveKeys())
        return first to second
    }

    private fun backUp(phone: NotesPhone, to: Uri = document): BackupStep = runBlocking { phone.services.backups.write(to) {} }

    /** Restores [from] on [phone] as Settings does: the check and its question first. */
    private fun restore(phone: NotesPhone, from: Uri = document): BackupStep = runBlocking {
        when (val question = phone.services.backups.look(from) {}) {
            is BackupStep.Question -> phone.services.backups.restore(from, question) {}
            else -> question
        }
    }

    /**
     * Restores [from] on [phone] without the check before it, as if the
     * check had taken it: the question holds what the writer said it
     * wrote ([written]). It shows what the restore refuses by itself.
     */
    private fun restoreWithoutTheCheck(phone: NotesPhone, written: ExportResult.Written, from: Uri = document): BackupStep = runBlocking {
        val backup = BackupSummary(NotesBackupContent.DATA_VERSION, written.madeAt, written.records, written.files, written.notDeleted)
        phone.services.backups.restore(from, BackupStep.Question(LocalDateTime.MIN, count = 0, backup = backup)) {}
    }

    private fun later() = clock.advanceBy(60_000)

    // The content of each record.

    @Test
    fun theContentOfEachRecordIsAsTheSpecSays() {
        val note = NoteEntity(fieldsOf(TRIP), 0, title = "Trip", body = "- [ ] Passport\n- [x] **Tickets**", pinned = true, fileChanges = 1)
        val key = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04, 0x01) + ByteArray(167) { it.toByte() }
        val file = AttachmentEntity(fieldsOf(TICKET), 0, TRIP, "ticket.jpg", "image/jpeg", 2_400_000, key)

        val noteContent = NotesBackupCodec.encode(note)
        val fileContent = NotesBackupCodec.encode(file)

        assertEquals("note", noteContent.type)
        assertEquals(
            "01" + "00000001" + "0004" + "54726970" + "00000020" + "2d205b205d2050617373706f72740a2d205b785d202a2a5469636b6574732a2a",
            noteContent.content.toHex(),
        )
        assertEquals("attachment", fileContent.type)
        assertEquals(
            "7c9e6679742540de944be07fc1f90ae7" + "0000000000249f00" + "0a" + "696d6167652f6a706567" + "000a" + "7469636b65742e6a7067" +
                "00ad" + key.toHex(),
            fileContent.content.toHex(),
        )
        assertEquals(29 + 10 + 10 + 173, fileContent.content.size)
        assertEquals(note, NotesBackupCodec.decodeNote(noteContent))
        assertEquals(file, NotesBackupCodec.decodeFile(fileContent))
    }

    @Test
    fun theWipedFormsAreAsTheSpecSays() {
        val deleted = fieldsOf(TRIP, deletedAt = THE_TIME)
        val note = NoteRules.wiped(NoteEntity(deleted, 0, title = "Trip", body = "Passport", pinned = true, fileChanges = 3))
        val file = NoteRules.wiped(AttachmentEntity(deleted.copy(id = TICKET), 0, TRIP, "ticket.jpg", "image/jpeg", 2_400_000, KEY))

        assertEquals("00" + "00000000" + "0000" + "00000000", NotesBackupCodec.encode(note).content.toHex())
        assertEquals(
            "7c9e6679742540de944be07fc1f90ae7" + "0000000000000000" + "00" + "0000" + "0000",
            NotesBackupCodec.encode(file).content.toHex(),
        )
        assertEquals(note, NotesBackupCodec.decodeNote(NotesBackupCodec.encode(note)))
        assertEquals(file, NotesBackupCodec.decodeFile(NotesBackupCodec.encode(file)))
    }

    @Test
    fun aRecordWithAValueOutsideItsLimitsIsRefused() {
        val note = NotesBackupCodec.encode(NoteEntity(fieldsOf(TRIP), 0, title = "Trip", body = "Passport", pinned = false, fileChanges = 0))
        val file = NotesBackupCodec.encode(AttachmentEntity(fieldsOf(TICKET), 0, TRIP, "ticket.jpg", "image/jpeg", 2_400, KEY))
        val noteCases = mapOf(
            "pinned 2" to note.content.copyOf().also { it[0] = 2 },
            "fileChanges below 0" to note.content.copyOf().also { it[1] = 0x80.toByte() },
            "one byte more" to note.content + 0,
            "one byte less" to note.content.copyOf(note.content.size - 1),
            "no content" to ByteArray(0),
            "a title with a line break" to noteContent(title = "Tr\nip".toByteArray()),
            "a title with a space at its end" to noteContent(title = "Trip ".toByteArray()),
            "a title of 201 characters" to noteContent(title = "a".repeat(201).toByteArray()),
            "a title longer than 800 bytes" to noteContent(title = "😀".repeat(200).toByteArray() + "a".toByteArray()),
            "a title that is not UTF-8" to noteContent(title = byteArrayOf(0xC3.toByte(), 0x28)),
            "a text with a control character" to noteContent(body = "Pass\u0007port".toByteArray()),
            "a text with \\r" to noteContent(body = "Pass\rport".toByteArray()),
            "a text of 100,001 characters" to noteContent(body = "a".repeat(100_001).toByteArray()),
            "a text that is not UTF-8" to noteContent(body = byteArrayOf(0xC3.toByte(), 0x28)),
        )
        val fileCases = mapOf(
            "one byte more" to file.content + 0,
            "one byte less" to file.content.copyOf(file.content.size - 1),
            "a note ID that is not version 4" to file.content.copyOf().also { it[6] = 0x10 },
            "a size above 25 MB" to fileContent(size = 25_000_001),
            "a size below 0" to fileContent(size = -1),
            "a type in upper case" to fileContent(type = "IMAGE/JPEG".toByteArray()),
            "a type that is not ASCII" to fileContent(type = "image/jpé".toByteArray()),
            "a type of 128 bytes" to fileContent(type = ("image/" + "a".repeat(122)).toByteArray()),
            "a type of 2 characters" to fileContent(type = "a/".toByteArray()),
            "no name" to fileContent(name = ByteArray(0)),
            "a name with a line break" to fileContent(name = "ticket\n.jpg".toByteArray()),
            "a name of 256 characters" to fileContent(name = "a".repeat(256).toByteArray()),
            "a name with a space at its end" to fileContent(name = "ticket.jpg ".toByteArray()),
            "a name that is not UTF-8" to fileContent(name = byteArrayOf(0xC3.toByte(), 0x28)),
            "a key that is not a wrapped file key" to fileContent(key = KEY.copyOf().also { it[4] = 2 }),
            "a key of 49 bytes" to fileContent(key = KEY.copyOf(49)),
            "a key of 1,025 bytes" to fileContent(key = KEY + ByteArray(1_025 - KEY.size)),
            "the wiped form, not deleted" to fileContent(size = 0, type = ByteArray(0), name = ByteArray(0), key = ByteArray(0)),
        )

        noteCases.forEach { (why, content) -> assertRefused(why) { NotesBackupCodec.decodeNote(BackupRecord("note", note.fields, content)) } }
        fileCases.forEach { (why, content) -> assertRefused(why) { NotesBackupCodec.decodeFile(BackupRecord("attachment", file.fields, content)) } }
        val deleted = file.fields.copy(deletedAt = THE_TIME)
        assertRefused("a deleted file that is partly wiped") {
            NotesBackupCodec.decodeFile(BackupRecord("attachment", deleted, fileContent(name = ByteArray(0), type = ByteArray(0), size = 0)))
        }
        assertRefused("a time no record can hold") {
            NotesBackupCodec.decodeNote(BackupRecord("note", note.fields.copy(updatedAt = -1), note.content))
        }
        assertRefused("another type") { NotesBackupCodec.decodeNote(BackupRecord("attachment", note.fields, note.content)) }
        assertRefused("another type") { NotesBackupCodec.decodeFile(BackupRecord("note", file.fields, file.content)) }
    }

    private fun assertRefused(why: String, decode: () -> Unit) {
        try {
            decode()
            fail("$why is taken")
        } catch (_: UnreadableBackupException) {
            // Refused, as it must be.
        }
    }

    // A backup and a restore.

    @Test
    fun aBackupComesBackOnAnotherPhoneWithEveryNoteAndFileByteForByte() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip", "- [ ] Passport")
        first.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 3 * 1_048_560, type = "application/pdf"), picked("empty.txt", 0))
        val shop = first.note("Shopping", "Milk")
        runBlocking { first.repository.setPinned(shop, shownPinned = false) }

        assertEquals(BackupStep.Written(count = 2, files = 3, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(first.notes().map { it.copy(changeNumber = 0) }.toSet(), second.notes().map { it.copy(changeNumber = 0) }.toSet())
        assertEquals(first.files().map { it.copy(changeNumber = 0) }.toSet(), second.files().map { it.copy(changeNumber = 0) }.toSet())
        first.filesOf(trip).zip(second.filesOf(trip)).forEach { (here, there) ->
            assertEquals(FileState.READY, second.stateOf(there))
            assertArrayEquals(first.read(here), second.read(there))
        }
        val before = second.notes() to second.files()
        assertEquals("restoring twice changes nothing", BackupStep.Restored, restore(second))
        assertEquals(before, second.notes() to second.files())
    }

    @Test
    fun aBackupOfMoreNotesThanAreReadAtATimeHoldsEveryOneAndComesBackWhole() {
        val (first, second) = twoPhones()
        val ids = (1..45).map { first.note("Note $it", "Text $it") }
        // A note that changed has the highest change number, so it comes last, after the notes made later.
        assertEquals(Saved.WRITTEN, runBlocking { first.repository.save(ids[2], "Note 3", "Changed") })

        assertEquals(BackupStep.Written(count = 45, files = 0, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(45, second.notes().size)
        assertEquals(first.notes().map { it.copy(changeNumber = 0) }.toSet(), second.notes().map { it.copy(changeNumber = 0) }.toSet())
    }

    @Test
    fun aBackupOfMoreFileRecordsThanAreReadAtATimeHoldsEveryOneAndComesBackWhole() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        // Records of files whose streams are not on this phone: a backup lists them and leaves their streams out.
        runBlocking {
            repeat(520) { number ->
                val fileId = first.repository.reserveFileId()
                val key = NoteLimits.WRAPPED_KEY_START + ByteArray(NoteLimits.WRAPPED_KEY_LENGTH.first - NoteLimits.WRAPPED_KEY_START.size)
                assertEquals(FileAdded.ADDED, first.repository.addFile(trip, fileId, "file$number.pdf", "application/pdf", 1_000, key))
                first.repository.releaseFileId(fileId)
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 0, leftOut = 520), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(520, second.files().size)
        assertEquals(first.files().map { it.copy(changeNumber = 0) }.toSet(), second.files().map { it.copy(changeNumber = 0) }.toSet())
    }

    @Test
    fun aFileThatIsNotOnThePhoneOrIsDamagedIsLeftOutAndItsRecordGoesIn() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        val (ticket, map, photo) = first.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000), picked("photo.jpg", 700))
        first.store.stream(ticket.record.id).delete()
        RandomAccessFile(first.store.stream(map.record.id), "rw").use { it.setLength(it.length() - 1) }

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 2), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        val restored = second.filesOf(trip).associateBy { it.record.id }
        assertEquals(setOf(ticket.record.id, map.record.id, photo.record.id), restored.keys)
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(ticket.record.id)))
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(map.record.id)))
        assertArrayEquals(first.read(photo), second.read(restored.getValue(photo.record.id)))
    }

    @Test
    fun theTimesThatNotes100StoredOutsideTheLimitsAreRepairedBeforeABackupSoItCanBeUsed() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip", "Passport")
        val ticket = first.add(trip, picked("ticket.jpg", 2_400)).single().record.id
        val gone = first.note("Gone", "Secret")
        runBlocking { first.repository.wipe(checkNotNull(first.repository.deleteNote(gone))) }
        val last = RecordTimes.LAST_MILLIS
        // What Notes 1.0.0 could store while the clock was before 1970 or past the year 9999.
        runBlocking {
            first.database.useWriterConnection {
                it.executeSQL("UPDATE note SET createdAt = -1, updatedAt = -1 WHERE id = '$trip'")
                it.executeSQL("UPDATE attachment SET updatedAt = ${Long.MAX_VALUE} WHERE id = '$ticket'")
                it.executeSQL("UPDATE note SET updatedAt = ${last + 1}, deletedAt = ${last + 1} WHERE id = '$gone'")
            }
        }

        val now = first.clock.nowMillis

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        val notes = first.notes().associateBy { it.record.id }
        assertEquals(RecordFields(trip, 0, 0, null), notes.getValue(trip).record)
        assertEquals("Passport", notes.getValue(trip).body)
        assertEquals("a time past the year 9999 becomes now", now, notes.getValue(gone).record.updatedAt)
        assertEquals(now, notes.getValue(gone).record.deletedAt)
        assertEquals(now, first.files().single().record.updatedAt)
        assertEquals(first.notes().map { it.copy(changeNumber = 0) }.toSet(), second.notes().map { it.copy(changeNumber = 0) }.toSet())
        assertEquals(first.files().map { it.copy(changeNumber = 0) }.toSet(), second.files().map { it.copy(changeNumber = 0) }.toSet())
    }

    @Test
    fun textsThatAnOlderVersionStoredOutsideTheLimitsAreRepairedBeforeABackupSoItCanBeUsed() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip", " Passport\n")
        val list = first.note("List", "\tMilk")
        val (ticket, unnamed) = first.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 500)).map { it.record.id }
        // What SQLite made of "U+FEFF Trip", "U+FEFF ticket.jpg" and a lone U+FEFF.
        olderText(first, "note", "title", trip, " Trip")
        olderText(first, "attachment", "name", ticket, "\u3000ticket.jpg")
        olderText(first, "attachment", "name", unnamed, "")
        val before = first.notes().associateBy { it.record.id }
        val filesBefore = first.files().associateBy { it.record.id }

        assertEquals(BackupStep.Written(count = 2, files = 2, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        val after = first.notes().associateBy { it.record.id }
        val files = first.files().associateBy { it.record.id }
        assertEquals("the edit time and the text stay", before.getValue(trip).copy(title = "Trip"),
            after.getValue(trip).copy(changeNumber = before.getValue(trip).changeNumber))
        assertTrue("a new change number, so sync sends it", after.getValue(trip).changeNumber > filesBefore.values.maxOf { it.changeNumber })
        assertEquals("a note within the limits is left alone", before.getValue(list), after.getValue(list))
        assertEquals(listOf("ticket.jpg", "?"), listOf(ticket, unnamed).map { files.getValue(it).name })
        assertEquals(filesBefore.mapValues { it.value.record }, files.mapValues { it.value.record })
        assertEquals(first.notes().map { it.copy(changeNumber = 0) }.toSet(), second.notes().map { it.copy(changeNumber = 0) }.toSet())
        assertEquals(first.files().map { it.copy(changeNumber = 0) }.toSet(), second.files().map { it.copy(changeNumber = 0) }.toSet())
    }

    @Test
    fun everyTextThatAnOlderVersionCouldStoreIsWithinTheLimitsAfterTheSweep() {
        val phone = phone()
        val typed = OlderTexts.typed(200)
        val titles = typed.map(NoteText::savedTitle).filter(NoteRules::isTitle)
        val bodies = typed.map(NoteText::body).filter(NoteRules::isBody)
        val names = typed.map { FileText.name(it, "File") }
        OlderTexts.stored(titles).forEach { olderText(phone, "note", "title", phone.note("Trip"), it) }
        OlderTexts.stored(bodies).forEach { olderText(phone, "note", "body", phone.note("Trip"), it) }
        OlderTexts.stored(names).forEach { addFileRow(phone, it) }
        val broken = phone.notes().count { !NoteRules.isStored(it) } to phone.files().count { !NoteRules.isStored(it) }
        assertTrue("$broken are outside the limits", broken.first > titles.size / 4 && broken.second > names.size / 4)
        var pokes = 0
        val poking = NotesRepository(phone.database, phone.clock, IdSource.RandomUuid, phone.store, changed = { pokes++ })

        runBlocking { poking.sweep(NoUndo) }

        assertEquals("the Sync app is poked once, so the repaired texts go out", 1, pokes)
        assertEquals(emptyList<String>(), phone.notes().filterNot(NoteRules::isStored).map { it.title + it.body })
        assertEquals(emptyList<String>(), phone.files().filterNot(NoteRules::isStored).map { it.name })
        runBlocking { poking.sweep(NoUndo) }
        assertEquals("nothing is left to repair", 1, pokes)
    }

    @Test
    fun textsThatStartWithAnInvisibleCharacterAreStoredAsTypedAndTheirBackupCanBeUsed() {
        val (first, second) = twoPhones()
        val texts = listOf("\uFEFF Trip", "\uFEFF", "\uFFFE Trip")
        texts.forEach { text -> first.add(first.note(text, text), picked(text, 700)) }

        assertEquals(texts.map { it to it }.toSet(), first.notes().map { it.title to it.body }.toSet())
        assertEquals(texts.toSet(), first.files().map { it.name }.toSet())
        assertEquals(BackupStep.Written(count = 3, files = 3, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))
        assertEquals(first.notes().map { it.copy(changeNumber = 0) }.toSet(), second.notes().map { it.copy(changeNumber = 0) }.toSet())
    }

    @Test
    fun theRecordsOfABackupThatAnOlderVersionMadeWithSuchTextsAreTakenWithTheTextsCleaned() {
        val checks = NotesBackupChecks(NotesBackupContent.DATA_VERSION)
        val note = NoteEntity(fieldsOf(TRIP), 0, title = " Trip", body = " Passport\n", pinned = true, fileChanges = 2)
        val file = AttachmentEntity(fieldsOf(TICKET), 0, TRIP, "\u3000ticket.jpg", "image/jpeg", 2_400, KEY)
        val unnamed = AttachmentEntity(fieldsOf(UUID.randomUUID().toString()), 0, TRIP, "", "image/jpeg", 2_400, KEY)
        val wiped = NoteRules.wiped(AttachmentEntity(fieldsOf(UUID.randomUUID().toString(), deletedAt = THE_TIME), 0, TRIP, "a", "image/jpeg", 2_400, KEY))

        assertEquals("the text of a note may start with a space", note.copy(title = "Trip"), checks.take(NotesBackupCodec.encode(note)))
        assertEquals(listOf("ticket.jpg", "?", ""), listOf(file, unnamed, wiped).map { (checks.take(NotesBackupCodec.encode(it)) as AttachmentEntity).name })

        assertThrows("sync refuses it", UnreadableBackupException::class.java) { NotesBackupCodec.decodeNote(NotesBackupCodec.encode(note)) }
        listOf(file, unnamed).forEach {
            assertThrows("sync refuses it", UnreadableBackupException::class.java) { NotesBackupCodec.decodeFile(NotesBackupCodec.encode(it)) }
        }
        val broken = NotesBackupCodec.encode(note.copy(title = " Tr\nip"))
        assertThrows("nothing else is cleaned", UnreadableBackupException::class.java) { NotesBackupChecks(NotesBackupContent.DATA_VERSION).take(broken) }
    }

    private fun olderText(phone: NotesPhone, table: String, column: String, id: String, text: String) = runBlocking {
        phone.database.useWriterConnection { it.executeSQL("UPDATE $table SET $column = ${OlderTexts.sql(text)} WHERE id = '$id'") }
    }

    /** The record of a file with [name], as an older version stored it. Its stream is not on the phone. */
    private fun addFileRow(phone: NotesPhone, name: String) = runBlocking {
        val id = UUID.randomUUID().toString()
        val writer = RecordWriter(phone.database, phone.database.attachments(), clock, IdSource.RandomUuid)
        writer.takeFromBackup(AttachmentEntity(fieldsOf(id), 0, TRIP, "ticket.jpg", "image/jpeg", 2_400, KEY))
        olderText(phone, "attachment", "name", id, name)
    }

    @Test
    fun theDeletedRecordsAreWipedBeforeABackupSoItHoldsNoDeletedContent() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip", "Passport")
        val ticket = first.add(trip, picked("ticket.jpg", 2_400)).single()
        // Deleted, and the phone stopped before its Undo ended: nothing is wiped yet.
        runBlocking { first.repository.deleteNote(trip) }

        assertEquals(BackupStep.Written(count = 0, files = 0, leftOut = 0), backUp(first))
        assertFalse("the stream went with the wipe", first.store.has(ticket.record.id))
        assertEquals(BackupStep.Restored, restore(second))

        val note = second.notes().single()
        val file = second.files().single()
        assertTrue(note.record.isDeleted && NoteRules.isWiped(note))
        assertTrue(file.record.isDeleted && NoteRules.isWiped(file))
    }

    /** A backup of [phone] stops because of a deleted record that is not wiped, before it was given anything. */
    private fun assertNothingIsListed(phone: NotesPhone) {
        val content = NotesBackupContent(phone.database, phone.repository, clock, IdSource.RandomUuid, phone.services.filesLook)
        val sink = object : BackupSink by NoSink {
            override suspend fun record(record: BackupRecord) = error("a record was listed")
        }
        assertThrows(NotWipedException::class.java) { runBlocking { content.list(sink) } }
    }

    @Test
    fun aBackupStopsWhenADeletedRecordStillHoldsItsContent() {
        // A note without a file, and a file whose note stays, each alone: each stops the listing until the sweep wipes it.
        val phone = phone().also { it.giveKeys() }
        val shop = phone.note("Shopping", "Milk")
        runBlocking { phone.repository.deleteNote(shop) }
        assertNothingIsListed(phone)
        assertTrue(runBlocking { phone.repository.sweep(phone.services.snackbars) })

        val ticket = phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400)).single()
        runBlocking { RecordWriter(phone.database, phone.database.attachments(), clock, IdSource.RandomUuid).markDeleted(ticket.record.id) }
        assertNothingIsListed(phone)
    }

    /** The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion. */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheBackup() {
        listOf("note", "attachment").forEach { type ->
            val driver = BeforeATransaction()
            val phone = NotesPhone(temporary.newFolder(), clock, database = memoryDatabase(driver)).also { phones += it }
            phone.giveKeys()
            phone.add(phone.note("Trip", "Passport"), picked("ticket.jpg", 2_400))

            driver.next = { it.execSQL("UPDATE $type SET deletedAt = updatedAt") }
            assertNothingIsListed(phone)

            assertNull("the deletion came", driver.next)
        }
    }

    @Test
    fun aBackupStopsWhenTheFolderOfTheStreamsCannotBeListed() {
        val phone = phone().also { it.giveKeys() }
        phone.note("Trip", "Passport")
        // Something that cannot be listed stands where the folder of the streams goes: the sweep cannot tell what is in it.
        phone.store.folder.deleteRecursively()
        phone.store.folder.writeBytes(ByteArray(1))

        assertEquals(BackupStep.NotWiped, backUp(phone))
        assertFalse("no backup is written", TestDocuments.file(DOCUMENT_NAME).exists())
    }

    @Test
    fun theCheckAndARestoreRefuseABackupWhoseRecordsAndFilesDoNotFitAndNothingChanges() {
        val phone = phone().also { it.giveKeys() }
        val kept = phone.note("Kept")
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val trip = noteRecord(TRIP)
        val ticket = fileRecord(TICKET, TRIP, size = 2_400)
        val cases = mapOf(
            "a note ID that is there twice" to handMade(listOf(trip, trip)),
            "a file ID that is there twice" to handMade(listOf(trip, ticket, ticket)),
            "a file whose note is not in the backup" to handMade(listOf(ticket)),
            "a record ID that is not version 4" to handMade(listOf(noteRecord("7c9e6679-7425-10de-944b-e07fc1f90ae7"))),
            // A file's ID names its stream on the phone: only the form of a version 4 UUID is taken.
            "a file ID that is not version 4" to handMade(listOf(trip, fileRecord("0f1e2d3c-4b5a-1978-8695-a4b3c2d1e0ff", TRIP, size = 2_400))),
            "another record type" to handMade(listOf(trip, BackupRecord("task", fieldsOf(TICKET), ByteArray(4)))),
            "a file entry with no file record" to handMade(listOf(trip), listOf(TICKET to stream)),
            "a file entry that is there twice" to handMade(listOf(trip, ticket), listOf(TICKET to stream, TICKET to stream)),
            "a file entry of another length" to handMade(listOf(trip, ticket), listOf(TICKET to stream + 0)),
            // With its note, so that only the wiped file can be what is refused.
            "a file entry of a wiped file" to handMade(
                listOf(trip, BackupRecord("attachment", fieldsOf(TICKET, deletedAt = THE_TIME), wipedFileContent(TRIP))),
                listOf(TICKET to ByteArray(StreamLength.of(0).toInt())),
            ),
        )
        val before = phone.notes() to phone.files()

        cases.forEach { (why, content) ->
            val written = writeBackup(phone.keys.crypto, NotesServices.APP_NAME, content, clock, document)
            assertEquals("$why: the check refuses it, before the question", BackupStep.Unreadable, runBlocking { phone.services.backups.look(document) {} })
            assertEquals("$why: a restore refuses it too", BackupStep.Unreadable, restoreWithoutTheCheck(phone, written))
            assertEquals("$why: nothing changes", before, phone.notes() to phone.files())
            assertFalse("$why: no stream moves in", phone.store.has(TICKET))
        }
        assertEquals("Kept", phone.notes().single { it.record.id == kept }.title)
    }

    @Test
    fun aRestoreBringsMoreFilesThanAnAddWouldLetANoteHold() {
        val phone = phone().also { it.giveKeys() }
        // 21 files of one note, each with its stream: a count stops only Add a file, never a restore.
        val ids = List(NoteLimits.MOST_FILES_PER_NOTE + 1) { "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0%02x".format(it) }
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        writeBackup(
            phone.keys.crypto,
            NotesServices.APP_NAME,
            handMade(listOf(noteRecord(TRIP)) + ids.map { fileRecord(it, TRIP, size = 2_400) }, ids.map { it to stream }),
            clock,
            document,
        )

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals(NoteLimits.MOST_FILES_PER_NOTE + 1, phone.filesOf(TRIP).size)
        assertTrue("Each stream moved in", ids.all { phone.store.isWhole(it, 2_400) })
    }

    @Test
    fun afterARestoreAFileOlderThanItsDeletedNoteGoesWithTheNotesTimeAndOneAsNewAsTheDeletionStays() {
        val phone = phone().also { it.giveKeys() }
        val deletedAt = backUpANoteDeletedAfterAFileWasAdded(phone)

        assertEquals(BackupStep.Restored, restore(phone))

        val files = phone.files().associateBy { it.record.id }
        val ticket = files.getValue(TICKET)
        assertEquals("the note's time, not the clock's", RecordFields(TICKET, THE_TIME, deletedAt, deletedAt), ticket.record)
        assertTrue(NoteRules.isWiped(ticket))
        assertFalse(phone.store.has(TICKET))
        val map = files.getValue(MAP)
        assertFalse("written with the note's time, it would lose the tie in sync: it stays as it came", map.record.isDeleted)
        assertTrue(phone.store.has(MAP))
        assertTrue("its note is deleted, so it shows nowhere", NoteRules.isWiped(checkNotNull(phone.notes().single())))
    }

    /**
     * Writes, with the keys of [phone], a backup of another copy of Notes
     * that deleted the note TRIP after its file TICKET was added. Its file
     * MAP has the very time of the deletion. Returns that time.
     */
    private fun backUpANoteDeletedAfterAFileWasAdded(phone: NotesPhone): Long {
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val deletedAt = THE_TIME + 2
        writeBackup(
            phone.keys.crypto,
            NotesServices.APP_NAME,
            handMade(
                listOf(
                    BackupRecord("note", fieldsOf(TRIP, later = 2, deletedAt = deletedAt), noteContent()),
                    fileRecord(TICKET, TRIP, size = 2_400),
                    BackupRecord("attachment", RecordFields(MAP, THE_TIME, deletedAt, null), fileContent(size = 2_400, noteId = TRIP)),
                ),
                listOf(TICKET to stream, MAP to stream),
            ),
            clock,
            document,
        )
        return deletedAt
    }

    @Test
    fun aFileThatCannotMoveInButGoesWithItsDeletedNoteEndsAsAnyRestore() {
        val phone = phone().also { it.giveKeys() }
        val deletedAt = backUpANoteDeletedAfterAFileWasAdded(phone)
        // The ticket's rename fails. The sweep then deletes it with its note, so a second restore would bring nothing.
        val inTheWay = phone.store.stream(TICKET).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.Restored, restore(phone))

        val files = phone.files().associateBy { it.record.id }
        val ticket = files.getValue(TICKET)
        assertEquals(RecordFields(TICKET, THE_TIME, deletedAt, deletedAt), ticket.record)
        assertTrue(NoteRules.isWiped(ticket))
        assertTrue("the other file moved in", phone.store.isWhole(MAP, 2_400))
    }

    @Test
    fun aRestoreThatCannotReadItsFilesAfterTheSweepStillSaysSomeAreLeft() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        val (ticket) = first.add(trip, picked("ticket.jpg", 2_400))
        backUp(first)
        val inTheWay = second.store.stream(ticket.record.id).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { second.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(second) }
        eventually { second.notes().isNotEmpty() }
        // From now on the files cannot be read: not by the sweep, and not when the restore asks which are still there.
        second.database.refuseReadsOf("attachment")
        second.repository.streams.unlock()

        // Not "Nothing in Notes has changed": the notes are restored.
        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals(listOf("Trip"), second.notes().map { it.title })
    }

    @Test
    fun aStreamMovesInOnlyForAFileThatIsNotDeletedAndHasNoWholeStream() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        val (ticket, map, photo) = first.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000), picked("photo.jpg", 700))
        backUp(first)
        restore(second)
        // On the second phone: one stream gone, one cut, and one file removed and wiped, a newer edit than the backup's.
        second.store.stream(ticket.record.id).delete()
        RandomAccessFile(second.store.stream(map.record.id), "rw").use { it.setLength(10) }
        later()
        runBlocking { second.repository.wipe(checkNotNull(second.repository.removeFile(photo.record.id))) }

        assertEquals(BackupStep.Restored, restore(second))

        val files = second.files().associateBy { it.record.id }
        assertArrayEquals("the same record, with no stream: it moves in", first.read(ticket), second.read(files.getValue(ticket.record.id)))
        assertArrayEquals("a stream of another length is replaced", first.read(map), second.read(files.getValue(map.record.id)))
        val removed = files.getValue(photo.record.id)
        assertTrue("the newer removal stays", removed.record.isDeleted && NoteRules.isWiped(removed))
        assertFalse("its stream does not come back", second.store.has(photo.record.id))
    }

    /**
     * **Undo** makes a file's record newer than the one in the backup, but
     * the file keeps its key and its bytes: the stream of the backup is
     * still its stream.
     */
    @Test
    fun aMissingFileThatWasRemovedAndBroughtBackComesBackFromABackup() {
        val phone = phone().also { it.giveKeys() }
        val trip = phone.note("Trip")
        val (ticket, map, photo) = phone.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000), picked("photo.jpg", 700))
        val bytes = listOf(ticket, map, photo).associate { it.record.id to phone.read(it) }
        backUp(phone)
        // One stream is gone and one is cut. The third is whole, with other bytes than the backup's, to show that it stays.
        phone.store.stream(ticket.record.id).delete()
        RandomAccessFile(phone.store.stream(map.record.id), "rw").use { it.setLength(10) }
        val whole = ByteArray(StreamLength.of(700).toInt()) { 7 }
        phone.store.stream(photo.record.id).writeBytes(whole)
        later()
        runBlocking {
            listOf(ticket, map, photo).forEach { file ->
                assertTrue(phone.repository.undo(checkNotNull(phone.repository.removeFile(file.record.id))))
            }
        }
        val before = phone.notes() to phone.files()
        assertTrue("Undo made every record newer", phone.files().all { it.record.updatedAt > photo.record.updatedAt })
        assertEquals(FileState.NOT_ON_PHONE, phone.stateOf(phone.filesOf(trip).single { it.record.id == ticket.record.id }))

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the newer records stay as they are", before, phone.notes() to phone.files())
        val files = phone.files().associateBy { it.record.id }
        assertArrayEquals("the missing stream moves in", bytes.getValue(ticket.record.id), phone.read(files.getValue(ticket.record.id)))
        assertArrayEquals("a stream of another length is replaced", bytes.getValue(map.record.id), phone.read(files.getValue(map.record.id)))
        assertArrayEquals("a whole stream is not", whole, phone.store.stream(photo.record.id).readBytes())
    }

    @Test
    fun aMissingFileOfANoteThatWasDeletedAndBroughtBackComesBackFromABackup() {
        val phone = phone().also { it.giveKeys() }
        val trip = phone.note("Trip")
        val ticket = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        val bytes = phone.read(ticket)
        backUp(phone)
        phone.store.stream(ticket.record.id).delete()
        later()
        runBlocking { assertTrue(phone.repository.undo(checkNotNull(phone.repository.deleteNote(trip)))) }

        assertEquals(BackupStep.Restored, restore(phone))

        val restored = phone.filesOf(trip).single()
        assertEquals(FileState.READY, phone.stateOf(restored))
        assertArrayEquals(bytes, phone.read(restored))
    }

    @Test
    fun aMissingFileThatWasBroughtBackAndCannotMoveInIsNamedInTheEnding() {
        val phone = phone().also { it.giveKeys() }
        val trip = phone.note("Trip")
        val ticket = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        val bytes = phone.read(ticket)
        backUp(phone)
        later()
        runBlocking { assertTrue(phone.repository.undo(checkNotNull(phone.repository.removeFile(ticket.record.id)))) }
        // A folder that is not empty stands where the stream goes, so its rename fails.
        val inTheWay = phone.store.stream(ticket.record.id).apply {
            delete()
            mkdirs()
        }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.RestoredFilesLeft, restore(phone))

        inTheWay.deleteRecursively()
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(phone))
        assertArrayEquals(bytes, phone.read(phone.filesOf(trip).single()))
    }

    /** A file's `id` has one content for good, so no Notes writes such a backup. If one comes, its stream is not the file's. */
    @Test
    fun aStreamThatIsNotAsLongAsTheStoredRecordSaysDoesNotMoveIn() {
        val phone = phone().also { it.giveKeys() }
        val newer = BackupRecord("attachment", RecordFields(TICKET, THE_TIME, THE_TIME + 2, null), fileContent(size = 700))
        writeBackup(phone.keys.crypto, NotesServices.APP_NAME, handMade(listOf(noteRecord(TRIP), newer)), clock, document)
        assertEquals(BackupStep.Restored, restore(phone))
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val older = handMade(listOf(noteRecord(TRIP), fileRecord(TICKET, TRIP, size = 2_400)), listOf(TICKET to stream))
        writeBackup(phone.keys.crypto, NotesServices.APP_NAME, older, clock, document)

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the newer record stays", 700L, phone.files().single().size)
        assertFalse(phone.store.has(TICKET))
    }

    @Test
    fun aFileThatAReadFoundDamagedIsReadyOnceARestoreBringsItsWholeStream() {
        val phone = phone().also { it.giveKeys() }
        val trip = phone.note("Trip")
        val map = phone.add(trip, picked("map.pdf", 5_000)).single()
        val bytes = phone.read(map)
        backUp(phone)
        RandomAccessFile(phone.store.stream(map.record.id), "rw").use { it.setLength(it.length() - 1) }
        // A read meets the damage, and the reader remembers it while Notes runs.
        assertTrue(runCatching { phone.read(map) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(map))
        val movedInBefore = phone.services.reader.streamsMovedIn.value

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the stream that moved in is whole", FileState.READY, phone.stateOf(map))
        assertArrayEquals(bytes, phone.read(map))
        assertEquals("an open note reads the states of its files again", movedInBefore + 1, phone.services.reader.streamsMovedIn.value)
    }

    @Test
    fun aStreamThatLandsWhileItsMoveThrowsAfterwardsAlsoEndsTheDamageAReadFound() {
        val phone = phone().also { it.giveKeys() }
        val trip = phone.note("Trip")
        val map = phone.add(trip, picked("map.pdf", 5_000)).single()
        val bytes = phone.read(map)
        val whole = temporary.newFile().also { phone.store.stream(map.record.id).copyTo(it, overwrite = true) }
        RandomAccessFile(phone.store.stream(map.record.id), "rw").use { it.setLength(it.length() - 1) }
        assertTrue(runCatching { phone.read(map) }.isFailure)
        val records = listOf(NotesBackupCodec.encode(phone.notes().single()), NotesBackupCodec.encode(phone.files().single()))
        // The rename lands, and then what follows it throws, as a flush of the folder that fails.
        val file = object : CheckedFile {
            override val id = map.record.id
            override val length = whole.length()

            override fun open(): InputStream = whole.inputStream()

            override fun moveTo(target: File) {
                check(whole.renameTo(target))
                throw IOException("The folder could not be flushed")
            }
        }
        val backup = object : CheckedBackup {
            override val dataVersion = NotesBackupContent.DATA_VERSION
            override val madeAt = phone.clock.nowMillis()
            override val recordCount = records.size.toLong()
            override val fileCount = 1L

            override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

            override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = action(file)
        }
        val content = NotesBackupContent(phone.database, phone.repository, phone.clock, IdSource.RandomUuid, phone.services.filesLook)

        runBlocking { content.restore(backup) }

        assertEquals("the stream is whole, so it moved in", FileState.READY, phone.stateOf(map))
        assertArrayEquals(bytes, phone.read(map))
    }

    @Test
    fun aFileThatCannotMoveInIsNamedInTheEndingAndRestoringAgainBringsIt() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        val (ticket, map) = first.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000))
        backUp(first)
        // A folder that is not empty stands where the ticket's stream goes on the second phone, so its rename fails.
        val inTheWay = second.store.stream(ticket.record.id).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.RestoredFilesLeft, restore(second))

        assertEquals(listOf("Trip"), second.notes().map { it.title })
        val files = second.files().associateBy { it.record.id }
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(files.getValue(ticket.record.id)))
        assertArrayEquals("the other file moved in", first.read(map), second.read(files.getValue(map.record.id)))

        inTheWay.deleteRecursively()
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(second))
        assertArrayEquals(first.read(ticket), second.read(second.files().single { it.record.id == ticket.record.id }))
    }

    @Test
    fun aRestoreWhoseListOfFilesCannotBeReadKeepsItsRecordsSweepsAndSaysSo() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        first.add(trip, picked("ticket.jpg", 2_400))
        backUp(first)
        // A stream that no record names: the sweep after a restore removes it.
        val stray = second.store.stream(UUID.randomUUID().toString()).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(10))
        }
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { second.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(second) }
        eventually { second.notes().isNotEmpty() }
        // Now the list of the staged streams can no longer be read.
        second.stagingFolder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        second.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals(listOf("Trip"), second.notes().map { it.title })
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(second.files().single()))
        assertFalse("the sweep ran", stray.exists())
    }

    @Test
    fun aWipedNoteComesBackWithTheNewerEditOfAnotherCopyAndOnlyItsNewerFiles() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip", "Passport")
        val ticket = first.add(trip, picked("ticket.jpg", 2_400)).single()
        backUp(first)
        restore(second)
        later()
        // The second phone deletes the note, and its Undo ends: the note and its file are wiped.
        runBlocking { second.repository.wipe(checkNotNull(second.repository.deleteNote(trip))) }
        later()
        // Later, the first phone edits the note and adds a file to it.
        runBlocking { first.repository.save(trip, "Trip", "Passport, tickets") }
        val map = first.add(trip, picked("map.pdf", 5_000)).single { it.record.id != ticket.record.id }
        backUp(first)

        assertEquals(BackupStep.Restored, restore(second))

        val note = second.notes().single()
        assertFalse(note.record.isDeleted)
        assertEquals("Passport, tickets", note.body)
        val files = second.files().associateBy { it.record.id }
        assertArrayEquals("the newer file comes back", first.read(map), second.read(files.getValue(map.record.id)))
        val old = files.getValue(ticket.record.id)
        assertTrue("the file the other copy did not touch stays deleted and wiped", old.record.isDeleted && NoteRules.isWiped(old))
        assertNull(second.filesOf(trip).singleOrNull { it.record.id == ticket.record.id })
    }

    @Test
    fun aBackupAndARestoreTellHowFarTheyHaveCome() {
        val (first, second) = twoPhones()
        val trip = first.note("Trip")
        first.add(trip, picked("map.pdf", 3 * 1_048_560), picked("ticket.jpg", 2_400))
        val writing = mutableListOf<BackupStep>()
        val restoring = mutableListOf<BackupStep>()

        val written = runBlocking { first.services.backups.write(document) { writing += it } }
        val question = runBlocking { second.services.backups.look(document) { restoring += it } } as BackupStep.Question
        val restored = runBlocking { second.services.backups.restore(document, question) { restoring += it } }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 0), written)
        assertEquals(BackupStep.Restored, restored)
        val percents = writing.filterIsInstance<BackupStep.Writing>().map { it.percent }
        assertEquals("writing starts at 0 once the files are counted", listOf(null, 0), percents.take(2))
        assertEquals(100, percents.last())
        assertTrue("it only goes up", percents.filterNotNull().zipWithNext().all { (before, after) -> after >= before })
        assertEquals("then the check, up to 100", 100, writing.filterIsInstance<BackupStep.Checking>().last().percent)
        assertEquals(100, restoring.filterIsInstance<BackupStep.Checking>().last().percent)
        assertEquals(100, restoring.filterIsInstance<BackupStep.Restoring>().last().percent)
    }

    @Test
    fun whatAStoppedRestoreLeftIsDeletedOffTheThreadThatStartsNotes() {
        val folder = temporary.newFolder()
        val leftover = File(folder, "no-backup/shk-restore/a-stopped-restore/file-0").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(1_000))
        }
        val held = Held()
        val phone = NotesPhone(folder, clock, held.dispatcher).also { phones += it }

        phone.services.start()

        assertTrue("start() returns before anything is deleted, as on the main thread", leftover.exists())
        held.runUntil { !leftover.exists() }
    }

    @Test
    fun atEveryStartNotesWipesWhatAStopLeftRemovesStrayStreamsAndGoesOnWithTheMoveOfTheFileKeys() {
        val phone = phone()
        val trip = phone.note("Trip", "Passport")
        val kept = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        val gone = phone.note("Gone", "Secret")
        val ofGone = phone.add(gone, picked("map.pdf", 5_000)).single()
        // Notes stops right after Delete note: the Undo is gone with the snackbar, and nothing is wiped yet.
        runBlocking { checkNotNull(phone.repository.deleteNote(gone)) }
        // And in the middle of an add: a part, and a stream with no record.
        val part = phone.store.part("00000000-0000-4000-8000-0000000000fe").apply { writeBytes(ByteArray(3)) }
        val stray = phone.store.stream("00000000-0000-4000-8000-0000000000ff").apply { writeBytes(ByteArray(3)) }
        // Sync, off now, left the bytes of two fetches that stopped: of the file of the deleted note, and of one that stays.
        val fetchOfGone = File(phone.services.fetchFolder, ofGone.record.id).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(3))
        }
        val fetchOfKept = File(phone.services.fetchFolder, kept.record.id).apply { writeBytes(ByteArray(3)) }
        // Both files were images that ended Notes as it decoded them.
        val ends = testPreferences(NotesServices.PHONE_FILE)
        endsTheApp(ofGone.record.id, times = 2, ends)
        endsTheApp(kept.record.id, times = 2, ends)
        // The recovery key came before the stop: the keys of the files have not moved yet.
        phone.giveKeys()
        assertTrue(phone.keys.crypto.setup.fileKeyMoveIsPending())

        phone.services.start()

        eventually { phone.notes().single { it.record.id == gone }.let(NoteRules::isWiped) }
        eventually { !phone.keys.crypto.setup.fileKeyMoveIsPending() }
        val wiped = phone.files().single { it.record.id == ofGone.record.id }
        assertTrue(wiped.record.isDeleted && NoteRules.isWiped(wiped))
        assertFalse("The stream of a wiped file is removed", phone.store.has(ofGone.record.id))
        assertFalse("Every part goes at start", part.exists())
        assertFalse("And every stream no record needs", stray.exists())
        assertFalse("The bytes of a fetch of a file that is deleted go, also with sync off", fetchOfGone.exists())
        assertTrue("Those of a file that stays wait for its fetch to go on", fetchOfKept.exists())
        assertEquals("What is kept of an image goes with its file", mapOf("picture-${kept.record.id}" to 2), ends.all)
        val moved = phone.files().single { it.record.id == kept.record.id }
        assertTrue("The key of the file that stays is sealed by the key of the recovery key", phone.keys.crypto.files.isSealedByCurrentKey(moved.wrappedKey))
        assertEquals("Its record times are as they were", kept.record, moved.record)
        assertEquals(FileState.READY, phone.stateOf(moved))
        assertEquals("Passport", phone.notes().single { it.record.id == trip }.body)
    }

    /** A sink that takes everything and keeps nothing. */
    private object NoSink : BackupSink {
        override suspend fun record(record: BackupRecord) = Unit

        override suspend fun file(id: String, length: Long, content: InputStream) = Unit

        override fun filesLeftOut(count: Long) = Unit
    }

    private companion object {
        const val TRIP = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        const val TICKET = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        const val MAP = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e100"

        /** The name of the document of the test's backups. */
        const val DOCUMENT_NAME = "notes-2026-11-24.shkbackup"

        /** A wrapped file key of 173 bytes, as `core/crypto` makes them. */
        val KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04) + ByteArray(168) { (it + 1).toByte() }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        /** A note's content with [title] and [body] as bytes, as a backup could hold them. */
        fun noteContent(title: ByteArray = "Trip".toByteArray(), body: ByteArray = ByteArray(0)): ByteArray =
            java.nio.ByteBuffer.allocate(11 + title.size + body.size)
                .put(0).putInt(0).putShort(title.size.toShort()).put(title).putInt(body.size).put(body).array()

        /** A file's content with these values as bytes, as a backup could hold them. */
        fun fileContent(
            size: Long = 2_400,
            type: ByteArray = "image/jpeg".toByteArray(),
            name: ByteArray = "ticket.jpg".toByteArray(),
            key: ByteArray = KEY,
            noteId: String = TRIP,
        ): ByteArray {
            val note = java.util.UUID.fromString(noteId)
            return java.nio.ByteBuffer.allocate(29 + type.size + name.size + key.size)
                .putLong(note.mostSignificantBits).putLong(note.leastSignificantBits).putLong(size)
                .put(type.size.toByte()).put(type).putShort(name.size.toShort()).put(name).putShort(key.size.toShort()).put(key)
                .array()
        }

        /** The wiped form of a file of the note [noteId]. */
        fun wipedFileContent(noteId: String): ByteArray = fileContent(size = 0, type = ByteArray(0), name = ByteArray(0), key = ByteArray(0), noteId = noteId)

        fun noteRecord(id: String, deletedAt: Long? = null): BackupRecord =
            BackupRecord("note", fieldsOf(id, deletedAt = deletedAt), noteContent())

        fun fileRecord(id: String, noteId: String, size: Long): BackupRecord =
            BackupRecord("attachment", RecordFields(id, THE_TIME, THE_TIME + 1, null), fileContent(size = size, noteId = noteId))
    }
}
